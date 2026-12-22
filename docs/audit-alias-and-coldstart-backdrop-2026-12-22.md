# 三项排查与整改方案（2026-12-22，只出方案、未改代码）

> 范围：① 已拍板的 #2 歌词未唱行颜色（一行改动）；② 歌手别名机制全链路审计；③ 冷启动打开 App 后背景短暂异常。
> 本文所有结论均来自读代码与视频逐帧取证；**未修改任何源码、未提交、未推送**。

---

## 0. 结论速览

| 项 | 结论 | 严重度 | 状态 |
|---|---|---|---|
| #2 歌词颜色 | 改 `HomeScreen.kt`（HEAD v1.20.3）1407 行 1 行，恢复非当前行 `dimColor`，对比度回到 3.17× | 用户已拍板 | 待执行 |
| 别名 · 缓存拦截 | 改别名后自动链路命中旧缓存（负 3 天 / 正 30 天），**不重搜**，必须手动「重取」或清缓存 | **P1** | 待确认 |
| 别名 · 非相似别名 | 别名与原名无字面重合（如 `周杰伦 → Jay Chou`）时，候选被 `score` 挡在候选池外，机制无法生效 | **P1** | 需拍板选择 A/B/C |
| 别名 · 多艺人 | 播报歌手是「A/B」「A feat. B」时整串不命中别名表 | P2 | 待确认 |
| 别名 · 其他 | 去重用原串、内置表两处硬编码、绕过请求设置快照、零测试、编辑框显示归一化键 | P2/P3 | 待确认 |
| 冷启动背景异常 | `FlowingLightFrames.current` 初值包住了**会被原地改写的 `buffer`**；冷启动首帧在后台合成时 UI 直接把 92×133 未模糊 buffer 放大铺屏 → 台阶状色块约 0.3 秒 | **P1（视觉回归，仅冷启动/重建时出现）** | 待确认 |

---

## 一、#2 歌词未唱行颜色（一行改动）

### 位置（HEAD = `2ba7fbf` v1.20.3）

`app/src/main/java/org/eu/dinghongyu/autolyrics/ui/screen/HomeScreen.kt:1407`

```kotlin
// 现状（v1.20.2/1.20.3：非当前行与当前行同色，只靠整行 alpha 0.70 区分 → 1.43×）
val baseColor = highlightColor

// 改为（v1.20.2 的 changelog 原本想得到的结果）
val baseColor = if (isActive) highlightColor
    else highlightColor.copy(alpha = highlightColor.alpha * LYRIC_DIM_ALPHA)
```

- `LYRIC_DIM_ALPHA = 0.45f`（`ui/theme/LyricTheme.kt:138`）。
- 非逐字分支的 `Text(color = baseColor)`（同文件 1490 行附近）**不用动**；逐字分支的 `dimColor`（同文件 1488 行）**不用动**。
- 非当前行两层 alpha 会相乘：`auto × 0.45（字色）× 0.70（整行）`。

### 改完数值（深色 auto≈0.514 / 浅色 auto≈0.600）

| 版本 | 当前行有效不透明度 | 其他行有效不透明度 | 比值 |
|---|---|---|---|
| v1.20.1 | 0.514 / 0.600 | 0.104 / 0.122 | 4.94× |
| **v1.20.3（现状）** | 0.514 / 0.600 | 0.360 / 0.420 | **1.43×** |
| **#2 改后** | 0.514 / 0.600 | **0.162 / 0.189** | **3.17×** |

逐字行内已唱 / 未唱不变：`0.514 vs 0.231`（2.22×）。

### ⚠️ 应用前必须先处理工作区

当前工作区 4 个文件仍是**未提交的回退内容**，且与 `v1.20.0` 提交（`3226d4b`）逐字节一致：

```
M HomeScreen.kt        （缺少 1.20.1 的 baseColor/alpha 修复、1.20.2 的 0.70 与删死参数）
M SettingsPages.kt     （缺少 1.20.1 的 isSameAsAutoColor 色轮修复）
M AlbumTextColor.kt    （缺少 isSameAsAutoColor）
M LyricThemeTest.kt    （缺少 1.20.1 新增的 4 条测试）
```

