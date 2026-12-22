# P0 / P1 / P2 全量实施规划

> 基于 `docs/amll-motion-audit-2026-12-21.md`
> 目标版本区间：v1.21.0 ~ v1.23.x
> 编写时间：2026-12-21
> **本文件只做规划，不含任何代码改动**

---

## 0. 三件必须先说清的事

### 0.1 P2 的 ⑦ 会推翻 P1 的一部分前提

上一轮我把 ⑦（放弃 LazyColumn 换绝对定位）标成「建议不做」。你现在说 P2 也要做，
那这个决定就必须**最先定**，因为它决定 P1 怎么做：

| | 保留 LazyColumn | 改用绝对定位 |
|---|---|---|
| P1-④ 亮度层 | 可做（三 Text 叠一层） | 可做（同样） |
| P1-⑤ 逐词遮罩 | 可做（要用 `TextMeasurer` 拿词宽） | **更简单**（自己排版，词宽是已知量） |
| P1-⑥ 换行平衡 | **困难**（要绕过系统换行，插 `\n` 会改行数→改字号对齐） | **更简单**（自己决定断行） |
| P2-⑧ 间奏圆点 | 可做（插一个 item） | 可做（更自然） |
| P2-⑨ BG 行 | **困难**（`isBG` 行要嵌进主行 item） | 可做 |
| P2-⑦ 阶梯延迟 | **做不到** | 就是这个 |

**结论：如果 ⑦ 要做，正确顺序是「先做 ⑦，再做 ⑤⑥⑧⑨」。**
反过来做（先 ⑤⑥ 再 ⑦）等于把同一批代码写两遍。

但 ⑦ 有一个必须先解决的前置问题：**LazyColumn 现在承担的功能，要在绝对定位方案里逐个补回来**。
我在 §7.1 列了完整清单，一共 9 项，其中 3 项是真正的坑（粘性触底、无障碍、`scrollToItem` 语义）。

### 0.2 ⑨ 背景人声没有数据源，这项现在做不了

这是本轮规划里唯一一个「不是技术问题、而是数据问题」的项。

我 grep 了 `QrcParser.kt` / `YrcParser.kt` / `KrcParser.kt` 和四个 source 文件：
**`bg` / `duet` / `role` / `agent` 零命中**。

- QRC 的原始格式里**有** `[角色]` 前缀（QQ 音乐的「对唱」「伴唱」标记），
  但我们的 parser 在 `parseLine` 里只解析 `<start,dur>` 时间片，没有保留角色字段。
- KRC 同理，`[角色]` 在行首，我们剥掉了。
- 网易 / Kuwo / Lrclib 的 LRC 根本没有这个字段。

所以 ⑨ 拆成两步，**第二步能不能做取决于第一步的探查结果**：

1. **⑨a 数据探查**（0.5 天，只读，不改代码）：dump 一批真实 QRC/KRC 原始载荷，
   确认 `[角色]` 标记的出现率和语义。
2. **⑨b 渲染**：只有 ⑨a 确认可用，才做。

如果 ⑨a 发现命中率低于 20%，⑨ 应当降级为 P3。

### 0.3 没有 Compose UI 测试能力，所有视觉改动只能靠肉眼验收

`app/src/test` 有 60 个测试文件，但它们**全是纯逻辑测试**（parser、cache、state machine、math）。
grep `Compose` / `createComposeRule` / `Robolectric` **零命中**。

影响：
- ⑤ 逐词遮罩、④ 亮度层、⑦ 绝对定位——**这三项没有任何自动化回归保护**。
- 唯一能做的是把**纯计算部分**抽成可测函数（边界位置、透明度曲线、弹簧位置、断行 DP），
  渲染部分靠截图对比。
- 这意味着每一项都必须**单独发版 + 你实测确认**，不能攒在一次发版里。

---

## 1. 阶段划分与依赖图

```
阶段 A（债务清理，与视觉无关）
  A1 SeekDetector        ← 无依赖
  A2 时间线差分          ← 无依赖
  A3 歌词清洗管线        ← 无依赖
  A4 精确时间读取        ← 无依赖

阶段 B（文本层，保留 LazyColumn）
  B1 辉光 + 上浮         ← 依赖 A4（需要精确的逐字时间）
  B2 换行平衡 DP         ← 无依赖（但若 ⑦ 要做，这项的产出会被 ⑦ 复用）

阶段 C（架构决策点）
  C0 ⑦ 绝对定位改造      ← 依赖 A2（时间线要能给出行位置）
                            ── 这里是一个分叉 ──

阶段 D（渲染层）
  D1 亮度层              ← 若走 ⑦，依赖 C0；否则无依赖
  D2 逐词遮罩            ← 若走 ⑦，依赖 C0；否则依赖 TextMeasurer 改造
  D3 间奏圆点            ← 依赖 A2
  D4 背景人声            ← 依赖 ⑨a 数据探查

阶段 E（背景，可选）
  E1 取色系统升级        ← 无依赖
```

**关键判断**：`C0` 是分叉点。
- 若**不做** ⑦ → B1、B2、D1、D2 各自独立，可以按任意顺序做。
- 若**做** ⑦ → B2、D1、D2 应当**排在 ⑦ 之后**，否则要写两遍。

