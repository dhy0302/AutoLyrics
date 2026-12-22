# AMLL 动效全量通读与可行性评估

> 对象：`Steve-xmh/applemusic-like-lyrics`（main-xmh 分支，core 包 v0.6.0）
> 时间：2026-12-21
> 目的：把它**所有**动效机制逐条读清，判断哪些能落到 AutoLyrics
> 代码规模：`packages/core/src` 约 9,000 行 TS/GLSL，`lyric` 包约 2,200 行，`ttml` 包约 2,700 行

---

## 0. 先说结论

上一轮我给的三档方案（Spring 滚动 / 分层重构 / TTML 支持）**低估了这个仓库**。
通读后确认：它真正值钱的东西不是「spring」，而是下面六样**我们这个项目完全没有**的机制。

| # | 机制 | 我们的现状 | 价值 | 移植难度 |
|---|---|---|---|---|
| 1 | **亮度层 + 均匀暗层副本**（LineBrightness） | 无。当前行与未唱行靠两层 Text 叠 clip | ★★★★★ | 低 |
| 2 | **逐词遮罩（mask-position 推进）** | 整行单一 clipRect，字间只有累计权重 | ★★★★☆ | 中 |
| 3 | **强调辉光（emphasize）** | 无。上次逆向 Salt 没找到触发规则 | ★★★★☆ | 中（规则已知） |
| 4 | **时间线差分（TimelineDiff）** | `indexAt()` 每帧线性扫，只有 index 变了才做事 | ★★★★★ | 低 |
| 5 | **跳转自动推导（SeekDetector）** | 无。重取/换源反复出错就栽在这 | ★★★★★ | 低 |
| 6 | **行高前缀和 + 双层排版会话** | LazyColumn 自己管 | ★★☆☆☆ | 不适用 |

另有三个**不该碰**的：Titanium 背景（364 行 GLSL，我们没 GPU 管线）、
Isolation 背景（同理）、mesh 网格渐变（已有 MeshWarp，方向不同）。

---

## 1. 歌词动效的完整清单（这是重点）

AMLL 一行的动效，是**六层独立机制**叠出来的。分开看每一层都很朴素，
合起来的观感才是「像 Apple Music」。按 DOM 层级从上到下：

```
lyricLineWrapper            ← 弹簧 Y / opacity / blur（整组，含背景人声）
  └ lyricLine               ← 弹簧 scale（当前行 1.0，非当前行 0.97）
      └ lyricMainLine       ← 亮度层本体（mix-blend-mode: plus-lighter）
      │   └ span.emphasize  ← 辉光 + 上浮（WAAPI，逐字）
      │       └ span(char)  ← 逐字缩放/位移/textShadow
      └ lyricMainLineDim    ← 均匀暗层副本（绝对定位，克隆自上面那层）
      └ lyricSubLine        ← 翻译 / 音译
      └ bgWrapper           ← 背景人声（独立弹簧 slideY + scale）
```

### 1.1 亮度层（LineBrightness）—— 我们最缺的一层

**它解决的问题**：当前行要「亮」，但它同时在做逐字擦除（有的字已唱、有的没唱）。
如果直接用遮罩做明暗，遮罩每帧都要重算渐变停点，浏览器无法把它交给合成器。

**它的做法**（`line-brightness.ts:12-30` 的 KDoc 说得很清楚）：

1. 把这一行克隆一份，去掉所有遮罩，作为**均匀暗层**（`opacity: 0.2`），
   绝对定位盖在原行正下方。
2. 原行（**亮层**）保留逐词遮罩，`--bright-mask-alpha: 1` / `--dark-mask-alpha: 0.4`，
   遮罩渐变停点**固定不变**，永远只有这两个值。
3. 两层都 `mix-blend-mode: plus-lighter`。
4. 想「点亮」这一行 → 亮层 opacity 0→1，暗层 opacity 0.2→0，
   两条 `transition: opacity 0.45s ease-out` 交叉淡入。

**为什么这是关键**：整行的明暗完全由**两个 opacity** 表达，
而 opacity 是合成器属性——浏览器不用重绘文字，直接在 GPU 上混。
逐词遮罩的渐变停点固定，只在「唱到哪个字」时移动 `mask-position`，
那也是一个合成器属性。

> 我们的现状（`LyricText.kt:61-67` 的注释写了）：双层 Text 叠 clipRect。
> 这个方法本身没错，但它把「明暗」和「擦除」绑在同一层上：
> 边界一动，整行文字必须重绘。AMLL 把它们拆开了。

**移植到 Compose 的对应做法**：

```kotlin
// 亮层：正常绘制，仅当前行显示
// 暗层：同一段文字，alpha 固定 0.70（对应 --dark-mask-alpha 0.4 的观感），
//       blendMode 用 Plus（对应 plus-lighter），画在亮层之前
Box {
    if (showDimLayer) {
        Text(text, color = dimColor, modifier = Modifier.graphicsLayer {
            alpha = 0.70f * (1f - brighten)
            blendMode = BlendMode.Plus
        })
    }
    Text(text, color = highlightColor, modifier = Modifier.graphicsLayer {
        alpha = brighten
        blendMode = BlendMode.Plus
    })
}
// brighten 由 Animatable 在 450ms 内 0↔1
```

注意 Compose 的 `BlendMode.Plus` 与 CSS `plus-lighter` **不完全等价**：
CSS 的 plus-lighter 是「相加后钳到 1」，Compose 的 `Plus` 在 sRGB 空间做相加。
文字是纯色不透明，两者在单层内视觉一致，可以接受。

**坑**（`line-brightness.ts:471-509` 那段注释专门讲这个）：
切换「有副本 / 无副本」时**必须瞬时完成**，不能走 transition。
否则刚进入活跃窗口的行会「叠加瞬间过亮再暗回去」，刚离开的会「图层剥离瞬间消失再出现」。
它的做法是临时把 `transition` 设成 `none`，切完类名后**推迟两帧**才恢复——
推迟一帧不够，因为类名切换可能发生在 rAF 之外的任务里（宿主直接推进度时就是），
那一帧的执行顺序是「rAF 恢复 transition → 样式重算」，恢复先于提交，等于没抑制。

> 这个坑我们在 v1.19.210 踩过一次同类：淡化在错误的位置推进，
> 结果中段露出底色。区别是 AMLL 这里是**明暗层级**，不是淡化。

**活跃窗口**：`BRIGHTNESS_WINDOW_LINES = 2`（`base/index.ts:59`）。
副本只为「焦点行 ± 已高亮行 ∪ 上下各 2 行」构建，超出就回收。
回收还要等 `BRIGHTNESS_SETTLE_MS = 500`（略大于 450ms 的过渡时长），
否则淡出会被截断。

---

### 1.2 逐词遮罩（mask）—— 字间过渡的真正来源

**核心技巧**（`animator-web.ts:127-172` + `utils.ts`）：