如果直接在这个工作区上改 #2，会连带丢掉 1.20.1 的色轮修复（「歌词颜色被钉死成每首歌同色」的 bug 会回来）。

正确起点：

```bash
git checkout HEAD -- \
  app/src/main/java/org/eu/dinghongyu/autolyrics/ui/screen/HomeScreen.kt \
  app/src/main/java/org/eu/dinghongyu/autolyrics/ui/screen/SettingsPages.kt \
  app/src/main/java/org/eu/dinghongyu/autolyrics/util/AlbumTextColor.kt \
  app/src/test/java/org/eu/dinghongyu/autolyrics/ui/theme/LyricThemeTest.kt
```

再改 1407 行那 1 行。`LyricThemeTest` 没有锁 `baseColor` 的断言（已查），不会因此变红。

---

## 二、歌手别名机制审计

### 2.1 链路现状（先确认哪些是对的）

一切正常的部分：

1. **写入口**：`ArtistAliasesPage` 保存时把播报名经 `TextMatch.normalize(name.trim(), isArtist = true)` 归一化成 Map 键（`ArtistAliasesPage.kt:281`）；别名列表按 `,` `，` `、` 切分、trim、去重。
2. **查表**：`ArtistAliases.aliasesFor(artist)`（`ArtistAliases.kt:97`）：`keyOf = normalize(artist, isArtist=true)`，用户表 + 内置表并集、用户在前、剔除原名。
3. **触发**：`LyricEngine.Config` 含 `artistAliases`（`LyricEngine.kt:148/168`），改别名 → `Config` 变 → 自动链路调用 `load()`。
4. **生成变体**：`LyricRepository.searchVariants(track, source)`（`LyricRepository.kt:864`）。国内源（netease/kugou）只挂简体 base，海外源（qq/kuwo/lrclib 中不在 `DOMESTIC_SOURCE_IDS` 的）挂 `[原词, 简体]`；对每个 base 的 artist 取别名，`track.copy(artist = alias)`。
5. **真正发得出去**：四个源用自己的 artist 拼查询词，别名变体确实会改变请求：
   - QQ：`"$title $artist"`（`QQSource.kt:69-74`）
   - 网易云：`"$title $artist"`（`NeteaseSource.kt:118`）
   - 酷狗：搜索用 `"$title $artist"`（`KugouSource.kt:163`），取词再用 `"$title - $artist"`（`KugouSource.kt:262`）
   - 酷我：`"$title $artist"`（`KuwoSource.kt:63-71`）
   - Lrclib：exact `track_name=…&artist_name=…`，模糊 `q=title artist`（`LrclibSource.kt:62-72`）
6. **打分**：`scoreMerged(track, c)` 永远拿**播报原名**比对（`CandidateMatcher.kt:111`），别名不参与认定 —— 这条纪律与注释一致。

也就是说，**包含式别名（别名里带原名）是能工作的**。例如内置两条：

| 原名 → 别名 | artist_sim | 总分（歌名1.0 + 时长完全一致） | 进入第几轮 |
|---|---|---|---|
| 周兴哲 → Eric周兴哲 | 0.914 | 0.979 | 第 2 轮（0.97） |
| 福禄寿 → 福禄寿FloruitShow | 0.882 | 0.971 | 第 2 轮（0.97） |
| 邓紫棋 → G.E.M.邓紫棋 | 0.900 | 0.975 | 第 2 轮（0.97） |

但下面这些会让用户觉得「别名没用」。

### 2.2 问题清单

#### P1-1 加完别名当场不生效：缓存把重搜拦住了

- **链路**：改别名 → `Config` 变 → `LyricEngine.load()`（`LyricEngine.kt:626`）→ `fetch(forceRefresh = forcedIntentActive(track.key()))`（`:662/680`）。`forcedIntentActive` 只在用户 3 秒内点过重取/换源时为真。
- `fetch` → `LyricRepository.load(track, order, forceRefresh = false)`（`LyricEngine.kt:1024` / `LyricRepository.kt:553`）：
  ```kotlin
  if (!forceRefresh) {
      memoryGet(key)?.let { return it }
      readCache(key)?.let { return it }
  }
  ```
