# 导航串页专项审计（AnimatedContent 转场交互隔离）

> **基线：`24d3253`**（= `origin/master`，已 `git fetch` 确认无更新提交）
> 版本 `1.19.83` / build `161`，工作区干净

---

## 一、先排除的假设：按钮映射**没有错**

任务书要求「不要预设按钮映射错误」。逐行核实结果：

**`HomeScreen.kt:670-696`**：

```kotlin
Column {                       // 从上往下
    CornerIcon(icon = ic_corner_sources,  onClick = onOpenSources)   // 第一个 ✓
    CornerIcon(icon = ic_corner_settings, onClick = onOpenSettings)  // 第二个 ✓
}
```

**`MainActivity.kt:565-566`**：

```kotlin
onOpenSources = { nav.openSources() },
onOpenSettings = { nav.openSettingsDirectory() },
```

**`NavState` 三个方法**：

```kotlin
fun openSettingsDirectory() { overlay = Overlay.SETTINGS; subPage = null; subPageOrigin = null }
fun openSources()           { overlay = Overlay.SOURCES;  subPage = null; subPageOrigin = null }
fun openSettings(page, from) { overlay = Overlay.SETTINGS; subPage = page; subPageOrigin = from }
```

**结论**：
- 按钮顺序正确（第一个=歌词源，第二个=设置）
- `openSettingsDirectory()` **只**写 `overlay = SETTINGS`、`subPage = null` → 目标 `ShellTarget.SettingsHome` → **不可能**直接进 ABOUT/LAB
- `openSources()` **只**写 `overlay = SOURCES`、`subPage = null` → 目标 `ShellTarget.Sources` → **不可能**进 LAB

⇒ **状态机与回调都是对的。用户看到的"跳错页"不是映射错误。**

---

## 二、真正根因：转场期间旧页面仍在命中测试

### 2.1 AnimatedContent 的实际行为

```kotlin
AnimatedContent(targetState = target, contentKey = {...}, transitionSpec = {...})
```

转场期间（`transition.isRunning == true`），AnimatedContent 的 content lambda 会被
**调用两次**，返回的两个 composable **同时存在于组合树中**：

- 退出中的那个：`slideOutHorizontally { it / 3 } + fadeOut(...)`
- 进入中的那个：`slideInHorizontally { ... } + fadeIn(...)`

两个都是**完整的、活着的 composable 树** —— 它们的 `clickable` /
`pointerInput` 全都正常工作。**这不只是"视觉上还看得见"，是"逻辑上还能响应"。**

### 2.2 退出动画只移出 1/3 屏，所以旧页有 2/3 仍在可见区

```kotlin
slideOutHorizontally(
    animationSpec = ...,
    targetOffsetX = { it / 3 },     // ← 只移出 1/3 个容器宽度
)
```

以 1080px 宽屏为例：旧页最终停在 `x = +360px`，**仍有 720px（2/3 屏）留在原位置**。
右下角两个 `CornerIcon` 大约在 `x ∈ [900, 1040]`、`y ∈ [底部 200px 内]`。

**旧设置页的这个位置是什么？** `SettingsScreen` 的滚动列表里，
靠下的 `NavigationRow`（ABOUT / LAB / 其他二级页入口）。

⇒ **用户在"设置→返回"动画途中点"歌词源"按钮，点中的是旧设置页里那一行的 `clickable`。**

### 2.3 为什么错开的正好是"相邻一位"（ABOUT / LAB）

设置一级页的列表顺序与枚举顺序一致。右下角按钮位于屏幕**右下**，
滑出 1/3 后，旧页把列表**靠后的几行**铺在那个位置。

`SettingsPage` 枚举里 `ABOUT` 与 `LAB` 相邻（且都靠后），
所以"点歌词源进了实验室""点设置进了关于" —— **都是"点到了列表里靠后的那一行"的必然结果**，
不是随机串码。

### 2.4 `ShellTarget.None` 分支完全为空，不提供任何拦截

```kotlin
ShellTarget.None -> Box(Modifier.fillMaxSize())
```

