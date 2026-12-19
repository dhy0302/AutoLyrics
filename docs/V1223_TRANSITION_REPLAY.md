# v1.22.3：转场重播与设置页文字重新入场

> 版本 `v1.19.157 / build235` · 提交 `8559160`
> 两个用户报告的缺陷，根因都在 `ShellTransitionHost` 的状态机。
> CI 全绿：JVM 477（通过 473 / 跳过 4 / 失败 0，较上版 +7）、Instrumentation 49/49。

---

## 一、返回歌词页时转场播了两遍

### 现象

从设置页或调试页返回歌词页，**画面已经回到歌词页了**，动画又完整播了一遍。

### 根因

`ShellTransitionController.commit()` 的收尾：

```kotlin
animateTo(0f)          // 当前页滑到 +W（屏外）
onSettled()            // nav.back() —— 改 target
_sep = 1f              // ★ 元凶
isBusy = false
isSettling = false     // ★ 元凶 2
```

`nav.back()` 引起的重组要到**下一帧**才跑，于是：

| 步骤 | 发生了什么 |
| --- | --- |
| `_sep = 1f` | 此刻 `displayed` 仍是**旧页**，它的 `x = +W·(1-1) = 0` —— 刚滑走的页面**满屏闪回** |
| 下一帧 | `isSettling` 已被清成 false，`ShellTransitionHost` 判定为普通点击，**又播 300ms** |

两步叠加，就是用户看到的现象。

### 为什么"提前清 isSettling"救不了

把 `isSettling = false` 挪到 `onSettled()` 之前只会让 Host **更早**读到 false。
这是一个必败的时序 —— 不是顺序问题，是**判据本身错位**：

```
isSettling 的语义 = "还在收敛中"
Host 需要知道的   = "这次切换的动画已经播完了"
```

前者必须在换页后立刻失效（否则交互锁挂着），后者要在换页后**仍然有效一帧**。
两个生命周期不可能用同一个布尔量表达。

### 修法

**1. `commit()` 不再动 `sep`**

把它留给 Host，与"换页"在同一个 effect 体内完成：

```kotlin
if (controller.consumeHandoff()) {
    outgoing = null
    displayed = target          // 先换页
    controller.snapToRest()     // 再复位 —— 顺序不可换
    ...
}
```

顺序为什么不能换：`sep` 的含义依赖"当前页是谁"。

| 顺序 | 结果 |
| --- | --- |
| 先复位 `sep` → 再换页 | 旧页 `x` 从 +W 跳回 0，**满屏闪回** |
| 先换页 → 再复位 `sep` | 新页 `x = +W·(1-1) = 0`，位置没动，**不可见** |

**2. 用一次性标记 `consumeHandoff()` 取代 `isSettling`**

标记带 1 秒宽限期。原因：若 `commit` 之后目标连续变化（用户 300ms 内又点一次），
Host 的 `LaunchedEffect` 会被取消、标记没被消费。没有过期机制的话，
之后**任意一次**点击导航都会被误判成"动画已播完"而静默跳过动画 ——
一个很难复现的缺陷。

**3. 手势预览层改为锁存**

`MainActivity` 在 `commit()` 之后立刻 `gesturePreview = null`。
改前底层直接空掉 → 露出歌词页底板 → 用户看到「已经回到歌词页」。
现在 Host 把它锁存到 `isBusy` 变 false。

---

## 二、从子页返回时设置页文字"重新刷新"

### 现象

从设置子页返回上一级，设置页的目录行**错峰入场动画重放**：文字一行一行
从淡到实、从下往上浮。

### 根因（两层）

**第一层：存档 key 带角色前缀**

```kotlin
stateHolder.SaveableStateProvider(CUR_PREFIX + key)   // 作为底层时
stateHolder.SaveableStateProvider(OUT_PREFIX + key)   // 作为上层时
```

同一个设置页在 push 时是底层（`cur:settings`）、在 pop 时是上层
（`out:settings`）。**key 一变，`rememberSaveable` 全部作废**，页面相当于重建。