- **后果**：
  - 之前**搜不到**的歌（写入了负缓存，3 天 TTL）—— 正是最该用别名的场景 —— 加完别名直接命中负缓存，界面仍然「没歌词」，**必须手动点重取或清缓存**才生效。
  - 之前**已有**歌词的歌（正缓存 30 天）—— 加别名后返回旧结果，30 天内不会有任何变化。
- 用户感知：「我加了别名，什么也没发生，是不是坏了？」—— 这不是错觉。
- **修法**：别名配置变化时，让当前曲目这一趟绕过缓存重搜一次。
  - 方案 1（推荐，改动集中在 `LyricEngine`）：在 `startFetchPipeline` 的 collect 处保留上一份 `Config.artistAliases`，本次与上次不同且曲目非空时，先登记 `forcedRefreshKey = track.key()`（复用现有 3 秒 TTL 与 `fetch` 的 `finally` 清理），再走 `load()`；`load` 里的 `forcedIntentActive` 会返回 true 并把这次自动加载升级为 `forceRefresh = true`。效果：保存别名→当前这首歌自动强制重搜→拿到结果或写新缓存（若仍无歌词会再写一次负缓存，正确）。
  - 方案 2（更简单但分散）：在 `ArtistAliasesPage` 三个写点（新增/编辑/删除）的 `SettingsStore.update` 之后调 `LyricEngine.refresh(force = true)`。缺点：三条路径要各改一次，漏一条就回归。
  - 不建议把别名塞进缓存 key：30 天正缓存会因改别名全部失效，浪费联网。

#### P1-2 别名与原名无字面重合 → 候选被匹配分挡在池外

`CandidateMatcher.score`：歌名 0.55 / 歌手 0.25 / 时长 0.20；时长未知时按 0.55:0.25 重新归一化为 0.6875 / 0.3125。`TextMatch.similarity` 只认**编辑距离 / 包含 / 空格分词重合**，不认语义。

实算（歌名相似度 1.0）：

| 原名 → 别名 | artist_sim | 时长一致 | 时长差 5s | 时长未知 |
|---|---|---|---|---|
| 邓紫棋 → G.E.M.邓紫棋 | 0.900 | 0.975 | 0.945 | 0.969 |
| 周杰伦 → Jay Chou | 0.000 | **0.750**（压 0.75 线进池） | **0.720**（进池） | **0.688 < 0.70（被拒）** |
| 邓紫棋 → G.E.M. | 0.000 | 0.750 | 0.720 | 0.688（被拒） |
| 陈奕迅 → Eason Chan | 0.000 | 0.750 | 0.720 | 0.688（被拒） |

（`MIN_ACCEPT_SCORE = 0.70`，`SCORE_LADDER = 1.00/0.97/0.95/0.90/0.85/0.80/0.75/0.70`）

- 对「完整不同艺名」，最理想情况也只能压 0.75 线过关；**时长只要差 5~10 秒以上（durationScore 0.55）→ 0.55 + 0.11 = 0.66，直接进不了候选池**；**任一时长未知 → 0.688，进不了候选池**。
- 而设置页文案写的是「同一个歌手在不同平台的名字不一样时……补上 TA 在别的平台的叫法」—— 用户自然会填完全不同的艺名，结果必然不生效、且无任何提示。
- **取舍**：`CandidateMatcher` 的类 KDoc 明确写「别名只能用于多搜几遍，不能参与认定，因为别名可能填错，拿错歌词比取不到更糟」。所以这里有三个方案需拍板：
  - **A（零风险，只改文案）**：承认机制只支持「包含/贴近原名」的写法（如 `Eric周兴哲`、`福禄寿FloruitShow`），在设置页写清；完全不同的艺名不支持。工作量：文档/文案。
  - **B（受限的别名认同，推荐若要把地址能力做实）**：只对**由别名变体召回**的候选放宽，且必须同时满足三条：
    1. 候选歌手归一化后与所用别名的归一化**相等或包含**（说明这个候选确实是按别名点回来的，而不是碰巧）；
    2. 候选歌名与播报歌名的归一化相似度 ≥ 0.99（同名才认）；
    3. 时长双方已知且差 ≤ 2 秒（或双方都未知）。
    满足时把 artist 项按该别名与候选取 `max(原名分, 0.95)` 计算。这样 0.55 + 0.2375 + 0.20 = 0.9875（第 2 轮过）；条件不满足时仍按原名打分。错配需要「同名 + 同时长 + 别名字面命中回召候选」三者同时成立，风险被压到最低。需要给 `Candidate`/`SearchOutcome` 或候选池加「来自哪个变体」标记（每个变体单独调用 `search` 时知道 alias）。
  - **C（更激进）**：取消对别名候选的 artist 扣分，仅保留歌名+时长。风险是别名填错会直接选错歌，与项目纪律冲突，不推荐。
