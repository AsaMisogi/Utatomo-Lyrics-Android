# 开发笔记 · 离线资源与兼容性

使用 [README 的 Windows 入口](../README.md) 或在 Android Studio 打开仓库根目录。以下命令均从根目录运行。仓库已附 Gradle 9.4.1 Wrapper、预编译词库与测试金样；仅重新生成资源或验证桌面端回读时才需要桌面版 0.13.0 的源码及环境。示例假设桌面工程与 Android 工程同级，目录不同请改 `--desktop`。

应用 ID 为 `fun.asogi.utatomo`，调试版追加 `.debug`；最低 API 26，目标 API 36。包名中的 `fun` 是 Kotlin 关键字，源码以反引号转义。调试包输出到 `app/build/outputs/apk/debug/app-debug.apk`。

## 从桌面版更新资产

```powershell
python -m pip install resvg-py==0.6.0
python -X utf8 scripts/sync_desktop_assets.py --desktop ../Cloudmusic-Lyrics-Singing
python -X utf8 scripts/apk_inventory.py
```

只换图标时，在同步命令后加 `--icons-only`。优先读取 `design/utatomo-icon/icon.svg`，编译应用内彩色原图、五档传统 / 圆形 PNG、108 dp 自适应图层及单色轮廓。底层渐变铺满蒙版，前景实色点限制在中心半径 33 dp 内。无需重建词库。

完整同步读取桌面工程的 `web/kanji-data.js`、现有 Windows `.venv` 中的 CMUdict 和 ToJyutping 3.2.0、原始 SVG 与示例文件。最后一条在组装 APK 后执行，按包内压缩字节核对占比和 IPADIC 文件数量。

- **日语**：Kuromoji IPADIC 0.9.0 负责形态分析，不引入日语 JNI。保留 JAR 的词典目录和 META-INF 贡献者、版权及 NAIST 声明。EDRDG 的 KANJIDIC2、JMdict 快照（2026-12-12）© James William Breen 与 EDRDG，沿用 CC BY-SA 4.0。Android 将桌面摘编改为 SQLite 的 `entry`（详情及类型位图）、`sound`（读音倒排）、`part`（连续子串倒排）和 `metadata`。应用首次在后台解压到私有目录再只读打开；更新快照或改结构时同步调整 `data/Offline.kt` 中的文件版本。
- **英语**：CMU1 小端偏移表，按 ASCII 词头二分；词头后依序保存每个变体的长度、音素 ID。PHN1 表保留重音数字。
- **粤语**：JYP1 的 14 字节节点记录码点、首子下标、子节点数和候选偏移；兄弟节点连续有序。音节以 16 位 SYL1 索引表示。逐个起点遍历，长词优先，同长保留出现顺序再去重。两份二进制文件不压缩，通过 APK 文件描述符只读映射。
- 授权原文与桌面来源见 [THIRD-PARTY-LICENSES](../app/src/main/assets/THIRD-PARTY-LICENSES/)。示例录音是桌面版原创练习提示音。

## 核心接口

| 包 | 入口与约定 |
|---|---|
| core.lyrics | `parseLyrics`、`alignTranslation`、`alignPronunciation` 均返回新行列表；`lyricVersions` 接收各字段的 lyric 字符串，`lyricOptions` 只在异常时核对同录音候选。时间用 Long 毫秒，空时间不补造。 |
| core.language | 在后台线程用 `context.dictionary().use { context.annotator(it).enrich(lines, scope) }` 整首注音。用户修正优先，其次是歌曲勘误、原文括号、对应版本歌曲读音、IPADIC 与 EDRDG。跨曲参考只供比较。传入 `initial` 和 `save` 可持久化 Overrides；写成功才替换当前快照。 |
| core.editing | `WordEditor` 保存 32 步结构历史。`annotator.edit(line, fields, scope)` 用源行投影，`Edit(clearText=true)` 清空并保留时间锚，`Edit()` 恢复原句保留笔记。读音缺省表示继承，空串撤销位置修正。 |
| core.kanji | `dictionary.search(query, kind, offset)` 每页 40 项；`pickReading` 根据编辑目标补送假名。 |
| core.export | `captureScore` 固定当前谱面，`buildExport` 的起止句从 1 开始且含两端。笔记默认不分享。PNG 传入 `AndroidPainter()`，长图返回 ZIP。 |
| core.backup | `Backup(AndroidSql, context.cacheDir)` 读写 utatomo/1 快照。导入返回 Profile，不直接覆盖在用数据；`segment`、`withSegment` 映射源行，`readings`、`withReadings` 映射两种修正。Windows 路径和更新源作为兼容字段保存。 |

编辑、读音键、`sungRanges` 默认使用 Unicode 码点；网页兼容模式 `web=true` 使用 UTF-16。`media` 统一协调 Media3、外部 MediaSession 和手动时钟；`data` 提供 SQLite、DataStore、SAF、联网服务和缓存。离线示例无需网络和媒体库权限，外部同步与系统悬浮需用户另行授权。

## 复现互导与设备测试

```powershell
# 仓库已含桌面金样。仅在需要用桌面版重新生成金样时执行下一行：
python -X utf8 scripts/backup_golden.py --desktop ../Cloudmusic-Lyrics-Singing
.\gradlew.bat testDebugUnitTest
python -X utf8 scripts/backup_golden.py --desktop ../Cloudmusic-Lyrics-Singing --verify
# 连接测试设备或启动模拟器后：
.\gradlew.bat connectedDebugAndroidTest
```

金样在临时目录创建，不读取真实用户资料。回写文件为 `app/build/roundtrip.zip`；验证调用桌面版的 stage_backup、apply_pending 和 LibraryStore。JVM 测试使用测试专用 JDBC、Java2D；设备测试使用包内文件映射、系统 SQLite 与 Android Canvas。

[阶段二实测与包体清单](phase-2.md)
