# 预测性返回 · 第一批实施记录（v1.21.1）

> 基线：`bd243b5`（v1.19.148 / build226）
> 你的决定：**选项 3**（iOS 平移 + 圆角 + 不改 shell 背景 + 栈式重构）
> 本轮交付：**修硬伤 + 底层联动 + 圆角**（即规划里的第 1、2 步）
> **未交付**：栈式重构（第 3 步）、极致项（第 4 步）

---

## 一、为什么先交这一批，而不是直接上栈式重构

栈式重构要重写整个导航容器并**重做交互锁**（现有屏蔽层判据 `transition.isRunning` 会消失），
而交互锁正在防 v1.19.84 那个真实串页 bug，有 9 项 instrumented 测试守着。

**我本机没有 JDK / Android SDK，无法编译、无法跑测试。** 在这种前提下，
同时交「重构」和「新交互」等于两个未知叠在一起——一旦 CI 红了，
分不清是重构错了还是手势逻辑错了。

所以：**这一批只做低风险、可量化、能立刻感受到的部分**。栈式重构单独一批，
等这一批在真机上确认手感方向对了再做。

---

## 二、改了什么

| 文件 | 改动 |
| --- | --- |
| `ui/PredictiveBackState.kt` | **新增**。手势状态与视觉推导的唯一来源 |
| `ui/theme/StyleTokens.kt` | 新增 `BackEase`（官方 `PathInterpolator(0,0,0,1)` 等价） |
| `ui/MainActivity.kt` | 重写手势回调；顶页变换改为双参数（位移+圆角+投影）；新增底页视差层 |
| `ui/screen/HomeScreen.kt` | 新增 `modifier` 参数并接到根 `Box` |
| `ui/ShellTransitionHost.kt` | 新增 `instant` 参数，手势提交后不播转场 |
| `test/.../PredictiveBackStateTest.kt` | **新增** 12 项纯 JVM 测试 |

---

## 三、三个硬伤怎么修的

### ① 提交时清零（最致命）

```kotlin
// 改前
override fun handleOnBackPressed() {
    backProgress = 0f      // ← 手指在 40% 松手，页面瞬间弹回起点
    nav.back()
}

// 改后
override fun handleOnBackPressed() {
    if (!predictiveBack || !backState.isGestureDriven) { nav.back(); return }
    backState.commit(scope) { nav.back() }   // 从当前值收敛到 1，再切换
}
```

### ② 两套动画交接

改前：跟手用 `graphicsLayer`（100% 位移），提交后走 `AnimatedContent`
的 `slideOutHorizontally { -(it*3)/10 }`（30% 位移）——比例不一致，**必然跳变**。

改后的关键：`d` 收敛到 1 之后才切换页面，且此时切换用 `instant = true`（硬切）。
因为 `d = 1` 时覆盖页已完全离屏、底页视差归零，画面与新页面**像素级一致**，
硬切不可见。这是整套方案能无跳变交接的数学基础。

### ③ 线性映射（起步黏）

```kotlin
// 改前：直接用
backProgress = backEvent.progress

// 改后：过官方要求的减速插值
_progress = StyleTokens.BackEase.transform(raw.coerceIn(0f, 1f))
```

官方原文：「线性进度值可以从用户的手势导出，但**不应该直接用于预览动画**」。

### ④ 底页完全不参与（新增的能力）

改前歌词页在 `AnimatedContent` 之外，手势拖动时底下是**静止**的。
现在加了 `lyricsParallaxLayer`：

| 元素 | 公式 | d=0 | d=1 |
| --- | --- | --- | --- |
| 顶页 `translationX` | `edgeSign × width × d` | 0 | 一个屏宽（离屏） |
| 顶页圆角 | `20dp × d` | 0 | 20dp |
| 顶页投影 | `16dp × d` | 0 | 16dp |
| 顶页 alpha | `1 - 0.15d` | 1 | 0.85 |
| **底页 `translationX`** | `-edgeSign × width × 0.25 × (1-d)` | -25% | **0** |
| 底页压暗 | `0.10 × (1-d)` | 0.10 | **0** |

---

## 四、顺手修掉的一个隐藏 bug

`graphicsLayer` 的 lambda 每帧整段执行，但如果写成：

```kotlin
if (d > 0f) { shape = ...; clip = true; shadowElevation = ... }
```

那么 `d` 回到 0 之后，`shape` / `clip` / `shadowElevation` 会**停留在上一次的值**
—— 表现为「返回完成后覆盖页仍是圆角、还被裁切」。这类"残留属性"极难查
（静止帧看不出，重启后才消失）。