---

## 2. P0 详细方案

### A1 — SeekDetector（跳转自动推导）

**为什么先做它**：它是唯一一个「跟视觉完全无关、但能让后面所有事都变简单」的项。
我们连续三版（v1.19.203/205/206）在「重取/换源」上失败，根因就是试图维护
一个无法定义生命周期的标志。这个类把那个标志彻底删掉。

**改动范围**

| 文件 | 改法 |
|---|---|
| `media/SeekDetector.kt` | **新建**。约 90 行，纯逻辑，无 Android 依赖 |
| `lyric/LyricEngine.kt` | 在 `runIndexLoop` 里插一次 `detect()`；把 `isSeek` 结果并入 `_state` |
| `lyric/LyricEngine.kt` | **删除** `forcedIntentActive` / `requestForcedReloadFor` / `FORCED_INTENT_TTL_MS` / `refreshForNotificationTap` 的强制路径 |
| `media/PlaybackMonitor.kt` | 确保 `isPlaying` 在**推位置之前**已更新（SeekDetector 依赖它） |

**核心逻辑**（照 AMLL 的规则，自己重写）

```
detect(timeMs, isPlaying):
  wall = elapsedRealtime()
  若 无基线: 记基线; return false
  若 timeMs < lastMedia: 记基线; return true          // 倒退无条件算跳转
  mediaDelta = timeMs - lastMedia
  wallDelta  = clamp(wall - lastWall, 0, 800)           // 800ms 上限
  记基线
  expected  = if (isPlaying) wallDelta else 0
  tolerance = if (isPlaying) max(150, wallDelta / 2) else 150
  return mediaDelta - expected > tolerance
```

**容易踩的坑（写代码前必须知道）**

1. **`isPlaying` 的时序**：如果先推位置再更新 `isPlaying`，暂停那一刻会被误判成跳转
   （期望值还是 wallDelta，实际 mediaDelta 是 0，drift 是负的 → 不会误判，安全；
   但反过来「恢复播放」那一刻，期望值还是 0，mediaDelta 是正的 → **误判成跳转**）。
   **必须保证 `isPlaying` 在推位置之前已更新。**
2. **`elapsedRealtime` 不能用 `System.currentTimeMillis`**：前者是单调时钟，后者会被 NTP 调整。
3. **`positionMs` 的粒度**：如果 `PlaybackMonitor` 的位置源是 200ms 粒度，
   60fps 推送时会有「每 12 帧跳 200ms」的模式，
   200 > 150 容差 → **每 12 帧误判一次跳转**。
   这条对我们的 `PrecisionMode.pollMs`（省电 200 / 标准 100 / 精准 50）是**真实风险**：
   - 精准 50ms：50 < 150，安全
   - 标准 100ms：100 < 150，安全
   - 省电 200ms：200 > 150，**会误判**
   
   **处理方案**：省电档关闭自动推导（`setEnableAutoSeekDetection(false)` 的等价物），
   或把容差改成 `max(150, pollMs * 1.2)`。我倾向后者——降级档位不该失去跳转检测。

**验证方式**（全部可单测）
- 正常播放 100 帧，每帧 +16ms，无一次跳转
- 拖动进度条 +30 秒，恰好一次跳转
- 暂停 5 秒后恢复，无跳转
- 省电档 200ms 粒度 60fps 推送，无跳转
- 切歌（时间归零），一次跳转

**风险**：中。它是「删代码」而不是「加代码」，删掉的路径如果有别的依赖，会漏。
**必须先 grep 确认所有 `forcedIntentActive` 调用点在删完后没有孤儿引用。**

---

### A2 — 时间线差分 + 高亮保持

**要改的行为**：一行唱完后**不立刻变暗**，保持亮直到下一行开始。

**为什么这是正确行为**（AMLL 的规则）：
> 多行重叠时先唱完的行会陪着后面的行一起亮；
> 句间空隙内上一行也不会提前变暗。

**改动范围**

| 文件 | 改法 |
|---|---|
| `lyric/LyricTimeline.kt` | **新建**。约 180 行 |
| `lyric/LyricEngine.kt` | `runIndexLoop` 改成使用 `LyricTimeline`，输出 `TimelineSnapshot` |
| `ui/screen/HomeScreen.kt` | `index: Int` 参数改成 `snapshot: TimelineSnapshot` |

**`LyricTimeline` 的职责**

```
输入：List<LyricLine>（已清洗）、当前 positionMs、上帧状态
输出：
  highlighted: Set<Int>      要高亮的行（可能多行）
  scrollToIndex: Int         自动滚动目标
  latestHighlighted: Int?    最新高亮行（用于模糊分档）
  isInterlude: Boolean       是否处于间奏
  diff: TimelineDiff         hasChanged / addedHighlighted / removedHighlighted ...
```

**关键规则（三条，缺一不可）**

1. **playing** = 时间落在 `[start, end)` 的行，唱完立刻移出
2. **highlighted** = playing ∪ 已唱完但还没被替换的行
3. **清理旧高亮的唯一条件是「有新行进入 playing」**

