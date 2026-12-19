/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.eu.dinghongyu.autolyrics.ui.theme.StyleTokens

/**
 * 页面转场的**唯一进度来源**（v1.22.1）。
 *
 * # 为什么必须有这个类
 *
 * 之前的实现有**两套独立进度**：
 *
 * | 系统 | 位置 | 谁在写 |
 * | --- | --- | --- |
 * | 手势 | `MainActivity.predictiveBackLayer`（加在 content 内部） | 手指 `BackEvent.progress` |
 * | 转场 | `ShellTransitionHost` 内部的 `Animatable` | 目标变化时的 tween |
 *
 * 后果：同一个页面被**两个 `graphicsLayer` 各推一次** ——
 * 手势把 content 往里推，转场又把外层往里推，位移翻倍、相位还不同。
 * 这是之前无论怎么调参数都不对的根本原因。
 *
 * 现在只有一个 [sep]（分离度），手势与动画都写它。
 *
 * # 语义
 *
 * ```
 * sep = 1   静止态：当前页在 0，右侧无内容
 * sep = 0   转场终点/起点：当前页已滑到 +W（屏外），新页到 0
 * ```
 *
 * 公式（见 `ShellTransitionHost`）：
 *   当前页 x = +W·(1-sep)
 *   新页   x = -W·sep
 * 新页右边缘 `-W·sep + W` 恒等于当前页左边缘 `W·(1-sep)` → 无缝。
 *
 * ⚠️ **静止态必须是 1，不能是 0。**
 *
 * 第一版把静止态设为 0，结果是：没有转场时当前页停在 `x = +W`
 *（完全在屏幕外），整个界面看不见也点不到 —— 9 项 instrumented
 * 测试当场全红（clicks 为空）。这是本次重构最严重的自我打脸。
 *
 * # 谁在写
 *
 * | 阶段 | 方法 | 方式 |
 * | --- | --- | --- |
 * | 手指拖动 | [onGestureProgress] | 同步写 `_sep`（严格跟手） |
 * | 松手提交 | [commit] | 从当前值 tween 到 0，再切页 |
 * | 松手取消 | [cancel] | 从当前值弹回 1 |
 * | 点击导航 | [playEnter] | 从 1 tween 到 0，再切页 |
 *
 * # `handoff`：为什么需要一个额外标志位
 *
 * v1.22.3 修的是「返回时动画播两遍」。
 *
 * [commit] 结束时会调 `nav.back()` 改目标，而 `ShellTransitionHost`
 * 是在**下一帧重组**时才知道目标变了。那时如果只靠 `isSettling`
 * 判断"这次是手势提交、不该再播动画"，会遇到一个必败的时序：
 *
 * ```
 * 协程内：animateTo(0) → onSettled() → isSettling = false
 *                                   ↑ 这里就翻了
 * 下一帧：Host 读 isSettling == false → 当成普通点击 → 又播一遍
 * ```
 *
 * 把 `isSettling = false` 提前到 `onSettled()` **之前**也没用 ——
 * 那会让 Host 更早看到 false。真正的解法是给"这一帧的切换"
 * 一个**只被消费一次**的标记：[handoff]。
 *
 * Host 在 `LaunchedEffect` 里调 [consumeHandoff]，拿到 true 就
 * 只把 `displayed` 换掉 —— **不播动画**，也不动 `sep`（v1.22.7）。
 * 这两步在同一帧完成，所以复位那个跳变不可见：换页后"当前页"已是新页，
 * `sep` 归 1 只是让 `x = +W·(1-1) = 0`，位置没动。
 */
@Stable
class ShellTransitionController {

    /**
     * 转场进度（**1 = 静止，0 = 当前页已完全离场**）。
     *
     * 语义与公式详见类注释。记住"静止是 1"这一点很重要 ——
     * v1.22.1 曾把它设成 0（直觉上"0 表示没有进度"），
     * 结果静止时页面被推到屏幕外，整个界面看不见也点不到。
     *
     * ⚠️ **只应在 `graphicsLayer {}` 的 lambda 里读**。
     * 那是绘制阶段读取，值变化只重绘不重组 —— 手势期间能保持满帧。
     * 在组合作用域里读它会让整棵转场树每帧重组。
     */
    private var _sep by mutableFloatStateOf(1f)

