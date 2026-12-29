# 阶段四 · Android 练唱室

首次启动选择手机音乐、本地音频或随包示例。离线日语字典在顶栏，即使没有歌曲也可用。宽度达到 840 dp 后左栏固定、内容可滚动，底部合并为一行。矮屏顶栏可直接切换注音，其他读音在调节按钮里；展开工具可以横向滑动。

## 操作入口

- **来源与连接**：在抽屉或练唱谱左上角管理播放器或锁定会话，选择文件、目录或切到手动时钟。点标题查看版本、时间轴、机译及跟随方式。进入练唱谱后，右上角搜索支持歌名、网易云 ID 和歌曲链接；更多菜单可导入、导出、进入设置。
- **谱面**：点句跳转，打开查词后点词查看释义、修正读音。手动滚动脱离跟随，点悬浮按钮返回。长按打开本句菜单，或点当前句的笔进入逐词、整句和笔记编辑。选择词后点「查字回填」只改草稿，保存才写入。
- **控制坞**：最爱、歌单、拖动进度、单句循环、上下句、播放和展开。展开后设 A/B、微调、调速、调音量、管理悬浮歌词和偏移。单句循环从句首立即起播，点区间外的歌词解除循环。提前 / 延后可调 50 或 100 毫秒，按播放器包名记忆。外部控制取决于播放器开放的能力，外部音量作用于系统媒体流。
- **键盘**：空格播放/暂停，↑↓ 切句，←→ 微调，Shift 配合方向键左右精调；L 循环，左右方括号设 A/B。Ctrl+Shift+M 或双击品牌图标触发提示音。
- **数据**：曲库按来源筛选，歌单可混排本地与在线曲目。曲库和字典在列表末尾点「加载更多」，每次分别追加 50 首、40 项。「导出练唱谱」固定打开时的版本；「备份与数据」写入和恢复桌面兼容的 utatomo/1 ZIP，恢复前需确认。恢复桌面文件记录不代表获得 Android 文件读取权限。

## Utatomo 1.0.2 · Android 16 模拟器预览

[新手首页](images/home.png) · [系统通知询问](images/notification-native.png) · [同步引导](images/access.png) · [悬浮窗引导](images/overlay-guide.png) · [正在播放](images/now-playing.png) · [来源与连接](images/sources.png) · [未匹配](images/no-match.png) · [本地选歌](images/local.png)

[侧栏](images/drawer.png) · [曲库](images/library.png) · [主谱](images/sample.png) · [读音与偏移](images/reading.png) · [提前](images/tools.png) · [延后](images/delay.png) · [琥珀亮色](images/amber.png) · [罗马音](images/roman.png)

[查词](images/lookup.png) · [字典](images/search.png) · [逐词编辑](images/editor.png) · [导出](images/export.png) · [关于](images/update.png) · [QQ 频道](images/channel.png) · [赞赏](images/support.png)

![横屏练唱谱](images/wide.png)

## 接口与测试

UI 位于 `app/src/main/java/fun/asogi/utatomo/ui`。Room 按窗口、生命周期和弹层管理帧时钟；ScoreLyricCanvas 将两个读音层投影到原文码点，点击和绘制使用相同布局。Studio 将操作传给进程内唯一 PlaybackCoordinator。编辑在 SettingsRepository 事务中生成并保存新行，成功后只替换该行。谱面分享与二维码分享分别使用缓存目录 `scores/` 和 `codes/`，仅临时授权所选文件。

### 1.0.2 / 10002 · 2026-12-30

`.\gradlew.bat testDebugUnitTest` 和 `.\gradlew.bat connectedDebugAndroidTest`：117 项单测、10 项 Android 16 设备测试全部通过，无跳过。新增检查覆盖中文和英文系统的应用及桌面标签、播放器示例曲名，以及旧收藏里的示例标题。曲库按随包音频路径识别内置示例，不改写收藏记录或其他歌曲的名称。

在 Android 16 / API 36 模拟器覆盖安装后，从桌面「Utatomo」启动正式包。通知使用权列表、首页与横屏左栏名称一致；旧收藏和媒体会话显示「Utatomo · 体验示例」，悬浮通知标题为「Utatomo · 悬浮歌词」。已实测示例播放和离线字典查词。上方 24 张截图来自正式包，「正在播放」「来源与连接」「未匹配」使用独立测试应用「晨光播放器」提供模拟媒体会话。

首个公开版只提供完整 APK。测试中的 10002 → 10003 补丁使用调试签名，仅验证更新链路，不属于发布附件。

### 1.0.1 / 10001 · 2026-12-30

`.\gradlew.bat testDebugUnitTest connectedDebugAndroidTest`：116 项单测、9 项设备测试，均无失败、无跳过。覆盖双包会话过滤、播放器名称回退、渐进校时、切歌快照、真实逐字稿优先、偏移分源、目录双译文、单句起播与跨区间取消、纯文本切句同步、图标安全区等。模拟时钟在 1× 下对 ±350 ms 误差用 420 ms 收敛；这是时钟测试，不含播放器或蓝牙音频链路。

在 Android 16 / API 36 模拟器上，用 1.0.0 原包及签名补丁还原 1.0.1，逐字节比较和 APK 签名验证通过后覆盖安装。

正式版和调试版共存时，调试版播放示例不会被正式版捕获。再用独立测试应用「晨光播放器」发布 MediaSession，首页、来源列表和偏移条均显示其系统应用名。无歌词时横竖屏均隐藏读音工具，手动搜索预填曲名。未在 vivo 系统或商业播放器上复测。当时的 24 张原图保存在项目根目录 `captures/`。

### 1.0.0 历史记录

2026-12-29 在本机运行 `.\gradlew.bat testDebugUnitTest assembleDebug`：JVM **98 项通过，0 失败、0 错误、0 跳过**。其中 PracticeUiTest.kt 有 13 项，覆盖预览「追」的着色边界、三层同步、换气及扩展字符、读音定位和曲库续载。已用 adb 安装 [Debug APK](../app/build/outputs/apk/debug/app-debug.apk)，在 Android 16 / API 36 模拟器实操；[单测报告](../app/build/reports/tests/testDebugUnitTest/index.html)。

实测示例播放及进度、A/B 循环、收藏与曲库、抽屉动画、横竖切换、亮暗配色、滚动脱离与返回、查词和字典回填、保存及恢复原句、PNG 分享预览。未向外发送文件。调试版检查更新时未取得正式版标签，显示开发版说明和发布页入口。此次未做正式包安装、商业播放器逐个联调或 120 Hz 真机性能测量；动画随显示器刷新率调度。API 26–27 侧栏使用静态 WebP，API 28 起支持系统 AnimatedImageDrawable。

旧版在字典检索「道」时返回 173 项，列表末尾点「加载更多」后，「赤道」留在原位，下接「道義」。
