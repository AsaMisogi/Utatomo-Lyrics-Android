"""离线生成签名 APK、可选上一版补丁和 RSA 签名清单。不联网发布、不打印私钥。"""
import argparse
import base64
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import tempfile
import zipfile

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization as ser
from cryptography.hazmat.primitives.asymmetric import padding, rsa
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID
from make_android_patch import checksum, verified_patch, replay

ROOT = Path(__file__).resolve().parents[1]
KEYS = ROOT / ".keys"
PUBLIC = ROOT / "app/src/main/assets/update-public.der"
PACKAGE = "fun.asogi.utatomo"


def key():
    return rsa.generate_private_key(public_exponent=65537, key_size=3072)


def public(k):
    return k.public_key().public_bytes(ser.Encoding.DER, ser.PublicFormat.SubjectPublicKeyInfo)


def init(directory, development):
    if not development and PUBLIC.exists():
        raise ValueError("公钥已存在，禁止意外换钥；请恢复原始 .keys 备份")
    directory.mkdir(mode=0o700, parents=True, exist_ok=False)
    apk_key, manifest = key(), key()
    now = datetime.now(timezone.utc)
    subject = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Utatomo Android" + (" Dev" if development else ""))])
    cert = (x509.CertificateBuilder().subject_name(subject).issuer_name(subject).public_key(apk_key.public_key())
            .serial_number(x509.random_serial_number()).not_valid_before(now - timedelta(days=1))
            .not_valid_after(now + timedelta(days=365 * 40)).sign(apk_key, hashes.SHA256()))
    password = secrets.token_urlsafe(40).encode()
    encryption = ser.BestAvailableEncryption(password)
    records = {
        "store.pass": password,
        "android.p12": pkcs12.serialize_key_and_certificates(b"utatomo", apk_key, cert, None, encryption),
        "manifest.pem": manifest.private_bytes(ser.Encoding.PEM, ser.PrivateFormat.PKCS8, encryption),
        "public.der": public(manifest),
    }
    for filename, data in records.items():
        with os.fdopen(os.open(directory / filename, os.O_WRONLY | os.O_EXCL | os.O_CREAT, 0o600), "wb") as f:
            f.write(data)
    if not development:
        with PUBLIC.open("xb") as f:
            f.write(public(manifest))
    print("Keys created locally. Back up the entire .keys directory securely.")


def sign_manifest(directory, payload, private):
    raw = json.dumps(payload, separators=(",", ":"), sort_keys=True).encode()
    signature = private.sign(raw, padding.PKCS1v15(), hashes.SHA256())
    private.public_key().verify(signature, raw, padding.PKCS1v15(), hashes.SHA256())
    manifest = directory / "update-android.json"
    manifest.write_text(json.dumps({"payload": base64.b64encode(raw).decode(),
                                    "signature": base64.b64encode(signature).decode()}, indent=2),
                        encoding="utf-8", newline="\n")
    return manifest