    /** 供 `graphicsLayer` 使用的读取器。 */
    val sep: Float get() = _sep

    /** 是否有转场/手势正在进行（交互锁判据）。 */
    var isBusy by mutableStateOf(false)
        private set

    /**
     * 「本次目标变化由手势提交造成」的一次性标记（v1.22.3）。
     *
     * [commit] 收尾时置 true；`ShellTransitionHost` 在 `LaunchedEffect`
     * 里调 [consumeHandoff] 消费它。见类注释中「为什么需要一个额外标志位」。
     *
     * ⚠️ 这个标记替换了旧版的 `isSettling`。后者在 `onSettled()` 之后
     * 就必须立刻翻 false（否则交互锁会一直挂着），而 Host 要到**下一帧**
     * 才读到它 —— 两人生命周期差一帧，那一帧正好是「动画重播」的藏身处。
     */
    private var handoff = false

    /**
     * [handoff] 的**失效时刻**（`SystemClock.uptimeMillis()`）。
     *
     * ## 为什么需要过期
     *
     * `handoff` 的正常生命周期只有一帧：commit 置位 → 下一帧 Host 消费。
     *
     * 但如果 commit 之后 `target` 连续变化（用户在 300ms 内又点了一次返回），
     * Host 的 `LaunchedEffect` 会被**取消**，标记就没被消费而留在 true。
     * 那之后**任意一次**点击导航都会被误判成"动画已播完"，
     * 直接硬切换页、完全不播动画 —— 一个静默的、很难复现的缺陷。
     *
     * 加一个宽限期：超过 [HANDOFF_TTL_MS] 未消费就视为失效。
     * 取 1 秒远大于一帧、又远小于"下一次用户操作"的正常间隔。
     */
    private var handoffAt = 0L

    /** 本次返回是否由边缘滑动手势发起（`EDGE_NONE` = 返回键）。 */
    var isGestureDriven by mutableStateOf(false)
        private set

    /** 正在跑的动画，用于可打断。 */
    private var job: Job? = null

    /**
     * 动画代次（v1.22.3）。
     *
     * ## 为什么必须有
     *
     * [commit] / [playEnter] 的收尾现在放在 `finally` 里（协程被取消时也要
     * 撤掉交互锁，否则界面永久点不动）。但 `finally` 在**取消时**是
     * 后执行的 —— 它可能在下一个协程已经启动、已经写了 `isBusy = true`
     * **之后**才跑，把新协程的锁又清掉。
     *
     * 那次 `isBusy = false` 会让屏蔽层提前消失：转场还在跑，旧页却已经
     * 可以点 —— 正是 v1.19.84 那个串页 bug 的入口。
     *
     * 每次启动动画前 `++`，`finally` 里只在"代次没变"时才收尾，
     * 取消后迟到的清理就会被丢弃。
     */
    private var generation = 0

    /** 动画载体：`Animatable` 负责插值，每帧回写到 [_sep]。 */
    private val anim = Animatable(1f)

    // ---------------- 手势 ----------------