第 3 条很容易写错。常见的错误写法是「`endTime < position` 就从 highlighted 里删」——
那会导致句间空隙里上一行提前变暗。

**作用域边界（必须明确）**

`LyricTimeline` 是**纯函数式状态机**，只处理时间→行号的推导。
它**不**处理：
- 滚动（现在是 LazyColumn 的事，⑦ 之后是弹簧的事）
- 渲染（不碰 Compose）
- 歌词加载

这个边界很重要——超过它，这个类就会变成第二个 `HomeScreen`。

**验证方式**（可单测）
- 单行不重叠的歌词，逐帧推进，highlighted 集合的变化序列符合预期
- 两行重叠 1 秒，重叠期间两行都在 highlighted
- 行间空隙 3 秒，空隙期间上一行保持 highlighted
- 行间空隙 8 秒（构成间奏），空隙开始时 highlighted 清空
- 快速 Seek 前后，highlighted 集合正确重建

**风险**：低-中。它是纯逻辑，且有完整单测覆盖。风险在于 `HomeScreen` 的改造引发重组行为变化。

---

### A3 — 歌词清洗管线

**要抄的三条规则**（从 AMLL 的 `optimize-lyric.ts` 转述，不是搬代码）

| 规则 | 参数 | 作用 |
|---|---|---|
| 清洗无意重叠 | 重叠 ≥ 500ms 或 > 下行时长 10% → 保留；否则截断 | 避免「不该高亮的行也高亮」 |
| 提前启动 | 有空隙 → 最多提前 600ms；有重叠 → 提前 400ms 或 重叠×0.7 | 逐字高亮不再「慢半拍」 |
| 主/背景行时间同步 | 取并集 | 为 ⑨ 铺路 |

**改动范围**

| 文件 | 改法 |
|---|---|
| `lyric/LyricSanitizer.kt` | **新建**。约 240 行 |
| `lyric/parser/*.kt` | 四个 parser 出口统一过一遍 sanitizer |
| `lyric/LyricParserTest.kt` | 扩充测试 |

**注意「提前启动」的双向影响**

这条会让歌词**在唱之前就开始亮**。这对逐字是好手感，
但对「整行歌词」是**反效果**——整行歌词本来就没有「擦除」，提前亮等于整行提前变亮。

**处理方案**：只对 `isWordLevel == true` 的行应用提前启动，
整行歌词只做重叠清洗。

**另一个坑**：`cleanUnintentionalOverlaps` 在 AMLL 里是**向后扫所有行**而不是只看相邻行。
注释里给了例子：
```
A  0 - 3000
B  1000 - 2500    ← 有意重叠，保留
C  2950 - 3950    ← A 与 C 只有 50ms 重叠
结果：A 被截断到 2950
```
如果只扫相邻行，A 与 B 是有意重叠 → 直接 break → A 永远不会被截断到 2950。
**必须写成嵌套循环 + 内层 `break` 只在「无重叠」时触发。**

**风险**：中。它会改变已有歌词的显示时序。如果用户习惯了当前的「偏晚」，会觉得「抢拍」。
**建议做成设置项**（默认开启），而不是硬编码。

---

### A4 — 精确时间读取

**问题**：`KaraokeClock` 已经做到了「逐帧推进 + 每 16 帧校准」，
但校准的源是 `LyricEngine.lyricPositionSample()`，
而后者的精度受 `PrecisionMode.pollMs` 限制。

如果 A1 的容差方案选了「按 pollMs 放宽」，这项就不是必需的。
但如果要做 B1（辉光）和 D2（逐词遮罩），**辉光的 1 秒阈值判定需要一个稳定的时间基准**，
否则同一首歌在不同精度档下辉光会时有时无。

**改动范围**：小。`PositionEstimator.kt` 只有 66 行，已有插值逻辑。
只需要在 `KaraokeClock` 的校准里用「插值后的值」而不是「原始上报值」。

**优先级**：如果时间紧，这项可以合并进 B1。

---

## 3. P1 详细方案

### B1 — 辉光 + 上浮

这是**唯一一项「你明确想要、且规则已经完全确定」**的功能。

**触发判据**（照 AMLL 转述，自己实现）

```kotlin
// isCJK 用 Kotlin 的 \p{IsIdeographic}
fun shouldEmphasize(word: LyricWord): Boolean {
    val dur = word.durationMs
    if (dur < 1000) return false
    if (isCJK(word.text)) return true
    val trimmed = word.text.trim()
    return trimmed.length in 2..7
}
```

**注意 CJK 判定的精确性**
AMLL 用的是 `/^[\p{Unified_Ideograph}\u0800-\u9FFC]+$/u`。
`\p{Unified_Ideograph}` 是 Unicode 的「统一表意文字」属性，Kotlin 里对应
`Character.UnicodeScript.HAN` 或其 `IsIdeographic` 属性。
`\u0800-\u9FFC` 这一段把藏文、缅甸文、泰文、老挝文、高棉文全包进来了——
这明显是为了照顾东南亚语言的「按音节计时的文字」。