每个词元素挂一条**自己宽度 2 倍 + 一个羽化带**的横向渐变遮罩：

```ts
// utils.ts
const bright = "rgb(0 0 0 / var(--bright-mask-alpha, 1))";
const dark   = "rgb(0 0 0 / var(--dark-mask-alpha, 1))";

// width 是「羽化带宽度 / 词总宽」的比例
totalAspect = 2 + width
leftPercent  = 50 - (width / totalAspect) * 50
rightPercent = 50 + (width / totalAspect) * 50
gradient = `linear-gradient(to right, ${bright} ${leftPercent}%, ${dark} ${rightPercent}%)`
maskSize = `${totalAspect * 100}% 100%`
```

然后**只动 `mask-position`**，从 `-词宽 - 羽化带` 推到 `0`。
Web Animations API 生成一条按时间轴的关键帧序列，`currentTime` 由播放进度驱动。

**它比我们现在的做法好在哪**：

| | 我们的 clipRect | AMLL 的逐词 mask |
|---|---|---|
| 字间过渡 | 累计权重连续，数学上平滑 | 每词一个羽化带，物理上独立 |
| 长行 | 一个 clipRect 跨越全行 | 每词独立，词与词之间不会互相拖 |
| 停顿处理 | 无（时间连续推进） | 有（`advancePauseTimeline`，静止期不推进位置） |
| 变速/慢词 | 无（匀速） | 有（按词的真实时长均摊） |

**羽化带宽度**：`wordFadeWidth` 默认 `0.5`（`base/index.ts:284`），
注释明确写了：iPad 版 Apple Music 是 0.5，Android 版是 1.0。
单位是「词高度的倍数」——注意是**高度**不是宽度，
因为 CJK 字宽≈字高，用高度能同时适用中英文。

**我们的 `FEATHER_WIDTH = 0.dp`**（`LyricText.kt:93`）是硬边界。
把它改成「按字高比例」就能对上 AMLL 的手感，
但那要求整个擦除机制从「整行 clipRect」换成「逐字独立渐变」——
不是改一个常量的事。

**停顿区间**（`advancePauseTimeline`，`animator-web.ts:213-224`）：
两个词之间若有时隙，遮罩**停在原地不动**，只推进时间轴。
我们现在的实现是「连续推进」，句间空隙会让边界一直往前爬，
直到下一个词开始。这个差异在小句号后 2 秒的停顿里很明显。

---

### 1.3 强调辉光（emphasize）—— 这是你要的「末尾一两个字」规则

**触发条件**（`base/line.ts:80-88`）：

```ts
static shouldEmphasize(word: LyricWord): boolean {
    if (isCJK(word.word)) return word.endTime - word.startTime >= 1000;

    return (
        word.endTime - word.startTime >= 1000 &&
        word.word.trim().length <= 7 &&
        word.word.trim().length > 1
    );
}
```

KDoc 原话：「果子（Apple）在对辉光效果的解释是一种强调（emphasized）效果」。

**规则翻译**：

- **CJK 词**（中文/日文/韩文）：**时长 ≥ 1000ms** 就触发。
- **非 CJK 词**（英文等）：时长 ≥ 1000ms **且** 长度 2~7 个字符。

这就是「末尾一两个字才有辉光」的真正原因——**不是位置规则，是时长规则**。
歌曲末尾那两三个字常常拖长音（≥1 秒），中间的字每个只有 200~300ms，
自然不满足。你在 Salt 里逆向找了很久的那条规则，本质是这一条。

> 另外 `buildWord`（`lyric-line.ts:432-435`）有个额外条件：
> `isLastWord = merged.word.includes(lineWords[lineWords.length - 1].word)`
> ——整行最后一个词会额外加强 1.6 倍幅度、1.5 倍模糊、1.2 倍时长
> （`calculateEmphasizeParams`，`emphasize/index.ts:120-126`）。
> 这才是「末尾」的来源：**末尾那个词即便够不到 1 秒，也因为它已经被
> `shouldEmphasize` 选中，才享受这个加强**。

**动画本体**（`emphasize/index.ts`）——每个字两条 WAAPI 序列：

**A. 辉光 + 缩放（`generateGlowKeyframes`）**
- 32 帧（`ANIMATION_FRAME_QUANTITY = 32`），不是逐帧算，是预生成
- `textShadow: 0 0 ${min(0.3, blur*0.3)}em rgba(255,255,255, ${glowLevel})`
- `glowLevel = transX * blur`
- 缩放 `1 + transX * 0.1 * amount`
- X 位移 `-transX * 0.03 * amount * (总字数/2 - 字索引)` ← **字与字互相推挤**
- Y 位移 `-transX * 0.025 * amount`

**B. 上浮（`generateFloatKeyframes`）**
- 正弦半周期：`y = sin(x * π)`，位移 `-y * 0.05em`
- 背景人声 ×2
- **比辉光提前 400ms 开始**（`delay: wordDelay - 400`）
- `composite: "add"`（与辉光叠加而不是覆盖）

**幅度计算**（`calculateEmphasizeParams`）：
```ts
du = max(1000, duration)
amount = du / 2000;  amount = amount > 1 ? sqrt(amount) : amount³
blur   = du / 3000;  blur   = blur > 1 ? sqrt(blur) : blur³
amount *= 0.6;  blur *= 0.5
if (isLastWord) { amount *= 1.6; blur *= 1.5; du *= 1.2 }
amount = min(1.2, amount);  blur = min(0.8, blur)
```
**字与字的错峰**：`wordDe = de + (du / 2.5 / anchorCharCount) * i`
——同词内每个字延迟一点点，形成「依次亮起」。

**非末词还额外受更弱的时钟**：辉光时长 `du`，上浮时长 `du * 1.4`。

**移植到 Compose 的可行性**：**高**。
`textShadow` → Compose 的 `Shadow(color, offset, blurRadius)`（API 28+）
或 `android.graphics.BlurMaskFilter` + 自绘 Text（我们在 Salt 逆向里已确认 Salt 用后者）。
32 帧关键帧 → `Animatable` 或者直接 `withFrameNanos` 里按 `x` 算，
因为关键帧函数是**解析的**，不需要查表——AMLL 预生成 32 帧纯粹是为了喂 WAAPI。
**上浮用 `graphicsLayer.translationY`，辉光用 `Shadow`，两者 `BlendMode.Plus` 叠加。**

---

### 1.4 弹簧（spring）—— 参数比算法重要

`utils/spring.ts` 是 `github.com/pushkine/` 的 MIT 实现，
**解析解，不是数值积分**：

```ts
// 过阻尼分支（damping >= 2√(stiffness·mass)）
pos(t) = to - (delta + t·leftover) · e^(t·angular_frequency)

// 欠阻尼分支
pos(t) = to - (cos(t·dfm)·delta + sin(t·dfm)·leftover) · e^(t·dm)
```