    /**
     * 手势开始。
     *
     * @return `false` 表示本次是返回键（`EDGE_NONE`），调用方应改走普通返回。
     */
    fun beginGesture(swipeEdge: Int): Boolean {
        // 可打断：停掉可能还在跑的动画，但**保留当前 sep**。
        //
        // ⚠️ 只 cancel 协程，**不要**调 `anim.stop()` —— 那是 suspend 函数，
        // 而本方法是从 `handleOnBackStarted`（同步回调）调用的，编译不过。
        // cancel 掉 job 后动画就不再回写 _sep，效果等同于停下。
        job?.cancel()
        job = null
        // ⚠️ **必须**递增代次，否则旧协程迟到的 `finally` 会通过
        // `gen == generation` 检查，把下面刚设的 `isBusy` 清成 false。
        //
        // `cancel()` 只是**请求**取消；`finally` 在下一个恢复点才执行，
        // 完全可能晚于下面这几行同步代码。那时的 false 会让屏蔽层在
        // 手势中途消失 —— 手指还按着、底下旧页却已经可以点，
        // 正是 v1.19.84 串页 bug 的入口。
        ++generation

        isGestureDriven = swipeEdge != EDGE_NONE
        isBusy = isGestureDriven

        // ⚠️ **静止时**必须把起点置 1（v1.22.7）。
        //
        // 改前只在"返回键"（`!isGestureDriven`）时置 1，理由是
        // "拖动手势会立刻用 onGestureProgress 覆盖它"。
        //
        // 但 v1.22.7 起转场收尾**不再复位 sep**（复位会造成一帧闪屏），
        // 所以静止态 `sep` 可能停在 **0**。此时开始手势：
        //
        // ```
        // composition: main=当前页, overlay=上一级, transitionLive=true
        // 手势公式  : main x = +W·(1-sep) = +W·(1-0) = +W
        // ⇒ 当前页被推到屏幕外，第一帧错位/空白
        // ```
        //
        // `onGestureProgress` 的首次回调要等系统下一帧，中间那几帧可见。
        //
        // ## 但**不能无条件**置 1
        //
        // settle 动画跑到一半用户重按时（"可打断"），`sep` 可能是 0.4；
        // 置 1 会把它重置，页面跳回原位再重来。
        //
        // 判据用 `isBusy`：静止时为 false，动画在跑时为 true。
        // 必须在这里判断 —— 下面 `isBusy = isGestureDriven` 就把它改掉了。
        if (!isBusy) _sep = 1f

        isGestureDriven = swipeEdge != EDGE_NONE
        isBusy = isGestureDriven
        return isGestureDriven
    }

    /**
     * 手指拖动（同步调用，必须严格跟手）。
     *
     * @param raw 系统给的 `BackEvent.progress`（0..1，手指划过屏宽的比例）
     *
     * 映射：手指划过越多 → 旧页离开越多 → sep 越大。
     * 但**不能直接线性**用 —— 官方要求过减速插值，
     * 否则手指前 20% 的位移里页面几乎不动（观感是"黏"）。
     */
    fun onGestureProgress(raw: Float) {
        if (!isGestureDriven) return
        // 手指划过比例越大 → 当前页离开越多 → sep 从 1 减到 0
        _sep = 1f - StyleTokens.BackEase.transform(raw.coerceIn(0f, 1f))
    }

    // ---------------- 收敛 ----------------

    /**
     * 松手提交：从当前 sep 走到 0（当前页完全离场），然后切页。
     *
     * # ⚠️ 这里**故意不复位 `_sep`**
     *
     * v1.22.3 修的就是这一行。改前收尾是 `_sep = 1f`，
     * 后果有两层，叠加起来就是用户说的「已经回到歌词页了，动画又重复一遍」：
     *
     * 1. **旧页闪回**：sep 从 0 跳回 1，而此刻 `displayed` 仍是旧页
     *    ⇒ 它的 `x = +W·(1-sep)` 从 +W 跳回 0 —— 刚滑走的页面瞬间闪回满屏。
     * 2. **下一帧又完整播一遍**：`nav.back()` 引起的重组在下一帧，
     *    那时 `isSettling` 已被清成 false，`ShellTransitionHost` 把这次
     *    切换当成普通点击，重新跑 300ms。
     *
     * 现在把"复位 sep"和"换页"交给 `ShellTransitionHost` 在**同一帧**
     * 一起做（见 [consumeHandoff] 的调用点）：
     * 只有 `displayed` 已经变成新页时，`sep = 1` 才让新页落在 0 位，
     * 而旧页此时已不再渲染 —— 两件事同帧发生，任何一个中间态都不会被看到。
     */
    fun commit(scope: CoroutineScope, onSettled: () -> Unit) {
        isBusy = true
        val gen = ++generation
        job = scope.launch {
            try {
                // 走到 0：当前页完全离场（x=+W）、新页完全就位（x=0）
                animateTo(0f)

                // ⚠️ 顺序至关重要：先置标记，再切页。
                // 反过来的话 `nav.back()` 引起的重组可能先发生（Compose 允许
                // 在同一个协程恢复点内推进状态观察），Host 就会漏掉标记。
                handoff = true
                handoffAt = android.os.SystemClock.uptimeMillis()
                onSettled()

                // ⚠️ 这里**不能**写 `_sep = 1f`（见上面的说明）。
                // sep 留在 0，画面此刻是「新页在 0、当前页在 +W 外」——
                // 与切页后要显示的完全一致，所以这一帧静止也不会被察觉。
            } finally {
                // ⚠️ `finally` 不是可选的。
                //
                // `animateTo` 会在中途被 `beginGesture` / `finishImmediately`
                // 取消（抛 CancellationException）。改前收尾写在协程末尾，
                // 被取消时**整段跳过** —— `isBusy` 永久留在 true，
                // 那片全屏交互屏蔽层就再也不会消失，App 直接点不动。
                //
                // ⚠️ 但要先比对代次：取消是**后执行**的，它可能在下一个
                // 协程已经置了 isBusy=true 之后才跑到，那次 false 会让
                // 屏蔽层在转场中途消失（串页入口）。见 [generation]。
                if (gen == generation) {
                    isBusy = false
                    isGestureDriven = false
                }
            }
        }
    }

