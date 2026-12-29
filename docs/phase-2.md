# 阶段二验收记录 · 2026-12-29

本机 JDK 21.0.11，Gradle 9.4.1，AGP 9.2.1，Compose 编译插件 2.3.10，SDK 36，Build-Tools 36.1.0。

| 检查 | 实际结果 |
|---|---|
| `gradlew.bat testDebugUnitTest` | BUILD SUCCESSFUL in 6s；54 项通过，0 失败、0 错误、0 跳过 |
| `gradlew.bat assembleDebug` | BUILD SUCCESSFUL in 3s；最终 APK 重新封包，去除增量写入留下的空洞 |
| `gradlew.bat connectedDebugAndroidTest` | BUILD SUCCESSFUL in 8s；Android 16 / API 36.1 / x86_64，3 项通过 |
| `gradlew.bat :app:minifyReleaseWithR8` | BUILD SUCCESSFUL in 43s；只验证压缩任务，不签发正式版 |
| `python -X utf8 scripts/backup_golden.py --verify` | Desktop 0.13.0: stage_backup + apply_pending + LibraryStore OK |
| `zipalign -c -P 16 -v 4` | Verification successful；AndroidX 两种原生库在四种 ABI 的 ELF LOAD 对齐均为 0x4000 |

JUnit 分布：歌词 10、匹配与质量 4、三语注音 16、练唱编辑 10、字典 4、导出 6、备份 4。测试报告：[JVM](../app/build/reports/tests/testDebugUnitTest/index.html) · [Android](../app/build/reports/androidTests/connected/debug/index.html)。报告、日志和 [APK](../app/build/outputs/apk/debug/app-debug.apk) 都在忽略的构建目录中，可按 [README](../README.md) 重建。

桌面 ZIP → Kotlin 解析及修改笔记 → 写出 ZIP → 桌面恢复，核对了显示选项、设置、练唱稿、曲库成员与独立红心、歌单引用。设备测试覆盖原生 SQLite 互读、CMU 和粤拼映射、Kuromoji、单张与分页图片解码。另在只读模拟器上冷启动样谱，操作切换罗马音、按句跳转与播放，观察到进度和已唱裁切。ARM 真机及 16 KB 页设备未实跑。

## 离线词库

- SQLite：13,108 汉字、34,787 词条，97,419 条读音索引、173,150 条子串索引。模拟器热查询轮流检索“明日、生、sora、あす”，包含计数、首屏和详情解析，40 次中位数 727 µs、P95 2,303 µs。此数值不含首次解压。
- CMUdict：126,052 词头、135,166 发音变体。ToJyutping：58,134 节点、2,618 种音节记录。
- 桌面形态分析器已按决策替换成 IPADIC，未命中时查 EDRDG。金样覆盖约定行为；词典不同，未覆盖的专名和分词仍可能与桌面 UniDic 有差别。

## Debug 包体

APK: 40,300,334 B (38.43 MiB)

| 内容 | 原始字节 | 包内字节 | 占 APK |
|---|---:|---:|---:|
| DEX | 37,644,272 | 14,743,131 | 36.583% |
| Kuromoji IPADIC | 33,426,790 | 13,324,082 | 33.062% |
| dict/kanji_jmdict.db | 8,990,720 | 4,153,908 | 10.307% |
| dict/cmudict.bin | 2,572,957 | 2,572,957 | 6.384% |
| samples/practice.wav | 1,764,044 | 1,764,044 | 4.377% |
| dict/jyutping.bin | 1,084,783 | 1,084,783 | 2.692% |
| asako.webp | 890,052 | 890,052 | 2.209% |
| 其他资源 | 762,366 | 626,879 | 1.556% |
| chime.wav | 395,328 | 395,328 | 0.981% |
| AndroidX 原生库 | 251,800 | 251,800 | 0.625% |
| wechat-appreciation.png | 209,241 | 209,241 | 0.519% |
| qq-channel.jpg | 114,698 | 114,698 | 0.285% |
| THIRD-PARTY-LICENSES/ | 111,239 | 44,297 | 0.110% |
| asako-still.webp | 22,550 | 22,550 | 0.056% |
| icon.svg | 1,014 | 593 | 0.001% |
| sleeve.svg | 1,022 | 469 | 0.001% |
| reading-corrections.json | 373 | 315 | 0.001% |
| samples/practice.lrc | 317 | 237 | 0.001% |
| samples/practice.zh.lrc | 300 | 221 | 0.001% |
| ZIP 结构、对齐与签名 | — | 100,749 | 0.250% |

随包 assets 共 23 个文件，原始 16,158,638 字节，实际入包 11,253,693 字节。Kuromoji 的八份 IPADIC 数据由 JAR 提供，单列统计。包内 APK 清单实测应用 ID 为 `fun.asogi.utatomo.debug`，默认名称 Utatomo，版本 1.0.0（10000），minSdk 26、targetSdk 36。自 1.0.2 起，中文系统也显示 Utatomo。
