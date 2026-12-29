"""从桌面版 0.13.0 的本地快照重建 Android 资产；不联网，不改动桌面工程。"""
import argparse
import json
import re
import shutil
import sqlite3
import struct
import sys
import unicodedata
import xml.etree.ElementTree as ET
from collections import deque
from pathlib import Path

MAIN = Path(__file__).resolve().parents[1] / "app/src/main"
OUT = MAIN / "assets"
DICT = OUT / "dict"


def kana(text):
    clean = unicodedata.normalize("NFKC", text)
    return "".join(chr(ord(c)-96) if "ァ" <= c <= "ヶ" else c
                   for c in clean if c not in "-.・ ")


def kanji(src):
    raw = (src / "web/kanji-data.js").read_text("utf-8")
    data = json.loads(raw.split("window.kanjiData = ", 1)[1].strip().removesuffix(";"))
    if (len(data["characters"]), len(data["words"])) != (13108, 34787):
        raise ValueError("字典快照发生变更，请核对来源和版本")
    # 只存一份详情；联表前先查 id，避免同一个字同时命中音、训、名乘时重复分页。
    tmp = DICT / "kanji_jmdict.tmp"
    tmp.unlink(missing_ok=True)
    db = sqlite3.connect(tmp)
    db.executescript("""
        PRAGMA user_version=1;
        CREATE TABLE metadata(license TEXT, dates TEXT);
        CREATE TABLE entry(id INTEGER PRIMARY KEY, text TEXT, word INTEGER, kinds INTEGER, details TEXT,
                           UNIQUE(text,word));
        CREATE TABLE sound(kana TEXT, id INTEGER, kind INTEGER,
                           PRIMARY KEY(kana,id,kind)) WITHOUT ROWID;
        CREATE TABLE part(fragment TEXT, id INTEGER, PRIMARY KEY(fragment,id)) WITHOUT ROWID;
    """)
    db.execute("INSERT INTO metadata VALUES(?,?)", (
        "KANJIDIC2 + JMdict © James William Breen & EDRDG · CC BY-SA 4.0 · "
        "https://www.edrdg.org/edrdg/licence.html · Android SQLite 索引改编",
        ",".join(data["dates"])))
    for word, group in enumerate(("characters", "words")):
        for text, *fields in data[group]:
            details = json.dumps(fields, ensure_ascii=False, separators=(",", ":"))
            # 与 Kotlin Kind 的固定编号对应；单字类型筛选无需额外复制整个 sound 索引。
            if word:
                kinds = 1 << 2
            else:
                on, kun, names, _, _ = fields
                kinds = int(bool(kun)) | (int(bool(on)) << 1) | (int(bool(names)) << 3)
            idx = db.execute("INSERT INTO entry(text,word,kinds,details) VALUES(?,?,?,?)",
                             (text, word, kinds, details)).lastrowid
            if word:
                # 连续子串倒排（包括单字）；不做 LIKE 全表扫描。
                db.executemany("INSERT OR IGNORE INTO part VALUES(?,?)", (
                    (text[i:j], idx) for i in range(len(text)) for j in range(i+1, len(text)+1)))
                keys = [(value, idx, 2) for value, _ in fields[0]]
            else:
                keys = [(kana(k), idx, kind) for kind, values in ((0, kun), (1, on), (3, names))
                        for value in values for k in (value, value.split(".")[0])]
            db.executemany("INSERT OR IGNORE INTO sound VALUES(?,?,?)", keys)
    db.commit()
    db.execute("VACUUM")
    if db.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
        raise ValueError("字典完整性检查失败")
    db.close()
    tmp.replace(DICT / "kanji_jmdict.db")


def offsets(magic, records):
    # 全部整数为小端；偏移相对本段起点。末尾加哨兵，取最后一条也不必特殊判断。
    cursor = 8 + 4 * (len(records)+1)
    table = bytearray(struct.pack("<4sII", magic, len(records), cursor))
    for record in records:
        cursor += len(record)
        table += struct.pack("<I", cursor)
    return table + b"".join(records)


def cmu(site):
    words, symbols = {}, {}
    for row in (site / "cmudict/data/cmudict.dict").read_text("utf-8").splitlines():
        head, *phones = row.partition("#")[0].split()
        key = re.sub(r"\(\d+\)$", "", head).lower().encode("ascii")
        variant = bytes(symbols.setdefault(p, len(symbols)) for p in phones)
        words.setdefault(key, []).append(bytes([len(variant)]) + variant)
    records = [bytes([len(k)]) + k + b"".join(words[k]) for k in sorted(words)]
    (DICT / "cmudict.bin").write_bytes(
        offsets(b"CMU1", records) + offsets(b"PHN1", [s.encode() for s in symbols]))
    print("CMUdict:", len(words), "keys;", sum(map(len, words.values())), "variants")