一个**没有背景、没有 pointerInput、没有 clickable** 的空 Box。
它既不能拦住穿透到下层的手势，也无法阻止**它旁边的**旧 content 接收事件
（两者是兄弟节点，不是覆盖关系）。

### 2.5 为什么 `contentKey` 救不了

`MainActivity.kt:596-615` 有一段注释声称 v1.19.71 用 `contentKey` 修复了这个问题：

> 「contentKey 让每个页面拥有独立的槽位与独立的状态树，切换时不会互相复用。」

**这句话只对了一半，而且解决的不是用户报的那个问题。**

- `contentKey` 管的是**同一时刻多个 content 的身份与槽位复用** ——
  防止 `Sub(ABOUT) → Sub(LAB)` 时复用同一个 composable 槽位导致页面参数读到旧值。
  这确实是一个真实修复（v1.19.71 那次是对的）。
- 但用户现在报的是 **`SettingsHome → None`（返回歌词页）转场期间，
  旧 SettingsHome 仍然接收点击**。这里根本不存在"槽位复用"问题
  （两个 content 类型不同），**`contentKey` 对此无能为力**。

⇒ **这正是任务书 3.4 要我确认的事：`contentKey` 不负责输入隔离。**

### 2.6 `alpha = 0` 也不能禁用点击

`staggerIn()` 用 `alpha` + `translationY` 做入场。Compose 里：

- `Modifier.alpha(0f)` **只影响绘制**，节点仍参与命中测试
- `Modifier.graphicsLayer { alpha = 0f }` 同理
- 只有 `pointerInput` 消费事件、或 `enabled = false` 的 `clickable`、
  或 `Modifier.clearAndSetSemantics {}`（仅无障碍）会改变交互性

⇒ 入场中的 `NavigationRow` 在 `alpha` 还很小时**已经可点**。
这也是任务书 3.3 明确禁止"用 alpha 当不可交互判断"的原因。

---

## 三、修复方案

### 3.1 统一转场交互锁（主方案）

在 `AnimatedContent` **外层**包一个 `Box`，在转场进行时叠加一层
**全屏、消费所有指针事件**的透明层，且它位于 `AnimatedContent` **之后**
（Compose 的 Box 中后声明者绘制在上、命中优先）。

关键点：

1. **判据用 `Transition.isRunning`**，不是自己维护的布尔量 ——
   这样"被中断""反向""连续切换"全都自动正确
2. 屏蔽层必须 `pointerInput` + 消费 **DOWN/MOVE/UP 全序列**，
   不能只 `clickable {}`（那只消费 tap，MOVE 可能漏）
3. **必须覆盖完整可视区域**：`fillMaxSize()`
4. 转场结束自动消失（`isRunning` 变 false → 不渲染）
5. **不延迟执行**：屏蔽层只消费、不缓存、不回放事件

### 3.2 退出动画改为全宽（视觉配合，非根治）

`it / 3` → `it`：让旧页真正移出屏幕，减少"看得见的错位"。
但**这不是修复本身** —— 任务书 3.2 明确要求区分。
在 `isRunning` 期间即使旧页已滑出，屏蔽层仍会拦住它，双重保障。

### 3.3 `ShellTarget.None` 不再是空白 Box

给 None 分支的 `Box` 加背景色（歌词页底色），避免转场期间透出后面
的空洞感；但它**不承担**拦截职责（拦截由 3.1 的独立层负责）。

---

## 四、待验证（必须先确认再改）

| 项 | 做法 |
| --- | --- |
| 现有 androidTest 基础设施 | 检查 `app/src/androidTest/` 下有哪些、是否有 Compose UI Test 依赖 |
| 是否可跑 instrumented | 本机无 SDK/模拟器 → 只能靠 CI（CI 有 emulator，已在跑 13 项） |
| 两种 UI 风格如何注入 | `LocalUiStyle` 的 provide 方式 |

---

## 五、计划

| 阶段 | 内容 |
| --- | --- |
| 1 | 转场交互锁 + 全宽滑出（P0） |
| 2 | Compose UI Test：基础导航 / 返回后点击 / 快速连续 / 转场中断 / 双风格 |
| 3 | prune 时序（P1，独立） |
| 4 | Manifest 安全配置评估（P2） |
| 5 | 测试 + 构建 + 报告 |