    /**
     * 消费「本次切换已经由手势播完」的标记（v1.22.3）。
     *
     * 只在 `ShellTransitionHost` 的 `LaunchedEffect` 里调用一次；
     * 消费后自动复位，所以后续的点击导航仍会正常播转场。
     *
     * 超过 [HANDOFF_TTL_MS] 未消费的标记视为失效（见 [handoffAt] 的说明）。
     */
    fun consumeHandoff(): Boolean {
        if (!handoff) return false
        handoff = false
        val age = android.os.SystemClock.uptimeMillis() - handoffAt
        return age in 0..HANDOFF_TTL_MS
    }

    /**
     * 松手取消：把当前页弹回原位（不切换页面）。
     *
     * ## 为什么目标是 1
     *
     * 公式是 `当前页 x = +W·(1-sep)`、`新页 x = -W·sep`：
     *
     * | sep | 当前页位置 | 新页位置 | 视觉 |
     * | --- | --- | --- | --- |
     * | 1 | 0（就位） | -W（未进） | 看到当前页 |
     * | 0 | +W（离场） | 0（就位） | 看到新页 |
     *
     * 取消意味着"留在当前页"，而 `ShellTransitionHost` 在取消时
     * **不会换页**（`currentKey` 没变，`displayed` 仍是当前页）。
     * 所以把 sep 弹回 1，就让当前页回到原位 —— 正确。
     */
    fun cancel(scope: CoroutineScope) {
        isBusy = true
        val gen = ++generation
        job = scope.launch {
            try {
                // 轻微欠阻尼的弹簧：像被"拉回去"，比线性回退自然
                animateTo(
                    target = 1f,
                    spec = spring(dampingRatio = 0.9f, stiffness = 400f),
                )
            } finally {
                // 被新的手势打断时，代次已变 → 不要动新的状态。
                if (gen == generation) {
                    isBusy = false
                    isGestureDriven = false
                }
            }
        }
    }

    /**
     * 点击导航（无手势）：从静止态播到 sep=0，然后切页。
     *
     * 与 [commit] 的区别在起点：这里必须先把 `_sep` 摆回 1（静止），
     * 否则从上一个残留值开始播会跳。
     *
     * ⚠️ 结束时**不**复位 `_sep`。复位由 `ShellTransitionHost` 在
     * `consumeHandoff()` 分支里完成 —— 那里与"换页"
     * 同帧执行，才不会让旧页闪回。
     */
    fun playEnter(scope: CoroutineScope, onSettled: () -> Unit) {
        job?.cancel()
        isBusy = true
        val gen = ++generation
        _sep = 1f          // 起点：当前页在 0（静止态）
        job = scope.launch {
            try {
                animateTo(0f)   // 当前页滑走、新页进来
                onSettled()     // 换页（此刻旧页已在屏外，跳变不可见）
            } finally {
                // 同 [commit]：被取消时也要撤掉交互锁，否则界面点不动；
                // 但要先比对代次，避免迟到的清理把新协程的锁清掉。
                if (gen == generation) isBusy = false
            }
        }
    }