- 我的建议：**先做 A，等你决定要不要做 B**；B 大约半天，且要补单测锁三条条件（尤其「别名填错 + 同名不同人」必须拒）。

#### P2-1 多艺人播报串不命中

- `normalize("周兴哲 / 张三", isArtist=true)` → `"周兴哲 张三"`，不在 `aliasesFor` 的键空间里 → 别名不生效；反向单独给「张三」分别填别名也无效。
- Spotify 等常见「A, B」「A feat. B」写法都会踩。
- **修法**：按 `[、,，/&]` 与 ` feat. ` 拆分播报歌手，逐段查别名；命中则生成两类变体：(a) 把整串歌手替换为该别名（现状），(b) 只把命中的那一段替换成别名。代价：变体数增多（需限制总变体上限，比如每源 ≤ 4/6）。

#### P2-2 `merged.remove(artist)` 用原串做去重

`ArtistAliases.kt:107`：`merged.remove(artist)` 是原样字符串比较。如果用户填的别名与播报原名仅大小写/空格/全半角不同（归一化后相同），它不会被剔除，会多发一次重复查询。改为按 `keyOf(alias) == keyOf(artist)` 剔除。

#### P2-3 内置表两份硬编码

`BUILT_IN`（`ArtistAliases.kt:62`）与 `builtInForDisplay()` 里的 `mapOf(...)`（`:118`）各自写了一遍。以后只改一处就会出现「设置页显示的和实际用的不一致」。修法：只留一份（如 `BUILT_IN_RAW`），`BUILT_IN = RAW.mapKeys { keyOf(it.key) }`，`builtInForDisplay()` 直接返回 `RAW`。

#### P2-4 绕过请求设置快照

`aliasesFor()` 直接读 `SettingsStore.current()`（`:102`），而 `LyricRepository` 的约定是请求开始时就取一次 `requestSettings.snapshot()` 的一致视图（v1.19.57）。改造后难注入测试，也可能在快照与网络请求之间出现两套设置。修法：把 `aliasesFor` 改成由调用方传 `Map<String, List<String>>`（或传 snapshot 里的 aliases），`searchVariants` 从传入的 snapshot 取。

#### P3-1 设置页细问题

- 编辑弹窗的「播报里的歌手名」直接显示归一化键：`a lin` 而不是用户原本写的 `A-Lin`，全角/大小写/空格都被改了。要显示原始名需要在 `Settings` 里另存显示名或还原大小写（成本高）；至少文案说明「保存后按键匹配」。
- 新增/编辑用 `SettingsStore.update`（300ms 防抖写盘），低频操作建议 `updateNow`（与颜色一次；防选完 300ms 内被杀丢数据）。
- 反复添加同一个归一化键会静默覆盖旧别名（Map `+` 语义），没有提示。

#### P3-2 测试覆盖为零

`app/src/test` 与 `androidTest` 中检索 `ArtistAliases` / `aliasesFor` / `searchVariants` **零命中**（只有 `CandidateMatcherAuditTest` 里有一条带「别名/后缀差异」字样的打分样例）。

应补的测试（纯逻辑，JVM 可跑）：