**建议**：中文场景只需 `Han` + 假名 + 谚文。不要照抄那个宽泛的区间，
否则泰语歌词也会触发辉光（而泰语没有对应字体，辉光会变成方块）。

**动画参数**（全部可从 AMLL 的值转述，自己重写计算）

```
du      = max(1000, wordDuration)              // 用于算幅度
amount  = f(du) : du/2000 后 >1 则 sqrt 否则 立方
blur    = g(du) : du/3000 后 >1 则 sqrt 否则 立方
amount *= 0.6 ; blur *= 0.5
若为整行末词: amount *= 1.6 ; blur *= 1.5 ; du *= 1.2
amount  = min(1.2, amount)
blur    = min(0.8, blur)

每字错峰: wordDelay = (du / 2.5 / 字数) * 字索引
辉光时长 = du         上浮时长 = du * 1.4
上浮比辉光提前 400ms 开始
```

**Compose 实现路径**

辉光用 `Shadow`（`TextStyle.shadow`）还是自绘 `BlurMaskFilter`？

| 方案 | 优点 | 缺点 |
|---|---|---|
| `TextStyle(shadow = Shadow(...))` | 零成本，Compose 原生 | **`blurRadius` 在 API < 28 上不生效**（minSdk 是 26）。且 shadow 只能给一个，无法逐字不同 |
| 自绘 `BlurMaskFilter` | 可控、可逐字、API 26 可用 | 要自己写 `TextRenderer`，失去 Compose 的文本布局 |
| 逐字 `drawText` + `drawIntoCanvas` | 折中：布局仍用 Compose，只把辉光层单独画 | 中等复杂度 |

**我的建议：第三种**。理由：
- 我们已经有 `LyricText` 的双层结构，辉光可以作为**第三层**叠加
- 辉光层不需要精确的文字布局——它是「字的位置 + 半径」的模糊圆
- 可以用 `drawIntoCanvas { it.nativeCanvas.drawText(...) }` 画，
  位置从 `TextLayoutResult.getBoundingBox(charIndex)` 拿

**性能预算**（必须先算清）

一行最多 20 字，每字一个 `BlurMaskFilter` 圆。
`BlurMaskFilter` 在 Android 上是 CPU 光栅化（`RenderEffect` 才是 GPU，API 31+）。
20 个字 × 每字 60×60 像素的模糊 = 72,000 像素的模糊运算/帧。

**这在本机上可能不可行**（我们之前在 `MeshWarp` 上就发现本机 Canvas 有问题）。

**因此 B1 必须先做一个「可行性验证」**（0.5 天）：
在一台真机上画 20 个带 `BlurMaskFilter` 的文字，测帧率。
如果 < 30fps，整个 B1 方案要改（比如改成预渲染的辉光贴图）。

**改动范围**

| 文件 | 改法 |
|---|---|
| `ui/components/LyricEmphasis.kt` | **新建**。幅度计算 + 关键帧（纯函数，可测） |
| `ui/components/LyricText.kt` | 增加辉光层绘制 + 上浮 `graphicsLayer` |
| `lyric/LyricSanitizer.kt` | 增加 `EmphasisPlan`（哪些字要亮，预算一次） |

**风险**：中-高。性能不确定，且这是**新的视觉元素**，你会立刻看出对不对。

---

### B2 — 换行平衡 DP

**这是 P1 里唯一一项「如果不能绕过系统换行就做不了」的**。

**问题**：Compose 的 `Text` 用系统换行（`LineBreak`/`Hyphenation`），
无法指定「在这里断」。要控制断点只能插 `\n`。

但插 `\n` 有副作用：
1. `TextLayoutResult.lineCount` 变化 → 如果布局按行数算高度，整行高度变
2. `maxLines` 交互 —— 我们没设 `maxLines`，安全
3. 逐字擦除的边界计算要**按视觉行**而不是逻辑行（我们现在的 `computeRowProgress` 已经在做这件事）

**结论：可以做，但要在 ⑤ 逐词遮罩之前做**，因为 ⑤ 需要知道每行每字的视觉位置。

**DP 的移植**

AMLL 的 `calcBalancedBreaks` 是 O(n²) DP，n = 一行里的「字/词」数（≤ 50）。
50² = 2500 次迭代，每次几次浮点运算 —— **完全可以在 UI 线程算**，不需要协程。

**权重表**（转述，自己重写）

| 断点位置 | 代价 |
|---|---|
| 标点后 | `-(0.6 × W)²`（奖励） |
| 空格后 | `-(0.4 × W)²`（奖励） |
| CJK 词界 | `+(0.15 × W)²`（惩罚） |
| 其他位置 | `+(0.5 × W)²`（惩罚） |
| 单词本身超宽 | `+(w-W)² × 1000`（重罚） |

其中 `W` = 容器可用宽度。

**首个断点的特例**：AMLL 对**第一个词**和**最后一个词**的 mask 宽度有额外处理
（+1.5 和 +0.5 个羽化带），这跟换行无关，是遮罩的事。

**改动范围**

| 文件 | 改法 |
|---|---|
| `util/LineBreaker.kt` | **新建**。约 220 行，纯函数，可单测 |
| `util/LineBreakerTest.kt` | **新建**。这是少数能完整单测的部分 |
| `ui/screen/HomeScreen.kt` | `AppleLyricLine` 里在 `Text` 之前插一次断行计算 |