**关键点：它是闭式解**。给定 `(from, velocity, to, params)`，
任意 `t` 时刻的位置直接算出，不需要迭代。
我们现在的 Compose `Animatable`/`spring()` 是**数值积分**（每帧迭代），
在参数突变时会有轻微的相位不连续。AMLL 的做法是每次参数变就 `resetSolver()`，
把当前**速度**作为初值传给新解，所以参数切换是无缝的。

> 这正是我在你之前问「甲+乙」时提到的 `Animatable` 方案的上位替代。
> 但注意：**闭式解需要自己在 `withFrameNanos` 里调 `update(delta)`**，
> 不能用 Compose 的 `Animatable`——那个不接受外部传参。

**参数表**（`base/spring.ts`，比我上一轮说的更细）：

| 场景 | stiffness | damping | 说明 |
|---|---|---|---|
| 慢速（Seek / 间奏 / 首尾行） | 90 | 15 | 固定 |
| 中速（曲末） | 140 | 22 | 固定 |
| 正常播放 | 170 → 220 | `√stiffness × 2.2` | 按**相邻两行时间差**动态调 |

动态调法则（`base/spring.ts:57-77`）：
```ts
clamped = clamp(intervalMs, 100, 800)
ratio   = 1 - (clamped - 100) / (800 - 100)
ratio   = ratio ** 0.2                    // 开五次方，偏向更快的速度
stiffness = 170 + ratio * (220 - 170)
damping   = sqrt(stiffness) * 2.2
```
即：**行间隔越短 → stiffness 越高（越快）**。
`ratio ** 0.2` 这个开方是精髓——它让 100ms 与 800ms 的差异被压缩到
stiffness 170 vs 220 这个很窄的区间里，观感上「总是差不多快」。

**缩放弹簧**（`base/index.ts:192-201`）：
```ts
scaleSpringParams    = { mass: 2, damping: 25, stiffness: 100 }   // 主行
scaleForBGSpringParams = { mass: 1, damping: 20, stiffness: 50 }  // 背景人声
```
缩放范围：当前行 1.0，非当前行 **0.97**（`SCALE_ASPECT = 97`），
背景人声非当前行 **0.75**。

> 我们的 `ACTIVE_FONT_SCALE` 用的是**改字号**而不是 scale
> （`AppleLyricLine` 注释里解释了为什么：缩放不改布局尺寸，行距不跟）。
> AMLL 用 scale + `transform-origin: left`，而且它**每行是绝对定位的**
> （`lyricLineWrapper { position: absolute }`），根本不存在「布局尺寸」问题。
> 我们用 LazyColumn，所以改字号是对的，不该照搬 scale。

---

### 1.5 阶梯延迟（stagger）—— 「波浪式跟上」的来源

`base/index.ts:967-997`：

```ts
let delay = Duration.ZERO;
let baseDelay = strategy.disableStagger ? ZERO : Duration.fromSecs(0.05);

for (每个可见行) {
    group.setTransform(curPos, snapPosY, delay, ...);
    
    if (curPos + lineH >= 0) {          // 只对屏幕上方的行
        delay += baseDelay;
        if (i >= scrollToIndex) baseDelay *= (1 / 1.05);   // 衰减 5%
    }
}
```

即：**从当前行往后，每行比上一行晚 50ms，且延迟本身每行衰减 5%。**
视觉上是「一整列歌词像多米诺一样依次滑入，越往下越紧凑」。

- `disableStagger: true` 的场景：滚动、Seek、重建、Resize（见 `LayoutReasonStrategyMap`）
- 只有 `PlaybackTick`（正常播放）才开

**这个我们完全没有**。LazyColumn 的 `animateScrollToItem` 是一个整体滚动，
不可能让每一行有各自的延迟。要移植必须放弃 LazyColumn——
这是 `lyricLineWrapper { position: absolute }` 的含义：
**所有行绝对定位，Y 由弹簧逐个算，根本不用滚动容器。**

> 这是最大的一处架构冲突。我们现在的 LazyColumn 方案换来的是
> 「Compose 自动测量、自动回收、自动滚动」，代价是放弃逐行弹簧。

---

### 1.6 模糊（blur）—— 按距焦点的行数分档

`base/index.ts:1065-1087`：

```ts
distance = index < scrollToIndex
    ? |scrollToIndex - index| + 1     // 已唱过的行，距离 +1
    : |index - latestHighlightedIndex| // 未唱的，距离到最新高亮
level = 1 + distance
blur  = min(5, level)                  // 上限 5px
if (窄视口 width <= 1024) blur *= 0.8
```

- 焦点行本身 `blur = 0`
- 触摸拖动中 `blur = 0`（`isTouchScrolled`）
- 视口外 `blur = 0`
- CSS 门槛：变化 ≥ 0.05 才写 style（`lyric-group.ts:184-188`）

**注意**：`filter: blur()` 是**重绘属性**，AMLL 靠
`contain: layout style paint` + `content-visibility: auto` 让浏览器
只为可见行光栅化。Compose 里 `Modifier.blur()` 在 Android 12+ 走 `RenderEffect`（GPU），
12 以下走 RenderScript（很慢）。**低端机上是真·性能杀手**。

> AMLL 的 README 自己写了：30fps 需要 3.0GHz CPU。
> 它是个桌面/Web 项目，性能预算和手机完全不同。

---

### 1.7 背景人声行（bgWrapper）—— 独立的第二套弹簧

`lyric-group.ts:112-227`：

- 独立的 `bgSlideY` 弹簧，初始 `-80`（或 `+80`，看是否前置）
- `activeProgress = clamp01(1 - |slideY| / 80)`
- `scale = 0.8 + activeProgress * 0.2`（0.8 → 1.0）
- `translateY = (slideY / 100) * bgHeight`（注意除以 100 不是 80，故意的）
- 前置背景行（`bgWrapperTop`）额外给 `margin-top: -height * (1 - activeProgress)`
  避免展开时把主行往下挤

**背景人声的入场顺序**（`lyric-group.ts:130-138`）：
比较 `bgLine.words[0].startTime` 与 `mainLine.words[0].startTime`，
谁先唱谁在上面。可以用 `setAlwaysPostpositionBackground(true)` 强制永远在下方。

**我们完全没有这个功能**——连 `isBG` 字段都没有（我 grep 过，零命中）。

---

### 1.8 间奏圆点（interlude dots）—— 全套编舞

这是整个仓库里**代码密度最高**的一段（`base/interlude-dots.ts` 648 行）。

**触发**：两行之间空隙 **≥ 7000ms**（`MIN_INTERLUDE_GAP`）。
锚点是「空隙前最后一行」，`-1` 表示第一句之前。

**时间编排**（`setInterlude`，第 153-219 行）：

```
|← delayEndMs →|←──────── bodyMs ────────→|←── EXIT_TOTAL_MS ──→|
     500ms              呼吸 + 三点依次亮         1000ms 退场
  （非首句才等）                                    750 放大 + 250 缩小 + 250 渐隐
```