1. 设置页写入的键 == `ArtistAliases.keyOf` 的键（含繁体、全角、大小写、空格、标点）。
2. 去重：别名等于原名、别名=内置别名、空串/纯空格、别名列表内的重复。
3. 变体数量：国内源只挂简体 base（别名 1 个 → 2 变体：简体原名 + 简体别名）；海外源繁体歌名 + 别名 = 4 变体（注释里写的「4→4」）。
4. 别名配置变化必须触发 `forceRefresh`（P1-1 的回归测试，可抽一个纯判据函数 `needForceRefreshForAliasChange(old, new)`）。
5. 打分：别名候选在相似别名下进池；不同艺名（B 方案若做）在三条条件满足/不满足时的分界。

### 2.3 建议的修复顺序

| 次序 | 项 | 量 | 风险 |
|---|---|---|---|
| 1 | P1-1 别名变化触发强制刷新 | ~20 行 + 1 测试 | 低 |
| 2 | P3-2 补别名/变体单测 | 新增测试文件 ~150 行 | 零 |
| 3 | P2-2 去重、P2-3 合并内置表、P2-4 传快照 | ~30 行 | 低 |
| 4 | P2-1 多艺人拆分 | ~40 行 | 中（变体数） |
| 5 | P1-2 选项 A 文案（或 B 受限别名认同） | 文案 / 半天 | A 零，B 中 |

---

## 三、冷启动打开后背景异常（视频取证 + 根因）

### 3.1 视频事实

- 文件：`Record_2026-12-22-21-54-39_…mp4`，3.40 秒，HEVC，1080×2352，120fps。
- 按 10fps 抽帧（`/tmp/vf2/g_*.jpg`）与全分辨率帧（`/tmp/vf3/full_*.png`）时间线：

| 本地时间 | 画面 |
|---|---|
| t≈0.9s | 桌面图标/启动过渡 |
| t≈1.0–1.1s | 白屏（应用启动过渡） |
| t≈1.2s（界面已出现：封面、歌词、按钮都已渲染） | **背景 = 92×133 级大色块，斜边呈约 12px 台阶** |
| t≈1.25 / 1.35 / 1.45s | 仍是**粗块/台阶**（同色系，颜色分布与最终一致） |
| t≈1.55s 起 | 平滑流光，后续正常 |

- 台阶尺寸测量：zoom 2× 下台阶高约 24px → 实际约 12px，正好 ≈ `1080 / bw = 1080 / 92 = 11.74px`（`bw = ceil(1080/32 + 58) = 92`）。
- 异常持续时间约 **0.25~0.35 秒**（不是 1~2 秒；用户感受的「一两秒」可能是启动白屏 + 界面出现到平滑的总时长）。

### 3.2 根因（代码级）

`ui/components/FlowingLightFrames.kt`：

```kotlin
// L119-122
private var buffer: Bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
private var warped: Bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)

// L254：current 的初始值 = 包住缓冲 buffer 本身（⚠️ 不是副本）
var current: ImageBitmap by mutableStateOf(buffer.asImageBitmap())

// L329-359 loop()：首帧立刻触发 render(0)，在 Default 线程上跑
// L523-550 render() 的 withContext(Dispatchers.Default) 里：
//   synthesizer.compose(scaledNow, ..., buffer, baseNow)   // ← 原地写同一 buffer（未模糊）
//   MeshWarp.warp(buffer, warped, ...) → 拷回 buffer
//   val blurred = BitmapBlur.blurKeepAspect(buffer, maxSize = bw/2, radius = 6)
// L561-562 回到主线程后才：
//   lastFrame = current
//   current = out.asImageBitmap()
```

场景还原（冷启动，音乐正在播放）：

1. 桌面/白屏 → `FluidBackdrop` 第一次 `cover != null` 时 `art` 就绪 → `remember(bw,bh,side,theme)` 新建 `FlowingLightFrames`。
2. 构造时 `current = buffer.asImageBitmap()`：**它和 `buffer` 是同一块像素**（`asImageBitmap` 不复制）。
3. `LaunchedEffect(frame) { frame.loop(...) }` 启动，首帧 `render(0)` 进入 `withContext(Default)` 后主线程被释放，Compose 继续以 120Hz 绘制；此时 `Image(bitmap = frame.current, contentScale = FillBounds)` 读到的正是**正在被后台线程填充的 `buffer`**：CPU 一边原地写它，GPU 一边把 92×133 的位图上传放大到 1080×2352 → 屏幕上是**未经模糊、未降采样的原始 buffer**，即粗块 + 台阶。
4. 冷启动首帧是解释/JIT 边缘（`compose` 约 3.7 万次像素循环 + `MeshWarp` 约 25 三角形光栅化 + 多次 `IntArray` 分配与拷贝、类首次加载），加上启动期 `ChineseConverter.initAsync`/Palette/Coil/歌词加载抢 CPU，首帧 `withContext` 耗时百毫秒级；期间主线程一直画同一个 `buffer`。于是可见 **约 0.3 秒** 的粗块背景。
5. `withContext` 返回主线程，`current` 才被换成 `out`（`blurKeepAspect` 出来的 32×46 新图）→ 画面变平滑。