**第二层：`staggerIn` 用的是 `remember`**

```kotlin
var shown by remember { mutableStateOf(false) }   // 不跨重建保留
```

页面一重建，`shown` 回到 false，整个目录的错峰入场从头再播。

### 修法

- key 只由**页面身份**决定（`transitionKey(page)`），与槽位无关
- `staggerIn` 的 `shown` 改 `rememberSaveable`
- 状态清理按**栈语义**：

| 方向 | 出去的页 | 处理 |
| --- | --- | --- |
| push（层级变深） | 父页，仍在栈里 | **保留** |
| pop（层级变浅） | 子页，已离开栈 | 清理 |

改前是无条件 `removeState`，导致返回父页时父页状态也没了 —— 这是同一症状的另一半。

---

## 三、顺带修掉的健壮性问题

这三个都不是用户报的，是在改上面两处时发现的，**每一个都能造成严重故障**。

### 1. 动画取消导致交互锁永久残留

改前收尾写在协程末尾，`animateTo` 被取消时（抛 `CancellationException`）
**整段跳过**：

```kotlin
animateTo(0f)
onSettled()
isBusy = false     // ← 被取消时不执行
```

后果：全屏屏蔽层永久留在界面上，**App 所有点击都没反应**。
已移进 `finally`。

### 2. `finally` 迟到，清掉新协程的锁

`cancel()` 只是**请求**取消，`finally` 在下一个恢复点才执行 ——
完全可能晚于下一个协程已经设的 `isBusy = true`。那次 `false`
会让屏蔽层在转场中途消失，旧页重新可点 = **v1.19.84 串页 bug 的入口**。

已加代次守卫（`generation`）：`finally` 只在代次未变时收尾。

`beginGesture` 里也补了 `++generation` —— 它同样 `cancel()` 但不启动新协程，
不递增的话旧 `finally` 会通过检查，把手势刚设的 `isBusy` 清掉。

### 3. 缺少英文文案

「不监听的应用」页有一句 `HintText("关掉某个应用后...")` 未接入 `tr()`，已补三语。

---

## 四、新增测试（7 项）

`ShellTransitionSepTest` 覆盖几何部分 —— 这正是两个 bug 出错的地方。

| 测试 | 守的是 |
| --- | --- |
| `atRest_upperPageIsOnScreen` | 静止态页面必须在 0 位（v1.22.1 空白事故） |
| `atCommitEnd_underPageIsExactlyInPlace` | commit 终点底层正好在 0（"切换不可见"的前提） |
| `handoffAtSepZero_switchIsInvisible` | ⭐ 换页 + 复位后位置不变 |
| `prematureReset_wouldJumpByHalfScreen` | 反证：提前复位会跳半屏 |
| `edgeIsSeamless_atEveryProgress` | 两方向全区间边缘相接 |
| `gestureProgress_isMonotonicDecreasing` | 手势进度方向没写反 |
| `productionFormulas_matchEvidence` | 端点常量被改了会明确指出 |

第 3、4 条是这次修复的核心保护：它们是 `commit` 不能提前复位的**量化证明**。

---

## 五、需要真机验证

CI 证明代码正确，证明不了手感。请重点验：

1. 设置页 → 返回歌词页：**不该出现第二遍动画**
2. 调试页（歌词源）→ 返回歌词页：同上
3. 设置子页 → 返回上一级：**目录文字不应重新从淡到实浮现**
4. 设置 → 外观 → 显示与交互 → 返回：应回到「外观」，且外观页文字**不重播入场**
5. 手势拖到一半松手取消：应平滑弹回原页，不再有第二遍
6. 转场中快速连点两次返回：不应卡死、不应串页

若第 1、2 条仍能复现，说明还有第三个"播动画"的入口 ——
请告知从哪一页返回、是否用了手势，我按 `LaunchedEffect` 的分支逐个排查。