- `bodyMs = 剩余时长 - delayEndMs - 1000`
- 若 `bodyMs < 910`（`DOT_ENTER_TOTAL_MS`）→ **直接不显示**
- 若 `bodyMs < 3000` → 降级 `fallback-hold`（不呼吸，三点直接全亮）
- 否则 `breathe`：
  - `breatheCycles = floor(bodyMs / 4000)`，至少 1
  - `breathePeriodMs = bodyMs / breatheCycles` ← **把周期拉伸到刚好填满**
  - `segmentMs = round((bodyMs + 750) / 3)`
  - `dot3DurationMs = bodyMs - segmentMs * 2`
  - `dot3Target = dot3DurationMs / segmentMs` ← 第三颗只亮一部分，退场时补齐

**呼吸曲线**（`breathingProgress`，第 586-593 行）——这是个很讲究的近似：
```ts
angle = 4π·t
s = sin(angle), c = cos(angle)
return t - 0.084·s + 0.008·(1-c) + 0.0046·s·(c-s)
```
不是简单的 `sin(2πt)`，而是叠加了两次谐波修正，让呼吸的**起落不对称**
（吸气快、呼气慢），更像真人呼吸。

**缩放**：`1 → 1.25 → 1`，用上面的曲线映射。
**圆点透明度**：`0.2 → 0.9`（`DOT_INACTIVE_OPACITY` / `DOT_ACTIVE_OPACITY`）。
**入场错峰**：每颗晚 `80ms`，各自 `750ms` 淡入，用 `t²` 缓动（先慢后快）。
**退场**：750ms 放大到 1.25 蓄力 → 250ms 缩到 0.4 → 最后 250ms 渐隐。

> 这套东西的价值在于**它把「等待」变成了演出**。
> 我们目前 7 秒的前奏是纯粹的空白。

---

### 1.9 入场动画（从屏幕外飞入）

`lyric-group.ts:33`：新建的组 `posY.setPosition(window.innerHeight * 2)`。
然后 `rebuildLyricView` 时 `LayoutReason.RebuildView` **不禁用弹簧**
（`LayoutReasonStrategyMap` 里 `snapPosY: false`），
所以每一行会从屏幕下方两倍高度处**弹簧飞入**。

`consts.ts:113` 的注释专门解释这点：
> 「RebuildView 时也不应该瞬移 Y 轴，因为载入歌词时有一个歌词行
> 从底部远处飞入的动画，需要弹簧来动画」

---

## 2. 时间线引擎（TimelineController）—— 这才是最该抄的

733 行，但它干的事极其清晰。

### 2.1 三层状态：playing / highlighted / scrollTo

| 集合 | 含义 | 生命周期 |
|---|---|---|
| `playingGroups` | 时间落在 `[start, end)` 的行 | 唱完立刻移出 |
| `highlightedGroups` | 真正要显示为「亮」的行 | 唱完后**继续亮**，直到下一行开始 |
| `scrollToIndex` | 自动滚动对齐目标 | 只在歌词更替时更新 |

**关键规则**（`performPlayback`，第 392-474 行）：

> 「清理旧高亮的唯一条件是**有新歌词进入播放状态**」

即：一行唱完后**不会自己变暗**，会一直亮着，等下一行开始才熄灭。
这样「多行重叠时先唱完的行会陪着后面的行一起亮」，
「句间空隙内上一行也不会提前变暗」。

**我们现在的 `indexAt()`** 是「当前位置落在哪一行」，只有一个 index。
所以我们的行为是「上一行瞬暗、下一行瞬亮」——
这正是你觉得「切得突兀」的根源之一（不只是背景）。

### 2.2 差分（TimelineDiff）

`sync()` 返回的不是全量状态，而是**增量**：

```ts
interface TimelineDiff {
    hasChanged: boolean          // 有任何变化吗
    isTimeJumped: boolean        // 这次是跳转吗
    addedPlaying / removedPlaying
    addedHighlighted / removedHighlighted
    isInterludeChanged
    isScrollToChanged
    isEndOfSongChanged
}
```

UI 层拿到 `hasChanged === false` 就**直接 return，跳过整个 calcLayout**。
`base/index.ts:671-673`：

```ts
if (!diff.hasChanged) return;
```

**意义**：一帧里绝大部分时间是什么都没变的（两行之间的 3 秒里，
每一帧都是 `hasChanged: false`）。这个 early-return 让整个排版计算
从「每帧都跑」变成「只在事件发生那几帧跑」。

**我们的现状**：`indexAt(lines, positionMs)` 每帧线性扫一遍列表
（`LyricParser.kt:98`）。行数少时无所谓，但每帧都在做无用功。

### 2.3 跳转自动推导（SeekDetector）—— 我们反复出错的地方

`seek-detector.ts`，109 行，逻辑如下：

```
基线（首次调用）           → 不是跳转
时间倒退                   → 是跳转（无条件）
否则：
    mediaDelta = time - lastMediaTime
    wallDelta  = min(wall - lastWallTime, 800ms)     // 800ms 上限
    expected   = isPlaying ? wallDelta : 0
    tolerance  = isPlaying
                 ? max(150ms, wallDelta * 0.5)
                 : 150ms
    drift      = mediaDelta - expected
    return drift > tolerance
```

**这就是我们缺的那块**。

回顾我们踩过的坑：
- v1.19.203：`forcedRefreshKey` 守卫放在 fetch 前 → 两边都不干活
- v1.19.205/206：加 3 秒 TTL 的「强制意图」→ 更大错误
- 最后只能全撤回

根因是：我们试图用**一个显式标志**（forcedRefreshKey）表达「这次换源要强制对齐」，
但这个标志的生命周期没法定义——放太短会漏、放太长会误伤。

AMLL 的做法是**根本不维护这个状态**。它只看「这次推送的进度变化，
和物理时钟相比是否超量」。跳转是**推导出来的瞬时事件**，
不是需要维护的状态（`setIsSeeking` 已标 `@deprecated`，注释里明确说
「跳转状态现在由每次进度推送逐帧推导，不再存在需要外部显式解除的持续状态」）。

> 这是本轮通读里对我们**最有价值的一条**。它是我们那个 bug 的标准答案。

### 2.4 间奏预计算

`calculateInterludes` 在 `setTimeBounds` 时一次性算完全部间奏区间，
用**前缀最大结束时间**做区间并集扫描（第 611-641 行），
避免「前一行 endTime 不代表此前所有行的最晚结束」的坑。

运行时只用**游标推进**（正常播放）或**二分查找**（跳转），
永远不从头扫。

---

## 3. 排版引擎（LayoutCalculator）—— 精密但不必抄

587 行。核心是三个数据结构：

```ts
prefixSums: Float64Array   // 长度 = 行数+1，前缀高度和
heights:    Float64Array   // 每行高度（实测/估算）
isMeasured: Uint8Array     // 1=实测，0=估算
```

**两阶段会话**（这是个好设计）：

