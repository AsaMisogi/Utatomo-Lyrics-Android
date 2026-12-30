# Utatomo Android

Utatomo 是 Windows 原版仓库 Utatomo-NCM-Lyrics（咏伴）的官方 Android 原生移植与扩展版。完整继承桌面版 0.13.0 的核心练唱能力，支持 `utatomo/1` 备份双向互导；手机上还能跨音乐平台识别正在播放的曲目，并在其他应用上方显示同步歌词。

一边听歌，一边看懂每个字怎么唱。Utatomo 把日语假名、英语音标和粤拼标在歌词上方，唱到哪里就亮到哪里。遇到跟不上的半句，可以把它圈出来，放慢了反复练。

视频演示：https://www.bilibili.com/video/BV1wG26znEgY/

**[Windows 原版仓库 · Utatomo-NCM-Lyrics](https://github.com/AsaMisogi/Utatomo-NCM-Lyrics) · [官网](https://utatomo.asogi.fun/) · QQ 频道 [朝禊的实验工坊](https://pd.qq.com/s/1f4zzlvva9?b=5)（频道号：`AsaMisogi01`）**

**Android 8.0 及以上** · [查看正式版下载](https://github.com/AsaMisogi/Utatomo-Lyrics-Android/releases) · [从源码运行](#在-windows-上从源码运行) · [发版与增量补丁](docs/android-release.md)

<p align="center">
  <img src="docs/images/home.png" width="30%" alt="首页：跟随手机音乐、打开本地歌曲或免权限试唱">
  <img src="docs/images/sample.png" width="30%" alt="日语假名与中文译文随歌词同步高亮">
  <img src="docs/images/tools.png" width="30%" alt="展开控制坞，按播放器提前或延后歌词">
</p>
<p align="center">
  <img src="docs/images/access.png" width="30%" alt="开启音乐同步，灰色开关可从应用信息排查">
  <img src="docs/images/drawer.png" width="30%" alt="带微笑音符和 Asako 的侧栏">
  <img src="docs/images/search.png" width="30%" alt="在离线日语字典里查到明日的三种读音">
</p>

## 用 40 秒试唱第一首

1. 在发布页选择正式版本的 **`Utatomo-版本号-android-universal.apk`** 安装。手机不需要安装开发工具。
2. 打开 Utatomo，点 **先试唱 40 秒示例**。不用联网或授权，直接能看日英双语注音和中文译文。点任意一句跳过去，点左下角的单句循环反复听。
3. 难点横跨两句？展开播放栏右侧的箭头，在开头点 **A 设起点**，结尾点 **B 设终点**。选 **0.75×** 跟唱，熟练后换回 **1.0×**，点「清除循环」继续。

## 侧载安装与权限说明

从本项目的 [GitHub 发布页](https://github.com/AsaMisogi/Utatomo-Lyrics-Android/releases) 下载 APK 安装。

在中国大陆，vivo、小米、OPPO、荣耀等设备可能提示「ADV 未验证」。

点首页 **跟随手机音乐跟唱**。Android 13 及以上可能先询问能否发送通知，它只管播放和浮窗通知。接着点 **去开启通知使用权**，在系统列表选择「Utatomo」，打开开关。手机上正在播放音乐时，回到 Utatomo 就会进入练唱谱。

**开关是灰色的？** 仅在确认信任安装包后，按以下两步操作：

1. 返回引导卡，点 **前往应用信息 → 右上角 ⋮ → 允许受限设置**，按系统提示确认身份。
2. 返回 Utatomo，再点 **去开启通知使用权**，打开「Utatomo」的开关。若要用悬浮歌词，在悬浮窗引导里打开「显示在其他应用上层」。

各系统菜单名可能不同，部分设备没有这个菜单。受管理的设备请联系管理员。[Android 受限设置说明](https://support.google.com/android/answer/12623953?hl=zh-Hans)

## 换成自己的歌

- **手机里的音乐**：在首页点「打开本地歌曲 → 选择音频目录」。把 `晨光.mp3`、`晨光.lrc`、`晨光.zh.lrc` 放在一起，就能配对音频、原词与译文。原词也支持 YRC、TXT，译文也可命名为 `晨光.trans.lrc`。只选单个音频时，Utatomo 没有权限顺便读取旁边的歌词，可以手动导入。
- **跟随其他平台**：先在音乐 App 播放，再点首页主卡，或在示例中点「点此切换同步手机音乐」。Utatomo 通过 Android 的媒体会话识别歌名、歌手与进度，可自动选择或锁定播放器，不用麦克风听歌识曲。同步、跳转和变速取决于播放器开放的能力；没有可用进度时，可以切到「手动时钟」。
- **网易云音乐**：有歌曲 ID 时直连，没有时用歌名、歌手和时长匹配。优先使用完整的逐字或逐行歌词，配对译文和罗马音；断网时可用播放器内嵌的完整歌词。手动导入的歌词优先，点顶栏歌名可切换版本。支持按歌名、ID 或分享链接搜歌词，切换版本、调整时间偏移，也可以跳回网易云打开歌曲。

**歌词慢了？** 展开底栏或点谱面右上角调节按钮，选「提前」侧的 100 和 50，看到「提前 150 ms」即可。歌词快了就选「延后」。本地音频、示例、手动时钟以及各个外部播放器分别记忆，点「归零」只重置当前来源。蓝牙和扬声器共用同一播放器的设置。

## 把歌词变成自己的练唱谱

- **三语完全离线注音**：日语显示假名或罗马音，英语标美式音标，粤语标带声调的粤拼。顶栏的离线日语字典支持汉字、词语、假名或罗马音检索。比如搜「明日」，可比较「あした」「あす」等读法。
- **逐词和整句编辑**：长按歌词或点当前句的笔，修正分词、读音，写下换气和重音提示。编辑时可从字典回填读音，保存后生效。
- **系统悬浮歌词**：切到别的应用也能看词。可锁定浮窗让点击穿透，再从通知或应用内找回。在「设置 → 主题配色」里，紫灰、海雾、琥珀各有明暗两款，共 **6 套主题**，还可自定义颜色、开关侧栏伴唱小人 **Asako**。
- **导出与分享**：在「导出练唱谱」选整首或节选，保存为 LRC、SRT、WebVTT、Markdown、TXT、JSON 或 PNG。长图自动分页打成 ZIP，笔记默认不分享。
- **与桌面版 0.13.0 双向备份**：「设置 → 备份与数据」可导出或恢复 `utatomo/1` 格式的 ZIP，迁移曲库、歌单、练唱稿和设置。**恢复会替换当前资料，请先导出一份备份。** 桌面上的音频路径不能直接在手机上使用，需要重新选择文件。
- **真增量更新**：正式版每次冷启动静默检查一次，发现新版会显示提示。也可在「设置 → 连接、更新与关于」手动检查。只有旧包精确匹配且补丁更小时，才从旧包和差异数据合成新 APK。签名和文件校验通过后，由你确认安装；需要改为下载完整包时会先询问。

## 哪些权限需要打开？

**都按需授权。** 只用示例、本地歌词和离线字典，可以不开下面这些权限。可在「设置 → 连接、更新与关于 → 权限体检」查看状态。

| 权限 | 什么时候用 |
| --- | --- |
| 通知使用权 | 跟随手机音乐时取得活跃播放器和进度，并从匹配的媒体通知补全曲目信息。拒绝后仍可本地练唱。 |
| 在其他应用上层显示 | 仅在开启系统悬浮歌词时需要。不开也能在 Utatomo 里看歌词。 |
| 发送通知 | 让通知栏显示播放或浮窗控制。它与「通知使用权」是两件事。 |
| 安装未知应用 | 从应用内安装正式更新时，Android 需要允许 Utatomo 发起安装，最后仍由系统弹窗确认。也可自行从发布页下载安装。 |

选文件或目录时，只授权系统选择器中选中的内容。三语注音在手机上完成；在线匹配歌词、加载封面、网络查词、补译和检查更新需要联网，会把相应查询内容发给服务提供方。

## 在 Windows 上从源码运行

1. 准备 **JDK 21**（可用 Android Studio 自带的 JBR）。在 SDK 管理器安装 **Android SDK Platform 36、Build-Tools 36.1.0、Platform-Tools**。要用模拟器，再安装 Android Emulator 并创建设备。首次下载 Gradle 和依赖需要联网。
2. 双击根目录的 **[快速运行测试.bat](快速运行测试.bat)**。旧终端可用纯英文入口 **[run-test.bat](run-test.bat)**。脚本会查找 JDK 和 SDK，缺少 `local.properties` 时自动创建，不覆盖已有文件。
3. 按回车选 **[1]**。手机需开启 USB 调试并在手机上允许连接。只有一台在线设备会直接安装；有多台则按编号选。没有设备时可选择本机模拟器，脚本最多等 180 秒，开机后自动安装并打开 Utatomo。

在 PowerShell 也可以直接运行：

```powershell
.\run-test.bat --install   # [1] 编译、安装并启动调试版
.\run-test.bat --unit      # [2] 全部单元测试
.\run-test.bat --device    # [3] 先连接测试手机或启动模拟器，再跑设备测试
.\run-test.bat --release   # [4] 仅维护者：签名构建 1.0.3 完整包和增量补丁
```

仅选 [1] 不需要 Python 或项目密钥。[2]–[4] 需要可通过 `python` 运行的 **Python 3.11+**；测试会用两份真实 APK 生成并重放补丁。设备测试请用专门的测试设备。调试版 `fun.asogi.utatomo.debug` 和正式版 `fun.asogi.utatomo` 可共存。遇到签名冲突，先核对调试密钥并备份资料，**不要卸载正式版**。

## 维护者：正式发版与下一版补丁

**先安全离线备份整个 `.keys/`，不要提交或分享。** 已有项目必须恢复原来的签名材料。首次配置构建环境需执行 `python -m pip install cryptography`。在仓库根目录运行：

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat connectedDebugAndroidTest
python -X utf8 scripts/build_android_release.py --code 10003 --name 1.0.3 --old dist/v1.0.2/Utatomo-1.0.2-android-universal.apk
```

**1.0.3（10003）** 使用公开的 1.0.2 原包作为基线。`dist/v1.0.3/` 下有 `Utatomo-1.0.3-android-universal.apk`、增量补丁 `utatomo-10002-10003.utapatch`、签名更新清单 `update-android.json` 和 `SHA256SUMS.txt`。**保留文件原名并成套归档**，下次制作补丁时用公开发布的 APK 原件作为基线。构建不会自动发布，详细操作见[验签和发布指南](docs/android-release.md)。

[开发笔记与备份验证](docs/development.md) · [引擎接口](docs/phase-3.md) · [练唱室操作与快捷键](docs/phase-4.md)

## 作者与许可

**朝禊ASOGI** · QQ 频道 [朝禊的实验工坊](https://pd.qq.com/s/1f4zzlvva9?b=5)（`AsaMisogi01`） · [反馈问题](https://github.com/AsaMisogi/Utatomo-Lyrics-Android/issues)

项目源码采用 [GNU GPLv3](LICENSE)。第三方组件与词库保留各自许可：

- **KANJIDIC2 / JMdict**：© James William Breen 与 Electronic Dictionary Research and Development Group（EDRDG）。对数据进行摘编、转写并建立离线索引，字典数据沿用 [CC BY-SA 4.0](app/src/main/assets/THIRD-PARTY-LICENSES/additional/EDRDG/)。
- **Kuromoji IPADIC 0.9.0**：日语分词与读音。原组件的贡献者、版权与 NAIST 声明保留在 APK 的 `META-INF` 中。
- **[CMUdict](app/src/main/assets/THIRD-PARTY-LICENSES/CMUdict.txt)**：Carnegie Mellon University 的英语发音词典，BSD 风格许可。
- **[ToJyutping 3.2.0](app/src/main/assets/THIRD-PARTY-LICENSES/ToJyutping.txt)**：CanCLID 粤拼词库，BSD 2-Clause。

[随包许可和来源说明](app/src/main/assets/THIRD-PARTY-LICENSES/) · 示例为原创提示音和练习句。歌曲与歌词权利归各自权利人。