**测量前置**：需要「每个候选断点的前缀宽度」。
Compose 的 `TextMeasurer.measure(text.substring(0, i))` 可以给，
但一次测量 50 个前缀 = 50 次布局，太慢。

**优化方案**：用 `TextMeasurer` 一次性测整行，然后用
`TextLayoutResult.getHorizontalPosition(charIndex, usePrimaryDirection = true)`
拿每个字符的 x 坐标。这是**一次布局**，不是 50 次。

> ⚠️ 这个 API 的行为要实测确认。如果 `getHorizontalPosition` 在某一行折行后
> 返回的是「该行内的 x」而不是「整段的 x」，那这套方案要改。
> **这是 B2 的第一个技术验证点。**

**风险**：中。文本测量是 Compose 里最容易出意外的地方。

---

## 4. P2 详细方案

### C0 — ⑦ 绝对定位改造（**分叉决策点**）

**这是整个规划里最贵的一项。**

**为什么要做**：阶梯延迟、逐行弹簧、入场飞入——
这三个效果**在 LazyColumn 里做不到**，因为 LazyColumn 的滚动是一个整体 offset，
无法让每一行有各自的动画。

**LazyColumn 现在承担的功能清单**（要在新方案里逐项补回来）

| # | 功能 | 补法 | 难度 |
|---|---|---|---|
| 1 | 测量（每行高度） | `SubcomposeLayout` 或 `onTextLayout` 回调 | 低 |
| 2 | 回收（只渲染可见行） | 自己维护「可见区间」，用 `key` 之外的判断 | 中 |
| 3 | 滚动位置 | 弹簧 Y（这是我们要的） | 低 |
| 4 | 惯性滑动 | `Animatable` + `velocityTracker` | 中 |
| 5 | 拖动跟手 | `pointerInput` + `detectDragGestures` | 低 |
| 6 | 松手吸附 | `animateScrollToItem` 的等价物 | 中 |
| 7 | 自动跟随当前行 | 弹簧目标 = `scrollToIndex` 的 Y | 低 |
| 8 | 首尾留白（`contentPadding`） | 手工算 `topOffset` / `bottomOffset` | 低 |
| 9 | **粘性触底** | LazyColumn 自带「不能滚过最后一行」 | **中-高** |
| 10 | **无障碍**（TalkBack 逐行朗读） | LazyColumn 自动给每个 item 语义 | **中-高** |
| 11 | `scrollToItem` 的 offset 语义 | 手工算 | 低 |
| 12 | 嵌套滚动协商 | 当前没嵌套滚动，安全 | — |
| 13 | 拖动中不抢滚动 | 现有 `suppressUntil` 逻辑要重做 | 中 |

**第 9、10 两项是真坑**。

- **粘性触底**：LazyColumn 保证「滚不到最后一行之下」，
  它靠的是「content size - viewport size」这个边界。
  绝对定位方案里所有行都是 `offset` 出去的，容器本身尺寸是固定的，
  要自己算「最后一行底部 + 底部留白」这个边界，并且**在弹簧过冲时钳制**。
  AMLL 的做法是 `ScrollInteractionEngine.updateBoundary(min, max)` 返回钳制后的 offset，
  但弹簧的过冲会绕过这个钳制（弹簧自己不知道自己被限制了）。
  **AMLL 靠「每帧算完弹簧位置后再钳一次」解决，我们的弹簧也要这样。**

- **无障碍**：LazyColumn 的每个 item 是一个语义节点，TalkBack 能逐行读。
  绝对定位后所有行都在同一个容器里，TalkBack 会把它们连成一段。
  要补 `Modifier.semantics { }` + `clearAndSetSemantics` 或者手动设 `traversalIndex`。
  **这是合规问题，不是体验问题。**

**分阶段建议**（这是关键）

**不要一次替换**。分三步，每步都能独立发版、独立回滚：

- **C0-a**：抽出 `LyricLayoutEngine`（纯计算：给定行高数组、焦点行、容器高，
  输出每行的目标 Y）。**LazyColumn 继续用**，但滚动位置改为读这个引擎的输出。
  → 这一步没有视觉变化，只是把「布局知识」从 LazyColumn 里拿出来。
- **C0-b**：新增 `AppleLyricCanvas`（绝对定位实现），用**开关控制**，
  默认关闭。此时两套实现并存，可以在真机上 A/B 对比。
- **C0-c**：确认新实现无问题后，删掉 LazyColumn 版本，开关移除。

**这一步的工期估算（这是我唯一敢给相对准的地方，因为它全是机械劳动）**

- C0-a：约 3 天（抽出引擎 + 改 HomeScreen 的滚动逻辑 + 保证行为不变）
- C0-b：约 5 天（新实现 + 补 13 项功能 + 开关）
- C0-c：约 2 天（清理 + 修剩余问题）
- **合计 10 天左右**，且有 2-3 天是「修我没想到的问题」的余量。