现在改成**无条件写全部属性**（`clip = d > 0f`、`shape = RoundedCornerShape(20.dp.toPx() * d)`），
从结构上消除残留。

---

## 五、12 项 JVM 测试（补偿我无法本地编译）

纯逻辑部分全部可测，这些是改造中最容易错且错得最隐蔽的地方：

| 测试 | 守住什么 |
| --- | --- |
| `backEase_isDecelerate_notLinear` | 缓动必须**快于线性**，两端锚点 0/1，单调递增 |
| `update_appliesEasing` | 进度必须过缓动，不能线性直通 |
| `update_clampsOutOfRange` | 越界夹紧，不能把页面拖出屏幕 |
| `progress_neverDropsWithoutExplicitBackwardDrag` | 状态层不存在"偷偷清零"路径 |
| `begin_fromLeftEdge_movesLeft` / `RightEdge` | 边缘方向正确 |
| `begin_edgeNone_isNotGestureDriven` | ⭐ 三键导航**不播**跟手动画 |
| `update_ignoredWhenNotInGesture` | 返回键路径不被脏进度污染 |
| `lyricsParallax_endpointsAreExact` | ⭐ d=1 时底页**必须**正好在 0（无跳变的基础） |
| `topPage_endpointsAreExact` | 位移端点：d=1 正好离屏一个屏宽 |
| `cornerRadius_scalesWithProgress` | 圆角随进度线性增长 |
| `begin_preservesProgressForInterruption` | ⭐ 可打断：再次 begin 保留进度 |

---

## 六、⚠️ 未验证项（必须由 CI / 真机确认）

**本机无 JDK / Android SDK，以下全部未执行：**

1. `./gradlew compileDebugKotlin` —— 类型检查
2. `./gradlew test` —— 含新增的 12 项
3. `./gradlew connectedAndroidTest` —— 9 项交互锁测试**必须全绿**
4. 真机手感

**我已知的高风险点：**

| 风险 | 说明 |
| --- | --- |
| `instant` 的时序 | `commit` 里用 `yield()` 让出一次执行权，指望"切换页面"那一帧重组时 `isSettling` 仍为 true。**这个依赖需要在真机上确认**，若转场仍播两遍，说明 yield 不够，要改为 `withFrameNanos` 等一帧 |
| `RoundedCornerShape(Float)` 单位 | 该重载按 **px** 解释，所以写的是 `20.dp.toPx() * d`。若观感圆角过大/过小，改 `20.dp` 这个数 |
| `shadowElevation` + `clip` 组合 | 部分 ROM 上裁剪会吃掉投影。若看不到投影，把 `clip` 只在 `d > 0.05f` 时开 |
| 底页 3% 透明露边 | 选项 3 是**平移**不是缩放，理论上底页铺满全屏、无露边区域。但 `d` 很小时底页只移了几像素，左侧可能出现极窄的窗口底色。真机需在深色下确认 |

---

## 七、真机验收清单

| # | 操作 | 预期 |
| --- | --- | --- |
| 1 | 设置页从左边缘右滑，慢慢拖 | 页面**逐帧跟随手指**（不是"跳一下"） |
| 2 | 拖到 20% / 50% / 90% 分别松手 | 从当前位置继续滑出，**不回头** |
| 3 | 拖到 40% 后往回拖再松手 | 平滑弹回原位（有惯性，不是硬切） |
| 4 | 拖动过程中看底下的歌词页 | 歌词页**从左侧滑入**（不是静止） |
| 5 | 拖动过程中看页面边缘 | 圆角逐渐变大、有投影 |
| 6 | 返回完成后 | 覆盖页**没有残留圆角**（静态帧干净） |
| 7 | 三键导航按返回键 | **不播**跟手动画，直接返回 |
| 8 | 手指按住拖到一半，另一只手指…（或快速重按边缘） | 从当前值续拖（可打断） |
| 9 | 快速甩一下（flick） | 直接完成返回 |
| 10 | 转场中连点右下角两个圆钮 | **仍然不串页**（9 项测试的核心） |
| 11 | M3E / MIUIX 两种风格 | 手势表现一致 |
| 12 | 深色 / OLED 纯黑下拖动 | 左侧无白边 |

---

## 八、下一步（待你确认手感后再做）

**栈式重构（第 3 步）** —— 只有它能给「二级页 → 设置一级页」这种中间层级做真实视差，
因为现在 `AnimatedContent` 在手势时不组合旧页，没有东西可以动。

代价：交互锁全部重写 + 9 项测试适配。**建议先看这一批真机效果，方向对了再付这个代价。**

**极致项（第 4 步）**：速度预测、边缘穿透屏蔽层、阈值触觉、`EDGE_NONE` 已有、左右对称验证。