def jyutping(site):
    # 复用桌面安装的 3.2.0 解码器读取 trie.txt，保留一字多音节（如瓩）的空格。
    sys.path.insert(0, str(site))
    sys.dont_write_bytecode = True
    from ToJyutping.Trie import root
    from ToJyutping.version import __version__
    if __version__ != "3.2.0":
        raise ValueError("需要桌面版的 ToJyutping 3.2.0")
    # 广度优先使兄弟节点连续，首子节点下标 + 数量即可二分，不必保存每条边的指针。
    queue = deque([(0, root, 0)])
    nodes, values, pool = bytearray(), bytearray(), {}
    count = 0
    while queue:
        cp, node, depth = queue.popleft()
        count += 1
        nodes += struct.pack("<IIHI", cp, count+len(queue), len(node), len(values))
        queue.extend((ord(k), child, depth+1) for k, child in sorted(node.items()))
        readings = node.v or []
        values.append(len(readings))
        for reading in readings:
            syllables = [reading.jyutping] if depth == 1 else [x.jyutping for x in reading]
            if len(syllables) != depth:
                raise ValueError("词长与音节数不匹配")
            for s in syllables:
                values += struct.pack("<H", pool.setdefault(s, len(pool)))
    (DICT / "jyutping.bin").write_bytes(
        struct.pack("<4sII", b"JYP1", count, len(values)) + nodes + values +
        offsets(b"SYL1", [s.encode() for s in pool]))
    print("ToJyutping:", count, "nodes;", len(pool), "sounds")


def icon():
    # 取原 SVG 路径，背景延伸到整个蒙版，前景缩放到自适应图标安全区。
    root = ET.parse(OUT / "icon.svg")
    gradients = {g.get("id"): g for g in root.findall(".//{*}linearGradient")}
    for layer in ("foreground", "background"):
        dest = MAIN / ("res/drawable/ic_" + layer + ".xml")
        dest.parent.mkdir(exist_ok=True, parents=True)
        paths = []
        elements = root.findall("{*}path") if layer == "foreground" else root.findall("{*}rect")
        for el in elements:
            d = el.get("d", "M0,0H256V256H0Z")
            color = el.get("fill")
            if not color.startswith("url"):
                paths.append(f'    <path android:pathData="{d}" android:fillColor="{color}" />')
                continue
            g = gradients[color[5:-1]]
            stops = "\n".join(f'          <item android:color="{s.get("stop-color")}" '
                              f'android:offset="{float(s.get("offset",0))}"/>' for s in g)
            x = 216 if layer == "foreground" else float(g.get("x2"))*256
            start, end = (140, 112) if layer == "foreground" else (0, 256)
            paths.append(f'''    <path android:pathData="{d}">
      <aapt:attr name="android:fillColor">
        <gradient android:startX="{start}" android:startY="{54 if start else 0}" android:endX="{x}" android:endY="{end}">
{stops}
        </gradient>
      </aapt:attr>
    </path>''')
        scale = 0.76 if layer == "foreground" else 1
        dest.write_text(f'''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt" android:width="108dp" android:height="108dp"
    android:viewportWidth="256" android:viewportHeight="256">
  <group android:pivotX="128" android:pivotY="128" android:scaleX="{scale}" android:scaleY="{scale}">
{chr(10).join(paths)}
  </group>
</vector>
''', "utf-8", newline="\n")
    target = MAIN / "res/mipmap-anydpi-v26/ic_launcher.xml"
    target.parent.mkdir(exist_ok=True, parents=True)
    target.write_text('''<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
  <background android:drawable="@drawable/ic_background"/>
  <foreground android:drawable="@drawable/ic_foreground"/>
</adaptive-icon>
''', "utf-8", newline="\n")


def sync(src):
    site = src / ".venv/Lib/site-packages"
    DICT.mkdir(parents=True, exist_ok=True)
    kanji(src)
    cmu(site)
    jyutping(site)
    for name in ("assets/icon.svg", "assets/sleeve.svg", "assets/chime.wav",
                 "assets/reading-corrections.json", "assets/wechat-appreciation.png",
                 "docs/images/qq-channel.jpg", "web/asako.webp", "web/asako-still.webp"):
        shutil.copyfile(src / name, OUT / Path(name).name)
    icon()
    shutil.copytree(src / "samples", OUT / "samples", dirs_exist_ok=True)
    notices = OUT / "THIRD-PARTY-LICENSES"
    shutil.copytree(src / "docs/licenses", notices / "additional", dirs_exist_ok=True)
    shutil.copyfile(src / "docs/third-party.md", notices / "desktop-sources.md")
    shutil.copyfile(src / "LICENSE", notices / "desktop-GPL-3.0.txt")
    shutil.copyfile(site / "cmudict/data/LICENSE", notices / "CMUdict.txt")
    shutil.copyfile(next(site.glob("tojyutping-*.dist-info/LICENSE")), notices / "ToJyutping.txt")
    for path in sorted(OUT.rglob("*")):
        if path.is_file():
            print(f"{path.stat().st_size:10}  {path.relative_to(OUT)}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--desktop", type=Path, default=Path(__file__).resolve().parents[2] / "Cloudmusic-Lyrics-Singing")
    sync(parser.parse_args().desktop.resolve())
