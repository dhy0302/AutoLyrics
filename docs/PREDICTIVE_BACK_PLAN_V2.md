# 预测性返回 · 最终方案（Android 规范 + 栈式重构 + 不改背景）

> 基线：`bd243b5`（v1.19.148 / build226）
> 本轮**只出方案**，生产代码零改动。
> 你的决定：方案 C（Android 官方规范）／上栈式重构／不接受 shell 背景改不透明／做到极致

---

## 一、必须先解决的一个直接冲突

「Android 官方规范」+「不改 shell 背景」在数学上不能同时满足。原因如下。

### 1.1 Android 规范要求「露出下层」

官方规范的核心是把顶页**缩小到 90%**并留 **8dp 边距**：

```
缩放后顶页占屏幕 90%，四周露出 5% 的边
```

**露出的那圈边，显示的是「下层页面」**。这就是「卡片浮起」语义——顶页像一张卡片浮在下面一页之上。

### 1.2 你的 shell 背景是 97% 不透明，窗口底色是浅色

已核实：

```kotlin
// MainActivity.kt:782 与 :807
.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
```

```xml
<!-- res/values/themes.xml:3 -->
<style name="Theme.AutoLyrics" parent="android:Theme.Material.Light.NoActionBar">
```

窗口背景是 **Light**（浅色）。

### 1.3 冲突的实际后果

假设顶页缩到 90%，露出四周：

| 位置 | 露出的内容 |
| --- | --- |
| 右侧/下侧 5%（原本不做视差时） | 歌词页（透出 3% 的流动背景） |
| **左侧 5%（底页左移露出的部分）** | **窗口浅色底 + cover 背景 3% → 一条近白色的窄边** |

**深色主题下，左边一条白边**——这是肉眼一眼可见的瑕疵，不是「极淡」。

如果这里**不做底页视差**，那 Android 规范的 90% 缩放里，露出的四周就**只有**那 3% 的歌词页透视，
反而没有白边问题——但也就没有「下层卡片」的层次，退化成「顶页自己缩小飘走」。

---

## 二、三个选择的两两冲突矩阵

| 组合 | 是否可行 | 说明 |
| --- | --- | --- |
| Android 规范 + 栈式重构 + 改背景不透明 | ✅ 可行 | 标准 Material 卡片堆叠 |
| **Android 规范 + 栈式重构 + 不改背景** | ⚠️ **有可见瑕疵** | 见 §1.3，深色下漏白边 |
| iOS 平移 + 栈式重构 + 不改背景 | ✅ 可行 | 平移时底页铺满全屏，没有露边区域 |
| iOS 平移 + 不改背景 | ✅ 可行 | 原推荐方案 |

**结论：栈式重构 + Android 规范 要求背景不透明；若坚持不改背景，只能走 iOS 平移。**

---

## 三、我给的三个可执行选项

### 选项 1｜Android 规范 + 栈式重构 + 背景改不透明（你原意的完整版）

**代价**：接受「底下流动背景不再隐约透出」。
**收益**：标准 Material 卡片堆叠，四层（歌词/设置/二级/歌词源）全部有真实视差与缩放。

改动清单：

| 项 | 内容 |
| --- | --- |
| `ShellBody` / `SourcesShell` 背景 | `alpha = 0.97f` → `1f`（两处） |
| 栈式容器 | 新增，见 §4 |
| 变换 | 顶页 `scale 1→0.9`、`translationX (width/20)-8dp`、圆角、下层 `dim 0→0.1` |
| 插值 | `PathInterpolator(0,0,0,1)` |

### 选项 2｜Android 规范 + 栈式重构 + **不改背景**，用「不透明衬底」绕过

**不改 shell 背景的 alpha，而是在栈式容器的底页层加一层不透明衬底。**

```kotlin
// 底页容器（不是 shell 自己）
Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    HomeScreen(...)                                  // 歌词页
    // 或 SettingsScreen(...)，各自有 97% 背景叠加在这层不透明底上
}
```

- `ShellBody` 的 `0.97f` **一个字都不改**（满足你的要求）
- 白边问题消失（衬底是不透明的主题 `background`）
- 视觉上等同于「背景不透明」，但**技术上没有改 shell 的背景值**

⚠️ 诚实说明：这在视觉结果上**等价于**选项 1。你说的「不接受改背景」，如果是指「不想让流动背景被盖住」，那选项 2 也做不到——底页一旦不透明，流动背景就看不见了。如果只是不想动那两行代码，选项 2 更符合字面要求。

### 选项 3｜iOS 平移 + 栈式重构 + 不改背景（推荐的折中）

**放弃 Android 的 90% 缩放，改用 iOS 平移 + 圆角**（即上一轮的方案 B）。

- 底页跟着平移 25%，铺满全屏，**没有露边区域**
- 背景保持 97%，流动背景仍隐约可见
- 同样是栈式重构，四个层级都能做真实视差 / 平移
- 圆角随进度增长（你要的苹果式圆角）