**为什么我原本建议不做**：不是技术上做不到，而是这 10 天的机会成本。
现在你要做，那就做，但**必须放在 ⑤⑥ 之前**（见 §0.1）。

---

### D1 — 亮度层 + 暗层副本

**若走 ⑦**：在 `AppleLyricCanvas` 里做，天然合适。
**若不走 ⑦**：在现在的 `AppleLyricLine` 里加第三层 `Text`。

**核心设计（Compose 版）**

```
Box {
    // 暗层：克隆自亮层，无遮罩，alpha 0.70 → 0
    Text(text, color = dimColor, modifier = Modifier.graphicsLayer {
        alpha = 0.70f * (1f - brighten)
        blendMode = BlendMode.Plus
    })
    // 亮层：有逐词遮罩，alpha 0 → 1
    Text(text, color = highlightColor, modifier = Modifier
        .graphicsLayer {
            alpha = brighten
            blendMode = BlendMode.Plus
        }
        // 逐词遮罩在这里
    )
}
```

`brighten` 是 `Animatable`，`tween(450, LinearEasing)`。

**必须处理的三个细节**

1. **切换「有副本/无副本」要瞬时**（AMLL 踩过的坑）：
   刚进入活跃窗口的行不能走 transition，否则「叠一下瞬间过亮再暗回去」。
   Compose 里 `Animatable.snapTo` 是瞬时的，所以**只要保证 `snapTo` 不在动画中途被打断**就行。
2. **活跃窗口 ±2 行**：只为焦点行附近构建副本。
   Compose 里没有「构建副本」这个概念（Text 就是重新组合一次），
   所以「窗口」的收益是**跳过非窗口行的组合**，用 `if (inWindow)` 包住即可。
3. **`BlendMode.Plus` 与 CSS `plus-lighter` 不完全等价**：
   前者在 sRGB 空间相加，后者是「相加后钳到 1」。文字是纯色不透明，
   单层内视觉一致，可以接受。但**双层叠加时会有一点差异**——
   如果实测发现过亮，把暗层的 0.70 调到 0.65 左右。

**风险**：中。它改的是「整行怎么画」，影响所有行。

---

### D2 — 逐词遮罩（替代整行 clipRect）

**这是 P1 里技术含量最高的一项**，也是换行 DP（B2）的消费者。

**目标**：每个字一个独立的渐变遮罩，字与字之间有羽化带，句间停顿不推进。

**Compose 里的实现难点**

CSS 的 `mask-image` + `mask-position` 在 Compose 里**没有直接对应物**。
可选路径：

| 方案 | 做法 | 优点 | 缺点 |
|---|---|---|---|
| ① clipPath 逐字 | 每个字一个 `clipRect`，逐字推进 | 简单 | **没有羽化**，字间是硬边界 |
| ② 渐变 Brush + alpha | 每个字画两次：一次全色、一次渐变遮罩自下而上 | 有羽化 | 每个字要画两次，20 字 = 40 次 draw |
| ③ 单层渐变色 + BlendMode.DstIn | 用一个横向渐变作 alpha 通道，`BlendMode.DstIn` 挖掉 | 有羽化 | 只能有一个渐变，**无法处理「字有自己的偏移」** |
| ④ 逐字独立 `graphicsLayer` + `RenderEffect` | 每个字单独一层 | 完全可控 | **API 31+ 才有 RenderEffect** |

**我的建议：方案 ②**。

理由：它是唯一一个「有羽化 + API 26 可用 + 不需要额外层」的方案。
代价是 40 次 draw call——但文字绘制本身很轻（不是位图），实测应该在可接受范围。

**具体做法**

```kotlin
// 对每个字：
drawText(textLayoutResult, color = highlightColor, topLeft = ..., clipRect = 已唱部分)
// 已唱部分 = 该字在本帧的进度 × 字宽
// 进度来源：KaraokeClock 的 positionMs → 该字的 [start, end) → progress
```

**这就把「整行 clipRect」变成了「逐字 clipRect + 边缘羽化」**。
羽化用「在边界处叠一个 1-2dp 的横向渐变矩形」实现（`BlendMode.DstOut` 挖掉渐变边缘）。

> 注意我们的 `FEATHER_WIDTH = 0.dp` 是**故意设成 0 的**（注释里说 1dp 差别很细微）。
> 换成逐字遮罩后，羽化带应该改成「字高的 0.5 倍」（AMLL 的 `wordFadeWidth = 0.5`），
> 因为逐字遮罩的羽化带是**跨字的**，不是行内的软边。

**停顿处理**

AMLL 的关键设计：两个词之间若有时隙，遮罩**停在原地**，只推进时间轴。

我们现在的 `computeRowProgress` 是「连续推进」。要改成：
```
对每个字：
  若 pos < word.start:  进度 0
  若 pos > word.end:    进度 1
  否则:                 进度 = (pos - word.start) / word.duration
```
这本来就是逐字的，**但我们的实现是「累计权重 + 当前字权重 × 字内进度」**，
在句间空隙里，当前字已经唱完（进度 1），但边界被「累计权重」推到了下一字的位置。
要改的是：**最后一个已唱完的字之后，边界不再推进**。

**改动范围**

