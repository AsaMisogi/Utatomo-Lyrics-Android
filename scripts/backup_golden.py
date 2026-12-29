"""从桌面版生成无个人数据的金样；--verify 对 Android 回写的 ZIP 执行桌面恢复流程。"""
import argparse
import json
import sys
import tempfile
from contextlib import closing
from pathlib import Path

sys.dont_write_bytecode = True
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--desktop", default=str(Path(__file__).resolve().parents[2] / "Cloudmusic-Lyrics-Singing"))
parser.add_argument("--verify", action="store_true")
args = parser.parse_args()
sys.path.insert(0, args.desktop)
from utatomo.library import LibraryStore, cloud_track
from utatomo.profile import export_backup, stage_backup, apply_pending, write_map, read_map

app = Path(__file__).resolve().parents[1] / "app"
build = app / "build"
build.mkdir(exist_ok=True)
display = dict(nudgeMs=123, ruby=False, romaji=True, translation=True)
settings = dict(exportDir=r"C:\Music", renderMode="compat")
with tempfile.TemporaryDirectory(dir=build) as directory:
    root = Path(directory)
    if args.verify:
        stage_backup(build / "roundtrip.zip", root)
        apply_pending(root)
        assert read_map(root / "restored-display.json") == display
        assert read_map(root / "settings.json") == settings
        assert read_map(root / "practice.json")["segments"]['["netease:42", 0, "朝の光", null]']["notes"] == ["换气"]
        with closing(LibraryStore(root)) as lib:
            assert tuple(lib.db.execute("SELECT key,favorite,inLibrary FROM tracks").fetchone()) == ("cloud:42", 0, 1)
            assert lib.db.execute("SELECT count(*) FROM playlist_tracks").fetchone()[0] == 1
        print("Desktop 0.13.0: stage_backup + apply_pending + LibraryStore OK")
    else:
        out = app / "src/test/resources/desktop-0130.zip"
        out.parent.mkdir(parents=True, exist_ok=True)
        (root / "cache").mkdir()
        for key, obj in {
            "practice": {"imports": {}, "segments": {'["netease:42", 0, "朝の光", null]': {"kana": "あさ/のひかり"}}},
            "song-overrides": {json.dumps(["netease:42", json.dumps([0, "朝の光"], ensure_ascii=False), 2, "光"], ensure_ascii=False): "あかり"},
            "overrides": {"明日": "あす"}, "desktop": {"enabled": False, "width": 650},
            "settings": settings, "updates": {"source": "mirror"}, "cache/netease-42": {"lrc": {"lyric": "[00:00]朝の光"}},
            "cache/translation-abc": ["晨光"]
        }.items():
            write_map(root / (key+".json"), obj)
        with closing(LibraryStore(root)) as lib:
            lib.add([cloud_track({"id": 42, "title": "晨光", "artist": "Utatomo"})], lib.create_playlist("练习"))
            export_backup(out, root, lib.db, display)
        print(out)
