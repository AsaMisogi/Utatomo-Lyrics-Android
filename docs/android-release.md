# Utatomo Android 离线签名与真增量发版

**先离线备份整个 `.keys/`，并限制目录读取权限。** `.keys/project/` 中 APK 签名库、更新清单独立 RSA 私钥和本地口令文件缺一不可。密钥和口令同机存放，必须把整个目录视为机密。换电脑先安全恢复，再构建；不要依赖 Git 恢复。目录已由 `/.keys/` 忽略。不要上传它、打印内容或把上级目录配置成 APK 资源。仓库及应用只携带 `app/src/main/assets/update-public.der`。

## 用已有密钥构建

准备 JDK 21、Android SDK 36、Build-Tools 36.1.0、Python 3.11+。确保 `java` 和 `python` 在 PATH 中，设置 `ANDROID_HOME` 或在根目录的 `local.properties` 中填写 `sdk.dir`。启动测试模拟器后，在工程根目录执行。**两项测试都通过后再打包**。**1.0.3 (10003)** 使用已公开发布的 1.0.2 原包生成补丁：

```powershell
python -m pip install cryptography
.\gradlew.bat testDebugUnitTest
.\gradlew.bat connectedDebugAndroidTest
python -X utf8 scripts/build_android_release.py --code 10003 --name 1.0.3 --old dist/v1.0.2/Utatomo-1.0.2-android-universal.apk
```

也可依次运行 `.\run-test.bat --unit`、`.\run-test.bat --device` 和 `.\run-test.bat --release`，自动探测 JDK 与 SDK，构建 1.0.3 全量包和增量补丁。发其他版本时使用 Python 命令，版本码严格递增。应用默认版本和 BAT 菜单中的版本号应随下一次正式发版一起更新。

## 检查交付包

正常构建会执行 R8 压缩与混淆、APK 签名、`apksigner verify --Werr` 验签，并核对包名、版本和内置验签公钥。只使用 **`dist/v1.0.3/`** 这一组文件交付：

| 文件 | 用途 |
| --- | --- |
| `Utatomo-1.0.3-android-universal.apk` | 可直接安装的正式签名包，应用 ID 为 `fun.asogi.utatomo` |
| `utatomo-10002-10003.utapatch` | 从 1.0.2 原包合成 1.0.3 的二进制差分 |
| `update-android.json` | 由独立的 RSA-3072 密钥签署，绑定 APK、基线、补丁和签名证书 |
| `SHA256SUMS.txt` | 同目录 APK、补丁和清单的 SHA-256，不包含校验表自身 |

以 PowerShell 为例，将 `ANDROID_HOME` 设为本机 SDK 目录后，以下命令可独立复核 APK 签名和文件完整性：

```powershell
$dir = 'dist/v1.0.3'
& "$env:ANDROID_HOME\build-tools\36.1.0\apksigner.bat" verify --verbose --print-certs --Werr "$dir/Utatomo-1.0.3-android-universal.apk"
if ($LASTEXITCODE -ne 0) { throw 'APK 验签失败' }
Get-Content "$dir/SHA256SUMS.txt" | ForEach-Object {
    $expected, $file = $_ -split '  ', 2
    if ((Get-FileHash -LiteralPath "$dir/$file" -Algorithm SHA256).Hash -ne $expected) { throw "文件校验失败：$file" }
    "通过：$file"
}
```

正式包的证书 SHA-256 指纹应为 `8655eb02829156cf20f9a91a29b964bcf397d3dbf5ab2c4d18372b87ed9b1221`。请同时在测试手机或模拟器上安装并打开最终 APK，确认示例能播放、字典能查词。校验表可发现文件损坏，不能替代可信证书和清单验签。

## 增量基线不能重编

先在仓库外安全归档每一版的完整交付目录。**相同版本号重新构建会替换本地文件**，重编的相同版本不一定逐字节相同。制作 1.0.3 补丁时，`--old` 必须指向实际公开发布的 `dist/v1.0.2/Utatomo-1.0.2-android-universal.apk` 或其归档原件，不能指向重编包或内部演练包。