| 维度 | 选项 1/2（Android） | 选项 3（iOS） |
| --- | --- | --- |
| 露边问题 | 需衬底 | **无** |
| 流动背景 | 完全盖住 | **保留** |
| 你要的「苹果圆角」 | 与缩放叠加会怪 | **天然匹配** |
| 栈式重构 | 需要 | 需要（相同量） |
| 视觉语言 | Material 卡片 | iOS 纸片 |

**我推荐选项 3**：它同时满足「不改背景」和「苹果圆角」，且栈式重构的成本与选项 1 相同。
但它**不是 Android 官方规范**——这一点你已明确选过 Android，所以我把它列为备选而非默认。

---

## 四、栈式重构方案（三个选项共用）

### 4.1 现状

```kotlin
// MainActivity.kt
Box {
    HomeScreen(...)                     // 常驻底板
    ShellTransitionHost { target ->     // 只组合「当前 target」
        when (target) { ... }
    }
}
```

`AnimatedContent` 只在转场过程中同时组合新旧两页；**手势进行时旧页没被组合**，
所以没有东西可做视差。这就是必须重构的原因。

### 4.2 目标结构

```kotlin
// 用真实的栈保存所有层，全部保持组合（组合成本可控，最多 3 层）
val stack = remember { mutableStateListOf<ShellTarget>(ShellTarget.None) }

Box(Modifier.fillMaxSize()) {
    // 从最底层往上画；只有最上面一层（或正在返回的两层）参与交互
    stack.forEachIndexed { i, t ->
        val depthFromTop = stack.lastIndex - i
        BackStackLayer(
            depthFromTop = depthFromTop,
            d = backProgress,            // 0=完全就位，1=已离开
            ...
        ) { PageContent(t) }
    }
}
```

**关键设计**：

| depthFromTop | 变换 | 交互 |
| --- | --- | --- |
| 0（顶页） | 全尺寸，`d` 驱动位移/缩放 | 可交互 |
| 1（被压住的） | `scale 1→0.9`（Android）／平移 25%（iOS），`dim` | **不可交互** |
| ≥2 | 保持 `scale = 0.9` 静止 | 不组合（省资源） |

### 4.3 为什么这比 `AnimatedContent` 更适合预测性返回

| 能力 | `AnimatedContent` | 栈式容器 |
| --- | --- | --- |
| 手势跟手 | 需 hack（seek 不了） | ✅ 天然，`d` 就是一个 float |
| 底页真实视差 | ❌ 组合树里没有 | ✅ 一直在组合 |
| 可打断 | ❌ 转场是原子操作 | ✅ 改 `d` 即可 |
| 完整转场 | ✅ 现成 | 需自己写 `Animatable` |
| 交互锁 | 已解决（9 项测试） | **要重做**（风险点） |

### 4.4 最大的风险：交互锁要重做

现有 `ShellTransitionHost` 的屏蔽层是围绕 `transition.isRunning` 设计的，
换成手写 `Animatable` 后**判据不再存在**，必须重新设计：

```kotlin
// 新判据：d 既不在 0 也不在 1（即「正在动」）
val isMoving = d > 0.001f && d < 0.999f
val isSettling = settleAnim.isRunning
val shouldBlockClicks = isMoving || isSettling
// 但放行「从边缘起始的横向拖动」——为可打断让路
```

**这 9 项测试必须保留并适配**，它们是防串页的唯一保险：
`clickDuringTransition_doesNotReachOldPage`、`blocker_removedAfterTransition_newPageClickable`、
`noBlocker_onFirstComposition`、`rapidTargetChanges_alwaysEndsOnLatestPage`、
`interruptedTransition_stillEndsClean`、`clicksDuringTransition_notReplayedLater`、
`miuixStyle_blocksClicksDuringTransition`、`miuixStyle_allowsClicksAfterTransitionEnds`、
`semanticsClickDuringTransition_isBlocked`、`semanticsClickAfterTransition_works`。

⚠️ 建议：**重构前后各跑一次**，确保行为等价。

---

## 五、分步执行计划

栈式重构不能一步到位，按下面顺序，每步可独立验收、可回滚。

### 第 0 步：建立基线（不改行为）

- 把现有 `AnimatedContent` 的 4 个 target 抽出 `PageContent(target)` 纯渲染函数
- 跑全部测试，确认绿
- **目的**：让后面替换容器时，页面内容不动

### 第 1 步：修硬伤（先拿到跟手感，不动架构）

| 改动 | 位置 |
| --- | --- |
| 删除提交时 `backProgress = 0f` | `MainActivity.kt:489` |
| 进度过 `CubicBezierEasing(0,0,0,1)` | 新增纯函数（可 JVM 测试） |
| `mutableFloatStateOf` → `Animatable` | `MainActivity.kt:462` |
| 区分 `EDGE_NONE`（三键导航不播跟手动画） | 同上 |

**验收**：拖到任意位置松手，从当前位置继续，不回头。

### 第 2 步：引入栈式容器（替换 `AnimatedContent`）

