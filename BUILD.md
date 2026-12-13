# AutoLyrics — Build Guide / 构建说明

Built on GitHub Actions: every push that touches source compiles the APK and
publishes it to Releases. No local toolchain required.

> ⚠️ **Keep this file in sync on every release**: the artifact table in
> section 1, the version line right below it, and the latest-release note at
> the end. Updating only CHANGELOG leaves this guide describing an old build,
> and anyone following it will look for APKs that no longer exist.

This document cannot host a language switcher, so English comes first and
Chinese follows — except in the tables below, where both are kept side by side
rather than duplicated.

---

源码从 GitHub 仓库构建，GitHub Actions 自动编译并发布 APK，无需本地打包。

> ⚠️ **每次发版记得同步这份文档**：第一节的产物表、下面那行版本号、
> 以及末尾的最新版本记录段。只改 CHANGELOG 不改这里，
> 本文档就会停留在几个月前，照着它找不到当前产物。
>
> 本文档放不了语言切换器，故英文在上、中文在下；
> 表格内为避免重复，两种语言并列。

## 1. Artifacts / 产物

Every release is published as its own Release on the
[Releases page](https://github.com/dhy0302/AutoLyrics/releases), tagged
`v1.19.132-build210`. **All historical builds are kept** — scroll down to grab
any older APK.

Products live on the [Releases page](https://github.com/dhy0302/AutoLyrics/releases),
one Release per version, tag format `v1.19.132-build210`.
**Every historical version is retained** — scroll down to download any old build.

| File | Type | Size | Notes |
| --- | --- | --- | --- |
| `AutoLyrics-1.19.132-build210-*-release.apk` | Release | ~2.4 MB | **Recommended**: R8 + resource shrinking, no native libs, installs on any ABI |
| `AutoLyrics-1.19.132-build210-*-debug.apk` | Debug | ~19.2 MB | No obfuscation or shrinking, keeps debug symbols for log capture |

Filename format: `AutoLyrics-{versionName}-build{versionCode}-{shortSHA}-{signingType}.apk`
(`*` is the short commit SHA, which changes every build).

- Package `org.eu.dinghongyu.autolyrics`, current versionCode 210 / versionName 1.19.132
- `minSdk 26` (Android 8.0+) / `targetSdk 35`, universal dex (no native libs)
- **Ships a foreground service** `LyricsForegroundService` (added in v1.18.2).
  Under `targetSdk 34+` `foregroundServiceType` is mandatory — omitting it throws
  at runtime; both `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_DATA_SYNC`
  permissions must be declared.
- **Release builds enable R8 and resource shrinking**
  (`isMinifyEnabled = true` / `isShrinkResources = true`). Debug builds are
  **not obfuscated at all** — anyone who clones the repo can `assembleDebug` and
  set breakpoints. That is deliberate: the source is public under GPL-3.0, so
  obfuscation does not prevent anyone from building their own copy.
  ⚠️ The repo does not check `mapping.txt` into git, and it is **not** attached to
  public Releases. Since v1.19.60 every build archives its mapping files as a
  **private Actions artifact** (`mapping-<version>-<sha>`, 90-day retention) —
  download from the workflow run page (requires repository access). A release
  crash stack with obfuscated names like `a.b.c` can be retraced with that file.
- Signing: release APKs need the repo key (`*.jks`, **not checked in**). Without
  it CI only produces a debug APK and says so on the Release page.

中文要点（表格与参数同上）：每个版本独立 Release，tag `v1.19.132-build210`，
历史版本全部保留；`release` 约 2.2 MB（R8 + 资源裁剪，无 native 库，
全平台可装），`debug` 约 18.1 MB（不混淆、不裁剪、带调试符号）；
包名 `org.eu.dinghongyu.autolyrics`，`minSdk 26` / `targetSdk 35`；
含前台服务 `LyricsForegroundService`，`targetSdk 34+` 下
`foregroundServiceType` 必填且需两个权限；release 开 R8 与资源裁剪、
debug 完全不混淆；**mapping.txt 不进 git、不公开到 Release**，但每次构建会作为私有 Actions artifact 归档（`mapping-<版本>-<SHA>`，保留 90 天），需仓库权限从工作流页面下载，用于还原 `a.b.c` 这类混淆堆栈；
未内置签名密钥时 CI 只产出 debug 包。

## 2. Three permissions to grant after install / 安装后要开的三个权限

All three are required — missing any one disables a core feature.

1. **Notification access** — Settings → Notifications → Notification access →
   enable AutoLyrics. Without it, reading MediaSession throws
   `SecurityException` and lyrics stop working entirely.
2. **Display over other apps** — Settings → Apps → Display over other apps
   (needed for the desktop overlay).
3. **Notification permission** — prompted on first launch on Android 13+
   (needed for the notification).

Also disable battery optimisation for this app; otherwise background polling
tends to be killed by the system.

三项缺一不可：**通知使用权**（缺了读 MediaSession 直接抛 `SecurityException`，
歌词完全不可用）、**悬浮窗权限**（桌面歌词）、**通知权限**（Android 13+
首次弹窗）。另建议关闭本 App 的电池优化，否则后台轮询容易被杀。

## 3. Building (GitHub Actions) / 构建方式

Fully automated: **pushing to `master` compiles and publishes a Release**.
No local toolchain is needed. There is currently **no JDK on the author's
machine**, so CI is the only compile verification.

Workflow: `.github/workflows/build.yml`

| Stage | Notes |
| --- | --- |
| Trigger | push to `master` (`paths-ignore` skips `**/*.md`, `assets/**` and other doc/asset-only changes) |
| Version | `versionName` + `versionCode` from `app/build.gradle.kts`; tag is `v{versionName}-build{versionCode}` |
| Changelog | The workflow slices the `## v{versionName} · build{versionCode}` section out of `CHANGELOG.md` and uses it as the Release body |
| Artifacts | `dist/*.apk`, one `release` and one `debug` |
| Concurrency | `concurrency.cancel-in-progress: false` — during debugging you push repeatedly and cancelling would kill the previous run |

⚠️ **Reusing a version number reuses the existing tag**, appending new APKs to
the same Release. That is also why bumping the version is the only reliable
trigger — editing only CHANGELOG does not start a build.

Local build: install JDK 21 + Android SDK (`platforms;android-37.1` plus
matching build-tools), then `./gradlew :app:assembleRelease` (or
`:app:assembleDebug`). Since v1.19.47 the toolchain is Gradle 9.6.0 /
AGP 9.4.1 (bundled Kotlin) / Kotlin 2.4.21 / Compose BOM 2026.09.00.

中文要点：推送 `master` 即自动编译并发布 Release，无需本地环境；
触发条件挡掉纯文档改动；版本号取自 `app/build.gradle.kts`；
更新日志由工作流按标题从 CHANGELOG 抽取；**版本号不变会复用已有 tag**；
本地构建需 JDK 21 + Android SDK，`./gradlew :app:assembleRelease`；
v1.19.47 起为 Gradle 9.6.0 / AGP 9.4.1 / Kotlin 2.4.21 / Compose BOM 2026.09.00。

### Debugging CI failures / 排查 CI 失败

`gh run view <runId>` / `gh run watch <runId>`.
**The API `/jobs/{id}/logs` returns empty — download logs from the
`build-log` artifact under `/actions/runs/{id}/artifacts`** (unzip it).
It once took six round-trips to see the real error because of this.

Before pushing you can run `python scripts/check_kotlin.py` (see the end of
this file) and `python scripts/check_version.py` to validate version
consistency across gradle / CHANGELOG / README / BUILD.

`gh run view <runId>` / `gh run watch <runId>`；**取日志要用
`/actions/runs/{id}/artifacts` 下的 `build-log` 下载解压**，
`/jobs/{id}/logs` 会返回空。推送前可先跑 `scripts/check_kotlin.py`
与 `scripts/check_version.py`。

## 4. Known limitations / 已知风险

- Lyrics backends (NetEase / Kugou / Huya / Bilibili) occasionally hit rate
  limiting or require cookies. **A failed fetch is strictly distinguished from
  "this song has no lyrics"**: failures are not written to the negative cache
  and retry with backoff (3/10/30/60/120 s), so a recovered network fills in
  automatically. The overseas fallback Lrclib has poor Chinese coverage.
- The notification fallback path has no precise progress (wall-clock estimate)
  and cannot control the player.
- Release stack traces have R8-mangled class names like `a.b.c`, and **the repo
  does not provide `mapping.txt`** — diagnosing a production crash needs a
  temporary local build.

歌词接口（网易云 / 酷狗 / 虎牙 / Bilibili）偶发风控或需要 Cookie。
**取词失败与「确实没有歌词」严格区分**：失败不写负缓存，并按
3/10/30/60/120 秒退避重试，网络恢复后自动补上；海外兜底 Lrclib 中文覆盖率低。
通知兜底路径无精确进度（墙钟估算），也无法控制播放器。
release 崩溃日志类名被 R8 混淆成 `a.b.c` 形态，且仓库不提供 `mapping.txt`。

> The `## v1.x.x` sections below are **historical change logs**. Their signing
> fingerprints, old paths and old APIs no longer apply to the current build.
>
> 下文 `## v1.x.x` 各段是**历史变更记录**，其中的签名指纹、旧路径、旧接口
> 均已不适用于当前版本，阅读时留意。历史段落为当时原文，未逐条回译英文。

## 五、本次功能迭代（v1.0.0 → 歌词源修复 + 桌面歌词外观）

针对"QQ / 网易云拿不到歌词"以及"桌面歌词要透明背景 + 可调字体颜色"三件事做的改动：

### 1. QQ 音乐源：改为可配置网关（官方接口已无法直连）

经实测确认：QQ 音乐官方接口 `c.y.qq.com` / `u.y.qq.com/musicu.fcg` 现已强制
**VMP + AES-GCM 签名**，旧的 md5 sign（`zza`+随机串+`md5("CJBPACrRuNy7"+data)`）实测返回
`code 500003` 失效，Kotlin 端无法复刻。因此 `QqMusicSource` 改为走用户自托管 / 可信的
第三方网关（兼容开源 [jsososo/QQMusicApi](https://github.com/jsososo/QQMusicApi) 契约）：

- `Settings.qqGateway` 新增字段（设置页"歌词源"区可填）。
- 留空 → QQ 源返回空，自动回退到网易云 / 酷狗 / Lrclib。
- 填入基址（如 `https://你的网关/qqmusic`）后：`{基址}/search?key=` 搜索、`{基址}/lyric?id=` 取词。
- 解析对 `data` 为数组 / 对象 / `result` 数组等多种返回形态做了容错。

> 说明：本沙箱网络下无可验证的公开 QQ 代理，故未硬编码默认网关，需用户自备。

### 2. 网易云音乐源：规避 -460 风控

- `NeteaseSource` 请求 Cookie 增加随机 `__csrf`（进程内固定 32 位十六进制），规避匿名请求常见的 `-460` 风控。
- 实测 `music.163.com/api/search/get/web` 与 `/api/song/lyric` 对正常歌曲返回真实歌词正常（已验证《海阔天空》等）。

### 3. 多候选回退（所有源受益）

- `LyricRepository.fetchFromNetwork` 重构：对单个源按匹配度降序尝试最多 3 个候选，
  命中"暂无歌词""纯音乐"等占位歌词时自动换下一个候选，不再浪费整个源的机会。
- 新增 `isPlaceholder()` 判断（含"暂无歌词 / 纯音乐 / instrumental"）。

### 4. 桌面歌词外观

- `Settings.overlayTransparentBg`：透明背景开关（不渲染半透明底框，纯文字叠加）。
- `Settings.overlayTextColor`（ARGB）：字体颜色，设置页"字体颜色"调色盘 12 个预设色块点选。
- `OverlayContent` 背景与全部文字（标题 / 当前行 / 译文 / 来源标签 / 提示）改用该颜色及其透明度派生。


---

## v1.1.0（2026-10-02）：歌词源全面重写

针对「酷狗时长对不上 / 繁体歌名搜不到 / 酷狗没有逐字」三个问题，先调研开源实现再做重写。
结论全部经**真实请求实测**验证，不是照抄文档。

### 调研来源（开源项目）

| 项目 | 用到的部分 |
| --- | --- |
| [lyswhut/lx-music-desktop](https://github.com/lyswhut/lx-music-desktop) `src/common/utils/lyricUtils/kg.js` | 酷狗 KRC 解密（base64 → 去 4 字节 `krc1` → 16 字节密钥循环异或 → zlib），以及 KRC 内置译文 `[language:<base64>]` 的提取 |
| ESLyric-LyricsSource `current/krc/parser/krc.js` | 与 lx-music 一致的 KRC 解密流程（交叉验证密钥） |
| ESLyric-LyricsSource `current/qrc/lib/qrc-decryptor/` | QQ 加密 QRC 的解密（本项目暂未用到，原因见下） |
| ESLyric-LyricsSource `current/yrc/parser/yrc.js` | 网易云 YRC 逐字格式（本项目的 `YrcParser` 已覆盖） |

### 实测结论（关键）

1. **酷狗必须用 FileHash 精确检索**，不能拿「歌名+歌手」直接打 `krcs` 接口：
   - `songsearch.kugou.com/song_search_v2?keyword=` → `FileHash` + `Duration`（秒，准确）
   - `krcs.kugou.com/search?hash=<FileHash>` → 歌词 `id` + `accesskey`
   - 旧做法（关键词直搜 `krcs`）的 `duration` **秒/毫秒混用且夹带用户上传脏数据**：
     同一首《再见的时候》同时返回 `32000`、`35000`、`234000`；而《稻香》返回 `223`（秒）。
     这就是「时长 32000 秒」的直接原因。走 hash 后统一为 `234000`ms（与 Spotify 的 235s 一致）。
   - 同时修复了部分条目 `song`/`singer` 填反（如《稻香》条目 song=周杰伦）。
2. **KRC 是加密的**，解密流程与 lx-music 完全一致（已用真实数据解出 46 行逐字歌词）：
   `base64 → 去 "krc1" 4 字节头 → 与 16 字节固定密钥 `[0x40,0x47,...,0x6E,0x69]` 循环异或 → zlib 解压 → UTF-8`。
   解压后是 `[行起始,行时长]<字起始,字时长,0>字…`，交给 `KrcParser` → **酷狗逐字歌词**。
3. **QQ 音乐官方接口并没有全死**。`client_search_cp` 返回 500、`fcg_query_lyric_new.fcg`
   返回 `retcode 1101` 是真的，但 `u.y.qq.com/cgi-bin/musicu.fcg` 这两个模块仍免签名可用：
   - 搜索 `music.search.SearchCgiService / DoSearchForQQMusicDesktop`（POST `comm` 包体）
   - 取词 `music.musichallSong.PlayLyricInfo / GetPlayLyricInfo`
     → `lyric`（base64 LRC）、`trans`（base64 译文）、`qrc`（逐字，加密时 `crypt≠0`）
   实测匿名请求只下发整行 LRC（`qrc` 为空、`crypt=0`），故 QQ 为整行源，
   逐字由酷狗 KRC / 网易 YRC 提供；已保留第三方网关作为查不到时的备用通道。
4. **繁体→简体**：酷狗 `songsearch` 带纠错、繁简都能命中；网易云/QQ 则需简体。
   检索时同时发「原词」与「简体变体」两个查询并合并候选；打分前用内置 OpenCC
   字表（`res/raw/t2s.txt`，4227 组）统一字形 → Spotify 的繁体元数据不再扑空。

### 改动文件

- `lyric/source/KugouSource.kt`：重写为 hash 检索 + KRC 解密 + 译文提取 + LRC 回退；
  关键词兜底路径保留时长单位归一化（≥100000 视为毫秒）与可信区间校验（30 秒~30 分钟，
  越界置 0 走中性分，不再拉低正确候选）。
- `lyric/source/QqMusicSource.kt`：重写为官方 `musicu.fcg`（POST），第三方网关降级为备用。
- `lyric/parser/KrcParser.kt`：新增酷狗 KRC 逐字解析（兼容 `<1>原词<2>译词` 内嵌标签）。
- `lyric/LyricSource.kt`：`RawFormat` 增加 `KRC`。
- `lyric/LyricRepository.kt`：繁简双检索变体、缓存格式改用 KRC、`init` 初始化转换器。
- `util/ChineseConverter.kt` + `res/raw/t2s.txt`：离线繁→简（OpenCC 字符表，无第三方依赖）。
- `util/TextMatch.kt`：归一化时统一字形。
- `util/Http.kt`：新增 `postJson`（QQ 网关只需 POST）。
- `ui/screen/DebugScreen.kt`：候选时长未知时显示「时长未知」而非 `0s`。

## 六、v1.3.0 变更（Apple Music 风格歌词页）

参考开源项目 [dokar3/amlv](https://github.com/dokar3/amlv)（纯 Jetpack Compose 的 Apple Music 歌词视图，
其招牌动画为"当前行 spring 弹跳放大 + alpha 渐亮、左对齐大字号、顶/底淡出边缘"）重做了 App 内歌词页。

### 问题
旧版歌词页背景 `AlbumFluidBackdrop` 用"大模糊 + 缓慢旋转(60s/圈) + 呼吸缩放"，
旋转时四角会露空必须整体放大 1.25~1.45 倍，观感廉价、且不符合 Apple Music 的静态磨砂风格。

### 改动
- `ui/components/AlbumBackdrop.kt`：
  - `AlbumFluidBackdrop`（旋转 + 呼吸）删除，改为 `AlbumBackdrop`：**静态**磨砂封面背景
    （64px 降采样大模糊 + 50% 黑压暗 + 顶/底渐变压暗），**不再旋转、不再呼吸**。
  - 新增 `AlbumArtCard`：清晰圆角封面卡（18dp 圆角 + 14dp 投影），不做任何旋转，
    作为歌词页顶部"正在播放"主视觉，直接替代旧版只能当模糊背景的封面。
- `ui/screen/HomeScreen.kt`：
  - 顶部 `NowPlayingBar` → `NowPlayingHeader`：左侧清晰封面卡 + 右侧歌名/歌手/来源标签。
  - 歌词列表 `LyricList` → `AppleLyricList` / `AppleLyricLine`：左对齐，当前行
    `scale 1.0→1.1`（spring 低弹度 `DampingRatioLowBouncy`）+ `alpha 0.42→1.0`（500ms 渐亮），
    transformOrigin 在左中(0f,0.5f)，文字从左基线"长"出来；首/末行叠加渐变淡出边缘；
    逐字歌词时当前行内已唱字高亮、未唱字半透明，叠加整行弹跳。
- `ui/screen/SettingsScreen.kt`：`专辑图流体背景` 开关文案改为"专辑图磨砂背景"
  （说明：Apple Music 风格静态磨砂封面，不旋转；关闭则为纯深色）。

### 签名 / 构建
- 复用同一密钥库（`autolyrics-release.jks`，本地保管），SHA-256 `a948e972…08645` 一致，覆盖安装不受影响。
- `app/build.gradle.kts`：versionCode 6 / versionName 1.3.0。
- 已 `./gradlew assembleRelease` 编译通过、`apksigner verify` 通过，产物 `dist/AutoLyrics-v1.3.0-release.apk`。

### 此前已修复、本次复核确认仍有效的问题
1. 强杀后检测失效：`MediaNotificationListener.requestRebind()` 在 `App.onCreate` / `MainActivity.onResume`
   权限已授予但未连上时主动重绑，`HomeScreen` 给出"正在恢复播放检测"提示。
2. 网易云扫码登录取不到：`NeteaseLogin` 端点改为 `/weapi/login/qrcode/unikey`，轮询码 800/801/802/803 已对齐。
3. 悬浮窗行数开关：`Settings.overlayLineMode`（`current_next` / `current`）已接 `OverlayContent`。
4. 色轮调色盘：HSV 圆盘 + 明度条 + 透明度条 + 取消/确定，已重写。
5. 悬浮窗 ✕ 关闭（未锁定时右上角）+ 通知栏"关闭悬浮窗"动作（`OverlayActionReceiver` 广播，锁/未锁均生效）。

## v1.4.0 歌词页视觉重做（用户反馈"割裂/不美观"）

针对用户截图指出的三类问题（状态栏白条、顶栏信息排列杂乱、背景死黑）做的整体视觉重构：

- **沉浸式全屏**：`MainActivity` 改用 `enableEdgeToEdge(statusBarStyle = dark, navigationBarStyle = dark)`，
  状态栏/导航栏全透明、浅色图标，背景铺满整个屏幕（含系统栏）。根因：旧版 `themes.xml` 父主题是
  `Theme.Material.Light`，未开 edge-to-edge，透明状态栏露出了白色 windowBackground。
- **英雄式布局**：歌词页改为「居中『正在播放』小字 caption → 居中封面大卡 → 居中歌名/歌手/来源一行
  → 歌词区 → 播放条」。删除了旧版 `NowPlayingHeader` 里会折行（`Media Session`→三行）的 `AssistChip` 标签堆，
  来源信息合并为单行副标题；`重取`/`开权限`收进顶部超薄操作栏右侧。底部 TabBar 在歌词页改为半透明悬浮层
  （其余页为 Scaffold 实体 bottomBar）。
- **流体渐变背景** `FluidBackdrop`：模糊封面打底 + 压暗 + 4 个大半径径向渐变色块缓慢漂移
  （周期 26s/34s/41s 互质，永不同步构图）。颜色由 Palette 从封面提取双主色（`rememberAlbumColors`），
  经 `saturate` 提饱和/压明度整形，再 `shiftHue` 衍生第二、第三色。顶部/底部渐变压暗保证歌词可读。
- **歌词真透明淡出**：`AppleLyricList` 用 `graphicsLayer{compositingStrategy = Offscreen}` + `drawWithContent`
  叠加 `BlendMode.DstIn` 竖向渐变，实现真正的 alpha 淡出（露出流体背景），取代旧版的黑色渐变色块
  （旧版在彩色背景上会呈现一圈突兀的黑色矩形）。
- `ui/screen/SettingsScreen.kt`：背景开关文案改为"流体渐变背景"。
- `app/build.gradle.kts`：versionCode 7 / versionName 1.4.0。重新编译 + 签名校验通过。

### v1.4.0 修订：播放页 TabBar 跑到顶部
- 现象：沉浸式播放页（HOME）的半透明 TabBar 贴在屏幕顶部而非底部。
- 根因：TabBar 在 `Box` 中是 wrapContent 高度，而 `Box` 默认把子元素对齐到 `TopStart`；
  代码里只加了 `navigationBarsPadding()`（它只是在内容下方补空白，不会把元素推到底边）。
- 修复：`TabBar` 新增 `modifier` 参数，播放页调用处传 `Modifier.align(Alignment.BottomCenter)`，
  并给根 `Column` 补 `fillMaxWidth()` 让半透明背景铺满整宽。签名不变，覆盖安装不受影响。

## v1.4.1 播放检测修复 + 两个逐字开关

### 1. 修复「权限一直开着，但重开 APP 检测不到播放」（架构级修复）

**根因**：`MediaSessionManager.getActiveSessions()` 的准入条件只是**通知读取权限已授予**，
并不要求 `NotificationListenerService` 已绑定或已回调 `onListenerConnected()`。
但旧实现把整条抓取链路挂在 `onListenerConnected()` 上：
- `MediaSessionWatcher.start()` 只在 `onListenerConnected()` 里被调用；
- `onListenerDisconnected()` 里还会 `MediaSessionWatcher.stop()`，一旦系统临时断连就彻底拆掉链路。
应用被强杀或被系统回收后，系统常常不再回调 `onListenerConnected`，于是**权限明明还在、
检测却永久失灵**，只能靠用户手动关开权限触发（这正是此前用户观察到的现象）。

**修复**（链路与通知服务回调解耦）：
- `MediaSessionWatcher` 新增 `linked` 标记 + `isLinked` 属性 + 幂等的 `ensureStarted(context)`：
  已就绪则只 `refresh()`，未就绪则建立监听。
- `App.onCreate`：权限已授予即 `ensureStarted(this)` + `requestRebind(this)`，不再等回调。
- `MainActivity.onResume`：权限已授予即 `ensureStarted(this)`（覆盖从系统设置返回、后台切回等场景）。
- `onListenerDisconnected()`：**不再** `stop()` 抓取链路（权限有效时 MediaSession 仍可用），
  仅标记 `listenerConnected=false`。
- `onListenerConnected()` 改用 `ensureStarted()`，与服务回调解耦且保持幂等。
- `HomeScreen` 的「播放检测未就绪」提示改用真实口径 `MediaSessionWatcher.isLinked`，
  且「重试」按钮**就地重建链路**（多数情况无需跳系统设置），1.5s 无效才显示「去设置」。

### 2. 新增两个独立的逐字输出开关
- `Settings.overlayWordByWord`（存盘键 `overlayWordByWord`，默认 true）：控制**悬浮窗**逐字/整行。
- `Settings.wordByWordEnabled`（存盘键 `wordByWord`，默认 true）：控制**歌词页**逐字/整行。
  两者相互独立，此前共用一个开关。
- 设置页新增两个 `SwitchRow`：「歌词页：逐字输出」/「悬浮窗：逐字输出」。
- 悬浮窗工具条新增就地切换按钮「逐字」（高亮=当前逐字），未锁定时可直接切换，无需进设置。
- 签名不变（SHA-256 `a948e972…08645`），可覆盖安装；versionCode 8 / versionName 1.4.1。

## v1.5.0 取词能力升级（参考开源项目 Replica0110/Lyrico 与 Lyrico-Plugins）

用户实测反馈现有取词效果不理想，指定参考 Lyrico 及其插件仓库。经比对其插件实现，
定位到两处关键差距并完成改造（架构与打分/回退链不变，只升级源内实现）：

### 1. 网易云：从 weapi 切到 eapi —— 匿名即可拿逐字歌词（最大改进）
- 新增 `util/EapiCrypto.kt`：eapi 加密（`sign = md5("nobody"+path+"use"+params+"md5forencrypt")`，
  AES-128-ECB/PKCS5Padding，固定密钥 `e82ckenh8dichen8`，密文转大写hex）。
  已用 Java/Python 独立实现交叉验证：签名与密文字节级一致。
- `lyric/source/NeteaseSource.kt` 重写：
  - 取词改用 `/eapi/song/lyric/v1`，`lv/tv/rv/yv` 全传 -1，**匿名**一次即可拿到
    `yrc`(逐字) / `lrc`(整行) / `tlyric`(译文) / `romalrc`(音译) 四件套。
    此前走 weapi，匿名常年被风控（-460/空），逐字 YRC 实际依赖扫码登录 Cookie 才能出现。
  - 搜索优先 eapi `/eapi/search/song/list/page`，失败回退公开 `/api/cloudsearch/pc`。
  - 登录态仍会带上（可解锁更多受限曲目），但不再是拿逐字的前置条件。
- `util/Http.kt` 新增 `postFormOrNull`（`application/x-www-form-urlencoded`）。

### 2. QQ 音乐：补齐取词参数
- `lyric/source/QqMusicSource.kt`：
  - `GetPlayLyricInfo` 的 param 补齐 `trans=1, roma=1, lyricType=1, crypt=0`。
    此前只传 `songMID` 时服务端不下发 `trans`(译文) 与 `qrc`(逐字)，只剩整行 lrc。
  - comm 公共包对齐 Lyrico 实测可用的一组：`ct=11/cv=1003006/tmeAppID=qqmusiclight`。
  - 搜索结果路径兼容三种返回位置，提高命中率；译文缺失时用 `roma` 音译兜底。
  - QQ 一直是免签名的 `u.y.qq.com/cgi-bin/musicu.fcg` 统一网关（与 Lyrico 同一思路），
    保留 `crypt!=0` 加密 QRC 时自动退回 LRC 的行为。

### 验证与兼容性
- 编译 + `apksigner verify` 通过，签名 SHA-256 `a948e972…08645` 不变，可覆盖安装。
- versionCode 9 / versionName 1.5.0。含v1.4.x 全部修复（播放检测解耦、两个逐字开关、TabBar 位置）。

---

## v1.5.1 歌词源修复（QQ 搜不到 / 网易云歌词为空）

v1.5.0 上线后用户实测反馈两个 bug：
> 「QQ音乐还是搜索不到歌词，网易云能显示搜索到，但是获取到的歌词为空，显示某某歌无歌词。」

本次不做猜测，**直接对两个平台的接口做矩阵化实测**（沙箱出口 IP，逐个参数组合验证），
定位到两个完全不同的根因。

### 1. 网易云：eapi 路由已整体下线 → fetch 恒为 null

实测记录（`music.163.com` 与 `interface.music.163.com` 双域名一致）：

| 接口 | 结果 |
|------|------|
| `/eapi/song/lyric/v1` | **404「接口未找到」** |
| `/eapi/song/lyric`、`/lyric/new`、`/lyric/detail`、`/lyric/web`、`/lyric/v2` | 全部 404 |
| `/eapi/search/song/list/page`、`/eapi/cloudsearch/pc`、`/eapi/search/song` | 全部 404 |
| `/api/song/lyric/v1` |200 ✅（`lrc` + `tlyric`） |
| `/api/song/lyric/v2` | 404 |
| `/api/search/get/web` | 200 ✅（候选带 `artists` + `duration`） |
| `/api/cloudsearch/pc` | 200 ✅（但 `artists`/`duration` 常为 null） |

**这正是用户现象的成因**：v1.5.0 里搜索走的是公开 `cloudsearch/pc`（能通，所以「能显示搜索到」），
取词走的是 eapi（404 → `fetch` 返回 null），于是 `LyricRepository` 把每个候选都标成
「《xxx》无歌词」。

修复（`lyric/source/NeteaseSource.kt` 重写）：
- 取词只用 `/api/song/lyric/v1?id=&lv=-1&tv=-1&rv=-1&yv=-1`，双域名依次回退。
- 搜索优先 `/api/search/get/web`（字段全，匹配打分靠 `artists`/`duration`），
  再退 `/api/cloudsearch/pc`。
- **删除 `util/EapiCrypto.kt`**（eapi 已死，留着是误导）。

### 2. 网易云歌词格式陷阱：YRC-JSON 行与 LRC 行混排

实测 `/api/song/lyric/v1` 的 `lrc.lyric`字段并**不是纯 LRC**，而是混排：

```
{"t":0,"c":[{"tx":"作词: "},{"tx":"周杰伦","li":"http://…"}]}
{"t":1000,"c":[{"tx":"作曲: "},{"tx":"周杰伦"}]}
[00:30.542]故事的小黄花
[00:34.165]从出生那年就飘着
…
```

- 若整份丢给 `YrcParser`（只认 `{` 开头的行），**正文 LRC 行会被全部丢弃**；
- 但这些 JSON 行经检查**没有词级时长**（`c[].t` 全部缺省），只是「作词/作曲/编曲/制作人」元信息。

因此新增判定与归一化：
- `hasWordLevelYrcJson()`：检查 `c` 数组内是否出现数值型 `"t"`。
  - **有** → 真逐字，整份走 `RawFormat.YRC`。
  - **无** → `normalizeYrcJson()` 把 JSON 行转成 `[mm:ss.xx]文本`，与普通 LRC 行合并后
    走 `RawFormat.LRC`。
- Python 等价实现对 3 首真实歌曲回归验证：周杰伦《晴天》恢复 **+11 行**、
  《晴天(深情版)》+2 行、《测试》+10 行，正文完整。

### 3. QQ 音乐：`search_id` 缺失导致稳定 2001

参数矩阵实测（`DoSearchForQQMusicDesktop` / `Lite` × ct=11/19 × 有无 `search_id`/`remoteplace`）：

| 参数组合 | 结果 |
|----------|------|
| 无 `search_id` | `code=2001`（参数无效），列表空 |
| 无 `remoteplace` | `code=2001` |
| 有 `search_id` + `remoteplace` | `code=0`，但列表**可能为空** |
| 换 `guid` / 缩短间隔重试 | 偶发成功 |

v1.5.0 只带了 `remoteplace`、**漏了 `search_id`**，所以稳定 2001 —— 这就是「QQ 搜不到」。

修复（`lyric/source/QqMusicSource.kt` 重写）：
- 补上 `search_id`（32 位大写 hex，每次请求重新生成）。
- 每次请求生成新的 `guid`（QQ 用它做设备指纹，固定值易被判异常）。
- **搜索失败自动重试 3 次**、间隔递增（1.2s / 2.4s）—— 实测 QQ 对匿名请求有
  **IP 级限流**：同一秒连发 4 次必被限流，冷却 2~3 分钟恢复。
- 取词通道实测**很稳**：`crypt=0` 返回明文 base64 LRC + `trans` + `roma`，
  4 首测试 3 首成功、不存在的曲子正确返回 `24001`。

### 4. 逐字能力现状（v1.19.2 更新；原文记录的是 v1.5.1 的结论，已全部推翻）

> 保留本节是为了记住「当初为什么放弃」。现行实现如下，
> 技术细节见本文件末尾 v1.18.19 / v1.18.20 两节。

- **QQ 逐字**：✅ 已支持。`crypt=1&qrc=1` 的 QRC 确实用**自定义 S-box 的 3DES 变体**，
  标准 `DESede` 解出是乱码（无 `789c` 头）；现由 `QqQrcCodec` 忠实移植上游位运算实现解开。
- **网易云逐字**：✅ 已支持。`yrc` 的正文行是 QRC 风格 `[行起,时长](字起,字长,0)字`，
  交给 `QrcParser`；元信息行用 `tx` 字段，`YrcParser` 已兼容 `tx`/`c`。
- **酷我逐字**：✅ 已支持。`newlyric.kuwo.cn` 加密通道（XOR + zlib + GB18030），
  逐字按 `[kuwo:xxx]` 八进制比例换算。
- **酷狗逐字**：✅ 一直支持（KRC）。
- **Lrclib**：仍只有整行 —— 它本身不提供逐字，属数据源限制，不是没做。

### 5. 登录区（v1.19.2 更新：登录能力已整体移除）

v1.5.1 当时保留了网易云扫码登录；**v1.8.0 已把它整体删除**
（`NeteaseLogin` / `QrBitmap` / `WeapiCrypto` 一并移除），取词改纯匿名，
只带进程内固定的 `__csrf`。QQ 侧同样不需要 Cookie（实测带真实 uin 也搜不到，
Cookie 不是搜索的前置条件）。

因此设置页现在**没有任何登录入口**，也不再有「仍然要填？」的二级入口。
本节原先描述的那套 UI 已不存在。

### 验证
- `./gradlew assembleRelease` 编译通过；`apksigner verify` 通过，
  签名 SHA-256仍为 `a948e972…08645`，**可覆盖安装**。
- versionCode 10 / versionName 1.5.1。
- 产物：`dist/AutoLyrics-v1.5.1-release.apk`。

---

## v1.6.0 移除 QQ 音乐 + 修复译文重叠 + 悬浮窗翻译开关

### 1. 彻底移除 QQ 音乐源

用户决定放弃 QQ 音乐（「算了算了，放弃了，把 QQ 音乐全部删掉吧」）。
v1.5.1 已实测确认 QQ 官方网关对匿名请求有 IP 级限流，稳定性不足。

删除范围（不只是源文件，是整条链路）：
- 删除 `lyric/source/QqMusicSource.kt`
- `LyricRepository.allSources` 去掉 `QqMusicSource`
- 删除 `Settings.qqGateway` 字段（读写 JSON 的两处一并删除）
- 删除设置页「QQ 音乐 Cookie」整张卡片
- 删除设置页「QQ 音乐网关地址（备用）」配置块
- `Settings.DEFAULT_ORDER`：`["qq","netease","kugou","lrclib"]` → `["netease","kugou","lrclib"]`

**老配置兼容**（关键）：`sourceOrder` / `enabledSources` 会从SharedPreferences 读回，
老用户存盘里仍有 `"qq"`，若不过滤歌词源页会出现幽灵条目。新增：

```kotlin
private val REMOVED_SOURCES = setOf("qq")   // 顶层常量

// load() 里对两处都做过滤
?.filterNot { it in REMOVED_SOURCES }
```

保留不动（与歌词源无关）：
- `HomeScreen` 里 `"com.tencent.qqmusic" -> "QQ音乐"`：这是 **MediaSession 播放源 App 名**映射，
  即「从 QQ 音乐 App 播放歌曲时显示来源名」，与取词无关，删了会导致来源显示异常。
- `QrcParser`：QRC 格式解析器，Kugou 之外可能还有源返回 QRC，保留无害。
- `Http.postJson`：网易云登录也在用类似形态。

### 2. 修复歌词页译文与原文重叠（用户截图 bug）

现象：歌词页里译文与原文**叠在同一位置**，互相穿插成一团乱码。

根因：`ui/screen/HomeScreen.kt` 的 `AppleLyricLine` 用的是 `Box` 布局，
内部依次放「原文 Text」+「Spacer」+「译文 Text」，但两个 `Text` 都带
`Modifier.fillMaxWidth()` —— **在 `Box` 里 `fillMaxWidth` 只约束宽度、不撑开高度**，
于是译文被绘制在原文的同一偏移上。`Spacer` 在 `Box` 里同样不产生纵向位移。

修复：改成 `Column`（纵向排列会按序占位）。
顺带优化：译文补`lineHeight = 17.sp`（原来 13.sp 字号配默认行高在中文下会挤）、
`Spacer` 高度 3.dp → 4.dp。

悬浮窗的 `OverlayLine` 本来就是 `Column`，无此问题，但顺手补了 `Spacer(2.dp)` 与
`lineHeight` 避免译文紧贴原文。

### 3. 新增「悬浮窗：显示译文」独立开关

原来 `showTranslation` 被歌词页和悬浮窗**共用**，用户无法单独控制悬浮窗。

- `Settings` 新增 `overlayTranslation: Boolean = false`（默认关：悬浮窗空间小）
- 存盘键 `overlayTrans`；`trans` 键保持不变（歌词页），**老用户配置不丢**
- `OverlayContent` 改读 `settings.overlayTranslation`
- 设置页两个开关都加了副标题说明：
  - 「歌词页：显示译文」— 原文下方以小字显示翻译行
  - 「悬浮窗：显示译文」— 悬浮窗空间小，默认关闭（与歌词页独立）

现在共 4 个独立显示开关：歌词页译文 / 歌词页逐字 / 悬浮窗译文 / 悬浮窗逐字。

### 验证
- 编译通过；`apksigner verify` 通过，签名 SHA-256 仍 `a948e972…08645`，**可覆盖安装**。
- 旧配置 `"qq"` 过滤逻辑已加，升级后歌词源页不会出现幽灵条目。
- versionCode 11 / versionName 1.6.0；产物 `dist/AutoLyrics-v1.6.0-release.apk`。

---

## v1.7.0 歌词页改版+ 逐字平滑擦除 + 暂停隐藏修复

### 1. 逐字歌词：从「一格一格跳」改成「按字时长平滑擦亮」

用户原话：「我希望我的逐字歌词不是一个字一个字亮起来的，而是有平滑过渡，
就比如说根据歌词获取到这个字的时间是1 秒钟，那么这个字就会从左至右花 1 秒钟时间亮起来」

**旧实现的病根**（`LyricText.kt`）：

```kotlin
val sung = positionMs >= word.startMs        // 布尔判断，只看是否越过起点
color = if (sung) highlightColor else dimColor
```

这是**开关**而非**渐变**。字在startMs 到达的瞬间整块变色，
`LyricWord.durationMs` 完全没用上——所以 1 秒时长的字和 30ms 的字视觉表现一样，都是"啪"一下跳变。

**新实现**（`ui/components/LyricText.kt` 重写）：

```
字内进度 p = (positionMs - word.startMs) / word.durationMs   → clamp 0..1
```

用 `SpanStyle(brush = Brush.horizontalGradient(...))` 给「正在唱的那一个字」单独
挂一个横向渐变，colorStop 按 `p` 推进，并留 6% 宽度的羽化带避免硬边锯齿：

```kotlin
i == curIndex -> withStyle(
    SpanStyle(
        brush = Brush.horizontalGradient(
            0f to highlightColor,
            (curProgress * 0.94f).coerceIn(0f, 1f) to highlightColor,
            (curProgress * 0.94f + 0.06f).coerceIn(0f, 1f) to dimColor,
            1f to dimColor,
        ),
        fontWeight = fontWeight,
    )
) { append(w.text) }
```

效果：1 秒时长的字，左半亮 → 右半暗 → 走满 1 秒才整个亮。
**位置直接来自播放进度**，不存在独立动画，所以暂停 / 拖进度条 / 跳歌都完全正确。

两个短路优化（避免无谓的每帧重组）：
- `allDone`（整行唱完）→ 直接整行纯高亮，不走渐变
- `notStarted`（还没开始）→ 直接整行纯暗色

**为什么不用 Canvas + 遮罩**：先尝试过 `drawWithContent` + `BlendMode.DstIn` 和
自建 `Canvas` + `getBoundingBox` 量像素宽度的方案，但都要处理
「亮色/暗色两层文字 + Offscreen 图层 + 布局失效重算」三重复杂度，
且 `SrcIn` 会覆盖整画布导致暗色底丢失。`SpanStyle.brush` 是官方 API，
一行搞定且不碰绘制管线——**方案B 优于方案 A 的典型例子**。

顺带修了 `LyricText` 逐字分支**没传 `fontWeight`** 的 bug（整行分支传了），
所以此前逐字模式下「已唱的字变粗」其实一直没生效。

### 2. 歌词页布局改版：专辑图只占一小块，歌词占主体

用户给了 Spotify 风格参考图，要求「专辑图片只占一小部分位置，歌词占大部分位置」。

**旧布局**（Apple Music 英雄式）：封面 `screenW * 0.50`（最大 196dp）居中大卡 +
下方居中歌名/歌手/来源，下面才是歌词。歌词被挤到下半屏。

**新布局**：
```
┌──────────────────────────────┐
│  [正在播放]              [重取] │  ← 顶栏不变
│ ┌────┐ Beautiful In White│
│ │封面│ Shane Filan        │  ← 56dp 小封面 + 右侧歌名/歌手/来源
│ └────┘ 网易云 · 逐字        │     整行一个 Row，高度只有 ~68dp
│轻触封面 → 只看歌词              │
├──────────────────────────────┤
│                              │
│  歌词区域（weight 1f，最大化） │  ← 拿到绝大部分空间
│                              │
├──────────────────────────────┤
│  ▶ ⏮ ⏭0:34 / 3:52│  ← 精简模式下保留迷你播放条
└──────────────────────────────┘
```

- 封面从最大 196dp 缩到 **56dp**，圆角 8dp
- 歌名/歌手从「居中 22sp」改为「左对齐 18sp」，与封面同行
- 来源标签压缩成 10sp 小字（`逐字` / `整行`）
- 歌词区 `weight(1f)` 不变，但因为顶部省下~130dp，实际可用高度大幅增加

**点击封面进精简模式**：隐藏封面/歌名/歌手/进度条，只留歌词 + 迷你播放条
（保留播放键，否则暂停了没法恢复）。右上角「显示全部 ✕」退出。
同时设置页也加了「精简模式（只显示歌词）」开关，两边互为入口。

### 3. 歌词页颜色与字号自定义

- `Settings` 新增 `inAppTextColor`（高亮色，存盘键 `inAppTextColor`，默认纯白）
- `Settings` 新增 `inAppFontSizeSp`（存盘键 `inAppFont`，范围 12..40sp，默认 21）
- `Settings` 新增 `inAppMinimal`（存盘键 `inAppMinimal`）
- 设置页新增「歌词页」分区：精简模式开关 + 字号滑块 + `ColorWheel` 调色盘 + 6 个快选色
- 与悬浮窗的配置**完全独立**，互不影响

按用户要求「颜色只调一个主色，暗色自动派生」：
```kotlin
val lyricColor = Color(settings.inAppTextColor)      // 已唱 / 逐字擦亮的亮色
val lyricDim = lyricColor.copy(alpha = 0.45f)          // 未唱色自动派生
```
非当前行也改用 `dimColor`（此前硬编码 `Color.White`），保证整页配色统一。
设置页文案已注明「未唱部分会自动按此色降低亮度，配色始终协调」。

### 4. 修复：歌曲暂停时桌面悬浮窗不消失

用户报告：「歌曲暂停的时候，桌面悬浮状格式不会消失」

**根因**（不是表面看到的那行）：
`OverlayController.attach()` 只 `collect` 了 `SettingsStore.settings`，
**完全没有监听播放状态**。所以暂停后窗口一直留着。

而 `OverlayContent` 里那句看起来像在处理这个的
```kotlin
if (settings.autoHideOnPause && !playing && state.track == null) return
```
有两个问题：
1. `state.track == null` 是**多余条件**——暂停时 track 依然存在（只是不播了），
   所以这个 `return` 永远不触发
2. 就算触发了，Compose `return` 只是让内容区不渲染，**Window 本身还在屏幕上**，
   用户看到的是「悬浮窗还在，只是空了」

**修复**（`ui/overlay/OverlayController.kt`）：把 `PlaybackMonitor.isPlaying`
纳入 `combine`，暂停时真正 `hide()` 窗口：

```kotlin
combine(SettingsStore.settings, PlaybackMonitor.isPlaying) { s, playing -> s to playing }
    .collect { (settings, playing) ->
        val permitted = settings.overlayEnabled && Permissions.overlayGranted(app)
        val shouldShow = permitted && (!settings.autoHideOnPause || playing)
        if (shouldShow && window == null) { /* 创建 */ }
        else if (!shouldShow && window != null) {
            val y = window?.currentY() ?: settings.overlayY
            window?.hide(); window = null
            // 只在「用户主动关闭」时记录位置；暂停导致的临时隐藏不覆盖用户摆放的位置
            if (permitted) SettingsStore.update { it.copy(overlayY = y) }
        }
    }
```

同时把 `OverlayContent` 里那行改成只处理「从未播放过」的空状态：
```kotlin
// 真正的「暂停时隐藏」由 OverlayController 负责
if (state.track == null) return
```

### 验证
- 编译通过；`apksigner verify` 通过，签名 SHA-256 仍 `a948e972…08645`，**可覆盖安装**
- 老配置兼容：三个新字段都有默认值，`optBoolean/optDouble/optInt` 读不到时回退默认
- versionCode 12 / versionName 1.7.0；产物 `dist/AutoLyrics-v1.7.0-release.apk`

---

## v1.12.0 build37：逐字高亮第二轮修复（踩坑记录）

### 两个 bug 的根因（同一条因果链）

**1. 整行一瞬间从左到右亮完**

build36 为修「高亮卡住不动」改用增量式推进，但基准**只在异常分支里更新**：

```kotlin
val deltaMs = (nowNanos - baseAt) / 1_000_000L
if (deltaMs in 0..MAX_FRAME_GAP_MS) {
    value += deltaMs          // 每帧累加「距时钟启动」的总时长
} else {
    baseAt = nowNanos         // ← 基准只在 else 更新！
}
```

于是 `deltaMs` 算的是「距时钟启动」而非「距上一帧」，
每帧把总经过时间整个累加 ⇒ **平方级增长**
第 n 帧累计 ≈ 16.7 × n(n+1)/2 毫秒，**0.17 秒就冲过一整秒的歌词**。

> **教训：写增量式时钟必须每帧无条件更新基准。**
> 写成「只在异常分支更新」立刻退化成平方级增长。
> 这类 bug 视觉上像「进度条飞快」，很容易误判成阈值或动画参数问题。

**2. 暂停整行变暗、恢复时整行全亮**

```kotlin
if (!active || !playing) return remember { mutableLongStateOf(0L) }
```

- 暂停返回常量 0 → `LyricText` 收到 `pos=0` → 命中 `pos < first.startMs`
  快路径 → 整行 dim 色（用户看到「所有歌词不高亮」）
- 恢复时 `produceState` 重建，`initialValue` 是全新采样的真实位置
  → 从 0 瞬间跳到当前进度（用户看到「整行全部亮起来」）

> 这两个症状其实是**同一条链**：平方级增长让进度几帧内冲出行尾，
> 命中 `pos >= last.startMs + last.durationMs` 快路径变成整行纯亮。

### 修法

1. `lastFrameAt` **每帧无条件更新**（正常/异常都更）
2. **暂停改为挂起协程**而非归零：
   ```kotlin
   if (!currentPlaying.value) {
       snapshotFlow { currentPlaying.value }.first { it }
       lastFrameAt = System.nanoTime()
       syncCounter = 0
       continue
   }
   ```
   用 `snapshotFlow` 而非 `while(!playing)` 空转——
   后者会让应用永远停在 60fps 帧回调里、无法进入 idle。
3. **新增周期性校准**：每 16 帧与真实播放位置比对，
   `abs(real - value) > 80ms` 才纠正（**必须双向**，
   只判 `real > value` 的话往回 seek 后会一直超前到冲出行尾、整行全亮）。

---

### 编译踩坑：`by` 委托缺 `getValue` 导入

本次编译失败的真实原因：

```kotlin
val currentPosition by rememberUpdatedState(positionMs)   // ❌ 编译失败
```

报错：
```
Type 'State<Function0<Long>>' has no method 'getValue(Nothing?, KProperty0<*>)',
so it cannot serve as a delegate.
```

`State` 接口**本身没有** `getValue` 方法，它在扩展函数
`androidx.compose.runtime.getValue` 里。**报错文本既不提 import 也不提 getValue**，
只看这句话完全想不到是缺导入。

连带效应：`snapshotFlow { currentPlaying }.first { it }` 报
「Cannot infer type / Not enough information to infer type argument for 'T'」——
这不是独立问题，是上一条的连锁反应。

**修法**：改用显式 `.value`，不依赖那个 import：

```kotlin
val currentPosition = rememberUpdatedState(positionMs)   // State<() -> Long>
if (!currentPlaying.value) { ... }
snapshotFlow { currentPlaying.value }.first { it }
val real = currentPosition.value()
```

> 全项目已有 `by rememberUpdatedState` 等用法的文件都正确导入了 `getValue`，
> 只有本次新增的两处漏了。改用显式 `.value` 后一劳永逸。

---

### CI 排查教训（本次花了 6 次往返）

**1. `check-runs` 的 annotations API 会返回 0，但 annotation 实际已生成。**
连续 6 次查询 `annotations_count` 都是 0，据此推断「脚本没走完诊断代码」——
**推断是错的**，`##[error]` 行一直都在日志里。

正确做法是下载完整日志（本机 Windows 沙箱可用）：

```bash
export GH_TOKEN=<PAT>
curl -sS -L --ssl-no-revoke -H "Authorization: Bearer $GH_TOKEN" \
  -o run_logs.zip "https://api.github.com/repos/dhy0302/AutoLyrics/actions/runs/<run_id>/logs"
```

`--ssl-no-revoke` **必须加**：本机会报
`CRYPT_E_REVOCATION_OFFLINE (0x80092013)`（吊销服务器不可达），
不加容易被误判成 token 无效。

**2. 时长判据必须跟本仓库历史成功构建比，不能拍脑袋。**
历史成功 = 147~186 秒，失败 = 54~82 秒。
我曾说「正常需 8~12 分钟」——这个基准是错的，导致往 CI 配置方向白排查好几轮。

**3. 连续加诊断层数不是好策略。**
连加 4 层诊断（行数报告、起止打点、原始尾部、`set +e`）都没解决问题，
因为真正的错误一直在日志里躺着。
**正确顺序**：查 step conclusion → 查运行时长 → **下载完整日志** → 再改代码。

**4. `concurrency.cancel-in-progress` 已改为 `false`。**
排查时需连续推送，`true` 会让后一次推送掐断前一次构建，
被掐断的 job 同样标记 failure 且日志不完整。

---

### Release 更新日志机制（v1.12.0 新增）

用户要求「以后每个版本推上去都写更新日志」。

- 新增 `CHANGELOG.md`，段落标题格式固定 `## v{版本名} · build{构建号}`
- 工作流新增 `id=changelog` 的「抽取更新日志」步骤：
  用 awk 按标题定位，截到下一个 `## ` 或 `---` 为止
- 关闭 `generate_release_notes`：它生成的是 commit 流水账，
  对使用者没意义，且会把合并进来的所有提交都算上
- 找不到对应段落时只发 `::warning::` **不失败**：
  文档漏写不该卡住用户下载

**本机验证时踩的坑**：去尾部空行的 awk 第一次写成 `for (i = n-1; i>=0; i--)`，
**倒序打印导致整个段落顺序颠倒**。凡是「重排/反序」类脚本，本机必须先跑一遍看实际输出。

---

## v1.16.0～v1.18.0（build55～build57）：三个歌词/封面缺陷的根因

这一段记 2026-10-04 一天内连发的三个版本。它们有个共同点：
**根因都是「读到的东西不完整，就当成完整结论用了」**。

### v1.16.0 build55：切歌后专辑封面永久空白

`MediaSessionWatcher.toSnapshot()` 用内容指纹（title/artist/album/duration/artUri）
做缓存判据。指纹里**没有封面位图本身**，于是播放器「先发歌词文本、后补封面」的
两步 `setMetadata` 时序下，第一步读到的空封面会被指纹钉死，
之后 uri 再也不变 → 永不重读 → 整首歌都显示默认图。

修法：在命中判据上加例外，而不是把封面数据并进指纹——
`!(cached.info.albumArt == null && hasArtKey)`。
`hasArtKey` 用 `metadata.containsKey(...)`，这是 O(1) 查询，
**不会触发位图反序列化**（`getBitmap()` 会）。

> 教训：指纹命中判据 ≠ 指纹相等。判据必须覆盖「所有会被独立修正的维度」，
> 否则中间状态会被固化成最终结论。

### v1.17.0 build56：歌词页流动背景暂停后突变

**变的是恢复播放那一刻，不是暂停时。** `timeSec` 来自
`rememberInfiniteTransition`，框架驱动、不受业务 `animationScale` 影响，
暂停期间照跑。原写法 `iTime = timeSec * animationScale` 只是把
消费者乘 0（画面倒回 t=0），恢复时 `animationScale` 回 1 → 时间瞬间跳到
「暂停时长之后」。

修法：改成自维护时间轴 `rememberFluidClock(running)`，
用 `withFrameNanos` 按帧累加，`LaunchedEffect(running)` 控制协程生死。

> 教训：**用乘法/标志位去「模拟」一个状态变化，只关掉了消费者，没拦住源头。**
> 框架驱动的动画没法真正暂停，得自己维护一条可停的时间轴。

### v1.18.0 build57：网易云取词失败被当成「没有歌词」

最严重的一个。`fetch(): RawLyric?` 里 `null` 有两种含义：
「确实没歌词」与「没查成」（风控/网络/结构异常）。上层一律记成前者，
**写进负缓存 3 天**，于是点「重取」也命中缓存，界面像是卡住了。
同段代码里「抛异常」被正确上报为失败，**只有「返回空值」这条路漏了**——
v1.12.7 修了搜索阶段的同一个问题，取词阶段一直漏着。

修法：新增 `FetchOutcome(lyric, failed)`，与 `SearchOutcome` 同一套范式；
失败不写负缓存，接上早已存在的退避重试。

> 教训：**同一个坑会在不同阶段各犯一次。** 引入这类结果类型时，
> 要grep 出所有阶段（search / fetch / refresh…），而不是只改眼下出错的那个。

### 本次两处编译踩坑

**1. 三个源里漏一个 import。** 给 `NeteaseSource` / `KugouSource` / `LrclibSource`
新增 `FetchOutcome` 后，漏了 `NeteaseSource` 的 import，CI 报 10 处
`Unresolved reference`。报错落在调用点（`FetchOutcome.none()`），
看不出是 import 缺失；三个文件长得几乎一样，视觉扫过去觉得「都加了」。
⇒ 已给 `scripts/check_kotlin.py` 增加跨文件 import 检查（见下）。

**2. 返回类型按「封装多干净」写而不是按「调用方需要」写。**
`rememberFluidClock` 声明成 `State<Float>` → `Unresolved reference 'floatValue'`，
因为 `floatValue` 是 `MutableFloatState` 的扩展属性，接口上没有这个成员。

### 版本号规则（用户定规，长期有效）

`versionName` 形如 `a.b.c`：**只能改 c**，c 无上限
（1.18.1 → 1.18.2 → … → 1.18.99 → 1.18.100 都合法，不要因为「看着太大」擅自进位）。
**b / a 未经用户明确要求一律不许动。**

2026-10-04 这一天连发 v1.16.0 / v1.17.0 / v1.18.0，三次都在动 b，
而实质全是修 bug —— 典型的「把补丁发布做成小版本」，已被用户纠正。
判断标准：只修 bug、只改实现细节 → 只加 c；新增用户可见功能 → 才考虑加 b，
且**必须先问用户**。

### 发版三步（缺一不可）

1. `CHANGELOG.md` 最顶部追加 `## v{版本名} · build{构建号}`
2. 同步更新 `README.md`（示例版本号、体积、渠道数、缓存规则）
3. 同步更新 `BUILD.md`（第一节产物表、包名/版本号那行、末尾版本记录段）

> 本文档在 v1.16.0 之前长期停在 v1.4.1 / v1.12.0 没人更新，
> 而工作流的 `paths-ignore` 挡掉了 `**/*.md`，改文档不会触发构建——
> 于是「文档过期」和「版本号不变导致复用 tag」两个问题叠在一起。
> v1.18.0 起把三步写进 README 发布清单，并在此处留提醒。

### 静态自查脚本

`scripts/check_kotlin.py`（**注意不在 git 仓库内**，只在
`D:/WorkBuddy/Auto Lyrics` 下，不随 commit 提交）。六类检查：
括号配平、局部函数前置引用、未使用 import、空字符字面量、
新增的**跨文件 import 缺失**。本项目已因此救场多次。

---

## v1.18.1 build58：占位图不是「取图失败」

用户报「v1.18.0 修了封面还是没好」，并**提供了截图**——一张灰底唱片图标。
这张截图是本次诊断的转折点。

### v1.18.0 错在哪

它假设「取图失败 → 返回 null → 加退避重试」。但实际是：
**成功读到了一张图，只是那张图是占位图**。于是
`if (bmp != null) { loaded = bmp; return }` 第一次就收工，
三次重试一次都没跑。方向错了，加多少重试都没用。

顺带查出v1.18.0 自己埋的三个 bug：

1. `COVER_RETRY_DELAYS_MS = [500, 2000, 5000]` 配`if (i == lastIndex) break`
   → 实际尝试时刻 0s / 0.5s / 2.5s，**最后一次等待被 break 掉**，
   总覆盖 2.5 秒，而注释写的是「约 7.5 秒」。
2. KDoc 写「Coil 失败不缓存，所以不用动缓存策略」—— 对 null 成立，
   **对占位图不成立**（那是次成功加载，会被缓存）。
3. `PlaybackMonitor.applySession` 的防抖判据用**上一首**的封面状态，
   切歌那一瞬会把新歌的空封面当抖动吞掉，导致 UI 侧连 uri 都收不到。

### 走过的弯路：别用图像特征判占位图

量过那张占位图 —— 平均饱和度 0.000、100% 纯灰阶、只有 166 种颜色，
看着非常好判别。**但它会误杀真实封面**：

| 图 | 平均饱和度 | 低饱和占比 |32x32 边缘能量 |
| --- | --- | --- | --- |
| 占位图 | 0.000 | 100% | 58.7 |
| 本项目 logo-192 | 0.048 | 93.8% | 13.4 |
| 本项目 logo-512 | 0.048 | 94.1% | 13.3 |

项目自己的 logo 就已经 93.8% 低饱和；而占位图的边缘能量**反而更高**
（几何图形 vs 平滑 logo），与直觉相反。黑胶类封面会被杀掉。

⇒ **结论：不要靠猜图像内容。** 改用「观察封面有没有变」——
只依赖「同一首歌封面换了」这个事实，对任何封面都安全。

### 修法

`rememberAlbumCover` 拆两阶段：取到第一张图**不收工**，继续观察
20 秒、每 2 秒重问一次（`fresh=true` 绕过 Coil 缓存），
发现指纹变了就换。指纹用 5×5 采样 + FNV 哈希，不逐像素
（`Bitmap.equals()` 在 Android 上是逐像素，320px 一次 10 万次读）。

差分测试验证过：占位图 1.5 秒后变真图的场景下，
v1.18.0 在 t=0 就结束并停在占位图，v1.18.1 在 t=2 秒换上真图。

### 自查脚本抓到的真bug

FNV offset basis 我先写成 `-3750763034362895579L`（以为超了 2^63 要转有符号），
**实际 1469598103934665603 < 2^63，根本不用转**。写错会让哈希退化。
`python -c` 一算就发现。**推算出来的常数一定要验证，不能看着像就写。**

---

## v1.18.2 build59：通知栏歌词僵死 —— 根因是「没写前台服务」

用户报：「切到别的 App 后，通知栏歌词停在退出歌词页时的那一句，
永久不变，切歌也不变；但打开 App 进歌词页就正常，
**点通知栏的『开启桌面歌词』也会恢复正常**。」

### 决定性证据

我完整读了 `OverlayActionReceiver`（被那个按钮点到的接收器）：
它全文只做 `SettingsStore.update { overlayEnabled = true }`，
**没有任何一行 `NotifyLyrics.attach()`**。

也就是说它根本没重启任何协程。那通知凭什么恢复更新？
只有一种解释：**点通知按钮这个动作本身唤醒了进程**
（已死则拉起，被冻结则解冻）。恢复的是「能执行代码」，
不是「重启了某个 job」。

### 于是根因浮出水面

`AndroidManifest.xml` 里当时**只有 `MediaNotificationListener`**，
而它**不是前台服务** —— 它只在系统连接时回调一次
`onListenerConnected`，之后不提供任何持续运行保证。

没有前台服务 ⇒ 退到后台后进程随时被系统冻结 ⇒
所有后台协程（`PlaybackMonitor` 的 ticker、`LyricEngine` 的 index 计算、
`NotifyLyrics` 的 collect）**全部停止执行**。

### 为什么静态读代码永远找不到它

因为**没有任何一行代码是错的**。`combine`、去重键、`indexAt`
全部正确 —— 它们只是「根本没机会被调用」。

我在纯逻辑层反复排查了很多轮（combine conflation、去重键漏字段、
`smooth()` 整数取整停滞……），**全部是方向性错误**。
纯逻辑差分测试对「进程被冻结」这类问题天然无效。

> **教训：「一边正常一边僵死」+「某个 UI 动作能恢复」，
> 优先怀疑执行环境（进程生命周期/调度），而不是数据流。**
> 差分测试只能验证「代码在被执行时算得对不对」，
> 而这个 bug 的代码压根没被执行。

### 修法

新增 `LyricsForegroundService`：

- `App.onCreate` 调用 `ensureStarted`（放这里而不是 `onResume`——
  后台被杀后重启时根本没有 Activity 回调）
- `foregroundServiceType="dataSync"`（targetSdk 34 下必填）
- `START_STICKY`：被回收后系统自动重拉，链路自愈
- **与歌词通知共用同一个通知 ID** —— 前台服务必须挂通知，
  而多一条会污染通知栏；共用后占位通知被歌词内容直接覆盖
- `NotifyLyrics.cancel()` 在前台服务运行时**改成占位内容而非移除**，
  否则服务失去前台身份 → 进程被回收 → 老问题立刻复发

### 副作用（已知且可接受）

用户手动清掉那条通知 = 停掉前台服务，歌词在后台停止更新。
重新打开 App 会自动恢复。

---

## v1.18.3 · build60 —— 通知栏三个控件+ 点通知跳歌词页

### 背景与问题

用户反馈三件事：点通知栏要跳**歌词页**（不是「打开 App」）、
通知栏缺一个桌面歌词锁定开关、以及**关掉通知栏歌词后整条通知消失**。

第三条是真正的设计缺陷。v1.18.2 为了修「后台歌词僵死」引入了前台服务，
`NotifyLyrics.cancel()` 被改成「改成占位内容而非移除」，
于是「关掉通知栏歌词」的实际表现变成了：

> 通知还在，但只剩一句「通知栏歌词已关闭」，**没有歌名、没有歌手、没有按钮**。

也就是说这个开关实际管的不是「显不显示歌词」，而是「关掉整个通知栏遥控器」——
与用户预期完全相反。用户常常就是想要遥控器，只是不想歌词占屏。

### 修法

**1. 通知恒在，只换标题。** `collect` 里三条分支合并成两种「形态」：

| 形态 | 触发条件 | 标题 |
| --- | --- | --- |
| 歌词形态 | 歌词开着且有内容 | 当前这句歌词 |
| 歌名形态 | 歌词关着 / 暂停无歌 / 歌词取不到 | 歌名 - 歌手 |

两形态共用 [baseBuilder]（含 contentIntent）与 [addOverlayActions]（三个按钮），
**唯一差别就是标题**。`cancel()` 因此只在 `detach()` 与服务未运行时才被调用。

**2. 点通知跳歌词页。** 加 `setContentIntent` →
`MainActivity` + `EXTRA_GOTO_LYRICS`。

关键坑：`launchMode="singleTop"` 意味着 App 已在后台时走 **`onNewIntent`**
而不是 `onCreate`。只在 `onCreate` 读 intent 的话，第二次及以后点通知全无效 ——
而且 `setIntent(intent)` 不能省，否则 Activity 重建后读回旧值。

跳转时调 `LyricEngine.refresh(force = true)`：onResume 里那个
`retryIfUnresolved()` 用的是 `force=false`（走负缓存），对「熄屏自动补取」正确，
但对「用户主动点进来」不对，他要的是立刻看到歌词。

**3. 第三个按钮：锁定/解锁。** 新增 `ACTION_TOGGLE_LOCK`。

requestCode 用了 1005/1006 —— `PendingIntent` 靠 `(requestCode, action)`
判定是否同一个，`FLAG_UPDATE_CURRENT` 会**就地替换** Extras，
复用同一组码会让几个按钮互相覆盖（v1.8.1 已踩过一次）。
点通知的 contentIntent 用 `REQUEST_CONTENT = 2000`，与广播区间隔开。

### 踩坑

**跨形态去重键。** 新增 `lastTrackOnlyText`，且两种形态**互斥清零**：
`post` 里清 `lastTrackOnlyText`，`postTrackOnly` 里清 `lastText`。
否则「歌词文本恰好等于歌名」时，形态切换那次通知会被误判成「没变」而漏发。

**`private companion object` 不能与裸const 共存。** Kotlin 一个类只能有一个
companion object，所以 `REQUEST_CONTENT` 写成普通 `private const val`。

**Edit 工具写CRLF。** `OverlayActionReceiver.kt` 改完后 125 行变 CRLF，
git diff 会把34 行改动显示成整文件重写。已在提交前批量转回 LF。

**heredoc 里的中文可能损坏。** 用 `python - <<'PYEOF'` 写 CHANGELOG 时，
`锁定之后` 的「定」被写成了两个损坏字节（`\ufffd\ufffd`）。
写完必须 `w.count('\ufffd')` 复查一遍 —— 字节体检只看 CRLF/NUL，
查不出这种 UTF-8 层面的损坏。

### 已知行为

- 关掉「通知栏歌词」后，通知仍占一条（前台服务需要它），
  显示「歌名 - 歌手」，副标题为「通知栏歌词已关闭」。
- 用户在系统设置里手动清掉这条通知 = 停掉前台服务（v1.18.2 起就有）。

---

## v1.18.4 · build61 —— 真正的根因：协程静默死亡

### 为什么 v1.18.2 没修好

v1.18.2 的判断是「App 退到后台被系统冻结」，方向错了。
前台服务确实保住了进程，但**进程活着不等于协程活着**。

`PlaybackMonitor.startTicker` 的循环体里跑着
`MediaSessionWatcher.best()` → `MediaController.getMetadata()`，
这是**跨进程 Binder 调用**。播放器进程被系统回收时，
这次调用抛 `DeadObjectException`。

而那个 `while` 循环 **没有任何 try**。异常穿透循环 → 协程终止。

### 关键：协程死亡是**静默**的

不崩溃、不打日志、不通知任何人。只是从那一刻起
`positionMs` 与 `track` 永远不再变化。

子协程挂在 `AppScope`（SupervisorJob）下，死了父协程**不会**重新拉起它。
所以**一次异常 = 永久失效**，直到进程重启。

### 为什么被误导

症状与「进程被冻结」**完全一致**：歌词停住、切歌无反应、打开 App 就恢复。

而「打开 App 就恢复」这条**对两种根因都成立**，因此根本无法区分：

| 根因 | 为什么打开 App 会好 |
| --- | --- |
| 进程被冻结 | 解冻了进程 |
| 协程已死 | `MainActivity.onResume` 手动调了一次 `PlaybackMonitor.update()` |

v1.18.2 就是被这张表的第二行骗了。

⇒ **教训：判据必须能区分候选根因，否则就是在盲猜。**
这就是v1.18.4 加健康面板的动机——把「协程是否活着」变成可观测量。

### 修法

1. **异常防护**：`runCatching { update(mode) }` 包住单轮。
   单次 Binder 失败不再致命，下一轮继续。
   同时把异常摘要记进 `lastError` 供诊断。
2. **换代退出**：`_tickerGate` 引用比对代替 `cancel()`。
   旧循环下一次醒来时发现令牌已换就主动退出 ——
   比 cancel 稳，因为 cancel 会在任意挂起点抛异常。
3. **看门狗**：前台服务每 3 秒查一次心跳，
   停滞超 5 秒就`ensureStarted()` + `restartTicker()`。

心跳阈值取 5 秒的依据：空闲档轮询间隔 1000ms，
连续 5 轮没动才判死，排除偶发调度延迟；最坏恢复时间 5 秒。

### 新增文件

`ui/screen/HealthPanel.kt` —— 歌词源页顶部的健康面板。
每秒刷新，显示轮询状态 / 前台服务 / 会话抓取 / 重启次数 / 最近异常。

面板里有一个易踩的 Compose 细节：
**每秒 +1 的 State 必须在组合期被读一次**，否则没有订阅者、
重组不发生，年龄会永远停在打开面板那一秒。

### 诊断面板怎么用

---

## v1.18.5 build62：后台流水线挂在主线程上（第三次修这个问题）

### 用户报的症状（关键）

> 通知栏歌词会放当前这一句，然后再切换到下一句，然后就不切换，
> 一直停留那一句，即使后面音乐软件切换了歌曲，它也不会变动。
> 重新打开软件，进入到软件内部的**任意**页面，
> 或者从通知栏打开桌面歌词，通知栏开始正常滚动更新了。

前两次的结论都被这两条信息推翻了。

### 根因：主线程消息队列在后台无可见窗口时被限制处理时机

**「先切一句再卡住」**说明数据流**开始是工作的**——
积压的消息被处理掉一两条，之后队列不再被处理。

**「任意**页面都恢复」说明与歌词页特有逻辑无关——
只要出现任何可见界面，进程可见性提升，队列就恢复。

而后台流水线的三个协程有两个跑在 `AppScope.main`
（`Dispatchers.Main.immediate`）上：

| 环节 | 原线程 |
| --- | --- |
| `PlaybackMonitor` 播放轮询 | `Dispatchers.IO`（内层）|
| `LyricEngine` 歌词行下标计算 | **`Dispatchers.Main`** |
| `NotifyLyrics` 通知组装 | **`Dispatchers.Main`** |
| `LyricsForegroundService` 看门狗 | **`Dispatchers.Main`** |

### 为什么 v1.18.4 的看门狗 完全无效

**自愈机制与被自愈对象在同一根线程上。**

v1.18.4 加了看门狗（每 3 秒查心跳、停滞就重启），逻辑一行没错，
但它跑在 `AppScope.main` 上。主线程被限制时，看门狗自己也没被执行。

⇒ **不是判定逻辑写错了，是它一次都没跑起来。**
这是本项目至今最值得记住的一条教训。

### 改动清单

1. `LyricEngine` 下标协程 → `Dispatchers.Default`
   （纯计算无阻塞；不用 IO，避免占用取词请求的线程池）
2. `NotifyLyrics` 通知组装 collect → `AppScope.io`
3. 前台服务看门狗 → `AppScope.io`
4. `PlaybackMonitor` 档位 collect → 随调用方改`AppScope.io`
   （原先外层 collect 在主线程、内层 `launch(Dispatchers.IO)`，
   看似分层合理，实际档位变化时仍依赖主线程）
5. `lyricPosition`：`mutableLongStateOf` → `@Volatile Long`
6. 看门狗新增第② 级检查，判定方式从 `indexRunning` 改为**心跳停滞**
7. 诊断面板扩到三级（新增「③ 通知渲染」）
8. `LyricEngine.start()` 拆成 `startFetchPipeline` + `startIndexLoop`

`OverlayController` **保持主线程**——它操作 `WindowManager`，必须如此。

### 顺带修掉的一个协程泄漏

早期版本让「重启下标协程」直接调 `start()`，
于是每次自愈都会**额外挂一条取词协程**。
取词要发网络请求 ⇒ 看门狗每救一次火就多泄漏一个协程。
拆成两条独立入口后，重启只重建下标协程。

### `lyricPosition` 为什么从 Compose State 改成 volatile

它的两个消费点（`OverlayContent.kt`、`HomeScreen.kt`）都是
`remember { { LyricEngine.lyricPositionSample() } }` 的**lambda 形式**，
**不订阅 State**，只在逐帧动画里按需读一次。

既然没有订阅者，Compose 快照就是纯开销；
更要紧的是 **后台线程写 Compose 快照并不安全**。

### 诊断面板：每级都要有自己的心跳

v1.18.4 的面板只观测第 ① 级，
于是「第 ① 正常、第 ② 已停」显示为**一片正常**——
比没有面板更误导，因为它给了虚假的安心感。

| 显示 | 含义 |
| --- | --- |
| ① 播放进度「已停止」 | 播放轮询死了 |
| ② 歌词行下标「已停止」 | 下标计算停了 |
| ③ 通知渲染「已停止」 | 通知层停了，不在数据流 |
| 任一级「最近异常」有内容 | 直接写明被什么打断 |

### 通用教训（勿回退）

  - **后台流水线一律不要放主线程**。哪怕「只是读几个 State」——
    后台可见性变化时它们随时可能停摆，
    且症状与协程抛异常**完全一样**，极易误判方向。
  - **自愈机制必须与被自愈对象在不同线程上。**
  - **判据要能区分候选根因。**「打开 App 就恢复」同时符合
    「进程被冻结」「协程已死」「主线程被节流」三者，区分力为零。
  - **重启一个协程不要连带重启整条链路**（见上面的协程泄漏）。

本项目为此还建了技能 `silent-background-failure`，
以及本文件里的 `pure-logic-diff-test` 都不适用于这类问题——
纯逻辑差分测试对「代码压根没被执行」天然无效，会全绿通过。

---

## v1.18.6 build63：停止猜测，改为取证（探针版）

### 这一版没有修复，只有诊断

**前三次修复全部落空**，且是同一个错误重复了三次：

| 版本 | 我判断的根因 | 结果 |
| --- | --- | --- |
| v1.18.2 | 进程被冻结 | 错 |
| v1.18.4 | 协程静默死亡 | 错 |
| v1.18.5 | 主线程被节流 | 错 |

三次错在同一个地方：**每一轮都在验证「这段代码有没有写错」**。
用户这次给出的线索把问题的性质整个变了——

> **在前几天以前的版本的通知栏歌词就不会这样子出这个问题。**

这不是「新 bug」，是**回归（regression）**。回归意味着
**这段代码本来就是对的，是别的东西变了**。
于是继续在代码里找错的推理方向，从第一秒起就是错的。

### 教训：用户说「以前没有」时，先怀疑自己的方向

这类线索出现得比想象中晚——因为它不是症状描述，
而是**关于历史的事实陈述**，容易被当成抱怨的附带说明略过。

判断一个症状描述是「新 bug」还是「回归」的信号：

  - 「最近变差了」「之前好好的」→ 回归，直接上 `git bisect`
  - 描述了具体行为、时机、边界 → 当新 bug 处理

代价是三轮无效发版。**回归 bug 的第一反应应该是查历史，不是查代码。**

### 埋点：Trace.kt 的三条设计取舍

| 取舍 | 选择 | 原因 |
| --- | --- | --- |
| 写Logcat 还是写文件 | **写文件** | bug 恰好发生在「用户切到别的 App」时，那正是 Logcat 被冲掉的时候 |
| 记录每一轮还是只记变化 | **只记变化** | 100ms 一轮写 4000 行，什么都看不清 |
| 有无「距上一条间隔」 | **有** | 停摆不用推理，间隔拉长一眼可见 |
| 缓冲方式 | **4000 行环形** | 探针本身不能变成新 bug |

### 五路埋点各自回答什么

| tag | 回答 |
| --- | --- |
| `ticker` | 进度轮询协程还活着吗 |
| `upd` | `best()` 拿到会话了，还是走了 FALLBACK |
| `idx` | 歌词行下标还在推进吗 |
| `ncollect` / `npost` | 通知层收到帧吗，是真发了还是被去重挡掉 |
| `lifecycle` | onResume / onPause / onStop 的确切时刻 |
| `service` / `watchdog` | 前台服务生死，看门狗还在转吗 |

**`ncollect` 与 `npost` 必须分开**：v1.18.5 的去重逻辑
（文本未变 + 开关未变就跳过）本来是正确优化，
但它会把「收到帧但故意不更新」和「没收到帧」显示成同一个结果。
不分开的探针会给出误导性的绿灯。

### 头号嫌疑：controllers 被清空

`MediaSessionWatcher.refresh()` 在 `getActiveSessions()` 返回空时会
**清空 controllers**。一旦这一步被误触发：

```
controllers 被清空 → best() 返回 null → update() 走 FALLBACK
→ 拿不到真实播放进度 → 歌词永远停在同一句 → 连切歌都不变
```

这条链与症状**完全吻合**，所以单独加了
`hasAnySession()` / `describeSessions()` 两个方法专门盯它。
但**没有提前改它**——探针的意义正是先确认，而不是先猜。

### 导出入口

排查页新增一行：实时行数 + 刷新 / 清空 / 导出。
走系统分享（`ACTION_SEND`）而不是写 Downloads，
因为不需要存储权限，用户也能顺手贴出来。

写盘读盘用 `remember(readKey)` 缓存而非每次重组都读——
最多 4000 行，重组时读盘没道理；但清空后必须能看到新行数，
所以给一个显式的重读开关。

### 通用教训（补充上一节的「勿回退」清单）

  - **用户描述里夹带的历史线索，权重不低于症状本身。**
    「前几天以前没这问题」比「切歌也不变」信息量更大。
  - **探针要能区分「被去重挡掉」和「压根没收到」。**
    否则会造出一个虚假的绿灯，比没有探针更糟。
  - **怀疑代码写错之前，先花两分钟查一下git 历史。**

---

## v1.18.7 build64：删掉通知栏歌词，开关搬进悬浮窗

### 决策：功能被删，而不是继续修

「切到别的 App 后通知栏歌词停住」这个 bug，从 v1.14 前后开始，
为它连发 v1.18.2 / 1.18.4 / 1.18.5 三版修复，三次判断全错，
v1.18.6 又埋了一整版探针仍未定位。

用户的最终选择是**把这个功能删掉**。于是问题从「修不好」变成「不存在」。

**这不是技术上的最优解**——如果那个 bug 将来影响了别的功能，
根因还在那里。但对用户来说功能本身没有不可替代的价值，
继续为一个次要功能消耗发版是更大的浪费。

### 删了什么

  - 通知栏的歌词渲染（`NotifyLyrics.post` 整个方法）
  - 设置页的「通知栏歌词」开关
  - `Settings.notificationEnabled` 与持久化项 `notify`
  - 两个广播 action（`TOGGLE_TRANSPARENT_BG` / `TOGGLE_LOCK`）
  - 两个去重键（`lastText` / `lastTrackOnlyText`）与 `sameSwitches`

### 没删什么（以及为什么）

**通知本身必须保留。** 它是 `LyricsForegroundService` 的前台身份载体：
撤掉 → 服务失去前台通知 → 进程被回收 → **桌面歌词也一起停**。
一个次要功能的删除，会连带砍掉主要功能的保活依托。

同理，`jobRunning`（诊断面板第三级）也保留：
它观测的已经不是歌词，而是「通知是否在更新」，
而这件事直接决定前台服务能不能保住。

### 开关搬进悬浮窗：为什么必须新开一个窗口

用户要求把「透明」与「锁定」两个开关从通知栏移进悬浮窗。
迁移本身简单，但**锁定这个开关有个硬约束**：

锁定是通过 `WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE` 实现的，
而它**整窗生效**——Android 没有「窗口内某区域可点、其余区域穿透」的能力。
所以主窗一旦锁定，标题行里的「已锁」按钮就点不到了。

以前解锁入口放通知栏，正是被这一点逼的。
现在（**v1.18.8 当时**）通知栏只剩一个按钮，于是必须**另开一个独立小窗**：
右上角、`WRAP_CONTENT`、一个两字的「解锁」。

| 窗口 | 宽度 | 锁定时是否可点 |
| --- | --- | --- |
| 主窗 | MATCH_PARENT | **否**（NOT_TOUCHABLE） |
| 解锁小窗 | WRAP_CONTENT | 是（不带该 flag） |

> **⚠️ 后续变化（读者注意）**：v1.18.8 之后，用户要求"锁定时屏幕上除歌词外什么都不要出现"，
> 于是上面的「解锁小窗」已被删除（见 `OverlayWindow` 的类注释）。
> 通知栏也重新出现了第二个按钮 —— **锁定/解锁**（v1.19.46）。
> 所以本节描述的"一个按钮 + 独立解锁小窗"是 v1.18.8 的**历史状态**，不是现状。

两者共用同一个 `OverlayLifecycleOwner`（一个宿主可挂多个 ComposeView）。

### 共享数据源，所以不可能「冲突」

两个开关在悬浮窗和设置页读写的是**同一份** `SettingsStore` 数据，
不存在两套状态。所以用户担心的「不要与设置页冲突」在结构上不会发生。

### `hide()` 里的顺序坑

两个窗口共用生命周期宿主，所以 `hide()` 必须是：

```
先摘解锁小窗 → 再摘主窗 → 最后 lifecycleOwner.onDestroy()
```

`onDestroy()` 会把宿主生命周期推到底。
若主窗先销毁而小窗还挂在 `WindowManager` 上，
小窗的下一帧就会撞 `Cannot access a disposed compose view`。

###顺带的性能优化

通知的 collect 原本订阅 `LyricEngine.state`，而 `State` 里带着
`lyric / attempts / message` —— 歌词每换一行整个 State 就不同，
combine 随之发射。改成 `state.map { it.track }` 后，
唤醒源只剩「换歌」与「悬浮窗开关变化」。

每首歌的 `notify()` 次数从数十次降到 1~2 次。

⚠️ 这也解释了为什么这个 bug **难查**：症状是「通知不更新」，
而 `ncollect` 每秒被唤醒十几次却次次都被去重挡掉——
日志里全是「收到帧」，看起来完全正常。

### 自查脚本补了一条规则

本次改写踩到：`combine(A, B) { a, b -> Pair(a, b) }` 产出 2 元，
下游却写 `collect { (state, playing, settings) -> }` 解构 3 个。
编译期必然报错，但项目原有的检查没抓到——

`check_map_destructuring` 只管 `map` / `let`，不管 `collect`，
也不比对元数。已新增 `check_collect_destructuring`。

⚠️ 脚本在**仓库外的父目录**（`D:/WorkBuddy/Auto Lyrics/scripts/`），
不受版本控制。新增规则不会随仓库分发。

### 教训

  - **功能删掉前，先查清它承担了哪些隐式职责。**
    通知看起来只是「显示歌词」，实际还背着前台服务保活与遥控器两项。
    删之前必须顺着 `NOTIFICATION_ID` 查一遍引用。
  - **「减少按钮」类需求会连带触发架构改动。**
    三个按钮减到一个，意味着另外两个要自己解决「锁定后点不到」的问题，
    而这个问题的解法（独立窗口）在原需求里完全看不出来。

---

## v1.18.8 build65：开关放错层级导致永久不可达

### 病灶：开关被放进了「可能整体不渲染」的容器

v1.18.7 把「透明」「锁定」从通知栏搬进悬浮窗，放在**标题行**。
而标题行的渲染条件是 `if (!transparent)`。于是：

```
开启桌面歌词 → 标题行渲染 → 用户点「透明」→ 标题行整个消失
            → 「透明」「锁定」两个开关一起没了
            → 窗口在透明模式下彻底失控，且无法自救
```

用户原话：「当打开桌面歌词并且点击透明后，
锁定那两个字的按钮看不见也点击不了」。

### 修法与那条通用规律

挪到**工具栏**。工具栏的渲染条件是 `if (!locked)`，与 `transparent` 无关
（透明时只是 `barBg` 变成 `Color.Transparent`）。

> **通用规律：开关类控件必须放在「永远渲染」的那一层。**

这类 bug 的特征是**单向不可逆**：一旦触发就再也回不来，
且用户没有任何自救手段。

⇒ 审 UI 时，对每个开关反问一句：
**「它所在的容器，在哪些状态下不渲染？那些状态下用户怎么回来？」**

### 解锁小窗被撤销

v1.18.7 加过一个「解锁小窗」（屏幕右上角两字的「解锁」按钮），
本版按用户要求删掉 —— 理由是它本身就是用户不要的那类东西：
「锁定时其他什么按钮都不要显示」。

解锁入口因此只剩设置页一处，副标题已写明「解锁需回到此页面」。

### 锁定时的布局收尾

上下padding 从 8dp 归零。那 8dp 是给标题行与工具栏腾的位置，
两者隐藏后就变成一截空隙，让歌词显得比窗口中心略低—— 看着像没对齐。

⚠️ 这类「容器隐藏但留白保留」的副作用不会报错、也不会崩，
只是看起来不对。改布局时凡是条件性隐藏某块内容，
要连带检查它占用的间距是否也该归零。

## v1.18.9 build66：屏蔽源打断后悬浮窗不回来

### 现象与判据

用户报告：「被另一个**已设置屏蔽**的音乐源打断后再恢复播放，
桌面歌词不会出现，切下一首也不会出现；
但被**未设置屏蔽**的源打断后再恢复播放，桌面歌词就会出现。」

这个对照本身就把范围缩到了极小——**两条路径只差一个变量**：
`MediaSessionWatcher.best()` 会用 `it.pkg !in blocked` 过滤掉屏蔽源。
凡是被屏蔽功能影响的判断，都必须逐条复核。

### 根因

`OverlayController.attach()` 的判定协程挂在 `AppScope.main` 上，
是全项目**最后一个**还留在主线程的后台流水线
（v1.18.5 把播放轮询、取词、下标都搬去了IO，唯独漏了它）。

| 打断源 | `best()` 选谁 | `isPlaying` | 窗口 |
| --- | --- | --- | --- |
| 未屏蔽 | 切到新源（有播放态） | 始终 true | 从不隐藏 |
| 已屏蔽 | 过滤掉，仍是原会话（已暂停） | **翻 false** | **被隐藏** |

```
屏蔽源打断 → isPlaying 翻 false → autoHideOnPause 触发 → 窗口 hide()
          → 进程无任何可见窗口
          → Android 限制主线程消息队列的处理时机
          → 恢复播放后 isPlaying 已翻回 true（IO 线程上），
            但负责重新 show() 的协程自己正等着被调度
          → 窗口再也挂不回屏幕
```

⇒ **屏蔽功能本身是好的**，它是触发条件而不是原因。
这与 v1.18.5 那条教训同源：后台流水线挂主线程上，
症状与「协程静默死亡」完全相同，但代码一行没错，只是没被调度。

### 决定性证据：「切下一首也没用」

歌词数据侧（取词、下标、`positionMs`）全都在 IO 上好好跑着，
缺的只是一次 `show()`。切歌只改数据、不碰窗口，所以毫无帮助。

⇒ 「切歌无效」把问题从**数据层**排除了，指向**窗口层**。
以后遇到同类现象，先用「某个操作是否触及出问题的那一层」来分类，
能省掉大量猜测。

### 修法

判定协程搬到 `AppScope.io`；窗口的 `addView`/`removeView`/`updateViewLayout`
经`withContext(Dispatchers.Main)` 执行—— WindowManager 必须在主线程操作，
这条既有约束未变。

新增 `applyOnMain()`：已经在主线程就直接执行，否则 `withContext`切过去。
**收窄临界区**是刻意的—— `MediaSessionWatcher` 约定的「Binder 不进锁」
防的是持锁等 IPC 占住主线程，而这里正是要主动切主线程做窗口操作，
且不持有自己的锁，两者不冲突。

「暂停时自动隐藏」的行为**保持不变**（v1.18.1 的有意设计），
本次只修「恢复了却不回来」这个真 bug。

⇒ 教训：**v1.18.5 搬线程时用grep 找的是 `AppScope.main`，
而当时的清单是手写的、凭记忆列的。**
后台流水线搬离主线程这件事，必须靠工具确认覆盖完整
（`grep -rn "AppScope.main" app/src/main/java/`），
不能靠「我记得还有哪里没搬」。

## v1.18.10 build67：正式版移除探针与健康面板

### 起因

用户反馈（截图）：「这个页面没有删干净啊，我现在不需要什么探针日志了，
在正式发布的版本里」—— 「歌词源」页顶部仍有
「后台链路健康」面板与「探针日志：172167 行 / 刷新 / 清空 / 导出」。

### 为什么该删

这套东西是 v1.18.4~v1.18.6 为排查「通知栏歌词后台停住」临时加的。
**那个功能已按用户要求在 v1.18.7 删除**，诊断界面随之失去意义。
一个已经不存在的功能的排查工具，没有理由继续留在正式版里。

⇒ 教训：**诊断设施的生命周期应绑定在被诊断的功能上。**
功能下线时若不连带清理诊断代码，它就会变成没人认领的残留 ——
用户看到「172167 行」这种数字只会困惑（那是他自己的播放历史）。

### 删除清单

| 位置 | 删了什么 |
| --- | --- |
| `util/Trace.kt` | 整个文件（环形缓冲 + 文件写入） |
| `ui/screen/HealthPanel.kt` | 整个文件 |
| `DebugScreen.kt` | `HealthPanel()` / `TraceExportRow()` 两块 UI + 4 个既有未使用 import |
| 5 个文件 | 全部 11 处 `Trace.*` 埋点 |
| `MediaSessionWatcher.kt` | `hasAnySession()` / `describeSessions()`（仅供探针用，删后无调用方） |
| `MainActivity.kt` | `onPause` / `onStop` 空壳重写（删埋点后只剩 `super`） |

### ⚠️ 心跳与看门狗逻辑全部保留

`indexHeartbeatAt` / `indexRunning` / `lastHeartbeatAt` /
`tickerRunning` / `restartCount`，以及 `LyricsForegroundService`
里的看门狗协程 —— **一个都没动**。

因为它们是**自愈机制**的一部分：看门狗检测到心跳停滞就重启循环，
这个能力与「有没有面板给人看」无关。
**删掉展示 ≠ 删掉自愈。**

⇒ 这是本项目第三次出现「诊断 UI 与自愈逻辑同名同源」的情况
（`jobRunning` 之于通知、`indexRunning` 之于下标）。
删诊断代码时必须逐个确认**哪些是被观测的、哪些是执行观测的**。

### 遗留清理

`MainActivity` 的 `onPause` / `onStop` 在删掉埋点后只剩 `super` 调用。
虽然合法，但属于删除留下的空壳 ⇒ 一并移除
（Activity 默认实现就是调 super，不需要空壳重写）。

⇒ 顺带清掉 `DebugScreen.kt` 里 4 个**既有**未使用 import
（`Button` / `Card` / `CardDefaults` / `OutlinedButton`）——
经`git show HEAD` 比对确认是历史遗留、非本次删除所致，
既然碰到了就一起清掉。

### 「歌词源」页功能完整保留

手动搜索、候选打分、来源锁定、「已锁定来源」清除按钮全部不变，
只是不再显示那两块诊断信息。

### README 同步

原「后台链路健康面板」与「探针日志（v1.18.6）」两整节已删除，
改写为「后台自愈（无需手动干预）」——
保留三级流水线的解释与版本沿革，但去掉「请务必先看面板再判断」
这类操作指引（面板已不存在），并明确告知自愈是自动的、不需要用户操作。
目录树里的 `util/Trace.kt` 条目也已删除。

---

## v1.18.11 · build68 —— 开源许可页面补齐漏标

用户提问：「所有用了的开源项目都标在开源许可页面上去了吗，有没有漏标的」。
逐条比对 `app/build.gradle.kts` 的 `dependencies` 与 `OssLicenses.kt`
的清单后，确认确有遗漏，且不止一处。

### 漏标的四项

| 项 | 性质 | 此前状态 |
| --- | --- | --- |
| lx-music-desktop / ESLyric / QQMusicApi | **合规风险最高** | 只在源码头部注释与 README 致谢表 |
| `androidx.palette` | 直接依赖 | 完全未收录 |
| AndroidX Core KTX / Lifecycle / Activity / SavedState | 直接依赖 | 按「内部模块」一概未列 |
| Jetpack Compose / Compose Material 3 | 真正在用的界面基础 | 未收录（见下） |

**三个参考项目是最要紧的一条。** 其中两个是 GPL-3.0，
而 GPL-3.0 §5(d) 要求「以合理方式标注作品的版权，并保留版权声明」——
只写在源码注释里，对最终用户不构成署名。
本项目选 GPL-3.0 发布正是为了避免「声明 Apache 却因GPL 参考产生
衍生冲突」，署名环节反倒缺了，属于自相矛盾。

### 一处比漏标更糟的：把依赖说错了

清单里「Compose Multiplatform」原本写着
「本项目全部界面基于它构建」，但事实是：

- 界面基于 **`androidx.compose`**（BOM 2024.10.01 → ui 1.7.5 /
  material3 1.3.1）构建
- **`org.jetbrains.compose` 从未直接声明**，是 SaltUI 传递带入的

即：真正在用的 Jetpack Compose 没列，反而列了个顺带引入的
JetBrains 版，还把它说成了界面基础。
⇒ **署名不只是列全，还要列对** —— 列错的条目比不列更误导。

### 排查方法

本机没有 JDK（`java` 不在 PATH、`JAVA_HOME` 为空、只有 Android SDK
没有 JBR），跑不了 `./gradlew :app:dependencies`。
改用 Google 官方 BOM 映射页确认 `compose-bom:2024.10.01` 的解析结果
（ui 1.7.5 / material3 1.3.1），与 `build.gradle.kts:134` 注释里
「和本项目的 1.7.5 同一时代」互相印证。

⇒ BOM 管理的依赖，实际版本不在 `dependencies` 里显式出现。
这类条目必须查映射表，否则版本号只能靠猜。

### 改动

- `OssLib.version` 改为**可空**：参考项目没有「本项目用的版本」
  这回事，列版本号反而误导
- `OssRow` 对 null 版本**不占位也不留空 Spacer** ——
  否则右侧会多出一段空白，看起来像版本号被漏掉了
- 许可页新增「歌词解析流程参考了以下开源项目」分组
- 底部提示语原写「多为 Apache License 2.0 与 MIT」，
  把 GPL-3.0 归进了 Apache/MIT，改为逐条如实说明
- 「关于」页副标题计数改为「依赖 + 参考」总数
- `debugImplementation` 的 `ui-tooling` **不列** ——
  它只进调试包，发布出去的 APK 里不存在，署它名属于虚假声明

---

## v1.18.12 · build69 —— 流动背景「慢到等同于静止」

用户反馈「我怎么觉得我的背景不会流动了」。
按回归排查，逐一排除设置项 / `visible` / Android 版本，**都不是**。

### ⭐ 定位方法：数值复刻 + 客观阈值

没有安卓设备、也没有 JDK，**无法实测**。
改用纯 Python 复刻 `fluid_bg.agsl` 的完整渲染管线
（`scripts/fluid_probe.py`，无第三方依赖），逐帧算相邻画面平均差。

关键前提是**先确定「人眼可辨阈值」**：同一片大色域上约需
**1.0~1.5 / 255** 的变化才能被察觉。有了这个数，
「动得慢不慢」才从主观感受变成可计算的量。

实测旧系数（0.05）：

| 间隔 | 画面差 | 判定 |
| --- | --- | --- |
| 1 帧 | 0.011 / 255 | 不可见 |
| 1 秒 | 0.542 / 255 | **低于阈值** |
| 3 秒 | 1.437 / 255 | 勉强 |

⇒ 动画一直在跑，只是要盯满 3 秒才刚能察觉 ⇒ 观感等同静态。

### 改法：域偏移改为圆轨道

`float2(cos(ang), sin(ang)) * 0.9`，`ang = 2π * iTime / 60`。
实测（1/3/10 秒）：1.81 / 4.71 / 4.54，全部越阈值且不过冲。

半径不宜更大：R≥1.1 时 10 秒档反而回落（图案绕回相似位置），
观感会出现「动一阵又停一阵」的呼吸感。

### 走过的两条弯路（都写进 shader 注释了）

**① 「把系数取整数倍就无缝」—— 错。**
`gnoise` 的格点梯度来自 `hash21(整数坐标)`，是伪随机分布，
**不存在整数域周期**。实测平移 1/2/3/4/12 格，fbm 值全都不同。
我一度用 0.20 / -0.18333（60 秒恰好 12 / 11 整数格），
测出回绕仍有 5.7/255，才发现前提是假的。

**② 「第二路用黄金比 1.618 错开」—— 也错。**
`1.618 × 2π` 不是 `2π` 的整数倍，第二条轨道在回绕点偏到
(-1.48, -1.35)，**不回原点**，回绕差从 0 跳到 2.9/255。
必须取整数倍（现用 2 = 反向同速）。

**③ 度量本身也错过一次。**
一开始测「t=59.99 与 t=0 的差」当跳变——
但 59.99 与 0 本来就差一整秒的正常运动，那个数是**速度**不是跳变。
正确度量是极限连续性：`t=59.99999` vs `t=0`。

### 顺带修掉的既有缺陷

`FLUID_PERIOD=60s` 处 `iTime` 归零 ⇒ 每 60 秒整屏图案瞬换一次，
幅度 5.8/255，是「1 秒正常变化」的 10 倍。
与「太慢」完全独立的缺陷，只是慢到从未被发现。
圆轨道天然无缝（`ang=2π` 时 cos/sin 精确回初值），实测回绕差 **0.0000/255**。

### 长期约定补充

**视觉类参数不要凭观感调，要先定阈值再算数。**
「背景太慢」「动画太弱」这类反馈，
主观描述（"好像不动了"）无法定位到具体数量级。
⇒ 先找一个客观可测的参照（人眼可辨阈值），
  再用纯逻辑复刻把主观问题翻译成数字。
  本项目已有先例：`pure-logic-diff-test` 用于等价性验证，
  这次是同一思路的延伸—— 用于**调参**而非验证。

⚠️ 复刻脚本放`scripts/fluid_probe.py`，在**仓库外的父目录**，
不受版本控制、不会推上去（同 `check_kotlin.py`）。


## v1.18.13 build70：插件歌词源接入（feat/plugin-runtime 合并）

本节记录这次从调研到落地的取舍。分支 `feat/plugin-runtime` 共 9 个提交，
`p1-build.yml` 每轮全绿，最后一轮 67+ 条单测 0 失败（ES 模块去壳与设置页另计）。

### 上游事实：文档与产物脱节

Lyrico-Plugins 的 README 与每个插件 manifest 的 `updateUrl` 都指向 `catalog.json`，
而 v0.1.0~v0.5.0 的 Release **从未发布过这个文件** —— 用户照文档粘贴订阅链接，
第一次就是 404。仓库里新脚本 `package-release.mjs` 确实会生成它（schemaVersion 1，
带 downloadUrl / sha256 / size），但发出来的却是旧脚本的 `release-manifest.json`
（只有 root + asset 文件名）。

⇒ `CatalogFetcher` 在同目录换文件名重试，并把**实际生效地址**记进订阅：
拼相对下载链接必须用生效地址，否则又拼回那个 404。

目录层还做了两件事：
- 订阅单独一份 SharedPreferences。`SettingsStore` 每次保存全量序列化，
  拖校准滑块能触发几十次，挂几 KB 目录缓存等于让拖滑块重写几十 KB JSON。
- 缓存存**原文**不存解析结果：规则改了老缓存仍能读，刷新失败还能显示上次列表。

### 引擎：Rhino 1.9.1，解释执行

P0 实测（CI 跑 JVM 测试，仓库快照 17 个插件）：

| 引擎 | 语法解析通过 |
| --- | --- |
| Rhino 1.7.15 / 1.8.0 | 12/17 |
| Rhino 1.9.1 | 15/17 |
| V8（≈上游 QuickJS） | 17/17 |

永久缺口是 Apple Music / Musixmatch 的 `const` 块级遮蔽（Rhino 至今不支持）。
国内 5 源（QQ / 酷我 / 汽水 / 酷狗 / 网易云）在 1.9.1 全部可解析。
P0.5 实测 `assembleDebug` 通过，debug 13.9MB → 15MB（+约 1.1MB），
D8 能打包，不引 native 库。

四条硬约束：
1. `setOptimizationLevel(-1)`：优化器生成 JVM 字节码再 defineClass，ART 跑不通。
2. 超时抛 `Error` 不抛 `Exception`：Rhino 内部大量 `catch(Exception)` 会吞成普通脚本错误。
3. 中断靠 `ContextFactory.observeInstructionCount` + `ThreadLocal` 截止时间，
   因为多个插件可能同时在不同 IO 线程上跑。
4. 沙箱两层：`initSafeStandardObjects()` + `ClassShutter` 全拒；只做一层都有绕过手法。

每次调用重建 Context 与作用域，不复用编译结果：复用要么加每插件一把锁（并发搜索串行化），
要么踩 Rhino 跨线程状态（症状是「偶尔少几行歌词」，最难查的那类）。
而一次 search 是百毫秒级网络往返，脚本解析才几十毫秒，不值当。

ES 模块插件（上游 QQ 0.6.0 起 `scriptType: module`）走去壳拼接：
只接受相对路径静态 import、只有命名 import/export、跨文件顶层声明不重名；
不满足就报错，**绝不硬拼** —— 硬拼的结果是「能解析但语义变了」，
真机表现为「歌词少两行」，从现象追不回 import 语义。

### 歌词载荷：绕回 YRC 文本，核心零改动

插件给结构化载荷 `[行起, 行止, 内容]`，内容是字符串或 `[字起, 字止, 文字]`。
本可直接构造 `Lyric`，但那要动 `FetchOutcome`、`LyricRepository` 两个取词分支、
以及磁盘缓存序列化 —— 缓存存的是**文本**，结构化结果没法落盘，
等于插件源天生没缓存。

项目已有 YRC 解析器，格式恰好是这个形状。写成 YRC 文本后，
解析 / 缓存 / 偏移 / 去重全部照旧，核心代码一行没改。

⚠️ 逐字时长**不能**写「结束-起始」。YRC 解析器从行首一路累加，
插件给的字之间有停顿，累加会把停顿吃掉、越往后越偏。
必须用「下一个字的起点减本字起点」，停顿并进本字的持续时间。
这条单独有往返测试钉住（真过一遍 YrcParser 比对）。

### 两个排查类教训

**Kotlin 块注释可嵌套。** `PluginInstaller.kt` 的 KDoc 画目录树时写了 `/lib/` 紧跟星号通配，
拼出「斜杠+星号」，词法器当成嵌套注释开始，整份文件后半段未闭合。
`check_kotlin.py` 当时只表现为「三个 import 都未被使用」—— 下游假象。
已给脚本加「块注释未闭合」显式检测并跳过该文件其余检查。

**Edit 工具反复把 Kotlin 文件写成 CRLF**（`app/build.gradle.kts`、`Http.kt` 各一次），
会让 git diff 把几行新增显示成整文件重写。每次提交前都要按 HEAD 字节比对，
不能只看 `git diff`。本机无 JDK，CI 是唯一编译验证途径；
`check_kotlin.py` 只查文本级问题，拦不住 API 签名错误，所以 Rhino 互操作
是先用 jar 字节码解析器（`D:/tmp_lyrico/jarpoke.py`）逐个核实签名后才写的。

### 真机验证的配套

feat 分支的 debug 包改用正式签名（debuggable 仍为 true），
这样能直接覆盖手机上已装的正式版，不必先卸载丢光设置和缓存。
`p1-build.yml` 上传 `autolyrics-debug` artifact 供真机验证。
build.yml 本来就同时产出 debug 与 release，debug 从来不是可发布产物。

### 遗留

#20「不兼容插件标红禁用」未做：Apple Music / Musixmatch 这类插件装得上，
启用后取词失败并自动回退到下一个源，不会崩溃，但设置页不会明确提示原因。


## v1.18.15 build72：常用歌词源随包分发

本节记这次把七个插件搬进 assets 的取舍。

### 为什么内置

插件原本只能从 GitHub Releases 下载，而国内网络下 Releases 经常连不上 ——
用户装了 App 却一个歌词源都没有。把常用源放进 assets，
首次启动直接装进 `filesDir/plugins`，之后它们就是**普通插件**，
走同一套启停、卸载、订阅更新逻辑，不是特殊的内置路径。

### 三条硬约束

1. **ZIP 文件名必须等于 manifest.id**。
   `BundledPlugins` 靠文件名判断「用户有没有卸载过这个内置插件」，
   文件名和 id 对不上，卸载标记就会写到错误的 id 上 ——
   症状是「卸载后重启又回来了」。单测里逐包校验了这一点。

2. **已装插件一律不动**。
   只要目录里有同 id 的插件，不管它来自订阅更新还是手动安装，
   都不用包里的旧版本覆盖 —— 否则用户升级过的版本会被静默降级。

3. **卸载必须留标记**。
   `markRemoved(id)` 写进独立 SharedPreferences。
   没有这一步，卸载 → 重启 → 又装回来，用户会以为卸载功能是坏的。
   页面底部提供「可恢复的内置插件」入口，清标记并重装。

### 默认启用的变化

此前插件一律默认关闭（用户 2026-10 拍板）。但这次用户同时要求
「移除内置源、全面用插件源」又要求「内置防断网」——
若内置插件仍默认关闭，新用户装完 App 一首歌都取不到。
所以**只有本次新装的内置插件**默认加入 `enabledSources`，
已存在的插件（可能是用户主动关掉的）一律不擅自打开。

### 包体

七个 ZIP 合计 1,765,235 字节（1.7MB），本身已压缩，放进 APK 几乎不能再压。
release 约 3.2 → 4.9MB，debug 约 15.6 → 17.3MB。

### 验证

`BundledPluginsTest` 三条 JVM 单测（不需要设备）：
七个包都能过 PluginInstaller、ZIP 名与 manifest.id 一致、
显示名不是 `@plugin.name` 占位符、单包不超过安装器上限。
这类打包错误 debug 编译完全看不出来，必须真走一遍安装链路。


## v1.18.16 build73：恢复内置源兜底（一次基于真机事实的回退）

### 发生了什么

v1.18.14 按「全面插件化」的要求把内置源全部下线。真机反馈是
**所有歌都显示「没找到歌词」**。

根因不是代码 bug，而是一个被掩盖的事实：用户此前能取到歌词，
一直是内置源在起作用。插件排在 `sourceOrder` 末尾，从没成功命中过 ——
CI 的单测只验证「脚本能解析、函数能调用、JSON 能往返」，
并不验证「真能从一个真实 API 取到歌词」。所以三条 CI 全绿，
真机一上线就暴露。

### 现在的顺序

插件在前、内置源兜底，两段各自按用户 order 排：

```
effectiveOrder = 插件(按order) + 内置源(按order)
```

order 里没有的（新装插件、或 v1.18.14 迁移时被清掉的内置 id）
补在各自段落末尾 —— 否则旧配置升上来会永久漏掉内置源。

设置页提示也改成「插件排在前面优先尝试；内置源排在后面兜底」。

### 教训

**「功能在列表里」不等于「功能实际跑通过」。**
插件接进回退链时只验证了契约与解析，没有一条端到端的真实取词验证。
以后再移除任何兜底路径前，必须先确认上层路径真的能独立工作 ——
最直接的办法就是把它单独启用、关掉兜底，真机跑一次。

### 关于页图标

旧代码用 `R.drawable.ic_launcher_foreground`（矢量图）且带 tint，
换成 `R.mipmap.ic_launcher_app` 后必须**去掉 tint**：
彩色 PNG 被 `onPrimaryContainer` 染色会变成单色剪影。


## v1.18.17 build74：移除插件系统，回到内置源（用户决策）

### 决定

用户原话：「我不想用链接订阅了，你直接把上游的歌词源写进本地，
不要插件了，我以后手动维护更新歌词源，就像之前添加插件前一样。」

### 做法

最干净的办法不是逐个删补丁，而是**整体恢复插件前的源码**：
从 v1.18.12（45fa475）恢复 6 个被插件改动过的文件：
`App.kt` / `LyricRepository.kt` / `SettingsStore.kt` /
`SettingsPages.kt` / `SettingsScreen.kt` / `Http.kt`。
这样不会留下一星半点的插件残留（开关、状态流、空列表判断都是最容易
漏的，而漏掉的症状全是「界面上有东西但点了没反应」）。

然后删除：
- `plugin/` 包全部 13 个源文件
- `app/src/test/` 全部 7 个插件单测
- `assets/bundled/` 七个插件 ZIP（1.7MB）
- `PluginPage.kt`、`ic_cat_plugin.xml`
- `p1-build.yml`（feat 分支专用 CI）
- gradle 里的 Rhino 依赖、junit / org.json 测试依赖、testOptions
- proguard-rules.pro 里的 `-dontwarn java.beans.**`

**保留**：用户要求换的新图标（`ic_launcher_app` 五档 mipmap、
AndroidManifest 与 AboutPage 的引用）、debug 包用正式签名
（真机覆盖安装不丢设置）。

### 为什么整体回退而不是留着插件只是隐藏入口

插件系统牵涉启动链、设置存储、回退链、签名规则、CI 五处。
只藏 UI 的话，这些代码仍在每次启动和每次取词时运行 ——
出问题时排查的人会先以为「插件都删了，不可能 related」。
物理删除最省事，也最符合「就像之前添加插件前一样」。

### 一个被问到的现象

用户问「为什么关掉所有歌词源还能取到歌词」。
答案：切歌先查本地缓存（命中 30 天），命中就不发网络请求。
关源只阻止新的联网取词，不清除已缓存歌词。这是既有设计，不是 bug。

### 体积

release 约 4.9 → 2.9MB，debug 约 17.3 → 14.6MB，回到 v1.18.12 水平。


## v1.18.18 build75：新增酷我与 QQ 内置源

### 调研纠正了规划里的两个错误假设

规划阶段以为「酷我明文 LRC 无需解密、QQ 的 QRC 解析器已存在可直接产出」。
实测上游代码与真实接口后发现：
- 酷我主通道 `newlyric.kuwo.cn` 是**加密的**（rid XOR+base64，响应
  deflate+base64+XOR+GB18030）；明文只在移动端接口 `m.kuwo.cn/.../songinfoandlrc`。
- QQ 的 `crypt=1&qrc=1` 返回的是 **3DES+zlib 加密**的 QRC，
  上游用一整套位运算 DES 表格解密；本项目的 `QrcParser` 只是解析器，
  并不产出 QRC，也不会解密。

⇒ 结论：两个源都走**明文整行 LRC**，明确放弃逐字。
用复杂度换逐字不划算，且接口一变就静默失效。

### 两个源的实际接口（本机 Python 实测通过）

- 酷我搜索：`search.kuwo.cn/r.s?all=...&pcjson=1`，取 `abslist` 的
  `DC_TARGETID` / `MUSICRID`（只留数字）。歌词：
  `m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=<id>`，
  取 `data.lrclist` 的 `time`（秒）+ `lineLyric`，拼成 `[mm:ss.xx]text`。
- QQ 搜索：`c.y.qq.com/soso/fcgi-bin/search_for_qq_cp`，可能是 JSONP
  包装，要截取首尾大括号。歌词：`shu6.y.qq.com/cgi-bin/musicu.fcg` POST
  `music.musichallSong.PlayLyricInfo/GetPlayLyricInfo`，
  **关键参数 `crypt=0&qrc=0&lrc_t=1`**，`data.lyric` 是 base64，
  解出来就是标准 LRC。

### 与现有模块的集成

- `LyricRepository.allSources` 注册两源，放在 Lrclib 之后（用户要求末尾兜底）。
- `SettingsStore.DEFAULT_ORDER` 追加 `kuwo` / `qq`。
- **`REMOVED_SOURCES` 必须清空**：里面有 v1.6.0 留下的 `"qq"`，
  不清的话老用户升级后新默认顺序里的 qq 会被迁移逻辑过滤掉 ——
  症状是「设置里根本没有这个源」，很难联想到几年前的移除记录。
- 不需要新 `RawFormat`、不需要动 `FMT_*` 缓存常量：
  两源都产出 LRC，复用 `LyricParser` 与既有缓存路径。

### 验证

`NewSourcesTest` 三条 JVM 单测**直接打真实公开接口**，
走完 search → fetch → 时间轴校验。这一轮吸取插件时代的教训：
不再满足于「JSON 能解析」，必须真取到歌词才算通过。


## v1.18.19 build76：酷我 / QQ 改为逐字

### 两条加密通道的实情

- **酷我**：`newlyric.kuwo.cn/newlyric.lrc`，参数是 `rid` 明文按 "yeelion"
  XOR 后 base64；响应是「`tp=content` 头 + CRLFCRLF + zlib」，
  解压后是 base64 文本，再解码、再 XOR、最后 GB18030。
  逐字格式 `[mm:ss.mmm]<p1,p2>字`，`<p1,p2>` 要按 `[kuwo:xxx]`（八进制）
  换算：`first=xxx/10, second=xxx%10`，起点 `p1+p2/(first*2)`，
  时长 `p1-p2/(second*2)`（都取绝对值）。
- **QQ**：`crypt=1&qrc=1` 返回 hex，**3DES + zlib**，解出 QRC XML。

### ⚠️ 为什么不能直接用 Java 的 DESede

QRC 的 3DES 用的是上游自定义实现，其第 2 个 S 盒里有一格与标准 DES 不同
（`[3,13,4,7,15,2,8,15,...]` 的第 23 项是 15，标准 DES 是 14）。
本机实测：用标准 DES 表格解出来的数据**没有 `789c` 头**，zlib 直接
`incorrect header check`。所以 Kotlin 里是**忠实移植**上游的位运算实现
（`QqQrcCodec`），包括它那套「4 字节一组、组内倒序、字节内 MSB 在前」的
取位方式 —— 这段看着啰嗦，但那是唯一能与真实接口对上的写法。

移植前先用 Python 复刻同一套位运算验证过：解出 `789c` 开头、zlib 成功、
得到 `<QrcInfos>` XML。确认算法无误后才写 Kotlin。

### 接口与格式

- 酷我加密通道失败（返回非 `tp=content`、解压失败等）⇒ 回退移动端明文整行。
- QQ 解密失败 ⇒ 回退 `crypt=0` 的 base64 明文 LRC。
- 两者都不新增 `RawFormat`：酷我产出 **KRC 文本**（`KrcParser` 解析），
  QQ 产出 **QRC XML**（`QrcParser` 已有 `LyricContent` 解包），
  缓存、偏移、逐字染色全部复用。
- 酷我逐字写入 KRC 时，字的起始必须是**相对行首**毫秒 —— `KrcParser`
  会做 `行首 + 起始`，写绝对值会让整行字错位。

### 一个自查脚本的坑（再次踩到）

`QQSource` 里的 `LYRIC_CONTENT` 一开始写成 raw string
`"""LyricContent\s*=\s*"([^"]*)""""`（内容里含引号）。
自查脚本的注释剥离器无法正确配对，把文件后半段整段吞掉，
于是报出 4 个「未使用 import」的假结论 —— 与项目记录过的
「块注释未闭合导致所有 import 都未使用」是同一类下游假象。
改成普通转义字符串 `"LyricContent\\s*=\\s*\"([^\"]*)\""` 后恢复正常。
⇒ **Kotlin 里不要用含 `"""` 的 raw string**，尤其正则。


## v1.18.20 build77：修「网易云取不到歌词」

### 根因：yrc 字段是混排，旧实现只认其中一半

实测 `GET /api/song/lyric/v1?id=...&lv=-1&tv=-1&rv=-1&yv=-1`（匿名，
带 `appver=2.9.7; os=pc; __csrf=...`）返回的 `yrc` 长这样：

```
{"t":0,"c":[{"tx":"作词: "},{"tx":"方文山","li":"..."}]}
{"t":1000,"c":[{"tx":"作曲: "},{"tx":"周杰伦"}]}
...
[43940,4170](43940,270,0)而(44210,280,0)你...
```

即**元信息行是 JSON、正文行是 QRC 风格**。旧 `fetch` 只要
`yrc.contains("\"c\"")` 就整份丢给 `YrcParser`，而它：
- 只处理 `{` 开头的行 ⇒ 所有正文行被跳过；
- 字文本读 `c`，而真实载荷用 `tx` ⇒ 连元信息行也解析成空串。

结果：解析出 0 行，上层判「仅占位歌词」→ 用户看到「网易云取不到歌词」。
搜索一直是好的，所以表现为「能搜到却取不到词」。

### 改法

1. `YrcParser`：字文本先读 `tx`，为空再读 `c`（两种历史载荷都出现过）。
2. `NeteaseSource.fetch`：先检测 QRC 正文行（`^\[\d+,\d+]`），
   命中则整份交给 `QrcParser`（它本来就支持圆括号标签与绝对/相对起始判定）；
   没有才退回 YRC-JSON。

### 验证

`NeteaseSourceTest` 四条：
- 纯逻辑：`tx` 字段能被 YrcParser 读出「你好」+ 2 个字；
- 纯逻辑：`[43940,4170](43940,270,0)而...` 能被 QrcParser 解析成逐字；
- 端到端：固定 id 185811《夜曲》取词后必须解析出**逐字**；
- 回归：搜索仍能拿到候选。
用固定 id 而不是搜索首条 —— 搜索首条常是同名翻唱，断言会飘。

### 一个连带影响

此前被判「无歌词」的歌，用户机器上已经写了 3 天负缓存。
更新后需要点一次「重取」才会重新联网；否则会以为没修好。


## v1.19.0 build78：关于页图标、开源许可与文档整备

### 关于页图标变成黑块

页头用 `Icon(painter = painterResource(R.mipmap.ic_launcher_app))`。
Compose 的 `Icon` 默认 `tint = LocalContentColor.current`（这里是
`onSurface`，深色主题下接近黑），彩色 PNG 直接被染成一整块纯黑。
**必须用 `Image`**（不做任何染色），而不是把 tint 设成 `Color.Unspecified`
—— 后者也能行，但 `Image` 语义更直接，后人不易再改回去。

⇒ 同类坑：`Icon` 只适合单色矢量图；用位图/彩色资源一律用 `Image`。

### 酷我逐字：上游确认支持

本机实测酷我加密通道返回：
```
[kuwo:111]
[ver:v1.0]
[ti:夜曲]
[00:00.00]<0,300>夜<300,320>曲 ...
```
`<p1,p2>` 标签确实存在，`[kuwo:111]`（八进制）给出 first/second 比例。
与 v1.18.19 的实现一致，无需改动。

注意：同一批候选里有的 id 返回 `TP=ERROR`（16 字节），
说明酷我加密通道**按录音版本**给词，不是按歌名。这解释了
为什么端到端测试必须遍历多个候选（v1.18.18 已踩过）。

### 开源许可页

- 新增 **Lyrico-Plugins** 条目：酷我加密通道与 QQ QRC 解密的协议参考，
  注明「上游未声明许可证」且本项目为 Kotlin 重写、未复制代码。
- 修正 OkHttp 的用途描述（原只写三个源，现补酷我/QQ）。
- 曾想加 LDDC 条目，但它没有可指认的仓库地址，**不给虚构链接**，
  把「酷我协议源自 LDDC 的 KwApi.kt」并入 Lyrico 条目的说明里。
- 全页共 20 项，README 致谢表同步。

### 文档整备

README / BUILD / CHANGELOG 全量核对：版本示例、APK 文件名、体积、
源数量（原「三个源都是内置实现」已改「五个源」）、致谢表、许可页条目。


## v1.19.1 build79：封面取图窗口、源按钮换行、默认顺序

### 封面「偶发取不到」

`rememberAlbumCover` 的取图阶段走完 `[300,800,1500,3000,5000]` 就 `return`，
失败后**不再尝试**；而阶段二（观察占位图被真图顶掉）只在「已经拿到一张图」
时才进入。于是「音乐 App 上报封面晚于 10 秒」或「那几次请求赶上抖动」
就表现为封面永久空白。

用户给的两个恢复方式恰好印证了这一点：切后台再回来、切歌再切回，
都会重新触发一次取图。

改法：快阶梯用尽后每 3 秒继续试，总窗口 60 秒。不无限重试是为了省电，
60 秒足够覆盖播放器解析音频后再补图的情况。

### 歌词源页按钮被裁

`LyricRepository.allSources.forEach { AssistChip(...) }` 全塞在一个 `Row` 里。
五个源（含「Lrclib（海外兜底）」这种长名）横向必然溢出，Compose 直接裁掉，
用户看到的就是「只显示三四个」。改成 `FlowRow` 换行排。

⚠️ `FlowRow` 在 Compose 1.7.x 仍是 `ExperimentalLayoutApi`，需要 `@OptIn`。

### 默认顺序

`Settings.DEFAULT_ORDER` 改为 `qq → netease → kugou → kuwo → lrclib`，
`LyricRepository.allSources` 同步调整（调试页按钮和 sourceName 都读它，
两边顺序不一致会让人对不上号）。

迁移：新增 `KEY_ORDER_MIGRATED_V1191`，只有当磁盘里的顺序**恰好等于**
某个历史默认（`netease,kugou,lrclib` / `kugou,netease,lrclib` /
`kugou,netease,lrclib,kuwo,qq`）才重排；用户手动调过的一概保留。
旧的 `KEY_ORDER_MIGRATED_V181` 已被取代并删除。


## v1.19.2 build80：清理死代码与作废分支

### 删了什么、为什么

| 项 | 原本服务于 | 失效原因 |
| --- | --- | --- |
| `NotifyLyrics.jobRunning` | 健康面板「通知渲染」一行 | v1.18.10 删面板，只删了展示 |
| `PlaybackMonitor.listenerConnectedFlow` | 同上 | 布尔量仍在用，Flow 无人读 |
| `OverlayController.isShowing()` | 诊断查询 | 无调用者 |
| `Http.postFormOrNull` | 网易云扫码登录 | v1.8.0 删登录后失去调用者 |
| `ChineseConverter.containsTraditional` | 判断是否要生成简体变体省一次请求 | 后来改为无条件 `simplify()` |
| `Lyric.hasTimings()` | 时间轴判断 | 后来直接用 `lines.isNotEmpty()` |
| `SourceAttempt.wordLevel` | 计划在调试页标「逐字/整行」 | 两处赋值、从未读取 |

⚠️ 删除 `jobRunning` 时**只删了读取方，自愈逻辑本身没动** ——
前台服务看门狗、`NotifyLyrics.job` 的 collect 协程都还在。
这是 v1.18.10 那条「删展示 ≠ 删自愈」教训的直接应用。

### 资源

- 4 个旧底栏图标：`ic_tab_play` / `ic_tab_settings` / `ic_tab_sources` / `ic_tune`
  —— 底栏早改成设置列表。
- 整条旧自适应图标链：`mipmap-anydpi-v26/ic_launcher.xml`、`ic_launcher_round.xml`、
  `drawable/ic_launcher_foreground.xml`、`values/colors.xml`（两个颜色都只被它引用）。
  清单现在只指 `@mipmap/ic_launcher_app`，这些已无外部入口。
- R8 本来就会裁掉无引用资源，所以**对 APK 体积没有影响**，收益是源码可读性。

### 分支归档

两个插件时代的死分支先打 tag 再删（保留历史可追溯）：

```
archive/feat-plugin-e2e   —— 端到端插件测试：com.sun.net.httpserver 在 Android 编译环境不可用
archive/p0-rhino-compat   —— Rhino 插件兼容性验证
```

远端 `feat/plugin-e2e`、`p0/rhino-compat` 已删除；tag 仍在。

### render_logo.py 重写

旧脚本用 `ImageDraw` 复刻矢量图标的 path 与变换，v1.19.0 换位图后就没有意义了。
新脚本：`assets/icon-master.png`（1024，量化 128 色，23KB）→
`assets/logo-192.png` / `logo-512.png`。支持 `--source` / `--out-dir`。

⚠️ 换图标要同步三处：`mipmap-*/ic_launcher_app.png`、关于页（读 mipmap）、
README（本脚本产物）。v1.19.0 就漏过第三处，用户从 GitHub 页面才发现。

### 文档

`BUILD.md` 第 4 节「逐字能力现状」、第 5 节「登录区」记录的是 v1.5.1 的结论，
与现状完全相反（当时判断 QQ/网易云逐字不做、登录保留）。已按当前实现改写，
并明确标注原文失效，避免照旧文排查得出反向结论。


## v1.19.3 build81：修 QQ 每行丢第一个字

### 根因：QRC 有「两种写法」，我们只认了一种

上游 `parseQrcFormat` 的词正则很有迷惑性：

```js
/(?:^\[\d+,\d+])?((?:(?!\(\d+,\d+\)).)*)\((\d+),(\d+)\)/g
```

它捕获的是 `(起始,时长)` **之前**的那段文字 —— 也就是说 QQ 的 QRC 是：

```
[0,3210]红(0,300)豆(300,280)生(580,200)
```

而网易云 `yrc` 的正文恰好相反（标签在前）：

```
[43940,4170](43940,270,0)而(44210,280,0)你
```

我们的 `QrcParser` 只实现了后者：取「标签之后」的文字。套到 QQ 上，
每个字的文本被配给**前一个**时间片，最后一个时间片没文字，
视觉结果就是**整行少第一个字** —— 用户截图里「红豆」只剩「豆」、
「作词: 林夕」变成「: 林夕」，正是这个位移。

### 改法

- `QrcParser` 增加 `usesTextBeforeTag()`：按**整份文档**投票判定写法
  （行首标签前面是否有非空文本）。逐行判定不行 —— 罗马音里存在
  「只有时间片、没有文本」的行，会把该行误判成另一种写法。
- 新增 `parseTextBeforeTag()`：按「前缀文字 + 标签」提取；
  时长缺省时用下一个字的起点兜底；行末未打标签的尾巴并入最后一个字。
- 兜底文案从 `body.trim()` 改为「剥掉时间标签」—— 原来若逐字解析失败，
  会把 `(0,300)` 这种原始标签当歌词显示。

### 测试

- 纯逻辑两条：文字在前（QQ）要保住首字与字起点；标签在前（网易云）不回归。
- 端到端 QQ：解析结果里**不允许出现以冒号开头的行** ——
  这正是「作词:」丢字后的形态，能从现象直接反推。


## v1.19.4 build82：关于页博客入口 + Actions 升 Node 24

### 关于页「个人博客」

需求是**两段手势**：单击开浏览器、长按复制。用 `combinedClickable`
（需要 `@OptIn(ExperimentalFoundationApi::class)`）而不是
`pointerInput + detectTapGestures` —— 后者没有水波纹反馈。

右端文案写「打开」而不是「›」：明确单击会跳转；长按复制成功后由 Toast
确认，不在界面上预先说明，避免一行里挤三句提示。

图标 `ic_about_blog.xml` 用描边地球（经线 + 赤道 + 两条纬线），
与关于页其余实心图标区分开，语义也比「链接链条」更直观。

### Actions 升级：为什么选这些版本

GitHub 的告警只说「这些 v4 在 Node 20 上、被强制用 Node 24 跑」。
逐个查了各版本 `action.yml` 的 `runs.using`，结论：

| action | v4 | 选用的版本 | 说明 |
| --- | --- | --- | --- |
| `actions/checkout` | node20 | **v5** | v5 起 node24 |
| `actions/setup-java` | node20 | **v5** | v5 起 node24（最新已 v6） |
| `actions/upload-artifact` | node20 | **v6** | ⚠️ v5 仍是 node20，必须 v6 |
| `actions/cache` | node20 | **v5** | v5 起 node24 |
| `gradle/actions/setup-gradle` | node20 | **v5** | v5 起 node24（最新已 v6） |
| `softprops/action-gh-release` | node20 | **v3** | v3 起 node24 |

**没有跳最新大版本**（checkout 已到 v7、upload-artifact v7、setup-java v6）：
这次目的只是脱离 Node 20，跳到最新会引入一批与需求无关的破坏性变更，
一旦出问题很难判断是「升级导致」还是「本来就坏」。

⚠️ `upload-artifact` 最容易踩：直觉会选 v5，但它仍是 node20，
必须 v6 才换到 node24。


## v1.19.7 build85：封面纹理流光 + 暂停冻结当前帧

### 为什么改

两个独立问题：

1. **背景发灰**。旧管线：Palette 取 3 色 → `normalizeForShader()` 把
   饱和度封到 0.30、明度夹到 0.24~0.46 → 着色器再把 luma 压到 0.13~0.32。
   实测鲜红 (200,45,40) 最终变成 (97,68,67)。颜色是在取色阶段被洗掉的。
2. **暂停跳变**。`uAnimating=0` 时走一条独立的 frozen 分支
   `mix(A,B,0.42)`，丢掉噪声与第三色。用 `scripts/fluid_probe.py` 复算，
   动画帧与 frozen 帧平均差 **10.5~13.9/255**，而正常相邻帧只有 0.009/255。
   用户看到的「闪一下再变单色」就是这一跳。

### 改法

**AGSL 路径（Android 13+）**

- 封面先 `BitmapBlur.blur(downSize=96, radius=2)`，做成 `BitmapShader`
  （`MIRROR` 平铺 + `FILTER_MODE_LINEAR`），作为 `uniform shader uArt`
  传给 `RuntimeShader`。
- 着色器对同一张纹理做三层采样：角度用 `sin(2π·t/60·k)`（k=1/2/3，
  在 60s 回绕处严格闭合），缩放 1.18/1.30/1.42 防止旋转露边；
  主层 62% + 次层 23% + 第三层 15%，避免等权平均把颜色洗灰。
- 只压明度：整体 `×0.58`，再叠暗角与上下渐隐。**不再做饱和度封顶**。
- **删除 frozen 分支**。暂停时 `rememberFluidClock` 冻结 `uTime`，
  着色器按同一帧重算 —— 画面严格停在原处，不会跳。
- 无封面时走 `uHasArt=0` 的纯色兜底，仍保留三色渐变；但仍绑定 1×1
  占位纹理，避免 `RuntimeShader` 输入未绑定。

**Canvas 路径（API < 33）**

- 去掉 `if (!running) return@Canvas`：原来暂停后整层不画，会露出下面更暗的
  `BlurredCoverBase`，观感同样是「啪一下变灰」。改为用冻结的 `elapsed`
  重画同一帧。
- `darken` 0.42 → 0.34，颜色也不再用 `forShader()` 压饱和。

### 参考来源

背景结构参考 **Metrolist（GPL-3.0）** 的 `LiquidBackground` /
`ArtworkBackgroundShader`：以模糊封面为纹理、多层错位采样、暗色蒙层。
本项目是 Android-only 的 AGSL 独立实现，未引入其 Compose Multiplatform /
Coil3 依赖。已加入 App 内「开源许可」页与 README 致谢表。

### 风险

- AGSL 语法只能在真机验证；CI 只覆盖 Kotlin 编译。若某厂商 ROM 解析失败，
  `RuntimeShader` 创建返回 null，会自动退回 Canvas 路径。
- 96px 纹理放大到全屏，边缘依赖 `MIRROR` 与线性过滤；极端长宽比下可能看出
  轻微镜像，但背景本身是模糊的，观感可接受。
- `BitmapShader.setFilterMode` 是 API 31+，调用点已在 API 33 分支内。

### 测试基础设施

本次 CI 发现 QQ 搜索从 GitHub 出口 IP 访问会返回失败（本机同接口正常），
属于第三方限流，不是代码回归。为避免外部接口阻断发版：

- `kuwoSearchAndFetch` / `qqSearchAndFetch` / 网易云两条网络测试，
  改为 `Assume.assumeTrue(System.getenv("RUN_NETWORK_TESTS") == "1")`
  才执行，默认标为 skipped。
- 纯解析测试（QRC 两种写法、`tx` 字段、酷我换算、ID 稳定性）仍然全跑。
- 需要真实验证外部接口时：
  `RUN_NETWORK_TESTS=1 ./gradlew testDebugUnitTest`。


## v1.19.8 build86：改用「封面预处理 + Ken Burns」

### 为什么放弃 AGSL

v1.19.7/1.19.7a 两版都在调 AGSL 参数：旋转幅度、层缩放、蒙层。
结果是「灰 + 看不出动」。根因不是某个数字，而是路线：

- 程序噪声/多层采样都在**重建**封面颜色，很容易把饱和度洗掉；
- 同一张模糊纹理做小角度旋转，层与层几乎完全重合，运动不可见。

### 改成什么

参考 SaltPlayer 旧版 `FlowingLightView` 的公开逆向分析（闭源，仅思路），
以及 CSDN 那篇实现说明，改成**直接处理封面位图**：

1. 中心裁成正方形 → 缩到 160px；
2. `BitmapBlur` 两趟盒式模糊（radius=6）；
3. `Canvas.drawBitmapMesh` 做 5×5 网格扭曲（固定相位正弦场，非照抄 mesh 数组）；
4. 放大到 720px → 第二次网格扭曲；
5. 模糊到 240px；
6. `ColorMatrix.setSaturation(1.65f)`；
7. 采样 8×8 亮度：>0.78 加 0x40 黑，<0.18 加 0x30 白。

只在**封面变化时**做一次，放 `Dispatchers.Default`；每帧只对成品位图
做平移 + 缩放：

- 缩放 `1.10 + 0.06*sin(2π·t/30)`；
- 横向位移 `±5.5%` 屏宽（周期 20s），纵向 `±4.5%`（周期 30s）；
- 两个周期都能整除 60s，时间轴回绕无缝。

### 为什么这样能看见流动

整张图每秒平移约 16px（1080 宽），旋转/缩放叠加后是**全局位移**，
不是同一张图内部的小角度错位。即使图片很模糊，色块边界也会整体移动。

### 删除

- `fluid_bg.agsl`（AGSL 路径）
- `FluidCanvasBackdrop`（径向渐变色块降级）
- `BlurredCoverBase`
- `AlbumColors.forShader()` 及饱和度/亮度封顶常量

API 26+ 统一走位图管线；不再有「低版本效果差一些」的分叉。

### 参考与许可

- SaltPlayer 闭源，主仓库只放 APK/issue；仅采用公开文章描述的**思路**，
  未复制代码。因此不写入「开源许可」页。
- Metrolist（GPL-3.0）仍作为流动背景形态参考保留在许可页。


## v1.19.9 build87：Ken Burns 修复「静态」

### 根因

v1.19.8 的平移/缩放写在 `Canvas` 的 draw 块里：

```kotlin
Canvas { val e = clock.floatValue; ... }
```

`clock` 是 `MutableFloatState`，但**在绘制阶段读 State 并不保证触发重绘**
（取决于 Compose 版本/节点实现）。于是时钟在累加、参数在变，
画面却没有重画 —— 用户看到完全静态。

### 改法

运动改由 `Modifier.graphicsLayer` + `Animatable` 驱动：

- `LaunchedEffect(art, running)` 里循环：每 3.6 秒随机生成
  `scale ∈ [1.28, 1.50]`、`panX ∈ ±10%`、`panY ∈ ±8%`；
- 三个 `Animatable` 并行 `animateTo(..., tween(3600, FastOutSlowInEasing))`；
- `graphicsLayer { scaleX = scale.value; translationX = panX.value * size.width }`
  —— 属性动画由渲染层（RenderNode）执行，不经过重组；
- 暂停时 `running=false` 取消协程，Animatable 保留当前值，画面冻结。

### 为什么这样更稳

- 不依赖 draw 阶段订阅；
- 不每帧重组：只有一个渲染层在改 matrix；
- 与椒盐音乐使用的 KenBurnsView 行为一致：随机目标 + 定时过渡，
  不是连续正弦漂移（后者在一张很糊的图上本来就看不出）。

### 删除

`rememberFluidClock`、`FLUID_PERIOD` 已无调用者，一并删除。


## v1.19.10 build88：动画值改组合期读 + 横屏夹窗口 + 缓存清理

### 背景仍静止的真因

v1.19.9 把 `Animatable` 的值写在 `Modifier.graphicsLayer { ... }` 的块里读。
即使换成 graphicsLayer，**在绘制/图层阶段读 State 也不保证失效**。
这次改为在组合期读：

```kotlin
val scaleValue = scale.value
val panXValue = panX.value
...
.graphicsLayer { scaleX = scaleValue; translationX = panXValue * size.width }
```

读取发生在 composable 函数体内，必然订阅；动画每推进一帧就重组这个小函数，
把新值交给图层。代价是每帧重组一个只含 Image 的子树，可以接受。

### 横屏悬浮窗

- `Configuration.ORIENTATION_LANDSCAPE` 时取色盘 180dp → 110dp；
- `OverlayWindow.clampWithinScreen()`：用 `currentWindowMetrics`（API30+）
  或 `getRealSize`（旧版）取屏幕高度，把 `params.y` 夹到
  `[0, screenH - view.height]`；在 `show`、拖动、`addOnLayoutChangeListener`
  三处调用。横竖屏切换导致视图高度变化时会重新夹一次。

### 缓存清理

新增 `util/CacheCleaner.kt`：

- `sizeBytes()` 遍历 `cacheDir`；
- `clear()` 先清 Coil 内存/磁盘缓存，再删 `cacheDir` 下所有文件；
- `format()` 输出 KB/MB。

设置页「取词引擎 → 维护」新增按钮，显示当前占用，清理后 Toast 报告释放量。
只动 `cacheDir`，`filesDir`（设置）不受影响。

### 已知取舍

- 缓存清理后当前歌词会重新联网，离线时可能短暂无词，这是预期行为。
- 横屏取色盘缩小到 110dp 后色轮可点区域变小；如需更大，可后续改成可展开。


## v1.19.11 build89：流光提速/加大

v1.19.10 已经能看见流动，但用户反馈「好慢、变化很小」。实测参数：

| 参数 | v1.19.10 | v1.19.11 |
| --- | --- | --- |
| 缩放 | 1.28~1.50 | **1.42~1.90** |
| 平移 | ±10% / ±8% | **±16% / ±13%** |
| 过渡 | 3600ms | **2200ms** |
| 停顿 | 600ms | **200ms** |

缩放下限 1.42 是安全边界：此时每侧余量 21%，平移 16% 后仍有 5% 余量，
不会露出图片边缘。垂直同理（余量 21% - 平移 13% = 8%）。

⚠️ 再快就会显得「晃」，而不是「流」。若要继续调整，应做成设置项
（强度滑块），不要继续改死参数。

## v1.19.12 build90：连续圆轨道替代随机目标

### 现象

用户反馈「色块经常在几乎固定的小范围里动，有时突然复位」，
并补充「动→停→动，不连贯」。

### 根因

v1.19.11 的 Ken Burns 是「2.2 秒过渡 + 200ms 停顿 + 随机目标」：

- 过渡用 `FastOutSlowInEasing`，首尾都慢 → 每段都有明显的起步/停住；
- 段间 200ms 停顿 → 观感就是「动一下、停一下」；
- 随机目标可能反向 → 原地折返；也可能跳到远端 → 像突然复位。

随机采样不产生持续方向感，这是「有变化但不像流动」的根源。

### 改法

单条相位轴 `p`，20 秒走 2π，不再有目标切换与停顿：

```
panX  = 0.18·sin(p) + 0.04·sin(3p)      // 最大 ±22% 屏宽
panY  = 0.12·cos(p) + 0.03·cos(2p)      // 最大 ±15% 屏高
scale = 1.72 + 0.20·sin(2p) + 0.05·cos(3p) // 1.47~1.97
```

- `LinearEasing` 匀速推进，没有段落感；
- 所有项 2π 周期；一圈结束 `p -= 2π` 而不是归零，sin/cos 同值，画面严格连续；
- 3 次谐波让轨迹不是正圆，避免机械；
- 缩放下限 1.47，横向最大 22% 时仍有 25% 余量，不会露边；
- 暂停取消协程，相位冻结；恢复从当前相位继续，不跳回起点。

估算：横向约 61 px/s（1080 宽），缩放约 12%/s。

## v1.19.13 build91：AGSL 内部形变替代整图摆动

### 为什么上一版像「照片在晃」

v1.19.12 的运动全部作用在 `graphicsLayer` 的 `scale/translation` 上，
也就是**整张位图做刚体变换**。无论幅度、速度怎么调，观感都只能是
「一张模糊照片在上下左右移动」，不可能产生「流光」。

### 改法

Android 13+ 新增 `res/raw/fluid_warp.agsl`：

```glsl
uniform shader uArt;
uniform float2 uResolution;
uniform float uArtSize;
uniform float uTime;

// q ∈ [-0.5, 0.5]，坐标与分辨率无关
w1.x = sin(q.y*7.85 + t*0.90) + 0.45*sin(q.y*18.2 - t*0.55)
w1.y = cos(q.x*6.91 - t*0.80) + 0.45*cos(q.x*15.1 + t*0.45)
w2.x = sin(q.y*13.8 - t*1.20)
w2.y = cos(q.x*10.7 + t*1.00)

uv1 = base + w1 * uArtSize * 0.070
uv2 = base + w2 * uArtSize * 0.050
color = 0.68*sample(uv1) + 0.32*sample(uv2)
```

- 整体不平移，只有采样坐标的内部形变 → 色块自己拉伸/错位/对流；
- 两层不同频率，避免单一波形的规则感；
- `uArt` 是 240px 的预处理封面纹理，`BitmapShader` 用 MIRROR 兜边界；
- 时间轴由 Kotlin 的 `Animatable` 相位驱动（20s/圈），组合期读取，
  每帧重组并把 `uTime` 写进 uniform。

### 降级

- API < 33 或厂商 ROM 解析 AGSL 失败：`FlowingPanFallback`，
  幅度比 v1.19.12 小（scale 1.55±0.12、pan ±10%/7%），至少不是静止。
- 失败判定沿用 `runCatching { RuntimeShader(...) }.getOrNull()`。

### 风险

AGSL 仍只能在真机验证；CI 只保证 Kotlin 编译。若 shader 解析失败，
会自动走降级路径，不会崩溃。

## v1.19.14 build92：单调时间 + 非整数比频率

### 20 秒一圈的两个问题

用户问「20 秒一圈会不会重复、很套路」。会，而且比重复更糟：

1. **视觉重复**：所有波形都是 2π 的整数倍时，20 秒后整张图精确复原，
   看两三个循环就能察觉。
2. **回绕跳变**：v1.19.13 的频率系数是 0.90 / 0.55 / 0.80 / 0.45 / 1.20 / 1.00，
   **不是整数倍**。`phase -= 2π` 时相位损失 0.1π~0.2π，画面会跳一下。

### 改法

- 时间改成**单调累加的秒数**（`withFrameNanos` 累加，暂停即停），
  不再做 20 秒回绕；
- 频率取 0.37 / 0.23 / 0.31 / 0.19 / 0.47 / 0.29 rad/s，
  互不成简单整数比，组合周期远长于一次观看；
- 增加 `uSeed`（封面 hash 映射到 0~2π）参与相位，
  同一套波形不会在每首歌上完全相同；
- 降级路径的 scale/pan 也改为非整数比慢频率。

### 代价

秒数一直增长，float 在数十小时后精度下降（约毫秒级），
对本效果无影响；不增加内存或计算量。

## v1.19.15 build93：按 SaltPlayer 结构补网格顶点 + 噪声柔光

### 证据来源

无 JDK/jadx，改用 APK 解包 + dex 字符串分析 SaltPlayer 12.9.0。未混淆的
字段/方法名和 AGSL 片段显示：

- `setMeshVertices` / `getMeshVertices` / `meshVertices`
- `getMeshDelayCounter` / `setMeshDelayCounter`
- `setFlowingLightPaused`
- `flowingLightAdditionalColors`
- `uniform shader content; uniform shader noise;`
  `half4 withNoise = softLight(noiseColor, blurred);`

结论：当前版本是「模糊 content + 噪声 softLight + 网格顶点动画 + 附加色」，
不是整图 Ken Burns 平移。

### 实现

`fluid_warp.agsl` 重写：

1. **网格顶点**：`meshWarp(q,t,grid,amp)` 把 UV 切网格，每个顶点用
   `hash21(cell+uSeed)` 生成独立相位，四顶点双线性插值；
   主网格 10×10（amp 0.075）、副网格 6×6（amp 0.045），再采样第二层 8×8。
2. **噪声 soft-light**：Kotlin 生成 64px 灰度噪声（均值 128、±40），
   作为 `uniform shader uNoise`；shader 里 `softLight(n, col)` 后按 0.35 混合。
3. **补充色**：`uColorC` 取封面 tertiary，低比例 0.055 混入。
4. **时间**：单调累加秒数，频率 0.37/0.23/0.31/0.19 等互不成整数比；
   每首歌用 `uSeed` 错开网格相位。

### 仍存在的风险

- AGSL 只能真机验证；失败会走 `FlowingPanFallback`。
- 网格是逐顶点随机相位，不是严格物理流体；可能出现局部拉伸感，
  但比整图平移更接近 SaltPlayer 的“鼓起/塌陷”。

## v1.19.16 build94：完全改为 SaltPlayer 式自定义 View

### 为什么换

AGSL 路线反复出现「灰、静态、整图摆动、像塑料」，而且 SaltPlayer 本身的
流光并不是纯 shader。DEX 分析确认它是自定义 View（`androidx.media3.c10`）：
3 层 Bitmap + 3 个 ValueAnimator + `Canvas.drawBitmapMesh` + RenderScript 模糊。

### 新实现

新增 `ui/components/FlowingLightView.kt`：

- `onDraw` 先 `drawBitmapMesh`，12×12 网格；每个顶点按 `(x+y)*0.16`
  延迟，形成从左到右的波；
- 3 层独立 `drawBitmap`，各自 Matrix：
  `setScale(fill*layerScale) → postRotate(sin*3.2°) → postTranslate(±3.5%w, ±2.5%h)`；
- `ValueAnimator` 0→1、20s、无限循环、LinearInterpolator；
- `setPaused` 暂停/恢复 ValueAnimator；
- 顶部/底部 LinearGradient 压暗，保留白歌词可读性；
- 低透明度补充色（`colors.tertiary`）。

封面预处理仍由 `FlowingArtwork.process` 在 IO 线程做一次：
中心裁方 → 160px → 模糊 → mesh → 720px → 再 mesh → 240px → 饱和度 1.65。

### 删除

`fluid_warp.agsl`、`FlowingWarpCanvas`、`FlowingPanFallback`、
所有 AGSL/Compose 动画路径。API 26+ 统一走 View。

### 与 SaltPlayer 的差异（已知）

- 它是 3 张独立预处理 Bitmap，我们目前 3 层共用同一张；
- 它用 RenderScript Toolkit 模糊，我们用 Box blur；
- 它有 FPS 监听/`setReducedEffects`，我们暂未做帧率限制。
  这三点是后续可继续对齐的部分。

## v1.19.17 build95：Choreographer 逐帧 + 更重的模糊

### 为什么不动

`FlowingLightView` 原本用 `ValueAnimator` 驱动，但在这台设备上
`onAttachedToWindow` / `setPaused` 的启动时序导致它没有持续出帧。
不再依赖 ValueAnimator 状态机，改成：

```kotlin
Choreographer.getInstance().postFrameCallback(frameCallback)
// 每帧 phaseSeconds += delta；invalidate()；再 postFrame()
```

`paused` 或未附着时停止重投；暂停冻结 `phaseSeconds`，恢复续走。

### 为什么和 SaltPlayer 不像

- 240px 最终纹理仍保留了封面的亮柱；SaltPlayer 的 RenderScript 模糊更重。
  改为 **96px + radius 5**，只留大色块。
- 三层原来共用同一速度，只是相位不同；现在速度 1.0 / -0.83 / 0.67，
  缩放 1.20/1.50/1.80，层间真正错位。
- 饱和度 1.65 → 1.45，避免过艳。

### 仍未对齐

- 3 层仍共用一张 Bitmap（SaltPlayer 是 3 张）；
- 模糊仍是 Box blur，不是 RenderScript Toolkit；
- 没有 FPS 限制 / reduced effects。

## v1.19.18 build96：按 SaltPlayer 真实机制重做

### 从字节码确认的机制

1. **mesh 静态**：`ju3` 枚举里有 5 组 `float[72]` 顶点数组
   （6×6 顶点 / 5×5 网格），`setArtwork` 用 `Random.nextInt` 选一组，
   `drawBitmapMesh(bitmap, 5, 5, verts, ...)`，不是逐帧变形。
2. **三动画器**：`<init>` 里创建 3 个 `ValueAnimator.ofFloat(0, ±360)`：
   - duration 100000ms，LinearInterpolator，repeat -1
   - duration 70000ms，LinearInterpolator，repeat -1
   - duration 40000ms，LinearInterpolator，repeat -1
3. **三层**：`onDraw` 里 3 个 Matrix 各自 setScale + postRotate，
   对应 3 个动画值；`ColorMatrix.setSaturation`；RenderScript 模糊。
4. **切封面**：`AlphaAnimation` 500ms + `PathInterpolator(0,0,0.3,1)`。

### 本版实现

- `FlowingLightView.meshPresets`：直接写入 5 组解出的归一化顶点；
  按封面 hash 选组，按 View 尺寸缩放；
- `angle1/angle2/angle3` 由 Choreographer 帧循环按 100/70/40s 累加；
- 3 张 Bitmap（96/128/64，饱和度 1.45/1.30/1.60）；
- RenderScript `ScriptIntrinsicBlur(20f)`，失败回退 Box blur；
- 省电模式 30fps + 只画底层。

### 已知差异

- 动画驱动是 Choreographer 帧循环，不是 3 个独立 ValueAnimator 对象，
  但角度/时长/线性插值完全一致；
- 没有复刻 AlphaAnimation 的封面交叉淡化与 Path/BitmapShader 裁切；
- 三层 alpha 与 scale 比例来自观感调参，不是字节码常量。

## v1.19.19 build97：ValueAnimator 恢复 + 模糊有效性检测

### 恢复动画器

SaltPlayer 的 `<init>` 里是三个真实 `ValueAnimator.ofFloat`：

| 动画器 | 范围 | duration | 插值 | repeat |
|---|---|---|---|---|
| 1 | 0 → 360 | 100000ms | Linear | -1 |
| 2 | 0 → -360 | 70000ms | Linear | -1 |
| 3 | 0 → -360 | 40000ms | Linear | -1 |

现在 `FlowingLightView` 按这个创建 3 个对象；`onDraw` 直接读 `angle1/2/3`。
`startAnimators()` / `pauseAnimators()` 对应 SaltPlayer 的 `Ϳ()` 行为：
未 start 则 start，已 start 则 resume；暂停时 pause；detach 时 cancel。

### 模糊有效性检测

平台 RenderScript 在某些 ROM 上会初始化成功但不改变位图。
`rsBlur` 现在对输入/输出做 8×8 采样，平均绝对差 < 1.5 判定无效，
退回 `BitmapBlur.blur(src, 160, radius=7)`。

### 仍未对齐

- SaltPlayer 用 `androidx Toolkit` 的 `Toolkit.Ϳ(...)`；我们仍是平台
  RenderScript + Box blur 兜底。
- 三层的 alpha/scale 常量、AlphaAnimation 交叉淡化还未复刻。

## v1.19.20 build98：启动条件对齐 + 模糊兜底

### SaltPlayer 的 `Ϳ()` 条件

```
!paused && allowDynamicRunning && dynamic
```

字节码里 `onAttachedToWindow`、`onVisibilityChanged`、`setArtwork`、
`setPaused`、`setDynamic`、`setAllowDynamicRunning`、`setReducedEffects`
都会调用 `Ϳ()`。

### 本版

`FlowingLightView` 增加三个状态：

- `dynamic`
- `allowDynamicRunning`
- `visible`

`updateAnimatorState()` 等价 `Ϳ()`：

- 条件成立：未 start 则 start，已 start 且 paused 则 resume；
- 否则：已 start 且未 paused 则 pause；
- 状态变化后 `invalidate()`。

`FluidBackdrop` 明确 `setDynamic(true)` / `setAllowDynamicRunning(true)`。

### 模糊

`androidx.renderscript:renderscript-toolkit:1.0.0` 不存在，不能作为依赖。
保留平台 RenderScript，但增加 8×8 平均差检测（<1.5 判定无效），
无效时走 `BitmapBlur.blur(160, 7)`。

### 验证标准

- `visible=true, paused=false, allow=true, dynamic=true` 时
  三个 ValueAnimator `isStarted=true`；
- 暂停后 `isPaused=true`，角度不再变化；
- 背景 8×8 采样平均差 > 5（与原始封面比）。

## v1.19.21 build99：最终模糊 + 启动条件修正

### 确定错误 1：finalize 没有模糊

```kotlin
val scaled = Bitmap.createScaledBitmap(src, 720, 96, true)
return saturate(scaled)
```

720px 的 mesh 图缩到 96px 仍有明显边缘；一旦 RenderScript 是 no-op，
背景就是清晰的。现在 `finalize` 内再跑一次 `BitmapBlur.blur(scaled, radius=4)`。

### 确定错误 2：多出的 visible 条件

Salt 的 `Ϳ()` 是：

```
!paused && allowDynamicRunning && dynamic
```

可见性由 `onVisibilityChanged -> setPaused(true)` 表达。之前 `shouldRun`
额外要求 `visible`，初次回调如果为 false 会彻底锁死。现在改为
`visibilityPaused`，不额外阻断。

### 确定错误 3：播放状态误冻结

`freezeBackdropOnPause` 默认 true。Spotify 等外部播放器短时间不报
`STATE_PLAYING` 时，`playing=false` 会把背景冻死。现在条件改为：

```
settings.freezeBackdropOnPause && !playing && state.track == null
```

有当前歌曲时不再因 playing 状态缺失而冻结。

### 验证

- 处理后的 96px 图必须有明显模糊，不应保留 720px 边缘；
- 有歌曲时 ValueAnimator 的 angle1/2/3 必须持续变化；
- 切到后台/不可见时应暂停，恢复可见后继续。

## v1.19.22 build100：每帧 3层→mesh→模糊

### 反编译确认的顺序

SaltPlayer `onDraw`：

1. 三个 Matrix（100s/70s/40s）依次把同一个 currentBitmap 画进 buffer；
2. `buffer → drawBitmapMesh(5,5, preset) → 自身`；
3. 对 mesh 结果调用 Toolkit/RenderScript 模糊；
4. 把模糊结果画回，再叠 alpha=64 的清晰层；
5. 最后画遮罩/颜色。

### 本版

`FlowingLightView.onDraw`：

- 3 层画进 512×512 `scene`；
- `meshCanvas.drawBitmapMesh(scene, 5, 5, preset)`；
- `BitmapBlur.blur(meshBmp, 160, 5)`；
- 放大铺满 + `sharpPaint(alpha=64)`；
- 遮罩。

不再在预处理阶段“先糊”，而是**每帧对合成结果糊**。

### 性能

每帧 512→160 的 Box blur 约 2×25k 像素，中端机可接受；
省电模式仍 30fps/单层。

## v1.19.23 build101：移除会黑屏的平台 RenderScript

### 现象

播放/暂停时背景纯黑；切歌瞬间有颜色，随后又黑。

### 根因

`rsBlur` 调用平台 `ScriptIntrinsicBlur`。在用户 ROM 上它返回**全黑 Bitmap**。
旧检测只看“输出与输入差异”，黑图差异很大，所以被判定为模糊成功，
三张 Bitmap 全是黑 -> View 画黑底。

“切歌瞬间有颜色”来自旧图/占位图，新图处理完变黑。

### 改法

完全移除 `android.renderscript.*`：

- `rsBlur` 直接 `BitmapBlur.blur(src, 160, 7)`；
- 每帧 `BitmapBlur.blur(meshBmp, 160, 5)`；
- 不再有平台 RenderScript 分支，也不再有黑图误判。

这是 Box blur，不是 SaltPlayer 的 Toolkit，但确定有效；先保证颜色/模糊。

## v1.19.24 build102：逐级黑图兜底

`isMostlyBlack(bitmap)` 8×8 采样平均亮度 < 8 判黑。每帧：

```
blurred 非黑 ? blurred : meshBmp 非黑 ? meshBmp : sceneBmp 非黑 ? sceneBmp : null
```

只有 `blurred` 成功时才叠 alpha64 清晰层，避免把黑图又叠回去。

用途：定位并规避特定 ROM 上 drawBitmapMesh / blur 输出黑图；
同时保证用户至少看到颜色，而不是全黑。

### v1.19.24 追加：移除预处理 mesh

关掉流动背景正常 → 封面/BitmapBlur 正常，黑在 `FlowingArtwork.process`。
根因是预处理里的软件 Canvas `drawBitmapMesh` 在部分 ROM 输出黑。
现在预处理只做：

```
centerCrop → 160px → BitmapBlur → finalize(96/128/64)
```

mesh 只在 `FlowingLightView.onDraw` 的硬件 Canvas 上做。

## v1.19.26 build104：删除自定义 View，回到纯 Compose

### 统一规律

| 操作 | 结果 |
| --- | --- |
| `BitmapBlur`（CPU getPixels/setPixels） | 正常有颜色 |
| Compose `Image` + `graphicsLayer`（硬件） | 正常 |
| `AndroidCanvas(bitmap).drawBitmap*`（软件 Canvas） | **纯黑** |
| `ScriptIntrinsicBlur`（平台 RS） | 纯黑 / 无效 |

静态背景走的是 CPU + Compose，所以一直正常；流动背景里凡是碰软件 Canvas
或平台 RS 的步骤都会把颜色吃掉，最终整屏黑。

### 本版

- 删除 `FlowingLightView.kt`；
- `FluidBackdrop` 纯 Compose：三张 CPU 模糊纹理 + 三个 `Animatable`
  （100s / 70s / 40s 线性无限旋转）+ `graphicsLayer`；
- 无 mesh、无 ColorMatrix、无 luma、无 RenderScript、无离屏 Canvas。

### 验证标准

1. 背景有颜色；
2. 三层以不同速度缓慢旋转；
3. 暂停冻结、恢复继续；
4. 切歌后能立刻换成新封面。

## v1.19.27 build105：Salt 的 mesh / 三动画器 / 同源三层

### 1. meshVertices

`ui/components/SaltMesh.kt`：直接写入 SaltPlayer `ju3` 枚举解出的 5 组
`float[72]`（6×6 顶点 / 5×5 网格）。

Salt 用 `Canvas.drawBitmapMesh`；本机 ROM 上任何**软件 Bitmap Canvas** 绘制
都会产出纯黑图，因此改为纯 CPU 位移场：

```
offset_ij = (preset_ij - ideal_ij) * size
disp(x,y) = 双线性插值(offset 四角)
src(x - disp.x, y - disp.y) = 双线性采样
```

视觉等价于同一组顶点造成的扭曲，且完全不碰 Canvas。

### 2. 三个 ValueAnimator

`0→360/100s`、`0→-360/70s`、`0→-360/40s`，LinearInterpolator，无限。

### 3. 三层同源

Salt 实际是把同一张 currentBitmap 用三个 Matrix 画三次；本实现同样用同一张
扭曲纹理，三层不同 rotationZ / scale / alpha。

### 4. 平均色底

Salt 在 `setArtwork` 里采样封面求平均色并用它擦底，旋转露边时不会露黑。
本实现同样用平均色作底色，消除硬边斜带。

## v1.19.28 build106：撤销 mesh，修复撕裂（回归止损）

### 现象与根因

用户截图 v1.19.27 的流动背景是"鬼样子"：大片三角形色块、斜向切割、糊成一片，
像被处理过的图。用纯 Python 复刻 `SaltMesh.warp`（`scripts/mesh_probe.py`，外层、
不随仓库发布）输入一张规则网格测试图，输出网格线被撕成破碎虚线并出现白色三角
撕裂区 —— 与截图吻合，确认 warp 是罪魁，不是模糊、不是三层叠加。

两层错误认知：

1. **数据是绝对坐标，不是偏移**：`ju3` 的 5 组 `float[72]` 是 `drawBitmapMesh`
   的绝对顶点坐标，含 `-0.3768` / `1.6892` 这类越界值。我按
   `(preset - ideal) * size` 当偏移算，反采样时 `x - disp` 跑出图像边界，
   `coerceIn` 夹到边缘 → 大片同色三角区 + 撕裂。
2. **机制是逐帧重算，不是静态扭一次**：Salt 每帧用三个 ValueAnimator 的角度
   重新计算 mesh 顶点再喂 `drawBitmapMesh`；我"静态扭一张 + 三层旋转"从机制上
   就不等价，只是把静态图扭坏了。

本机 ROM 上软件 Bitmap Canvas 绘制会产出纯黑图（v1.19.20~24 已确认），所以
不能直接用 `drawBitmapMesh` 复刻。在无法本地编译、无法真机验证的条件下，
不在错误机制上继续叠加复杂度，先回归止损。

### 本次改动

- 删除 `ui/components/SaltMesh.kt`（已无任何调用，死代码）。
- `FlowingArtwork.prepare` 去掉 warp，纹理直接用规则模糊图（回到 v1.19.26 基线）。
- 三层 `ContentScale.FillBounds` → `Crop`（FillBounds 把方图非等比拉伸铺满屏，放大撕裂感）。
- 保留平均色底与 100/70/40s 三层旋转（这两样本身正确且无害）。
- 清掉一处重复的 `asImageBitmap` import 与一段过时 KDoc。

### 教训（写进长期记忆）

- **回归线索优先**：用户说"变成这副鬼样子"，这是相对 v1.19.26 的回归，第一动作
  应是对比两版差异、定位新增量，而不是继续在 Salt 源码里找新机制。
- **视觉 bug 用探针复刻，别靠推理**：改前先用 Python 把算法跑出来看图，
  一次就把范围从"模糊/三层/mesh 三选一"缩小到"就是 mesh"。
- 遇到含负值的坐标数组，先确认它是绝对坐标还是相对偏移 —— 这个二选一
  直接决定 `+` 还是 `-`，错了就是撕裂。

### 验证标准

1. 背景是柔和模糊的封面，无三角形色块 / 无斜向硬切割 / 无撕裂白块；
2. 三层以不同速度缓慢旋转（100/70/40 秒一圈）；
3. 暂停冻结、恢复继续；
4. 切歌后能立刻换成新封面。

## v1.19.29 build107：消除三角形硬边（Salt 观感对齐）

### 反编译取得源码级证据

下载 SaltPlayer 12.9.0 APK，androguard 反编译流光类 `androidx.media3/c10;`
（`salt_c10_decompiled.txt`，外层分析产物、不随仓库发布）。`onDraw` 615 条指令
揭示真实管线：

```
封面 → 离屏小 buffer（边长 = 宽/5+56）
     → 三张封面用 Matrix(scale 1.33 + rotate + translate)合成到 buffer
     → 每帧 drawBitmapMesh（顶点 = meshVertices × buffer尺寸，5×5）
     → 大半径模糊（r = min(25, 短边)，内嵌 Toolkit 或平台 RenderScript）
     → BitmapShader(模糊图) + localMatrix 铺到 Path → 只画这一张
```

三个 ValueAnimator：`0→360/100s`、`0→-360/70s`、`0→-360/40s`，Linear，无限；
另有 500ms AlphaAnimation 做交叉淡化。平均色采样为 5×5 网格。

### 为什么之前一直不像（真正根因）

本实现是**三张方图各自旋转直接叠屏**，scale 只有 1.06/1.14/1.22。
方图旋转会露出四个直角，缩放不足（< √2≈1.414）就盖不满屏，层与层之间
露出下面一层 → 形成大三角形硬边。**这与 mesh 无关**，v1.19.28 删掉 mesh 后
三角形仍在，正说明根因是 scale。

Salt 没有三角是因为它先把三图合成到一张 buffer、整张模糊后再只画一张。

### 探针验证（scripts/salt_probe.py，外层）

用带明暗方块的测试图复刻两种结构：
- 当前（scale 1.06/1.14/1.22，无模糊）→ 输出与真机截图一致的大三角形硬边；
- 修复（scale 1.55/1.7/1.9 + 模糊 r18）→ 三角形完全消失，变成柔和流光。

### 本次改动

- 三层 scale → 1.55/1.7/1.9（任意角度盖满屏，√2 下限留余量）；
- 模糊半径 6 → 14；
- 保留三层旋转与平均色底；清理过时 KDoc。
- 纯 CPU + Compose，不引入会出黑图的软件 Canvas / mesh / RenderScript。

### 教训

- 「不像」这类主观反馈，务必反编译参照实现 + 探针复刻，别靠参数微调试错。
- 方图旋转的露角是几何问题：scale 必须 >= √2，与动画速度、插值器无关。

## v1.19.30 build108：修正缩放下限（v1.19.29 仍露斜边）

### 现象

v1.19.29 把 scale 提到 1.55 后仍说「不像，还有边框」——背景有斜的直边、
角落色差。截图与探针复刻一致。

### 根因：√2 只适用于正方形，竖屏要 2.437

v1.19.29 用正方形的 `√2≈1.414` 当下限，取 1.55。但 view 是竖屏
（w:h≈0.45，1080×2400），方图 Crop 成竖矩形后旋转，盖满屏需要：

```
scale >= sqrt(1 + (h/w)^2)
       = sqrt(1 + 2.222^2) = 2.437     （最坏角度 atan(h/w)≈65.8°）
```

1.55 和 2.4 都不够，所以又露角。

### 探针（scripts/salt_probe.py 重写）

关键修正：第一次探针用 PIL `rotate(expand=False)`，旋转超出画布的部分被
填成黑色，而我检测的是红色底色 → 误报 leak=0/4。**数字不会骗人，但度量
对象会**：改用「大画布 + 红底 + 中心裁切」精确复刻 Compose 的
`Crop(方图→竖屏 view) + graphicsLayer(scale,rotate)` 后：

| scale | 露红角 | 结论 |
| --- | --- | --- |
| 1.55 | 3/4 | 与真机斜边一致 |
| 2.0 | 2/4 | 仍露 |
| 2.4 | 0/4（45°） | 45° 够，但最坏 65.8° 不够 |
| 2.6 | 0/4 | 盖满 |

### 本次改动

三层 scale 1.55/1.7/1.9 → 2.6/2.7/2.8（均 > 2.437，留余量）。
机制、模糊、颜色、动画全部不变。纯数值 bug 修复。

### 教训

- **「√2 盖满屏」只对方形成立**。竖屏/横屏一律用 `sqrt(1+(h/w)^2)`。
- 探针判定「有没有露底」时，先确认填充色就是你要检测的颜色——
  PIL 默认填黑，差点得出错误结论。

## v1.19.31 build109：歌词页白天/夜间两套配色（Salt 风格）

### 需求来源

用户看到 Salt 的歌词字色有两套（白天一套、夜间一套），要求搬到本项目。
先反编译 Salt 流光类确认过 APK 可解，但从**开源的 SaltUI 2.0.10**
（`salt-ui-android-2.0.10-sources.jar`）直接拿到准确配色，比反编译 App 层更可靠：

```
lightSaltColors.text = Color(0xFF1E1715)   // 白天近黑
darkSaltColors.text  = Color(0xFFEBEEF1)   // 夜间近白
```

### 用户确认的形态（动手前问过）

- 两套都能各自自定义（默认填上面两个值，随主题切换）；
- 只作用于 App 内歌词页，桌面悬浮歌词维持原样。

### 改动

- `SettingsStore`：删单一 `inAppTextColor`，改为 `inAppTextColorLight` /
  `inAppTextColorDark` 两个字段 + 各自的 load/save 键。
- 旧配置迁移：旧 `inAppTextColor` 非默认白（用户改过）→ 两套都沿用旧值，
  不突兀；仍是默认白（没调过）→ 用 Salt 两套默认值。
- `HomeScreen.kt`：`lyricColor` 按 `darkMode` 选 light/dark。
- `SettingsPages.kt`：歌词颜色区改为两套取色盘，各标「当前生效」；
  「当前生效」摘要按主题显示对应那套。
- `Theme.kt`：更新过时注释（歌词页现在随主题变色）。
- 悬浮窗 `overlayTextColor` 全程未动，确认过是独立字段。

### 验证标准

1. 切到白天模式，歌词字变近黑；切到夜间，变近白；
2. 设置页能分别改两套颜色，改完对应模式下歌词跟着变；
3. 桌面悬浮歌词颜色不受影响；
4. 从旧版本升级（配置里只有 inAppTextColor）不崩溃、颜色不突兀跳变。

## v1.19.32 build110：按 Salt「分控主题」重做歌词页配色

### 反编译取得源码级依据

SaltPlayer 12.9.0 的播放页主题类 `com.salt.music.ui.player.PlayerTheme`
（数据类：name / nameResId / playerActivityMainColor / flowingLightAdditionalColors），
主题预设表在 `androidx.media3.qj3.<clinit>`：

```java
new PlayerTheme("✨深色流光✨…", 2131887080, -1,
                new Integer[]{ #52000000, #1A000000 });   // 主色 -1 = 白
new PlayerTheme("🍉浅色流光（2021 💕 夏日留念）", 2131887081, rgb(40,40,40),
                new Integer[]{ #95FFFFFF, #2AFFFFFF });   // 主色 0xFF282828
```

机制：**主题同时决定「背景蒙层色」与「歌词字色」**。蒙层先叠在流光背景上
（Salt 的 `c10.onDraw` 里用 `drawPaint` 循环整屏画每个附加色），把封面压成
暗底或亮底，字色再配套 —— 这样任何深浅封面都看得清。
与全局白天/夜间**无关**，是播放页单独可选的主题（官网称「分控主题」）。

### v1.19.31 错在哪

那一版把歌词字色按**全局白天/夜间**分成两套。但：
1. Salt 根本不看全局深浅色，看的是播放页主题；
2. 歌词页背景是封面流光图，**不随全局开关变化** —— 白天模式下近黑字压深色
   封面，直接看不清；
3. 只换字色不换蒙层，而 Salt 的「看得清」正是靠两者绑定。

### 本次改动

- 新增 `data/PlayerTheme.kt`：枚举 DARK / LIGHT，各带字色与两层蒙层色。
- `SettingsStore`：`playerTheme` 字段 + 序列化；歌词色回到**单一自选色**
  （0 = 用主题自带色）。迁移：v1.19.30 单色 → v1.19.31 两套 → 现在单色，
  用户改过色则保留，没改过则交给主题自带。
- `AlbumBackdrop.kt`：FluidBackdrop / AlbumBackdrop 接受 theme，叠加对应
  两层纯色蒙层；上下渐变改用主题同色系；无封面兜底底色也分深浅。
- `HomeScreen.kt`：字色按 theme 取（可被用户覆盖）；渐隐遮罩挖色跟随主题；
  玻璃片按钮 / 权限卡片 / 重试卡片底色跟随主题。
- `PlayerBar.kt`：新增 `onTextColor` 参数，时间与控制按钮不再固定白色。
- `SettingsPages.kt`：新增「歌词页主题」选择器（OptionGroup）；歌词颜色改回
  单一取色盘，显示当前用的是主题自带还是自定义，并提供「恢复主题自带字色」。

### 验证标准

1. 设置里切「深色流光 / 浅色流光」，背景明暗与歌词字色**同时**改变；
2. 浅色主题下歌词是深灰字压在亮底上，两端渐隐处没有黑带；
3. 播放条时间、按钮、权限卡片在浅色主题下都看得清；
4. 自定义歌词色后仍生效，能一键恢复主题自带；
5. 桌面悬浮歌词颜色不受影响。


## v1.19.33 build111：真正复刻 Salt 流光管线（色块流动 + 色彩浓烈）

### 三个用户反馈，三个根因

**① 歌词还是白色（浅色主题可读性极差）**
自己的迁移 bug：v1.19.30 存的默认白 `0xFFFFFFFF` 被 v1.19.32 的迁移逻辑
当成「用户自定义」保留。修：把旧默认白也识别为「没调过」。

**② 浅色流光所有歌曲同色**
- 漏了 **饱和度提升**：Salt 用 `ColorMatrix.setSaturation(2.5)`（`c10.ֈ`
  初值 2.5f）。这是它色彩浓烈、每首歌色相不同的根本原因。
- **蒙层浓度定标错**：Salt 的 `#95FFFFFF` 画在**离屏 buffer 上、模糊之前**，
  最终并不那么白；照搬到屏幕会洗掉封面（探针：色相桶 12→4）。改按屏幕
  等效浓度 0.30/0.12。

**③ 总觉得没流动起来**
结构错了。Salt 真实管线（反编译 `c10.onDraw` 实证）：

```
ࡨ = 20 (densityDpi<420) / 32 (>=420)
bw = ceil(w/ࡨ+58), bh = ceil(h/ࡨ+58)     92×133（极小）
side = round(max(bw,bh)*1.3)              173
scale = side/coverHeight                  封面被放大好几倍
三层：不透明，各自 postRotate(角度, side/2) + postTranslate(对齐)
      再各自额外平移（buffer 倍数）：层2 (-0.95,-0.70)、层3 (-0.50,+0.70)
整张 blur r=25 → BitmapShader 铺屏
```

buffer 极小 ⇒ 屏幕上看到封面的**放大局部** ⇒ 旋转时色块大幅位移。
旧实现是「整张封面铺满全屏再旋转」⇒ 只是原地打转。

### 为什么必须 CPU 合成

Salt 是「三层合成完才模糊」，层间边界被彻底糊掉。纯 Compose 叠三层 Image
做不到：平移会让图层移出屏幕露出硬边直角（探针 scripts/salt_layers_probe.py
复现黑色三角）。本机软件 Canvas / drawBitmapMesh / RenderScript 全出纯黑，
只能自己 CPU 逐像素合成。buffer 仅 1.2 万像素，每帧重算完全来得及。

### 改动

- 新增 `util/FlowingLightSynthesizer.kt`：纯 CPU 三层旋转合成（缓存源像素）。
- 新增 `ui/components/FlowingLightFrames.kt`：逐帧循环（24fps，与 Salt 的
  postInvalidateDelayed(42) 一致），角度自算、暂停冻结。
- `AlbumBackdrop.kt`：改为 CPU 合成 buffer → 放大铺屏；补饱和度 ×2.5；
  蒙层改用等效浓度。
- `BitmapBlur.kt`：新增 `blurKeepAspect`（普通 blur 会把非正方形 buffer
  拉成正方形，导致色块变形）。
- `SettingsStore.kt`：修迁移 bug（旧默认白不再被当成自定义）。

### 验证标准

1. 背景色块在画面里**明显游移**（不是整块纹理原地转）；
2. 颜色浓烈、有明显色相（不再是灰蒙蒙一片）；
3. 浅色主题下歌词是**深灰字**压亮底，可读；
4. 没有任何硬边/黑三角；
5. 不同歌曲的背景色明显不同。


## v1.19.34 build112：歌词按背景取色 + 主题跟随全局 + mesh/交叉淡化

### 反编译的三处实证

**① 歌词颜色是「按背景取色」，不是固定色**

关键发现：`PlayerTheme.playerActivityMainColor`（浅色主题那个固定的
`0xFF282828`）在 SaltPlayer 12.9.0 里**零调用点** —— Salt 播放页早已不用
固定字色。取色算法在 `androidx.media3.ෂ` + `m83.Ϳ()`：

```
ෂ.Ԫ(fg, bg)             : WCAG 对比度（fg 半透明时先与 bg 合成）
ෂ.ԯ(base, alpha)        : 给 base 设 alpha
ෂ.Ԭ(base, ratio, target): 二分找最小 alpha，使 contrast ≥ ratio
m83.Ϳ()                  : 以白为基准对背景求 5.5/4.5 两档；白不够则改黑基准
```

探针 scripts/salt_contrast_probe.py 实测：
背景亮 → `#000000@15x`（半透明黑）；背景暗 → `#FFFFFF@13x`（半透明白）。
**字色永远随背景明暗反向**，这才是「根据背景取色」。

**② mesh 是静态预设，不是每帧重算**（修正此前的错误记忆）

`androidx.media3.ju3` 枚举，每个预设带 `float[72]`（= 6×6 网格 × 2 坐标，
对应 `drawBitmapMesh(bitmap, meshW=5, meshH=5, verts)` 的 6×6 顶点）。
顶点是归一化坐标（渲染时乘 buffer 宽/高），边界整齐、内部扰动（可越界到
-0.09 / 1.13）。共 **5 个预设**。`setMeshVertices` 只在 `setArtwork`
（换封面）调用一次 —— **不是每帧重算**。

mesh 在 onDraw 里的位置：三层合成之后、模糊之前，扭曲结果**直接进入最终输出**。

**③ 交叉淡化 = 双 shader + AlphaAnimation**

`AlphaAnimation(1.0f → 0.0f)`，duration 500ms，PathInterpolator(0,0,2.2,1.0)。
previousPaint（旧图 alpha 255→0）先画、currentPaint（新图 0→255）后画；
结束 `setPreviousShader(0)`。动画中收到新封面则排队（this.ׯ）。

### 改动

- 新增 `data/PlayerThemeMode`（跟随全局 / 深色 / 浅色）。
- 新增 `util/ContrastColor.kt`：还原对比度二分取色 + 按 alpha 加权求平均色。
- 新增 `data/FlowingMeshPresets.kt`：5 个 mesh 顶点预设（反编译提取）。
- 新增 `util/MeshWarp.kt`：纯 CPU 正向光栅化的 mesh 扭曲
  （本机软件 Canvas 画 mesh 是纯黑）。
- `FlowingLightFrames`：加 mesh 步骤（合成→mesh→模糊，与 Salt 同序）、
  每帧上报「叠加蒙层后的背景平均色」、500ms 交叉淡化状态机。
- `AlbumBackdrop`：叠两个 Image 做交叉淡化；上报背景色。
- `HomeScreen`：主题按 `playerThemeMode.resolve(darkMode)` 求；
  歌词色/播放条文字/渐隐遮罩统一按实际背景取色。
- `SettingsStore`：`playerTheme` → `playerThemeMode`（旧值迁移为强制深/浅）。
- `SettingsPages`：主题选择器改三档。

### 验证标准

1. 设置页右上角切白天 → 歌词页整体变浅色流光；切夜间 → 深色流光；
2. 歌词颜色随封面明暗自动变（深封面浅字、浅封面深字），始终看得清；
3. 播放条时间与按钮同样看得清；
4. 换歌时背景有 500ms 交叉淡化，不是硬切；
5. 不同歌曲的流光形状不同（mesh 预设轮换）。


## v1.19.35 build113：优化封面获取（切歌时及时更新）

### 三个真实缺陷

**① 封面没有归属**
封面是全局单一 StateFlow。切歌那一瞬新旧元数据错位到达（新歌封面还没
上报，旧歌的还挂着），UI 拿到裸 Bitmap 无从判断归属。
新增 `TrackCover`（封面 + 归属曲目 key）；归属取自与封面**同一份**
MediaMetadata（`snapshot.track.key()`），天然不会错配。

**② 取图 key 错了 —— 「不会自动更新」的根因**
`remember(uri)` / `LaunchedEffect(uri)` 的 key 是 uri，而**很多播放器切歌时
沿用同一个 art URI**（同一专辑或常量占位 URI）。uri 没变 → remember 不重置
→ 取图协程不重启 → 封面停在上一首。改为以**曲目**为 key。

**③ MediaSession 的图把 URI 那条路挡死**
`bitmap ?: loaded`：MediaSession 给了任何 Bitmap（含占位图）就再也用不到
URI 那条路，占位图永远显示不出来。改为两条来源都参与，用内容指纹判断
谁更新（uri 路径换过图 → 它更新鲜；否则用 MediaSession 的）。

### 体验优化

- 切歌时保留旧封面（不闪空白），配合背景 500ms 交叉淡化平滑过渡；
- 观察窗口首次比对提前到 400ms（原来固定 2 秒），消除「占位图→真图」的
  2 秒迟滞；
- 归属基准用 `PlaybackMonitor.track`（封面同一来源），不用歌词引擎的 track
  （要等歌词匹配，慢一拍）。

### 改动文件

- `media/PlaybackMonitor.kt`：新增 `TrackCover` 与 `albumArtOf` 流。
- `ui/components/AlbumBackdrop.kt`：重写 `rememberAlbumCover`（归属校验 +
  曲目 key + 双来源合并 + 保留旧封面 + 首查提前）。
- `ui/screen/HomeScreen.kt`：改用带归属的封面流。


## v1.19.36 build114：修复取色把 alpha 清零（回归）

### 症状

用户反馈「逐字歌词不会亮了、歌曲名字也没有了、上一首和下一首的按键也没有了」。

### 根因：一行代码

v1.19.34 引入的「按背景取色」里有：

```kotlin
// 首选基准色；若它本身与背景的对比度就够，则返回不透明的基准色。
if (contrast(baseColor, background) >= ratio) {
    return baseColor and 0x00FFFFFF      // ← alpha 被清成 0
}
```

`and 0x00FFFFFF` 把 alpha 清零，返回**完全透明**的颜色。而这偏偏是最常见的分支。

| 症状 | 机制 |
| --- | --- |
| 歌名不见了 | `lyricColor` = 取色结果 → alpha 0 |
| 上一首/下一首不见了 | tint = `onTextColor.copy(alpha = 0.3f)` → 底色透明，改 alpha 也还是透明；中间那枚用 `accent` 所以看得见 |
| 逐字不亮 | `LyricText(highlight = 透明, dim = copy(0.45))` → 高亮比已唱更淡，正好反了 |

歌词行本身正常，是因为整行 Text 用 `color.copy(alpha = 1f/0.45f)` 覆盖了 alpha。

### 修法

`foregroundFor` 返回**不透明色**（半透明前景与背景合成后的结果）。观感一致，
但可安全当作实心 UI 色使用，也能正常派生次级透明度。

### 顺带修的性能问题

背景色原先**每帧**（24fps）上报 → 整页每秒重组 24 次 → 逐字动画掉帧。
现限流到 **2 次/秒**（`BACKGROUND_REPORT_INTERVAL_MS = 500`）。

### 教训

- **注释写「不透明」不等于代码不透明** —— `and 0x00FFFFFF` 是清 alpha 的经典陷阱。
- `and` / `or` 在 Kotlin 里同为中缀函数且优先级相同，从左到右结合，
  写 `x and 0x00FFFFFF or 0xFF000000` 极易被后人改错；应拆成两步。
- **返回半透明色给 UI 用之前，先问「调用方会不会再乘一次 alpha」**。


## v1.19.37 build115：歌词字色随背景连续变化

### 反编译的确切机制

SaltPlayer 12.9.0 播放页的字色是：

```
le0.ޓ(基准色, 取色lambda) = 基准色.copy(alpha = lambda())
```

lambda 用 WCAG 对比度**二分**求 alpha。
**没有「对比度够就直接用基准色」这条捷径 —— 总是二分。**

### 本项目的偏差

之前有两条捷径（`foregroundFor` 与 `solveMinAlpha` 各一条），
导致浅色主题下 4 个不同背景返回**同一个** `#282828` —— 用户看到的「固定色」。

### 改动

- `util/ContrastColor.kt`：去掉两条捷径，统一走二分；仍返回合成后的不透明色。
- `ui/components/FlowingLightFrames.kt`：取色只统计**歌词区域**（25%~75% 高度），
  不用整张图的平均色。
- `ui/screen/SettingsPages.kt`：色轮初值用当前实际生效的字色。

实测：所有背景对比度 ≥ 5.5，字色连续变化。


## v1.19.38 build116：修封面迟到 + 字色按专辑主色

### 封面拿不到（要切后台才恢复）

播放器切歌**分几步发 metadata**（先文本、后封面）。缓存判据只有
「指纹相同 + 当前带封面键」，播放器补的那一步若仍无封面，
「无封面」的结果就被永久钉死 —— 而「切后台」能拿到是因为
`metaCache.clear()`。

修法：
- 缓存条目记解析时刻，**无封面且超过 1.5 秒**就重解析（时间节流）；
- `invalidateArtworkCache()` 定向清「无封面」条目；
- `PlaybackMonitor.refreshArtwork()` 暴露给 UI；
- UI 侧两条来源都没封面时主动重试 4 次 × 1.2 秒。

### 字色按专辑主色

反编译确认 `m83` = **Palette.Swatch**（toString 是 Swatch 标准格式），
`m83.Ϳ()` 为 swatch 算两档文字色 —— 上一版误判它只是 Swatch。

v1.19.37 按背景明暗取色 ⇒ 只用亮度不用色调 ⇒ 所有歌字色一样。

新 `util/AlbumTextColor.kt`：取 Palette 主色，保留色相/饱和度，
二分明度直到 WCAG 对比度达标。实测暖红→`#A53223`、蓝→`#3357B1`、
紫→`#733BB7`，对比度均 ≥5.5。


## v1.19.39 build117：歌词色严格对齐 Salt（纯黑/纯白 + 动态 alpha）

### 反编译的确切机制（SaltPlayer 12.9.0，`androidx.media3.kh3`）

```java
yg2 base = ((ʝ) config).Ԩ(vg2.Ԯ, l64.ՠ);   // 用户配置色，默认纯黑
yg2 gray = wh0.ࡤ(base, 0, k, 0, 0, 13);       // mask=13 → red=0 blue=0 保留 green alpha=0
yg2 c    = cu4.ׯ(gray, k);                    // bu4 mask=10 → green=k alpha=k
```

`k = uh0.ދ(of(ʝ.Ԫ()-64.0f), of(v4_7-12.0f))`（除法，下限 0）= 运行时算的透明度。

**⇒ Salt 的歌词色 = 「基准色（默认纯黑）+ 动态 alpha」，不按封面色相算。**

### 关键事实

`PlayerTheme.playerActivityMainColor`（深色=纯白 / 浅色=#282828）**零调用** ——
播放页不用它做字色。深浅主题的差别只在**背景蒙层**（深色压黑 / 浅色提白），
那部分已复刻。

⇒ 「不同歌曲歌词颜色不同」来自**背景明暗不同**，不是色相。

### 改动

- `util/AlbumTextColor.kt`（重写）：按主题倾向选黑/白，对比度不足自动翻转，
  返回不透明色。
- `ui/screen/HomeScreen.kt`：歌词色改用上述逻辑，跟随实时背景。
- 删除 v1.19.38 的「按封面色相算」（方向错了）。


## v1.19.40 build118：严格复刻 Salt 的「半透明白/黑压在封面上」

用户观察 Salt 白天模式下字体**有颜色、不同歌不同** —— 观察是对的，
v1.19.39 推翻成「纯黑/纯白二选一」是错的。

### 完整反编译证据链（SaltPlayer 12.9.0）

1. `k81.Ԯ(…, Song, Bitmap 封面, …)` —— 播放页歌词入口**接收封面**；
2. `new …(p29)` —— 该类（字段=Bitmap、`Ϳ()`=getBitmapConfig、
   `Ԩ(...)`=内部 getPixels）就是 **AndroidX Palette**；
3. `f25.Ԩ`：`nh0.ޢ(state, "Cover artwork", …)` +
   `remember(Palette, 封面)` ⇒ **颜色槽位与封面绑定**；
4. `m83.Ϳ()` —— Material Color Utilities 的 `TextColorUtil` 变体：
   以**白**为基准二分求最小 alpha，白不行换黑基准；
   `ʝ.Ԩ(default, 范围)` = `default.copy(alpha = 动态值)`；
5. `l92.ԩ` —— Material Color Utilities 的 swatch 选择算法。

### ⭐ 为什么 Salt 的字有颜色、每首歌不同

**因为字是半透明的**：半透明白压在彩色封面上，合成后带上封面的色调。

### 实现

`util/AlbumTextColor.kt` 重写：基准恒为白 → 二分求 alpha（白不行换黑）
→ 与背景合成后返回**不透明**色（观感等价，UI 可安全使用）。

实测 9 种色调封面：字色色相与封面相差 **0.0°~1.6°**，每首歌不同，
对比度全部 ≥5.5。


## v1.19.41 build119：字色与 Salt 完全同构 —— 真·半透明字画在流光上

### 根因

v1.19.40 的 alpha 求解已与 Salt 一致，但返回前把半透明色**预合成**成
不透明色（`compositeOver`）—— 字色成了一块固定平色，永远「不像素 Salt」。
Salt 是把半透明字**直接画在流光上**：合成发生在绘制时，每个像素透出它
正下方那块背景的颜色，所以字有颜色、每首歌不同、字面跟着流光起伏。

### 改动

- `util/AlbumTextColor.kt`：新增 `translucentTextColorFor`（保留 alpha 的
  半透明色；白基准二分 → 黑兜底 → 中间灰无解返回不透明兜底）；
  `textColorFor` 改为其合成包装，供实心 UI。
- `ui/screen/HomeScreen.kt`：歌词正文用半透明色；播放条按钮等实心控件
  用 `themeLyricColorSolid`（预合成不透明版），防止透明度叠加回归。

实测：暗底→白 alpha≈0.51、亮底→黑 alpha≈0.60、暖橙底→黑 0.77
（合成后偏暖棕）、深蓝底→白 0.65（合成后偏蓝白）—— 有色背景上字色
明显带背景色调，即「每首歌不同」。


## v1.19.42 build120：修复「暂停时冻结背景动画」开关失效

### 根因

v1.8.2 起冻结条件写成 `freezeBackdropOnPause && !playing &&
state.track == null` —— 暂停时曲目还在（`track != null`），条件永远
不成立，开关形同虚设（用户实测：开着开关暂停，背景照常动）。

### 改法

`!playing` **持续 2 秒**才真正冻结（`PAUSE_FREEZE_DELAY_MS`，
`LaunchedEffect` + `pausedLongEnough`）。不直接用 `!playing` 是因为
外部播放器切歌间隙会短暂不报 STATE_PLAYING，直接冻结会让背景在正常
播放中反复卡住；真暂停 2 秒后画面停下，间隙不受影响。


## v1.19.43 build121：悬浮窗拖动回归 + 封面占位图卡死 + 手动搜索布局 + 文本更新

### ① 悬浮窗拖不动 / 字号缩放后跳到屏幕左侧（v1.19.10 回归）

v1.19.10 把 `moveBy` 里的 `updateLayout()` 换成了 `clampWithinScreen()`，
后者**只在 y 越界被夹时**才提交布局。后果有两个：

1. 正常拖动（y 不越界）→ params 改了却从不 `updateViewLayout` → 窗口不动；
2. 横向位移暗中累积，直到某次布局变化（A+/A− 改字号 → onLayoutChange）
   才一次性应用累积的 x —— 全宽窗口整体横移，「突然靠左侧屏幕边框」。

修法：`moveBy` 无条件提交布局；`clampWithinScreen` 同时夹 x
（窗口至少留 200px 在屏内，`FLAG_LAYOUT_NO_LIMITS` 不阻止越界）。

### ② 封面占位图卡死（Spotify 实测）

v1.19.38 的重试只认 `albumArt == null`，但播放器切歌时先发的**占位图**
是一次成功的 getBitmap（非空），把重试条件堵死；真图后到时曲目指纹
（纯文本字段）不变，缓存照旧命中 —— 占位图被永久钉住，只能切后台
（`metaCache.clear()`）。

修法（引擎层，`MediaSessionWatcher`）：

- `MetaInfo` 新增 `artKey`（6×6 网格采样内容指纹，**不猜图像内容**，
  v1.18.0 的教训）；
- 带封面的缓存条目在 30 秒观察窗内每 3 秒重解析一次
  （`ART_RECHECK_*`，锚点 `MetaCacheEntry.firstParsedAt`）：
  内容变了采用新图，没变则复用旧 `MetaInfo`——下游 applySession
  靠「引用相同」防抖，零扰动；
- URI 路径观察窗 `COVER_WATCH_WINDOW_MS` 20s → 60s（Spotify 慢网）。

### ③ 手动搜索页候选区被挤压

「上次自动取词过程」块随源数量撑高（5 源 ≈ 6 行），把 `weight(1f)` 的
候选 LazyColumn 挤到只剩一两行。改为默认折叠、点标题展开、展开限高
180dp + 内部滚动。

### ④ 文本更新（用户确认全改）

设置目录显示方式摘要（去「通知栏」）、流动背景副标题（去着色器说法）、
暂停冻结副标题（对齐 2 秒行为）、显示方式页提示（通知不含歌词）、
歌词页主题副标题（Salt 同款半透明字色）。


## v1.19.44 build122：QQ 外语歌译文被静默丢弃 + 调色盘滑条小三角

### ① QQ 译文丢失（实测定论）

用 `scripts/qq_qrc_probe.py` 联网实测（本机无 JDK，探针走 Python）：

- 中文歌（晴天）：接口**不返回 trans 字段** —— 源头没有译文，非 bug；
- 外语歌（Lemon 米津玄師）：trans 存在、解密成功，但内容是**现成
  LRC**（`[00:01.54]如果只是一场梦`），不是 QRC。旧代码解密后一律
  塞进 `qrcToLrc`（只认 `[数字,数字]` 行），0 行匹配 → null → 丢弃。

修法（`QQSource.kt`）：`normalizeTranslation` 按形态分流 —— 含
`LyricContent` 走老 QRC 路径（防御），否则按 LRC 直用，滤掉
`//` 占位行（`PLACEHOLDER_LINE`，避免首句在 ±300ms 容差内配上「/」）；
明文回退通道顺带补上一直没取的 base64 译文。

### ② 调色盘滑条小三角（用户截图反馈）

明度/透明度条小三角开场顶在最左（黑对黑不可见）。修法双管齐下：

- 顶在最左端（v==0 / alpha==0）时默认到右端（v=1 / alpha=1），
  首次组合与 `LaunchedEffect(initial)` 重置两处同步归一化；
- 三角改白底 + 黑描边（Stroke 1.5f），明暗两端都可见。

副作用说明：以纯黑/全透明开场时面板初始色变为白/不透明 —— 仅
点「确定」才落盘。


## v1.19.45 build123：封面重比对 0.5 秒 + 换过一次就停；其余源译文排查

### ① 封面重比对策略（用户拍板）

- `ART_RECHECK_INTERVAL_MS` 3s → **500ms**（播放中 tick 50/100/200ms
  一档，门控精度足够）；
- `MetaCacheEntry` 新增 `artChanged`：同一首歌（fingerprint 相同）
  封面内容指纹**换过一次**（两张非空图指纹不同）→ 置位，
  `artworkRecheckDue` 随之短路 —— 观察窗 30s 名存实亡，但语义保留
  （万一未来要支持「换回占位图再观察」）；
- `artChanged` 只在 fingerprint 相同时才有机会置位：换歌 →
  条目重建 → 标记复位，**切歌取新封面完全不受影响**；
  内容没变（info === cached.info）沿用旧标记，null→art 的
  「首次到位」不算「换过」。

### ② 其余源译文排查（无问题）

- 网易云：`tv=-1` 取 tlyric，无则 romalrc 音译兜底，正确传递；
- 酷狗：KRC `[language:<base64>]` type=1 译文提取，正确传递；
- 酷我：`<0,0>` 译文行收集成 LRC 译文，正确传递；
- Lrclib：接口只有 synced/plain，**不提供译文**，非 bug。


## v1.19.46 build124：封面重比对 0.2 秒 + 通知栏锁定/解锁按钮

### ① 封面重比对 0.5s → 0.2s（用户拍板）

`ART_RECHECK_INTERVAL_MS` 500L → 200L。省电闸（`artChanged` 换过
一次就停）不变，高频只发生在「还没换过」的观察窗内；切歌时条目
重建、标记复位，取新封面不受影响。

### ② 通知栏新增「锁定/解锁桌面歌词」按钮

- 背景：v1.18.7 把锁定按钮从通知栏迁进悬浮窗；v1.18.8 又按用户
  要求删除了解锁小窗（锁定时屏幕上除歌词外什么都不出现），
  解锁只剩设置页一个入口。锁定后窗口 `FLAG_NOT_TOUCHABLE`
  整体穿透，用户在别的 App 里想解锁必须切回设置页。
- 改法：通知栏加第二个按钮（没锁→「锁定桌面歌词」，锁着→
  「解锁桌面歌词」），`OverlayActionReceiver` 新增
  `ACTION_TOGGLE_LOCK` 只翻 `overlayLocked`；requestCode
  按约定往下排 1005/1006（1001/1002 是开关，不复用）。
- `NotifyLyrics` 的 collect 加第三个流（overlayLocked），
  去重键同步加 `lastLocked`——按钮文案随状态翻转。
- 不违反 v1.18.8 决定：通知是系统 UI 不是屏幕上的新悬浮元素。