附带问题：

- **数据竞争**：UI 线程（GPU 纹理上传）读 `buffer`，`Default` 线程同时写 `buffer`，内容可能是写到一半的撕裂帧。
- **首帧之前是透明帧**：`buffer` 新建时全 0（透明），`Image` 透明 → 露出 `Box(Modifier.fillMaxSize().background(Color(current.averageColor)))`（`AlbumBackdrop.kt:671`）纯平均色。即真实序列是「纯色 → 粗块 → 平滑」。
- **触发条件**：只有**新创建 `FlowingLightFrames` 对象**时 `current` 才是 buffer 别名。`v1.19.210` 之后切歌只走 `commitSource()`（`FlowingLightFrames.kt:211`）不重建对象，因此**切歌不出现**；`art == null` 的首次组合（纯色/渐变 fallback）之后一旦 `art` 就绪、或界面/屏幕尺寸/主题变化重建对象时才出现。这解释了为什么用户看到的是「打开 App」后的一次性异常，而不是每次切歌都有。
- 这与上次已修过的「交叉淡化从未生效」是同一类药物：`current` 的初值与运行期的数据来源混在一起。

### 3.3 修复方案

目标：**任何一帧都不把可变 `buffer` 交给 UI**，并让首帧等待期显示一张已经模糊的占位背景。

改动点全在 `FlowingLightFrames.kt`（必要时加 `AlbumBackdrop.kt` 的一行分支）：

1. **`current` 初始值改为已模糊的占位图**
   - `FlowingLightFrames` 的构造参数已有 `initialTexture`（`FlowingArt.texture`，160×160、已 `radius=14` 模糊、已 ×2.5 饱和，来自 `AlbumBackdrop.kt:1007-1015`）。
   - 构造时：`var current: ImageBitmap by mutableStateOf(initialTexture.asImageBitmap())`（或 `BitmapBlur.blur(initialTexture, downSize=160, radius=4)` 再做一张更柔的；但直接 `initialTexture` 放大全屏本身已经是柔和的大色块，和最终流光同色系）。
   - 这样首帧立即可见「同色系柔和背景」，**不会**出现纯平均色 / 透明 / 粗块。
2. **`buffer` 不再有任何 UI 出口**
   - 现状唯一出口是第 254 行的初始值；改掉后 `buffer` 仅作为 `compose`/`MeshWarp` 的草稿，UI 只持有 `out`（每次 `blurKeepAspect` 新建的 Blurred 图）与占位 `initialTexture`。
   - `lastFrame` 在首帧后会被赋为占位帧（`initialTexture`），后续换封面时 `previous` 可能是占位帧——可接受（是一张同色系模糊封面），也可在首次真帧到齐后把 `lastFrame` 换成真帧（现在 `first render` 的 `lastFrame = current` 恰好记录的是占位帧；下一次换封面淡出的是占位而不是首帧，差别只在「第一次切歌的淡出源」，如介意就加 `firstFrameReady` 标志，首次描完后再把 `lastFrame` 赋为真帧）。
3. **（可选，体验更像 Salt）首帧到达时走一次现有淡化**
   - 复用 `fadeGeneration`：首帧提交时把占位帧放到 `previous` 并 `fadeGeneration++`，让现有的 `Animatable`（700ms）把占位淡到首帧。若不做则硬切——两张都是同一封面的模糊图，硬切很难察觉；建议先做 1+2（最小改动），看实际效果再决定是否加 3。
