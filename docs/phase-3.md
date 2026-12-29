# 阶段三 · 引擎接入与验收

阶段三基线：工程仍是单模块。调试版标识 `fun.asogi.utatomo.debug`，1.0.0 / 10000，最低 API 26、目标 36。现有样谱已接后台播放器，点句、罗马音、开启/找回/关闭悬浮窗可直接操作。其他模块按阶段四待绑定接口交付。

## 绑定入口

以 `context.utatomo` 取进程单例。播放命令在主线程发出；曲库同步查询和写操作放在 IO 线程。不要在页面重建时新建播放器或 DataStore。

| 用途 | 接口与约定 |
|---|---|
| 当前谱面 | `playback.state` 提供播放来源、曲目、候选、当前版本、已注音行、封面、锚、控制能力、循环、离线/在线词义和错误。逐帧读取 `position` 或 `lyricPosition`，后者已扣歌词偏移。`preferences` 是已应用当前来源偏移的偏好流；修改偏移时从持久偏好调用 `display.adjustOffset(playback.state.value.offsetKey, delta)`，不能把投影写回本地默认值。 |
| 外部 | 用 `Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS` 引导授权。`connections.sources` 排除当前应用及 Utatomo 的正式、调试版会话。界面展示 `Source.appName`（主流播放器名称、系统标签或「手机音乐」），不要用包名作为回退。`external()` 自动选择，`external(key,true)` 锁定；`calibrate(ms)` 点句校时，`manual(track,versions)` 独立计时。无授权或无可见会话不会伪造进度。外部音量影响系统媒体流。 |
| 本地 | `OpenDocument` 返回 URI 交 `audio.pick`、`playback.local`；目录交 `addDirectory`，历史用 `playback.reopen`，失效后 `relocate`。`sample()` 载入示例。`setLoop(Loop(a,b))`、`repeatLine`、`seek`、`seekAndPlay` 分开；`ChimePlayer` 独立使用后关闭。 |
| 歌词 | `remote.search/detail`、`playback.online/select/importLyrics/edit/correct/translate/lookup`。注音、编辑和备份共用源行键。机译标识 `machineTranslation`，封面失败返回 `sleeve.svg` 资产 URI。缓存用 `cache.size()/clear()`。 |
| 曲库 | `library.query` 的视图为 recent/library/loved/playlist，源为 all/local/cloud，页号从 0 开始。`add/favorite/remove/clearHistory/createPlaylist/rename/deletePlaylist/membership/reorder`。任意外源归入 cloud，非网易云用包名隔离，不能把歌词候选 ID 当播放对象。 |
| 偏好和备份 | `settings.update` 修改偏好；`chooseFont` 持久授权字体，`font` 加载。`settings.exportZip/importZip` 对接系统文档 URI。还原事务会替换曲库及资料，先让用户确认；Windows 文件路径需重新定位。`exportDiagnostics` 导出白名单 JSON。 |
| 悬浮窗 | 检查 `Settings.canDrawOverlays`，Android 13+ 请求通知权限。`Overlay.send` 的 SHOW/HIDE/LOCK/UNLOCK/CLOSE 和 `Overlay.state` 对应工具条、前台通知、快捷磁贴和应用内入口。拒绝通知后仍可从主页面找回。 |
| 更新 | [离线发版与安装](android-release.md)。请安全备份整个 `.keys/`，不要入库或上传。 |

## 本机验证 · 2026-12-29

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug connectedDebugAndroidTest
python -X utf8 scripts/backup_golden.py --verify
python -X utf8 scripts/apk_inventory.py
```

- [JVM](../app/build/reports/tests/testDebugUnitTest/index.html) **85/85**：原 54、媒体 10、存储与诊断 7、联网缓存 8、更新 5；0 失败、错误或跳过。联网用 OkHttp 请求拦截验证错行重试、备用服务、分语种、缓存和取消，不依赖实时公网。
- [Android 16 / API 36.1 x86_64](../app/build/reports/androidTests/connected/debug/index.html) **7/7**：原 3 加示例真实播放/纯定位/普通区间与曲尾循环、浮窗着色及间奏、已安装包差分、DataStore 与 SQLite 整包往返。桌面 0.13.0 的 stage_backup、apply_pending、LibraryStore 验证通过。
- [Debug APK](../app/build/outputs/apk/debug/app-debug.apk) **41,233,531 B（39.32 MiB）**。阶段二 40,300,334 B，净增 **933,197 B（2.32%）**。同版本两阶段包做字节差分得到 15,577,685 B，仅作算法验证，禁止用作升级。
- 设备端从 `ApplicationInfo.sourceDir` 合成同签名测试版 10001：补丁 102,348 B，目标 41,307,890 B，SHA-256 `b81544f8859008c00e648c1f231991afc41a884852aa1e9d016422393734cc0a`。逐块采样 Java 堆增量最大 282,624 B，不等同于整进程峰值。
- [离线签名演练](../build/release/10001/)：项目签名 10000 → 10001，补丁 1,766,882 B，目标 27,099,225 B（6.52%）。应用 Kotlin 验签器与合成器在 JVM `-Xmx12m` 下重放，逐字节相等，apksigner v2/v3 验签通过。未发布。
- 模拟器冷启动 2,875 ms；[后台悬浮](../build/phase3/finalOverlay.png)时两个前台服务同时运行，通知三操作。锁定后窗口 alpha 0.8，NOT_FOCUSABLE、NOT_TOUCHABLE；[点按歌词下的键盘](../build/phase3/through.png)后下层搜索框收到字符，应用内解锁与关闭生效。

未逐个安装商业播放器、未对实时服务完成端到端联调、未提交实际系统安装确认；API 34/35 和 ARM 真机未实跑。无媒体会话、未授通知使用权、未暴露足够元数据或禁止外部操控的应用，只能按其真实能力降级。