```ts
const { bounds, session } = calc.beginFrame(ctx, config);
// bounds: 滚动安全区间 [min, max]
const offset = scrollEngine.updateBoundary(bounds.min, bounds.max);
// offset: 被钳制后的实际滚动量
const result = calc.commit(session, offset);
// result: 每一行的 y / height / isInViewport
```

**为什么要两阶段**：滚动边界依赖「当前焦点行在哪」，而焦点行的位置又依赖滚动量——
这是个循环依赖。拆成两阶段就解开了：先算出「滚动量的合法区间」，
交给滚动引擎钳制，再用钳制后的值算最终位置。

**未测量行的估算高度**：`containerHeight / 5`（`defaultLineHeight`）。
这保证首帧（还没测量）也不算错太多。

**对象池**：`instructionPool` 只增不减，避免 GC。
`layoutResult` 是**全局复用的单例**（第 189-196 行），
注释明确要求「必须在同一帧内消费完毕」。

> **我们的场景不适用**：LazyColumn 自己管测量和回收。
> 唯一值得借鉴的是「两阶段」这个思路——
> 如果我们要做自定义滚动，滚动边界和最终位置必须分两步算。

---

## 4. 背景渲染器（三个，逐个说）

### 4.1 MeshGradientRenderer（1336 行）

**原理**：把封面缩到 32×32（`reduceImageSizeCanvas`），
做对比度/饱和度/亮度处理，再模糊，
然后**作为纹理贴到一张 2D 贝塞尔（Bicubic Hermite）网格上**。
网格的控制点位置是随机预设，UV 固定，所以纹理被「拉扯」成流动的形状。

**图像预处理**（`index.ts:1240-1269`）：
```ts
// contrast 0.4
r = (r - 128) * 0.4 + 128
// saturate 3.0
gray = r*0.3 + g*0.59 + b*0.11
r = gray * -2.0 + r * 3.0
// contrast 1.7
r = (r - 128) * 1.7 + 128
// brightness 0.75
r *= 0.75
// 最后 blurImage(imageData, 2, 4)   ← 2 半径、4 次迭代
```
这套「降对比 → 猛加饱和 → 升对比 → 压亮度」的顺序很讲究：
先降对比是为了让极端色不溢出，加饱和才有空间；
再升对比把色彩层次拉回来；最后压亮度保证文字可读。

**网格**：`resetSubdivition(50)` → `(5-1) * 50 = 200 × 200` 顶点。
控制点是 `5×5` 或 `4×4`，随机挑预设（`CONTROL_POINT_PRESETS`，6 套），
20% 概率用 `generateControlPoints(6, 6)` 程序生成。

**着色器**（`mesh.frag.glsl`，49 行）：
- 低频音量驱动 UV 旋转 + 缩放（`u_volume * 2.0`）
- `vignette = smoothstep(0.8, 0.3, distance(v_uv, vec2(0.5)))`，中心亮边缘暗
- 抖动（`gradientNoise`）防色带

**新旧交替**（`onRedraw`，第 955-1073 行）：
```ts
deltaFactor = delta / 500        // 500ms 完成一次 alpha 0→1 的推进
if (latestMeshState.alpha >= 1.1) {
    // 清掉所有旧 mesh
} else {
    latestMeshState.alpha = min(1.1, alpha + deltaFactor)
}
// 绘制时 alpha 过一道 easeInOutSine
u_alpha = easeInOutSine(clamp01(state.alpha))
```
**注意 `deltaFactor = delta / 500` 是每帧增量**，
但 `delta` 单位是毫秒，所以 500ms 走完全程 —— 这跟我们从 500 改到 700 是同一个量级。
另外它用 `easeInOutSine` 包了一层，不是线性。

**我们的 `MeshWarp.kt`** 用的是**同一套思路的 CPU 版**：
6×6 顶点、正向光栅化三角形。差异：

| | AMLL mesh | 我们 MeshWarp |
|---|---|---|
| 网格 | 5×5 控制点 + 50 细分 = 200×200 | 6×6 顶点 = 5×5 格 |
| 插值 | Bicubic Hermite（切向控制） | 双线性（三角形重心） |
| 执行 | GPU | CPU 逐像素 |
| 时机 | 每帧随机 UV 旋转 | 换封面时一次 |

**不移植**：Bicubic 的双线性差异在 32×32 源图上肉眼不可分。
GPU 管线我们没有。UV 旋转要每帧重算整个网格，CPU 上不可行。

---

### 4.2 TitaniumRenderer（669 行 + 362 行 GLSL）—— 一个全新的视觉方向

**这是一个完全独立的程序化渲染器，不采样封面纹理。**

它做的事：把画面当成**一片沙丘**。

1. **高度场**：一条解析的圆顶沙脊
   ```glsl
   f1 = point.y - (0.45·sin(point.x·1.6 + seed.x + crestMotion.x)
                 + 0.10·sin(point.x·3.4 + seed.y + crestMotion.y)) - crestMotion.z
   crest = f1
   crestProximity = exp(-crest² · 6.0)     // 高斯，不是 abs()，避免折痕
   
   ridgeSlope = -ridgeHeight · crest / sqrt(crest² + 0.018²)
   dhdx = ridgeSlope · (-slope1) + 0.10·1.8·cos(duneX) + 0.10·0.6·cos(duneY)
   dhdy = ridgeSlope + 0.10·2.4·cos(duneY)
   surfaceNormal = normalize(vec3(-dhdx, -dhdy, 1.0))
   ```
   `RIDGE_WIDTH = 0.018` 这个 `sqrt(crest² + w²)` 是**软化 abs()**，
   避免脊线处出现尖角。

2. **光照**：`diffuse = max(dot(surfaceNormal, lightDir), 0)`
   光源缓慢绕行：`lightDir = normalize(vec3(0.18 + 0.3·sin(colorPhase), 0.8, 0.55))`

3. **沙粒**：每格一个哈希，纯四则运算，**零纹理采样**
   ```glsl
   vec4 hashGrid(vec2 cell) {
       vec4 p = fract(vec4(cell.xyxy) * vec4(0.1031, 0.1030, 0.0973, 0.1099));
       p += dot(p, p.wzxy + 33.33);
       return fract((p.xxyz + p.yzzw) * p.zywx);
   }
   ```
   这是 Dave Hoskins 的经典 hash。`MICRO_CELLS = 256`，`HASH_PERIOD = 256`，
   **位移对周期取模 → 滑过一整圈画面完全一致，不会跳变**（不需要双副本交叉淡化）。

4. **闪点**：只有 **5%** 的沙粒是「闪粒」（`SPARKLE_THRESHOLD = 0.95`），
   它们朝向稍偏也能反光，且反得更烈（`glintGain` 0.9 → 3.2）。