| 文件 | 改法 |
|---|---|
| `ui/components/LyricText.kt` | 大改。`computeRowProgress` 重写为 `computeWordProgress` |
| `ui/components/LyricText.kt` | 绘制从「两层 Text + clipRect」改成「逐字 drawText」 |
| `util/KaraokeProgress.kt` | **新建**。纯计算，可单测 |

**风险**：高。这是我们**反复迭代过**的部分（v1.8.3 重做、v1.12.x 多次修），
动它必然会有回归。**必须单独的版本号 + 你实测确认**。

---

### D3 — 间奏圆点

**独立性最好的一项**。它不碰歌词渲染，只是「在合适的位置插一个组件」。

**触发判据**

```
两行之间的空隙 ≥ 7000ms → 间奏
锚点 = 空隙前最后一行
```

**编舞时间轴**（转述 AMLL 的编排，自己实现）

```
总时长 = 空隙长度
入场等待 delayEndMs =
    首行之前（anchorIndex == -1）→ 0
    其他 → 500ms
bodyMs = 总时长 - delayEndMs - 1000ms（退场总时长）

若 bodyMs < 910ms → 不显示（连入场都放不下）
若 bodyMs < 3000ms → 降级：不呼吸，三点直接全亮
否则 → 呼吸模式：
    周期数 = max(1, floor(bodyMs / 4000))
    周期 = bodyMs / 周期数          ← 拉伸到刚好填满
    每点段落 = round((bodyMs + 750) / 3)
    第三点时长 = bodyMs - 段落 × 2
    第三点目标 = 第三点时长 / 段落   ← 只亮一部分，退场补齐

退场（1000ms）：
    0-750ms  从 1.0 放大到 1.25（蓄力）
    750-1000ms 从 1.25 缩到 0.4
    最后 250ms 渐隐
```

**呼吸曲线**（这是精髓，不是简单正弦）

```
angle = 4π·t
s = sin(angle) ; c = cos(angle)
progress = t - 0.084·s + 0.008·(1-c) + 0.0046·s·(c-s)
```

叠加了两次谐波修正，让呼吸「起快落慢」，像真人。

**圆点透明度**：`0.2 → 0.9`
**入场错峰**：每点晚 `80ms`，各自 `750ms` 淡入，缓动 `t²`

**改动范围**

| 文件 | 改法 |
|---|---|
| `ui/components/InterludeDots.kt` | **新建**。约 300 行 |
| `util/InterludeChoreography.kt` | **新建**。纯计算（时间→透明度/缩放），可单测 |
| `ui/screen/HomeScreen.kt` | 在 `LazyColumn`/`Canvas` 里插入（取决于 ⑦） |

**风险**：低。独立组件，不影响现有逻辑。**这是 P2 里最安全的一项，可以先做。**

---

### D4 — 背景人声 / 对唱

**前置：⑨a 数据探查**（见 §0.2）。

**如果数据可用**：

1. `LyricLine` 加 `isBg: Boolean` / `isDuet: Boolean`
2. `QrcParser` / `KrcParser` 保留 `[角色]` 前缀
3. `LyricSanitizer` 做主/BG 时间同步（A3 已含）
4. 渲染：主行 + BG 行组成一个「组」，BG 行有独立的 `slideY` 弹簧

**如果数据不可用**：

降级方案是「**不按 isBG 标记，而是按时间重叠自动识别**」：
```
若两行的 [start, end) 有 ≥ 80% 重叠，且两行文本不同
→ 认为是「同时有两个声部」
→ 较短的那行当 BG 行
```
这个启发式在副歌合唱段落会误判（主唱 + 和声本来就是这样），
但**误判的后果是「多显示一行小字」**，比「完全不显示」好。

**风险**：高（数据不确定 + 视觉影响大）。**这是唯一一项我建议先探查再承诺的。**

---

## 5. P0/P1/P2 之外，我建议顺手做的两项

### E1 — 取色系统升级（LAB 聚类）

**这件事的独立性最高，收益也很确定。**

我们现在的 `AlbumTextColor` 是「单一主色 + RGB 对比度求解」。
AMLL 的 `palette/` 是「LAB 空间 K-Means + 八叉树 + 择优 + LRU 缓存」。

**直接可用的两条经验**（都来自代码注释，不是猜的）：

1. **LAB 空间的 L 通道才是人眼感知亮度**。我们现在用的是 `rgbLStarIsDark` 这类近似，
   在饱和色上会错（比如纯蓝 `#0000FF` 的 RGB 亮度是 29，但人眼感知亮度是 32；
   纯黄 `#FFFF00` 的 RGB 亮度是 226，感知亮度是 97）。判「亮底用深字」时，
   纯黄底的误判是最明显的。
2. **`auto` 择优要先比「颜色数」再比「分散度」**。注释里点出了一个坑：
   > 「重复恰恰会拉低分散度，于是在亮色分支里被当成『更聚拢』选中」

**改动范围**：`util/AlbumTextColor.kt` + 新建 `util/Palette.kt`。
**风险**：低（纯计算 + 可单测）。**如果 B1/D2 的视觉改动让你焦虑，先做这个缓冲。**