**本机限制**：无 JDK / 无 Android SDK / 无模拟器 →
instrumented 测试**只能在 CI 上执行**。若 CI 的 emulator 环境不足，
会在报告里明确标 ⛔，不写"通过"。
---

# 附：最终实现与原计划的差异（v1.19.98 补记）

> 本文件前面写的是**修复前的审计与计划**。实际实现过程中有几处偏离，
> 记在这里，避免后来者按"计划"去理解"代码"。

## 1. 交互锁的判据：计划 vs 实现

| | |
| --- | --- |
| **原计划（本文档前面）** | 用 `AnimatedContent` 内部 transition 的 `isRunning` |
| **v1.19.84 实际做法** | 拿不到内部 transition，改用 `LaunchedEffect(target)` + `withFrameNanos` 累计 **500ms** |
| **v1.19.87 实际做法** | 同上（只修了"取值函数对所有 target 返回同一个值"那个 bug） |
| **v1.19.90 实际做法** | ✅ 改用 `Transition<T>.AnimatedContent(...)` 扩展重载 —— **自己持有 transition**，内容动画与屏蔽判据共享同一条 |

**为什么最终能做到原计划**：`AnimatedContent` 有一个
`Transition<T>.AnimatedContent(...)` 的**扩展函数重载**（官方文档确认，
API 1.5.0 起），接受调用方提供的 Transition，并把内部 enter/exit/size
动画注册到它上面。于是 `transition.isRunning` 就是动画系统的事实状态，
不再需要猜时长。

**当前限制**：仍保留一条 `animateFloat` 兜底子动画（用同一套 spring 规格）。
原因见 `ShellTransitionHost` 的 KDoc —— 文档说 enter/exit 会上报，
但 `isRunning` 是**唯一**的屏蔽判据，一旦失效串页立刻回来
（v1.19.84 就发生过），所以留一条自己完全掌控的子动画，代价几乎为零。

## 2. `ShellTarget.None` 的背景色：计划 vs 实现

| | |
| --- | --- |
| **原计划** | 给 `None` 分支的 Box 加背景色，让转场期间不"透出空洞感" |
| **最终实现** | **刻意不加背景色** |

**为什么改**：`HomeScreen` 是**常驻底板**（`MainActivity` 里它一直在组合树中，
只是被覆盖层挡住）。给 `None` 分支上底色会**直接盖住歌词页** ——
那是引入一个新 bug，不是"补上空洞感"。这个分支的职责只有
"占位让 AnimatedContent 有 target"。

## 3. 退出动画：`it / 3` → `it`

计划里只提到"可以评估改成 `it`，但那不是修复本身"。实际**改成了 `it`**（全宽滑出），
理由是它让"屏蔽层撤销那一帧"的旧页已不在可视区。但这**仍是视觉配合**，
真正的修复是屏蔽层（现在跟随 `isRunning`）。

## 4. 无障碍语义隔离：计划里没有，后来补的（v1.19.90）

原审计只考虑了指针事件。第七轮任务书指出：`performClick()` 走
`SemanticsActions.OnClick`，**不经过指针命中测试**，所以只有 `pointerInput`
的屏蔽层拦不住 TalkBack。

现在屏蔽层带 `clearAndSetSemantics {}`。详见 `ShellTransitionHost` 的 KDoc。

## 5. 已经通过测试验证的部分

以下都有对应的 instrumented 测试（`ShellTransitionHostTest`，11 项）：

- 转场期间指针点击被拦
- 转场期间**语义点击**被拦
- 转场结束后指针/语义点击都正常
- 首次组合不出现屏蔽层
- 快速切换 20 轮不点错
- 转场中断后仍稳定
- 点击不回放
- 反向转场
- **MIUIX 风格**下同样拦截、结束后同样放开

## 6. 仍未验证的部分（真机）

- 真机 ROM 上的实际动画时长与观感
- TalkBack 实操（测试用的是 `performClick` 模拟语义动作）
- 悬浮窗（独立 Window）在转场期间的行为 —— 设计上不受屏蔽层影响，
  但这只是代码推理，没有设备验证