5. **流向**：沿脊线切线，两侧反向，**方向恒定**（不随位置变）
   > 「若每一点都按自己的切线方向位移，方向差会随运行时间累积成剪切，沙面最终被拉成丝」
   > 「每条边上的流速必须一致：若按离脊线的远近给不同速度，相位差会随运行时间不断拉开」

   **这是全文最值得记的一条工程教训**：并行粒子系统的位移场必须是刚体变换
   （平移 + 旋转），不能是带梯度的变形场，否则长时间运行必然剪切。

6. **换封面**：锋线（`crestMotion`）在 **2000ms** 内用 smootherstep 挪到新姿态，
   调色板在 **1400ms** 内用余弦缓动过渡。
   刻意很长——「整屏明暗都会变，所以给得比较长」
   而且是**分开的两条时间线**：只挪锋线，不牵动沙纹与粒子流。

7. **有歌词时收敛**：`lyricScrim` 在约 350ms 内 0→1，
   整体亮度 ×0.86，高光额外压制，颗粒增益 ×0.7。
   > 「对白字的可读性影响最大的是最亮的那一部分，而不是中间调」

**可移植性**：着色器是 **WebGL mediump，零纹理采样**，
移植到 Android `AGSL`（API 33+）或 `RenderScript`（已废弃）或
`SkSL`（Compose `RuntimeShader`，API 33+）理论上可行。
但：**我们的最低 API 是多少？** 如果是 26，`RuntimeShader` 用不了。
纯 CPU 实现 362 行 GLSL 的逐像素版本 = 每帧几十毫秒，不可行。

**结论：不移植 Titanium。但它的「位移场必须刚体」这条原则适用于我们现有的 MeshWarp。**

---

### 4.3 IsolationRenderer（537 行 + 181 行 GLSL）

移植自 `Storyteller-Studios/Cirrus` 的 IsolationEffect。
四个主色按噪声驱动的旋转梯度混合，加 `lightWave` 明度调制。
**比 Titanium 简单，但同样是 GPU 专用**（要求 `highp fragment`）。

**不移植**。

---

### 4.4 调色板提取（palette/，约 1,600 行）

**这是三个背景渲染器共用的一套取色系统**，质量比我们现在的 `AlbumTextColor` 高很多。

- 移植自 `Storyteller-Studios/Impressionist`（MIT）
- 三种算法：K-Means、八叉树、以及「两个都跑然后择优」的 auto
- 在 **LAB 空间**聚类（感知均匀）
- `intent` 参数区分「强调色」（要和界面对比）与「主导色」（要封面本身的跨度）
- **LRU 缓存**（32 条）+ **并发合并**（同一张图不跑两次）
- **异步路径**用 `createImageBitmap` 的 resize 参数在解码线程缩放

**我们现在的 `AlbumTextColor`**：单色提取 + `ContrastColor` 合成。
`isSameAsAutoColor` 那套是围绕「一个颜色」设计的。

**可借鉴的具体点**：
1. **LAB 空间聚类** —— 我们用的是 RGB/HSV。LAB 的 L 通道才是人眼感知的亮度。
2. **`auto` 择优规则**（`auto.ts:104-118`）：先比**互不相同的颜色数**，
   同数才比**分散度**。注释解释了为什么：
   > 「重复恰恰会拉低分散度，于是在亮色分支里被当成『更聚拢』选中」
   这是个很细的坑。
3. **LRU 缓存 + in-flight 合并** —— 我们每次换封面都重算，多渲染器时不共享。

---

## 5. 歌词文本处理（值得单独看）

### 5.1 换行平衡（`line-balancer.ts` + `lyric-line-break.ts`）

**动态规划**求最优换行点：

```ts
dp[i] = min over j of [
    (containerWidth - width(i..j))²        // 行长方差最小化
    + breakPenalty(j)                       // 断点惩罚/奖励
    + dp[j]
]
```

断点权重（第 107-124 行）：
| 断点类型 | 权重 |
|---|---|
| 标点 `，。；：！？、）】》」』'"...` | **奖励** `-(0.6·W)²` |
| 空格 | **奖励** `-(0.4·W)²` |
| CJK 词界 | 惩罚 `(0.15·W)²` |
| 普通位置 | 惩罚 `(0.5·W)²` |
| 单词本身超宽 | 惩罚 `(w-W)² × 1000` |

即：**优先在标点断开，其次空格，CJK 词界次之，绝对不在词中间断**。

**我们的现状**：Compose 的 `Text` 用系统换行（`LineBreak`），
中文会在任意字间断开。**没有这个 DP**。

> 这是「歌词看起来很业余」的一个常见来源：为什么 Apple Music 的歌词
> 换行总是断在逗号后，而我们的断在词中间。

**实现细节值得记的**（`line-balancer.ts:99-111`）：
测量前要**临时移除父级 transform**，因为 `enableScale` 的 0.97 缩放
会让 `getBoundingClientRect` 返回缩放后的宽度，算出来的换行全错。
> 这条对我们也适用：Compose 里 `TextMeasurer` 不受 `graphicsLayer.scale` 影响，
> 但如果我们用 `onGloballyPositioned` 拿尺寸，就会拿到缩放后的。

### 5.2 歌词数据的清洗管线（`optimize-lyric.ts`，336 行）

七步流水线，**每一步都值得照抄**：

1. `normalizeSpaces` — 多空格压缩成一个
2. `resetLineTimestamps` — 行时间戳与字时间戳互相校正
3. `convertExcessiveBackgroundLines` — 连续多个 BG 行只保留第一个
4. `syncMainAndBackgroundLines` — 主行与 BG 行取并集时间
5. `sortLyricLines` — 按起始时间稳定排序，保持主/BG 相对顺序
6. `cleanUnintentionalOverlaps` — **重叠清洗**
   ```
   重叠 ≥ 500ms                        → 有意，保留
   100ms < 重叠 < 500ms 且 > 下行10%    → 有意，保留
   重叠 ≤ 100ms 或 ≤ 下行10%            → 无意，截断上行 endTime
   ```
   注意它是**向后扫所有行**（`for j = i+1`），不只是相邻行：
   > 「A 与 B 是有意重叠，但 A 与 C 只有 50ms 重叠，所以 A 最终被截断到 C 的 startTime」
7. `tryAdvanceStartTime` — **提前启动**
   ```
   与上行有空隙      → 最多提前 600ms，不越过上行结束
   与上行重叠 <400ms → 提前 重叠×0.7
   与上行重叠 ≥400ms → 提前 400ms
   ```
   这是「字在唱之前就开始亮」的来源，Apple Music 有这个手感。

**我们只有一个 `indexAt()`，没有任何清洗。**
`cleanUnintentionalOverlaps` 和 `tryAdvanceStartTime` 这两条，
**能直接改善我们「逐字高亮看起来偏晚」的手感**。

### 5.3 词切分（`lyric-split-words.ts`，169 行）

**这套逻辑很聪明**：把「没有空格分隔的连续拉丁词」合并成一个 chunk
（因为 QRC/YRC 常把英文按字母切），然后：

- CJK 单字 → 直接按时间均摊
- 拉丁词 → 按**字符数比例**分配时长
- 空格 → 零时长，位置精确