def distribute(files, payload, private, apk_name):
    # 旧构建目录仍使用版本码文件名。发布目录的文件名必须在签名之前写入载荷。
    destination = ROOT / "dist" / ("v" + payload["versionName"])
    destination.parent.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent) as work:
        stage = Path(work)
        release = dict(payload, apk=dict(payload["apk"], name=apk_name))
        sums = []
        for src, item in zip(files, [release["apk"], release.get("patch")]):
            dst = stage / item["name"]
            shutil.copyfile(src, dst)
            if checksum(dst).hex() != item["sha256"]:
                raise ValueError(f"交付文件复制校验失败：{dst.name}")
            sums.append(f"{item['sha256']}  {dst.name}\n")
        manifest = sign_manifest(stage, release, private)
        sums.append(f"{checksum(manifest).hex()}  {manifest.name}\n")
        (stage / "SHA256SUMS.txt").write_text("".join(sums), encoding="ascii", newline="\n")
        if not destination.exists():
            stage.rename(destination)
        else:
            if any(not (stage / f.name).is_file() for f in destination.iterdir()):
                raise ValueError(f"{destination} 含有其他文件或旧补丁，请先归档整个目录")
            for f in stage.iterdir():
                os.replace(f, destination / f.name)
    print(f"交付目录：{destination}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--init", action="store_true")
    parser.add_argument("--dev", action="store_true", help="仅生成或使用独立开发签名，不覆盖正式密钥")
    parser.add_argument("--old", type=Path)
    parser.add_argument("--code", type=int)
    parser.add_argument("--name", default="1.0.2")
    args = parser.parse_args()
    keys = KEYS / ("dev" if args.dev else "project")
    if args.init:
        init(keys, args.dev)
        return
    release_name = f"Utatomo-{args.name}-android-universal.apk"
    if (not args.code or not 1 <= args.code <= 2100000000 or len(release_name) > 100
            or not re.fullmatch(r"[0-9]+(?:\.[0-9]+){2}(?:-[a-z0-9-]+(?:\.[a-z0-9-]+)*)?", args.name)):
        parser.error("需要合法的 --code 和 --name")
    if not all((keys / name).is_file() for name in ("android.p12", "manifest.pem", "store.pass")):
        parser.error("未找到完整签名材料，请从安全备份恢复 .keys/，不要重新生成项目密钥")
    apk_name = f"utatomo-{args.code}.apk"
    out = ROOT / "build" / ("dev-release" if args.dev else "release") / str(args.code)
    out.mkdir(exist_ok=True, parents=True)
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        sdk = next(s.split("=", 1)[1] for s in (ROOT / "local.properties").read_text().splitlines() if s.startswith("sdk.dir="))
        sdk = sdk.replace("\\:", ":").replace("\\\\", "\\")
    tools = Path(sdk) / "build-tools/36.1.0"
    signer = ["java", "-jar", str(tools / "lib/apksigner.jar")]

    def verify(path):
        result = subprocess.check_output([*signer, "verify", "--Werr", "--print-certs", str(path)], text=True)
        cert = re.search(r"certificate SHA-256 digest: ([0-9a-f]+)", result)[1]
        badging = subprocess.check_output([str(tools / "aapt"), "dump", "badging", str(path)]).decode(errors="replace")
        entry = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
        if not entry or entry[1] != PACKAGE:
            raise ValueError("APK 包名错误")
        return int(entry[2]), entry[3], cert

    old = verify(args.old) if args.old else None
    if old and old[0] >= args.code:
        raise ValueError("版本码必须严格递增")
    private = ser.load_pem_private_key((keys / "manifest.pem").read_bytes(), (keys / "store.pass").read_bytes())
    if public(private) != (keys / "public.der" if args.dev else PUBLIC).read_bytes():
        raise ValueError("签名材料与内置验签公钥不匹配")
    if args.dev:
        directory = ROOT / "build/dev-public"
        directory.mkdir(exist_ok=True, parents=True)
        (directory / "update-public.der").write_bytes(public(private))
    gradle = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    subprocess.run([str(gradle), ":app:assembleRelease", f"-PutatomoCode={args.code}",
                    f"-PutatomoName={args.name}", f"-PutatomoDevKey={str(args.dev).lower()}"], cwd=ROOT, check=True)
    unsigned = ROOT / "app/build/outputs/apk/release/app-release-unsigned.apk"

    def artifact(f):
        return dict(name=f.name, size=f.stat().st_size, sha256=checksum(f).hex())

    with tempfile.TemporaryDirectory(dir=out) as work:
        tmp = Path(work)
        apk = tmp / apk_name
        subprocess.run([*signer, "sign", "--ks", str(keys / "android.p12"), "--ks-pass", "file:" + str(keys / "store.pass"),
                        "--v4-signing-enabled", "false", "--out", str(apk), str(unsigned)], check=True)
        with zipfile.ZipFile(apk) as z:
            if z.read("assets/update-public.der") != public(private):
                raise ValueError("APK 内公钥与签名私钥不匹配")
        code, name, cert = verify(apk)
        if code != args.code or name != args.name or old and old[2] != cert:
            raise ValueError("APK 版本或签名不匹配")
        payload = dict(format="utatomo-android/1", package=PACKAGE, versionCode=code, versionName=name,
                       certificate=cert, apk=artifact(apk))
        files = [apk]
        if args.old:
            patch = tmp / f"utatomo-{old[0]}-{code}.utapatch"
            verified_patch(args.old, apk, patch)
            replay(args.old, patch, tmp / "replay.apk")
            if verify(tmp / "replay.apk") != (code, name, cert):
                raise ValueError("重放 APK 验签失败")
            payload["patch"] = dict(**artifact(patch), baseVersion=old[0], baseSha256=checksum(args.old).hex())
            files.append(patch)
        manifest = sign_manifest(tmp, payload, private)
        if not args.dev:
            distribute(files, payload, private, release_name)
        for f in files + [manifest]:
            os.replace(f, out / f.name)
    print(f"Verified package, certificate and manifest: {out}")


if __name__ == "__main__":
    main()