    /**
     * 把 `sep` 置回静止值 1（v1.22.3，v1.22.7 保留但**只给手势分支用**）。
     *
     * ## 为什么只有手势分支需要它
     *
     * 主槽装的是谁，决定了静止态需要哪个 `sep`：
     *
     * | 分支 | 主槽装 | 公式 | 静止要求 |
     * | --- | --- | --- | --- |
     * | 点击 | 进入页 | `-W·sep` | `sep = 0` |
     * | 手势 | 离开页 | `+W·(1-sep)` | `sep = 1` |
     *
     * 点击分支里 `sep` 由 `animateTo(0)` 走到 0，本来就正确，
     * **不要**在这里复位 —— 复位会让 overlay（离开页）跳回屏幕正中，
     * 闪一下旧页。见 `ShellTransitionHost` 里 `playEnter` 收尾的说明。
     *
     * 手势分支里 `sep` 也是 0（`commit` 走到 0），但提交后主槽换成
     * 上一级、公式变成 `+W·(1-sep)`，sep=0 会给 `+W`（屏幕外）——
     * 所以**必须**在这里复位成 1，让新页落在 0 位。
     */
    fun snapToRest() {
        _sep = 1f
    }

    /**
     * 立即结束（首次组合时把画面摆正，并清掉一切残留状态）。
     *
     * ## v1.22.7：收尾不再统一复位 `sep`
     *
     * 原来的实现在两个分支的收尾都调 `snapToRest()`，对点击分支是错的：
     *
     * ```
     * 收尾帧：composition 仍是 main=新页 / overlay=旧页
     *        但 sep 已同步改成 1
     *        返回公式下 overlay 的 x = W·(1-1) = 0
     *        ⇒ 旧页跳回正中盖满全屏，闪一下
     * 下一帧：overlay 清空才恢复
     * ```
     *
     * 这就是用户报的「已经完整显示了，又闪一下」。
     */
    fun finishImmediately() {
        job?.cancel()
        // 让所有在飞的协程的 `finally` 都失效：它们的收尾会因代次不符被丢弃，
        // 不会覆盖下面这次明确的复位。
        ++generation
        // ⚠️ 必须是 1（静止态 = 新页就位），不能是 0。
        // 第一版写成 0，导致没有转场时新页停在 x=-W（屏幕外），
        // 整个界面看不见也点不到 —— 9 项 instrumented 测试当场全红。
        _sep = 1f
        isBusy = false
        isGestureDriven = false
        // 首次组合时若还残留着手势标记（理论上不该有，但 Activity 重建
        // 复用了同一个 controller 实例时会），必须清掉，否则第一下点击
        // 导航会被误判成"动画已播完"而直接硬切。
        handoff = false
    }

    /** 供测试读取。 */
    fun currentSep(): Float = _sep

    private suspend fun animateTo(
        target: Float,
        spec: androidx.compose.animation.core.AnimationSpec<Float> = tween(
            durationMillis = StyleTokens.PAGE_TRANSITION_MS,
            easing = StyleTokens.PageEase,
        ),
    ) {
        anim.snapTo(_sep)
        anim.animateTo(targetValue = target, animationSpec = spec) {
            _sep = value
        }
    }

    companion object {
        const val EDGE_LEFT = 0
        const val EDGE_RIGHT = 1
        const val EDGE_NONE = 2

        /**
         * [consumeHandoff] 的宽限期（毫秒）。
         *
         * 正常生命周期只有**一帧**（约 16ms），这里给到 1 秒是因为
         * 低端机在 GC 或主线程繁忙时可能把一帧拖到几百毫秒；
         * 而它仍然远小于"用户下一次主动操作"的间隔，所以不会误吞后续切换。
         */
        private const val HANDOFF_TTL_MS = 1_000L
    }
}