```ts
// 例：["Life", " ", "is", " a", " su", "gar so", "sweet"]
// 结果："su"+"gar" 合并成 [" su", "gar"] 作为一个 chunk（无空格，合并）
```

**我们用 Kotlin 的 `LyricWord` 已经有逐字时间，不需要这套。**
但如果要做「英文按字母擦除」，这套分配算法可直接翻译。

### 5.4 不雅词掩码

`MaskObsceneWordsMode`: `Disabled` / `FullMask` / `PartialMask`。
在**渲染前**处理（`lyric-data-manager.ts:141-143` 解释了原因）：
> 「掩码后的字形会发生变化，如果在渲染时才进行掩码，可能会导致视觉宽度和实际渲染宽度错位」

**我们不需要**（中文歌词场景）。

---

## 6. TTML 支持（可选，独立于动效）

`packages/ttml` 2,700 行，是 AMLL 生态的核心格式。

**TTML 是什么**：W3C 的定时文本标记语言，AMLL 用它表达：
- 逐字/逐音节时间
- 翻译、音译
- 背景人声、对唱
- 注音（ruby）
- 元数据

**我们能得到什么**：
- 能播 AMLL TTML DB（`amll-dev/amll-ttml-db`）的歌词
- 能读 AMLL Editor 导出的文件

**代价**：`parser.ts` 1076 行 + `utils/amll-converter.ts` 440 行。
如果只做「读取」不做「写入」，约 1,500 行 Kotlin。

**判断**：这跟动效无关，是**格式支持**问题。
如果用户群里有 TTML 歌词的需求就做，没有就不做。
**但它依赖 `isBG` / `isDuet` / `ruby` 三个我们完全没有的字段**——
做了 TTML 而不做背景人声渲染，等于白做一半。

---

## 7. 许可证

**AMLL 全包 AGPL-3.0-only。本项目 GPL-3.0-or-later。**

AGPL-3.0 与 GPL-3.0 **单向不兼容**（AGPL §13 是 GPLv3 §7 明确禁止的「附加限制」）。
结论：

| 用法 | 是否可行 |
|---|---|
| 直接复制 AMLL 代码进本项目 | **不可**。除非整个项目改 AGPL-3.0 |
| 读代码学思路，自己重写 | **可行**。思路/算法/参数不受版权保护 |
| 抄具体常量数值（如 7000ms、0.45s） | **可行**。单个数值不构成「表达」 |
| 照抄 362 行 GLSL / 1076 行 parser | **不可**。这是明确的「表达」 |
| 引用它的 KDoc 注释原文 | **不可**。注释是受版权保护的文本 |

**本报告中的所有引用都是「阅读理解 + 转述」，不是代码搬运。**
移植时必须**完全重写**，用自己的命名、自己的结构、自己的注释。

---

## 8. 移植优先级

按「收益 / 成本」排序。

### P0 —— 立刻做，改动小，收益确定

**① SeekDetector 的跳转推导**

- 成本：约 80 行 Kotlin（`SeekDetector` 类）
- 收益：**根除我们「重取/换源」那类 bug**
- 关键：**不维护状态**，只比较「进度推进量 vs 物理时钟推进量」
- 落地位置：`LyricEngine` / `PlaybackMonitor` 里，替代所有「强制刷新」标志

```kotlin
class SeekDetector(
    private val now: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private var lastMedia = 0L
    private var lastWall = 0L
    private var hasBaseline = false

    fun detect(timeMs: Long, isPlaying: Boolean): Boolean {
        val wall = now()
        if (!hasBaseline) { rebase(timeMs, wall); hasBaseline = true; return false }
        if (timeMs < lastMedia) { rebase(timeMs, wall); return true }

        val mediaDelta = timeMs - lastMedia
        val wallDelta = (wall - lastWall).coerceIn(0, 800)
        rebase(timeMs, wall)

        val expected = if (isPlaying) wallDelta else 0L
        val tolerance = if (isPlaying) maxOf(150L, wallDelta / 2) else 150L
        return mediaDelta - expected > tolerance
    }
}
```

**② 时间线差分（highlighted 保持亮）**

- 成本：约 120 行（`TimelineState` 类）
- 收益：**多行重叠/句间空隙的表现立刻不一样**
- 关键规则：「清理旧高亮的唯一条件是有新歌词进入播放」
- 落地位置：`HomeScreen` 的 `index` 逻辑

**③ 强调辉光的触发规则（`shouldEmphasize`）**

- 成本：规则 10 行；动画本体约 150 行
- 收益：**你要的那个效果**，而且规则已经明确（不是猜的）
- 关键：`isCJK → 时长 ≥ 1000ms`；`非 CJK → 时长 ≥ 1000ms 且长度 2~7`
- 落地位置：`LyricText.kt` 新增 `emphasize` 路径

### P1 —— 值得做，中等成本

**④ 亮度层 + 暗层副本**

- 成本：约 200 行（`LineBrightness` 等价物）
- 收益：**整行明暗变成 opacity 动画**，逐字擦除不再触发重绘
- 前置：需要先做 ⑤（否则没有逐词遮罩，副本的意义减半）
- 落地位置：`LyricText.kt` 重构为三层

**⑤ 逐词遮罩（替代整行 clipRect）**

- 成本：约 300 行（含每词的进度累加、停顿处理）
- 收益：字间过渡从「数学平滑」变成「物理羽化」；句间停顿不再爬
- 前置：需要每词的实际宽度（Compose `TextMeasurer` 可给）
- 风险：**这是改动最大的视觉部分**，会动到我们反复调过的逐字逻辑

**⑥ 换行平衡 DP**

- 成本：约 200 行（`calcBalancedBreaks` 翻译）
- 收益：**断行位置从「随机」变成「标点优先」**
- 前置：需要 `TextMeasurer` 逐段测量 + 中英文分词
- 风险：Compose 的 `Text` 换行是系统行为，要绕过它得自己插 `\n`，
  而 `\n` 会影响 `TextLayoutResult` 的行数计算（影响字号/对齐）

### P2 —— 大改，看需求

**⑦ 绝对定位 + 逐行弹簧（放弃 LazyColumn）**

- 成本：**重写整个 `AppleLyricList`**，约 800 行
- 收益：**阶梯延迟、逐行弹簧、入场飞入**——这三个是「Apple 手感」的核心
- 风险：**极高**。LazyColumn 给的自动测量/回收/滚动全要重做（复用池、
  粘性表头、嵌套滚动、无障碍全要自己实现）
- 我的建议：**不做**。除非你愿意接受一次可能持续几周的架构重写

**⑧ 间奏圆点**

- 成本：约 400 行（编舞逻辑）+ 绘制
- 收益：7 秒以上的间奏从「空白」变成「演出」
- 风险：低（独立组件，不影响现有逻辑）
- 前置：需要 `isBG` 之外，只需「两行间隙 ≥ 7000ms」这个判据