### E2 — 逐词遮罩的「停顿」修正（最小可行版）

如果 D2 的完整改造风险太高，可以先只做这一小块：

**现在的行为**：句间空隙里，擦除边界继续往前爬。
**改成**：边界的推进**只在有字的区间内**，空隙里停住。

这一处改动只动 `computeRowProgress`，不动绘制结构。
**它是 D2 的 60% 收益、20% 的风险。**

---

## 6. 完整依赖图与建议顺序

```
                    ┌─────────────────────────────────────┐
                    │  第 1 批（可与视觉并行，互不干扰）    │
                    │  A1 SeekDetector                    │
                    │  A3 清洗管线                        │
                    │  E1 取色升级                        │
                    └──────────────┬──────────────────────┘
                                   │
                    ┌──────────────▼──────────────────────┐
                    │  第 2 批（时间线，影响所有下游）      │
                    │  A2 时间线差分                      │
                    │  A4 精确时间                        │
                    └──────────────┬──────────────────────┘
                                   │
              ┌────────────────────┴────────────────────┐
              │                                         │
   ┌──────────▼─────────────┐          ┌───────────────▼──────────────┐
   │  路线甲：保留 LazyColumn │          │  路线乙：C0 绝对定位改造       │
   │                        │          │                              │
   │  B1 辉光               │          │  C0-a 抽布局引擎（无视觉变化） │
   │  E2 停顿修正（最小版）   │          │  C0-b 新实现 + 开关           │
   │  D1 亮度层             │          │  C0-c 切换并删旧              │
   │  B2 换行 DP            │          │       ↓                      │
   │  D2 逐词遮罩           │          │  B1 辉光                     │
   │  D3 间奏圆点           │          │  B2 换行 DP（更简单）         │
   └──────────┬─────────────┘          │  D2 逐词遮罩（更简单）         │
              │                        │  D1 亮度层                   │
              │                        │  D3 间奏圆点（更自然）         │
              │                        └───────────────┬──────────────┘
              └────────────────┬───────────────────────┘
                               │
                    ┌──────────▼──────────┐
                    │  第 3 批             │
                    │  D4 背景人声（需探查） │
                    └─────────────────────┘
```

**我的建议：走路线甲，先不做 C0。**

理由不是「⑦ 不值得」，而是**顺序风险**：
- C0 有 13 项要补的功能，其中 2 项（粘性触底、无障碍）是**合规级**的坑
- 它会一次性推翻所有现有的滚动调优（v1.10.0 ~ v1.13.10 那十几版全是在修滚动）
- 而 B1/E2/D3 这些**独立、低风险、能立刻看到效果**的项，做完再回来做 C0 也不迟

**但如果你坚持 ⑦ 也要做**，那就**必须把 C0 提到最前面**（在 B1 之前）。
否则 B2/D2 会写两遍。

---

## 7. 风险清单（按「会痛多久」排序）

| 风险 | 影响 | 缓解 |
|---|---|---|
| **D2 逐词遮罩引发逐字回归** | 高（这是反复修过的部分） | 先做 E2 最小版验证手感；D2 单独发版 |
| **C0 的粘性触底 / 无障碍** | 高（合规级） | 分三步，每步可回滚；C0-b 用开关并存 |
| **B1 的 BlurMaskFilter 性能** | 中-高（可能整项推翻） | **先做 0.5 天的可行性验证** |
| **A3 清洗管线改变时序观感** | 中（用户会觉得抢拍） | 做成设置项，默认开 |
| **D4 数据源不存在** | 中（整项可能做不了） | 先做 ⑨a 探查，别先写渲染 |
| **A1 省电档误判跳转** | 中（歌词会频繁重置） | 容差按 pollMs 放宽，不用固定 150ms |
| **B2 的 getHorizontalPosition 行为** | 中 | 第一个技术验证点，先写 20 行 demo 验 |
| **没有 UI 测试** | 贯穿全程 | 所有纯计算抽成可测函数；渲染靠截图 |

---

## 8. 验收标准（每项做完要能回答这四个问题）

1. **行为对不对**：能不能用一句话说清「它现在做什么、以前做什么」
2. **有没有回归**：现有 60 个单测是否全绿；有没有哪个是「改了断言才过」的
3. **性能有没有变差**：`PerformanceBaselineTest` 是否通过；真机帧率有没有掉
4. **能不能回滚**：有没有开关，或者至少能不能用一次 `git revert` 干净撤掉

第 4 条我特别强调——**我们之前在这上面吃过亏**（v1.19.203 那版，回滚时连带把别的改动也带走了）。

---

## 9. 如果只能做三件

如果实际推进不了这么多，**按这个优先级砍**：

1. **A1 SeekDetector** —— 它不是视觉改进，是「不再重复犯错」的保障
2. **B1 辉光** —— 你明确要的效果，规则已完全确定
3. **D3 间奏圆点** —— 独立性最好，7 秒的空白变成演出，感知提升最大

这三项的共同特点：**都不碰现有的逐字擦除逻辑**。
而 D2（逐词遮罩）恰恰是「最想要、也最容易出事」的那一项——
它值得做，但应该放在「你已经确认前三项都稳了」之后。