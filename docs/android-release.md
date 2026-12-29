# Android 离线签名与真增量发版

**先离线备份整个 `.keys/`，并限制目录读取权限。** `.keys/project/` 中 APK 签名库、更新清单独立 RSA 私钥和本地口令文件缺一不可。密钥和口令同机存放，必须把整个目录视为机密。换电脑先安全恢复，再构建；不要依赖 Git 恢复。目录已由 `/.keys/` 忽略。不要上传它、打印内容或把上级目录配置成 APK 资源。仓库及应用只携带 `app/src/main/assets/update-public.der`。

## 用已有密钥构建

准备 JDK 21、Android SDK 36、Build-Tools 36.1.0、Python 3.11+。确保 `java` 和 `python` 在 PATH 中，设置 `ANDROID_HOME` 或在根目录的 `local.properties` 中填写 `sdk.dir`。安装依赖后，在工程根目录执行；**单测通过后再打包**：

```powershell
python -m pip install cryptography
.\gradlew.bat testDebugUnitTest
python -X utf8 scripts/build_android_release.py --code 10000 --name 1.0.0
```

也可通过 `.\run-test.bat --unit` 和 `.\run-test.bat --release` 自动探测 JDK 与 SDK，构建 1.0.0。发其他版本时使用 Python 命令，版本码严格递增。应用默认版本和 BAT 菜单中的版本号应随下一次正式发版一起更新。

## 检查交付包

正常构建会执行 R8 压缩与混淆、APK 签名、`apksigner verify --Werr` 验签，并核对包名、版本和内置验签公钥。只使用 **`dist/v1.0.0/`** 这一组文件交付：

| 文件 | 用途 |
| --- | --- |
| `Utatomo-1.0.0-android-universal.apk` | 可直接安装的正式签名包，应用 ID 为 `fun.asogi.utatomo` |
| `update-android.json` | 由独立的 RSA-3072 密钥签署，绑定 APK 的名称、长度、SHA-256 和签名证书 |
| `SHA256SUMS.txt` | 同目录 APK、清单及可选补丁的 SHA-256，不包含校验表自身 |

以 PowerShell 为例，将 `ANDROID_HOME` 设为本机 SDK 目录后，以下命令可独立复核 APK 签名和文件完整性：

```powershell
$dir = 'dist/v1.0.0'
& "$env:ANDROID_HOME\build-tools\36.1.0\apksigner.bat" verify --verbose --print-certs --Werr "$dir/Utatomo-1.0.0-android-universal.apk"
if ($LASTEXITCODE -ne 0) { throw 'APK 验签失败' }
Get-Content "$dir/SHA256SUMS.txt" | ForEach-Object {
    $expected, $file = $_ -split '  ', 2
    if ((Get-FileHash -LiteralPath "$dir/$file" -Algorithm SHA256).Hash -ne $expected) { throw "文件校验失败：$file" }
    "通过：$file"
}
```

正式包的证书 SHA-256 指纹应为 `8655eb02829156cf20f9a91a29b964bcf397d3dbf5ab2c4d18372b87ed9b1221`。请同时在测试手机或模拟器上安装并打开最终 APK，确认示例能播放、字典能查词。校验表可发现文件损坏，不能替代可信证书和清单验签。

## 下一版：只传变化的部分

先在仓库外安全归档每一版的完整交付目录。**相同版本号重新构建会替换本地文件**，重编的相同版本不一定逐字节相同。下例假设 `dist/v1.0.0/` 仍是用户拿到的原包；否则将 `--old` 改为归档原件的路径：

```powershell
python -X utf8 scripts/build_android_release.py --code 10001 --name 1.0.1 --old dist/v1.0.0/Utatomo-1.0.0-android-universal.apk
```

脚本检查新旧包签名证书和应用 ID 一致、版本码严格递增，生成 `dist/v1.0.1/utatomo-10000-10001.utapatch`，用旧包重放、逐字节比较目标并再次验签。新清单绑定补丁和旧包摘要。首版没有前一版，省略 `--old`，只提供全量包。没有可靠的旧包时也应这样做。

若获授权发布，将 **同一个 `dist/v<版本>/` 下的全部文件按原名** 作为同一条 GitHub 正式 Release 的附件，设为最新正式版。不能只改 APK 文件名，也不要混用 `build/release/<code>/` 下的兼容产物：后者用 `utatomo-<code>.apk` 生成另一份对应的签名清单，且可能被 Gradle 清理。签名脚本仅在本机构建，不会创建 Release 或上传文件。

## 密钥初始化

当前项目**已初始化**。`--init` 只供全新项目首次建钥，发现既有公钥或目录会拒绝覆盖。开发隔离验证用 `--dev --init` 生成单独的 `.keys/dev/`，后续两次构建都加 `--dev`，输出在 `build/dev-release/`；使用独立验签公钥，开发包与项目签名包不可互相覆盖。不要在已安装正式包的设备上使用开发包测试。

## 更新链路

清单固定为 `https://github.com/AsaMisogi/Utatomo-Lyrics-Android/releases/latest/download/update-android.json`。外层 JSON 的 `payload` 和 `signature` 均为 Base64；验签对象是解码后的原始 UTF-8 字节，禁止重排后验签。签名载荷列明包名、版本、证书、各文件名、长度、SHA-256 以及唯一差分基线。只允许固定仓库、受限文件名和 HTTPS。`auto` 对每个资源先走 `https://gh-proxy.org/`，出错后清空临时文件并走直连；`mirror` 与 `github` 不混源。

`UTAPATCH1` 用 89 字节大端头记录魔数、两个 64 位长度和两个原始 SHA-256。gzip 内 `DATA` 写入新增字节，`COPY` 从旧包指定偏移复制。生成端按 ZIP 成员及本地头对齐 4 KiB 块；合成端只需随机读取 `sourceDir`、顺序写临时文件。涵盖签名块与填充。只做差分实验可运行：

```powershell
python -X utf8 scripts/make_android_patch.py old.apk new.apk test.utapatch
```

应用端调用 `checkForUpdates()`，`Offer.Patch` 可交到 `updates.download`；`ConfirmFull` 必须先展示原因与 `bytes`，确认后才传 `confirmedBytes`。`Ready` 交给 `updates.install` 前还会重新校验。若返回 `Authorize`，从界面启动其设置 Intent，用户返回后重新调用安装。观察 `InstallReceiver.state`；主 Activity 在前台时拉起系统确认，处理取消或失败后可重试。正式包校验固定包名及当前签名，调试包不能升级成正式包。