4. **（可选）首帧在构造后立刻同步准备一小部分？** 不需要，占位方案已覆盖等待期。

改动量估计：`FlowingLightFrames.kt` 2~6 行（改初值、注释、必要时首帧淡入 5 行）；无新依赖、无 Android 版本要求。

### 3.4 验收方式

1. 杀进程 → 播放音乐中从桌面点图标冷启动 → 录 120fps 屏 → 在「界面出现后的前 0.5 秒」逐帧检查：不应出现 12px 级台阶色块；应直接从同色系柔和背景过渡到流光。
2. 反复 3 次（冷/暖各几次），并测「从设置页返回主页」「切主题（深↔浅）」「旋转/分屏」「后台被杀后从最近任务恢复」这几个会重建 `FlowingLightFrames` 的路径。
3. 顺带回归：切歌 700ms 交叉淡化仍正常（`fadeGeneration` 行为不变）。

---

## 四、建议执行顺序（等你说「开始」再动代码）

1. **恢复工作区 4 文件到 HEAD（v1.20.3）** → 应用 #2 那一行（1 行）。
2. **冷启动背景修复**（`FlowingLightFrames.kt` 改初值 + 注释，必要时首帧淡入）。
3. **别名整改**：P1-1 缓存绕过（让改别名触发一次强制重搜）→ 补别名单测 → P2-2/2-3/2-4 →（待拍板）P1-2 的 A 文案或 B 受限认同 → P2-1 多艺人。
4. 以上都本地/CI 验证后再统一发版。发版前别忘了项目铁律：
   - 升 `versionName`（只改最后一位 c，无上限）+ `versionCode` +1；
   - `CHANGELOG.md` 顶部（英文在上中文在下）、`README.md`/`README_ZH.md`、`BUILD.md`、`docs/README.md` 索引；
   - 本地先跑 `scripts/check_version.py`、`scripts/check_i18n.py`、`scripts/check_docs_index.py`；
   - 新增本文档 `docs/` 在发版前要登记进 `docs/README.md`（否则 CI 文档索引检查会红）。

## 五、本轮未做

- 未改任何 `.kt` 文件；未提交；未改版本号；未推送。
- 上面所有行号基于 HEAD = `2ba7fbf`（v1.20.3）或未改动的其它文件。


---

## 六、实施状态（2026-12-22 晚更新，未提交未推送）

已按本方案落地（版本号暂未 bump，发版前再按铁律升 1.20.4 / 同步 CHANGELOG、README、BUILD.md）：

| 项 | 文件 | 状态 |
|---|---|---|
| #2 歌词未唱行 | `ui/screen/HomeScreen.kt`（`baseColor` 条件表达式） | 已改（1 行逻辑 + 注释） |
| 冷启动背景 | `ui/components/FlowingLightFrames.kt`（`current` 初值改 `initialTexture`、不再包 `buffer`；首帧从占位淡入一次） | 已改 |
| 别名 P1-1 缓存 | `lyric/LyricEngine.kt`（`lastArtistAliases` + `aliasConfigChanged` → `requestForcedReloadFor`） | 已改 |
| 别名 P1-2 方案 B | `lyric/CandidateMatcher.kt`（`aliasGuardMatches` + `score(..., viaAlias)`）；`lyric/LyricRepository.kt`（`SearchVariant`、`SearchOutcome.aliasByCandidate`、调用点传 `viaAlias`）；`lyric/LyricSource.kt`（字段） | 已改 |
| 输入框提示 | `ui/screen/ArtistAliasesPage.kt`（别名输入框下加分隔符提示；更新「填错不会选错歌」文案） | 已改 |
| 单测 | `app/src/test/.../lyric/ArtistAliasGuardTest.kt`（护栏边界、分数、aliasConfigChanged） | 新增 |
| 文档索引 | `docs/README.md` 登记 6 份未索引文档（合计 52） | 已改 |

本地校验：`check_kotlin.py` / `check_i18n.py` / `check_version.py` / `check_docs_index.py` 均通过；所有改动文件字节体检 CRLF=0 / NUL=0 / REPL=0。
未运行 Gradle（本机无 JDK）；编译与单测需等 CI 或本机/远端构建确认。
