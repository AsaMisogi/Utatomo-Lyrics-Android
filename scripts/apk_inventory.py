"""按 APK 内实际压缩字节计量，分母含签名、目录和页对齐开销，故不强行凑整。"""
import sys
from collections import defaultdict
from pathlib import Path
from zipfile import ZipFile, ZIP_STORED

default = Path(__file__).resolve().parents[1] / "app/build/outputs/apk/debug/app-debug.apk"
apk = Path(sys.argv[1]) if len(sys.argv) > 1 else default
size = apk.stat().st_size
print(f"APK: {size:,} B ({size / 1048576:.2f} MiB)")
print("| 内容 | 原始字节 | 包内字节 | 占 APK |")
print("|---|---:|---:|---:|")
groups = defaultdict(list)
with ZipFile(apk) as z:
    for path in ("assets/dict/cmudict.bin", "assets/dict/jyutping.bin"):
        if z.getinfo(path).compress_type != ZIP_STORED:
            raise RuntimeError(f"{path} 被压缩，Android 无法直接映射")
    for f in z.infolist():
        name = f.filename
        if name.startswith("com/atilika/kuromoji/ipadic/") and name.endswith(".bin"):
            group = "Kuromoji IPADIC"
        elif name.startswith("assets/THIRD-PARTY-LICENSES/"):
            group = "THIRD-PARTY-LICENSES/"
        elif name.startswith("assets/"):
            group = name[7:]
        elif name.endswith(".dex"):
            group = "DEX"
        elif name.endswith(".so"):
            group = "AndroidX 原生库"
        else:
            group = "其他资源"
        groups[group].append(f)
    if len(groups["Kuromoji IPADIC"]) != 8:
        raise RuntimeError("IPADIC 资源数量异常")
    def packed(group):
        return sum(f.compress_size for f in groups[group])
    for group in sorted(groups, key=packed, reverse=True):
        raw = sum(f.file_size for f in groups[group])
        print(f"| {group} | {raw:,} | {packed(group):,} | {packed(group)/size:.3%} |")
    rest = size - sum(map(packed, groups))
    print(f"| ZIP 结构、对齐与签名 | — | {rest:,} | {rest/size:.3%} |")