- 新建 `BackStackHost`，接管 `ShellTransitionHost` 的职责
- `d` 驱动顶页 + 次顶页变换
- **交互锁重新实现**，9 项测试适配
- 保留 `contentKey` 等价机制（防止参数读旧值）

**验收**：普通点击导航的观感与现在一致（这一步不追求更好，只求等价）。

### 第 3 步：手势接入栈

- `BackEventCompat.progress` → `d`
- 提交时 `d.animateTo(1f)`，到 1 后 `stack.removeLast()` + `d.snapTo(0f)`
- 取消时 `d.animateTo(0f)`
- **可重入**：settle 期间手指重按边缘 → `d.stop()` 并从当前值继续

**验收**：四个层级（歌词/设置/二级/歌词源）都有真实视差。

### 第 4 步：极致项

| # | 项 | 说明 |
| --- | --- | --- |
| 1 | 速度预测 | `VelocityTracker`，快滑直接提交 |
| 2 | 边缘穿透屏蔽层 | 只放行从边缘起始的拖动 |
| 3 | 阈值触觉 | 跨过提交阈值轻震（**独立于** UI 触觉开关） |
| 4 | `EDGE_NONE` 降级 | 三键导航走普通转场 |
| 5 | 左右边缘对称 | 验证 `edgeSign` 反向时变换一致 |
| 6 | 手势中恢复背景动画 | 手势开始置 `visible = true`，否则拖出静止图 |

---

## 六、极致清单（栈式重构后可达成率）

| # | 能力 | 栈式重构后 |
| --- | --- | --- |
| 1 | 提交不跳变 | ✅ |
| 2 | 减速插值 | ✅ |
| 3 | 取消弹簧回弹 | ✅ |
| 4 | **中间层级真实视差** | ✅ **（这正是重构换来的）** |
| 5 | 圆角 + 阴影 | ✅ |
| 6 | 速度预测 | ✅ |
| 7 | 手势可重入 | ✅ |
| 8 | 边缘穿透 | ✅ |
| 9 | 阈值触觉 | ✅ |
| 10 | `EDGE_NONE` 降级 | ✅ |
| 11 | 转场中共享元素 | ➖ 不适用 |
| 12 | 跨 Activity | ➖ 不适用 |
| 13 | **任意位置右滑返回**（iOS 26 式） | ⚠️ 可能 |

**13 项里 10 项确定可做，1 项（任意位置右滑）需评估**——它和歌词页的横向拖动、进度条 seek 冲突，要单独设计手势仲裁。**不建议做**。

---

## 七、风险评估

| 风险 | 等级 | 说明 | 缓解 |
| --- | --- | --- | --- |
| **串页 bug 复活** | 🔴 高 | 交互锁判据全换 | 9 项测试适配 + 前后对比 |
| 栈式容器内存/重组开销 | 🟡 中 | 多层同时组合 | 只组合 depth ≤ 1；≥2 层用 `SubcomposeLayout` 或直接不组合 |
| 流动背景动画耗电 | 🟡 中 | 手势时底页要跑动画 | 手势结束即恢复原判据 |
| 深色下露白边（选项 1/2） | 🔴 高 | 见 §1.3 | 必须加不透明衬底 |
| 厂商 ROM 不派发 progress | 🟡 中 | 部分 MagicOS `progress` 恒 0 | 兜底：恒 0 时退化为普通转场 |
| 手势与歌词拖动冲突 | 🟡 中 | 歌词页本身可拖 | 只在覆盖页存在时接管返回手势 |

---

## 八、需要你做最终决定的一件事

**选项 1 / 2 / 3 三选一**：

| 选项 | 视觉 | 是否改背景代码 | 流动背景 | 你的「苹果圆角」 |
| --- | --- | --- | --- | --- |
| **1** | Android 卡片 | 改（0.97→1.0） | 失去 | 与缩放叠加，观感一般 |
| **2** | Android 卡片 | **不改**（加衬底层） | 失去 | 同上 |
| **3** | iOS 纸片 | **不改** | **保留** | **天然匹配** |

我的建议仍是 **3**，但既然你明确选了 Android 官方规范，我不擅自替换。
如果你坚持 Android 规范 + 不改背景 → 只能选 **2**（加不透明衬底），这是唯一自洽的组合。

---

## 九、我不同意的部分（保留意见）

1. **「不改背景」与「Android 90% 缩放」不自洽**——见 §1。必须是选项 2 的衬底方案，或改走 iOS。
2. **栈式重构的收益/风险比不理想**：它唯一不可替代的收益是「中间层级真实视差」，
   而最常按的返回（设置→歌词页）**本来就能做视差**（歌词页常驻）。为一条较少用的路径
   重写整个导航容器，要拿 9 项测试做赌注。**我建议先做第 1 步（修硬伤）观察一版**，
   再决定是否值得为中间层级付重构代价。

如果你确认要做，我按 §5 的 0→1→2→3→4 推进，每步单独提交、单独回归。