脚本检查新旧包签名证书和应用 ID 一致、版本码严格递增，生成 `dist/v1.0.3/utatomo-10002-10003.utapatch`，用旧包重放、逐字节比较目标并再次验签。新清单绑定补丁和旧包摘要，校验表也会包含补丁。没有可靠的旧包时，省略 `--old`，只提供全量包。

若获授权发布，将 **同一个 `dist/v<版本>/` 下的全部文件按原名** 作为同一条 GitHub 正式 Release 的附件，设为最新正式版。不能只改 APK 文件名，也不要混用 `build/release/<code>/` 下的兼容产物：后者用 `utatomo-<code>.apk` 生成另一份对应的签名清单，且可能被 Gradle 清理。签名脚本仅在本机构建，不会创建 Release 或上传文件。

## 侧载开发者验证（ADV）

先核对实际分发的 APK，**不要上传私钥或口令，不要用调试证书或更新清单公钥代替正式签名证书**。正式应用 ID 为 `fun.asogi.utatomo`。以下命令从 APK 读取签名证书 SHA-256，结果应与上面的 `8655…1221` 完整指纹一致。它与 APK 文件本身的 SHA-256 不同。

```powershell
$apk = 'dist/v1.0.3/Utatomo-1.0.3-android-universal.apk'
$tools = "$env:ANDROID_HOME\build-tools\36.1.0"
& "$tools\aapt.exe" dump badging $apk | Select-String '^package:'
& "$tools\apksigner.bat" verify --print-certs --Werr $apk | Select-String 'certificate SHA-256 digest:'
if ($LASTEXITCODE -ne 0) { throw '正式包验签失败' }
& "$tools\aapt.exe" dump permissions $apk
```

### 中国大陆：vivo、小米、OPPO、荣耀选一家提交