**⑨ 背景人声 / 对唱行**

- 成本：约 300 行（含 `isBG` / `isDuet` 字段、独立弹簧、DOM 层）
- 收益：中（华语流行歌里 BG 行不少）
- 前置：歌词源要能给出 `isBG` 标记——**我们的四个源（Kugou/Kuwo/Netease/QQ）
  都不给**。所以要先确认数据从哪来

### P3 —— 不做

| 项 | 原因 |
|---|---|
| Titanium 背景 | 362 行 GLSL，需要 `RuntimeShader`（API 33+），CPU 版不可行 |
| Isolation 背景 | 同上 |
| Mesh Bicubic | 32×32 源图上跟双线性无差别 |
| LazyColumn → 绝对定位 | 见 ⑦，风险远超收益 |
| TTML 写入 | 只读就够 |
| 不雅词掩码 | 中文场景不需要 |

---

## 9. 与我们已有实现的逐项对照

| 机制 | AMLL | AutoLyrics | 差距 |
|---|---|---|---|
| 逐字擦除 | 每词独立 mask-position | 整行 clipRect | 中 |
| 字间羽化 | 有（字高 × 0.5） | 无（`FEATHER_WIDTH = 0.dp`） | 中 |
| 停顿处理 | 遮罩停住 | 连续爬 | 小 |
| 当前行高亮 | 亮度层 + 暗层副本，plus-lighter | 双层 Text + clipRect | 大 |
| 辉光 | `shouldEmphasize` + 32 帧 WAAPI | 无 | 大 |
| 上浮 | 逐词 `translateY` 正弦 | 无 | 大 |
| 行 Y 弹簧 | 闭式解，按行间隔动态调参 | `animateScrollToItem` | 大 |
| 行缩放 | 弹簧 0.97 ↔ 1.0 | 改字号 | 中（我们选得对） |
| 行模糊 | 按距焦点行数分档，≥0.05 才写 | 无 | 大 |
| 阶梯延迟 | 50ms 起，每行 ×0.95 | 无 | 大 |
| 入场飞入 | 从 2× 屏高弹簧飞入 | 无 | 中 |
| 间奏圆点 | 全套编舞（648 行） | 无 | 大 |
| 背景人声 | `isBG` + 独立弹簧 | 无（数据也没有） | 大 |
| 对唱 | `isDuet` + 左右对齐 | 无 | 大 |
| 跳转推导 | SeekDetector 自动 | 无（反复出错） | 大 |
| 时间线差分 | `TimelineDiff` + early-return | 每帧线性扫 | 中 |
| 重叠清洗 | 7 步管线 | 无 | 中 |
| 提前启动 | 最多 600ms | 无 | 中 |
| 换行平衡 | DP，标点优先 | 系统换行 | 中 |
| 背景 | mesh / titanium / isolation | MeshWarp（CPU 正向光栅） | 各有取舍 |
| 取色 | LAB 聚类 + 三算法择优 + LRU | 单色 + RGB 对比 | 中 |

---

## 10. 三个反直觉的发现

### 10.1 「末尾一两个字才有辉光」不是位置规则，是时长规则

你上次逆向 Salt 时卡在这里，我这次也差点错过。
`shouldEmphasize` 只看**这一行这个单词持续多久**。
末尾的字之所以常有辉光，是因为**尾声常拖长音**。
中间的字如果也拖到 1 秒，一样会亮。

推论：如果一首歌中间有个字唱得很慢（比如「啊——」），
它**也会**辉光。这不是 bug。

### 10.2 逐字遮罩的渐变停点是固定的

我原以为它每帧重算渐变。实际上 `--bright-mask-alpha: 1` /
`--dark-mask-alpha: 0.4` 是**常量**，渐变的形状永远不变，
只有 `mask-position` 在动。

这是**为了性能而牺牲表达力**的取舍：固定渐变可以被浏览器缓存成一张图，
移动 position 是纯合成器操作。代价是**字与字之间的对比度不可调**——
永远是 1 : 0.4。

### 10.3 整套弹簧是解析解，不是数值积分

我原以为要移植「数值积分 + 参数」。
实际上它是闭式解，`resetSolver()` 时把当前**速度**作为初值传给新解。

这个差别很重要：数值积分在参数突变时会有**相位不连续**（位置连续但速度跳变），
闭式解不会。我们之前在交叉淡化上遇到的「有点卡」，
本质上就是 `Animatable` 的数值积分在 24fps 下的量化误差——
而闭式解可以在任意时刻求值，跟刷新率完全解耦。

---

## 11. 如果要动手，我建议的顺序

1. **先做 P0-①（SeekDetector）**。它跟动效无关，但它能让我们不再
   在「重取/换源」这类问题上反复出错。这是纯粹的债务清理。

2. **再做 P0-③（辉光）**。它是你要的那个效果，规则已知，
   而且**完全独立**——加在 `LyricText` 之外，不动现有逐字逻辑。

3. **然后 P0-②（时间线差分）**。改 `index` 的推导方式，
   不动渲染。能让「多行重叠/句间空隙」立刻正常。

4. **P1 的三项都动到核心渲染**，必须一次只做一个，每个都单独发版验证。

5. **P2 全部延后**，等 P0/P1 稳定后再评估。

---

## 附：关键文件索引

| 内容 | 路径（相对 `packages/core/src`） |
|---|---|
| 亮度层 | `lyric-player/dom/line-brightness.ts` |
| 逐词遮罩 | `lyric-player/dom/animation/mask/animator-web.ts` |
| 遮罩渐变 | `lyric-player/dom/animation/mask/utils.ts` |
| 辉光 | `lyric-player/dom/animation/emphasize/index.ts` |
| 上浮 | `lyric-player/dom/animation/float/index.ts` |
| 辉光触发 | `lyric-player/base/line.ts:80-88` |
| 弹簧 | `utils/spring.ts` |
| 弹簧参数 | `lyric-player/base/spring.ts` |
| 时间线 | `lyric-player/base/timeline.ts` |
| 跳转推导 | `lyric-player/base/seek-detector.ts` |
| 排版 | `lyric-player/base/layout.ts` |
| 滚动 | `lyric-player/base/scroll.ts` |
| 焦点 | `lyric-player/base/focus.ts` |
| 间奏编舞 | `lyric-player/base/interlude-dots.ts` |
| 组样式 | `lyric-player/dom/lyric-group.ts` |
| 行构建 | `lyric-player/dom/lyric-line.ts` |
| CSS | `styles/lyric-player.module.css` |
| 歌词清洗 | `utils/optimize-lyric.ts` |
| 换行 DP | `utils/lyric-line-break.ts` |
| 词切分 | `utils/lyric-split-words.ts` |
| mesh 背景 | `bg-render/mesh-renderer/index.ts` |
| titanium 背景 | `bg-render/titanium/index.ts` + `.frag.glsl` |
| 取色 | `bg-render/palette/` |