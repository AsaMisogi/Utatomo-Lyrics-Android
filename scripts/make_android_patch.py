"""UTAPATCH1：按 ZIP 成员对齐的 COPY / DATA 增量；签名块、空洞和目录也逐字节保留。"""
import argparse
import gzip
import hashlib
import os
from pathlib import Path
import struct
import tempfile
import zipfile

MAGIC = b"UTAPATCH1"
HEADER = struct.Struct(">9sQQ32s32s")
OP = struct.Struct(">BI")
OFFSET = struct.Struct(">Q")
BLOCK = 4096
MAX = 1024 ** 3


def checksum(path):
    with open(path, "rb") as src:
        return hashlib.file_digest(src, "sha256").digest()


def starts(apk):
    # 本地头可能包含 ZIP 对齐填充。用真实数据偏移而非中心目录中的 extra 长度。
    offsets = {0}
    if zipfile.is_zipfile(apk):
        with zipfile.ZipFile(apk) as z, apk.open("rb") as src:
            for entry in z.infolist():
                at = entry.header_offset
                src.seek(at + 26)
                name, extra = struct.unpack("<HH", src.read(4))
                offsets.update((at, at + 30 + name + extra))
    return sorted(offsets | {apk.stat().st_size})


def chunks(path):
    points = starts(path)
    with path.open("rb") as f:
        for a, b in zip(points, points[1:]):
            for pos in range(a, b, BLOCK):
                yield pos, f.read(min(BLOCK, b - pos))


def make(old, new, patch):
    if patch.resolve() in (old.resolve(), new.resolve()):
        raise ValueError("输出不能覆盖源包")
    if not all(0 < f.stat().st_size <= MAX for f in (old, new)):
        raise ValueError("包体超限")
    # 生成端允许用内存换速度；合成端完全不需要此索引。以字节串判等，无哈希碰撞假设。
    index = {data: pos for pos, data in chunks(old)}
    with patch.open("wb") as out:
        out.write(HEADER.pack(MAGIC, old.stat().st_size, new.stat().st_size, checksum(old), checksum(new)))
        with gzip.GzipFile(fileobj=out, mode="wb", mtime=0, filename="") as stream:
            start, length = None, 0
            literal = bytearray()

            def flush():
                if length:
                    stream.write(OP.pack(int(start is not None), length))
                    stream.write(OFFSET.pack(start) if start is not None else literal)
                literal.clear()

            for _, data in chunks(new):
                ref = index.get(data)
                if length >= 1024 * 1024 or ref != (None if start is None else start + length):
                    flush()
                    start, length = ref, 0
                if ref is None:
                    literal.extend(data)
                length += len(data)
            flush()


def replay(old, patch, dest):
    if dest.resolve() in (old.resolve(), patch.resolve()):
        raise ValueError("重放目标不可覆盖输入")
    with patch.open("rb") as f, old.open("rb") as src:
        magic, base, target, before, after = HEADER.unpack(f.read(HEADER.size))
        if magic != MAGIC or base != old.stat().st_size or not 0 < target <= MAX or checksum(old) != before:
            raise ValueError("基线或补丁格式错误")
        with gzip.GzipFile(fileobj=f, mode="rb") as stream, dest.open("wb") as out:
            while out.tell() < target:
                op, size = OP.unpack(stream.read(OP.size))
                if op not in (0, 1) or not 0 < size <= target - out.tell():
                    raise ValueError("补丁长度越界")
                if op:
                    pos, = OFFSET.unpack(stream.read(8))
                    if pos + size > base:
                        raise ValueError("复制越界")
                    src.seek(pos)
                while size:
                    data = (src if op else stream).read(min(65536, size))
                    if not data:
                        raise ValueError("补丁意外截断")
                    out.write(data)
                    size -= len(data)
            if stream.read(1):
                raise ValueError("尾部存在多余指令")
    if checksum(dest) != after:
        raise ValueError("目标摘要不一致")


def verified_patch(old, new, patch):
    with tempfile.TemporaryDirectory(dir=patch.parent) as work:
        tmp = Path(work) / "patch"
        make(old, new, tmp)
        dest = Path(work) / "result.apk"
        replay(old, tmp, dest)
        with new.open("rb") as a, dest.open("rb") as b:
            while data := a.read(65536):
                if data != b.read(len(data)):
                    raise ValueError("重放字节不一致")
            if b.read(1):
                raise ValueError("重放长度不一致")
        if patch.resolve() in (old.resolve(), new.resolve()):
            raise ValueError("输出路径冲突")
        os.replace(tmp, patch)
    print(f"{old.name} -> {new.name}: {patch.stat().st_size:,} B ({patch.stat().st_size / new.stat().st_size:.2%}), replay OK")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("old", "new", "patch"):
        parser.add_argument(name, type=Path)
    parser.add_argument("--fixture", action="store_true")
    args = parser.parse_args()
    verified_patch(args.old, args.new, args.patch)
    if args.fixture:
        args.patch.with_suffix(".target").write_text(
            f"{args.new.stat().st_size}\n{checksum(args.new).hex()}\n", encoding="ascii")