vivo 侧载时看到「未验证」，说明安装器尚未匹配到有效的开发者验证结果。按[荣耀的四方互认说明](https://developer.honor.com/cn/doc/guides/101798)，四家以**包名、签名和认证结果**互认，厂商独立审核，通常无需四处重复提交。先检查同包名、同签名的在架应用是否已获验证。以下为维护者操作指南，项目本轮仅验证了本地签名和安装流程。

1. 在其中一家平台注册开发者账号并完成个人或企业实名认证。已有认证账号优先使用。若包名被其他账号认领，先通过平台完成认领或申诉。
2. **仅侧载的应用**可按 [OPPO 官方指南](https://open.oppomobile.com/documentation/page/info?id=13895)走单应用验证：上传正式签名 APK，核对平台解析的应用名、包名、签名，确认授权并提交。若选择[小米的流程](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2324)，进入「应用管理 → 应用验证」，按要求下载官方空包、用正式 APK 的同一签名密钥在本地签名、上传签名空包并关联 `fun.asogi.utatomo`。不同平台的空包和表单不要混用。
3. 在提交平台等候审核结果，保留回执；通过后在目标机型上用**相同包名和证书**的正式包回归侧载。若仍显示未验证，核对地区、安装器版本、签名及同步状态，再向该平台提交反馈。更换包名或签名时重新核对绑定。[小米验证规范](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2366)

### Google：单独登记包名和签名

1. 仅在 Google Play 之外分发时，按 [Android Developer Console 指南](https://developer.android.com/developer-verification/guides/android-developer-console)完成账号身份验证。面向公众分发应选择适用的完整分发方式。已有 Play Console 账号可在其中的 Android 开发者验证页先检查自动登记状态。
2. 在 Packages / 注册包名页面登记 `fun.asogi.utatomo`，选择或新增**实际安装包签名证书**的 SHA-256。对已存在的包名，按控制台要求证明密钥归属；若提示需补充说明，按登记规则提交依据。
3. 需要校验挑战时，将控制台生成的**完整片段原样**放进临时文件 `app/src/main/assets/adi-registration.properties`。在独立工作副本或隔离的临时构建目录中生成带挑战的 APK，使用原正式 APK 签名密钥签名。用上面的命令确认签名、包名，用 `jar tf <验证包路径>` 确认存在 `assets/adi-registration.properties`，再将签名挑战包上传至对应账号完成校验。[Google 密钥归属校验说明](https://developer.android.com/developer-verification/guides/developer-console-api)
4. 等待登记成功，清除临时挑战文件。挑战包不入库、不发布、不能覆盖 `dist/` 中的原包或作为增量基线。后续若新增签名密钥，逐一核对登记状态。

国内互认与 Google 登记是两条流程。开发者验证不代替安全扫描，也不会自动授予通知使用权、悬浮窗或解除 [Android 受限设置](https://support.google.com/android/answer/12623953?hl=zh-Hans)。不能据此承诺所有机型都不再弹窗。

### 1.0.3 正式包权限核对

`aapt dump permissions` 核对结果：联网使用 `INTERNET`；音量控制使用 `MODIFY_AUDIO_SETTINGS`；后台播放、用户开启的浮窗使用 `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MEDIA_PLAYBACK`、`FOREGROUND_SERVICE_SPECIAL_USE`，浮窗用途在服务上声明。另有控制通知 `POST_NOTIFICATIONS`、悬浮窗 `SYSTEM_ALERT_WINDOW`、经用户确认安装更新 `REQUEST_INSTALL_PACKAGES`。通知监听和快捷磁贴服务分别由系统绑定权限保护。

合并清单还包含 Media3 引入的 `ACCESS_NETWORK_STATE` 和 `WAKE_LOCK`，以及应用自身用于保护动态接收器的签名权限。没有录音、相机、定位、通讯录、短信、全盘存储或媒体库读取权限。选歌和目录使用系统文件选择器；二维码保存使用 MediaStore 或系统创建文件对话框，分享只临时授权所选 URI。

## 密钥初始化

当前项目**已初始化**。`--init` 只供全新项目首次建钥，发现既有公钥或目录会拒绝覆盖。开发隔离验证用 `--dev --init` 生成单独的 `.keys/dev/`，后续两次构建都加 `--dev`，输出在 `build/dev-release/`；使用独立验签公钥，开发包与项目签名包不可互相覆盖。不要在已安装正式包的设备上使用开发包测试。

## 更新链路

清单固定为 `https://github.com/AsaMisogi/Utatomo-Lyrics-Android/releases/latest/download/update-android.json`。外层 JSON 的 `payload` 和 `signature` 均为 Base64；验签对象是解码后的原始 UTF-8 字节，禁止重排后验签。签名载荷列明包名、版本、证书、各文件名、长度和 SHA-256，有补丁时还包含唯一差分基线。只允许固定仓库、受限文件名和 HTTPS。`auto` 对每个资源先走 `https://gh-proxy.org/`，出错后清空临时文件并走直连；`mirror` 与 `github` 不混源。

`UTAPATCH1` 用 89 字节大端头记录魔数、两个 64 位长度和两个原始 SHA-256。gzip 内 `DATA` 写入新增字节，`COPY` 从旧包指定偏移复制。生成端按 ZIP 成员及本地头对齐 4 KiB 块；合成端只需随机读取 `sourceDir`、顺序写临时文件。涵盖签名块与填充。只做差分实验可运行：

```powershell
python -X utf8 scripts/make_android_patch.py old.apk new.apk test.utapatch
```

正式版首次打开界面时后台只检查一次；调试包、用户测试框架和 Monkey 模式跳过。无更新或网络不可用时不打扰用户，发现已验签的新版本才展示入口。应用端调用 `checkForUpdates()`，`Offer.Patch` 可交到 `updates.download`；`ConfirmFull` 必须先展示原因与 `bytes`，确认后才传 `confirmedBytes`。`Ready` 交给 `updates.install` 前还会重新校验。若返回 `Authorize`，从界面启动其设置 Intent，用户返回后重新调用安装。观察 `InstallReceiver.state`；主 Activity 在前台时拉起系统确认，处理取消或失败后可重试。正式包校验固定包名及当前签名，调试包不能升级成正式包。
