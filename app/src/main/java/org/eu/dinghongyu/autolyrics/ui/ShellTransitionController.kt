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
 * # 手势提交靠「结构证据」识别，不靠标志位（v1.19.190 清理）
 *
 * v1.22.3 修的是「返回时动画播两遍」。当时的做法是给"这一帧的切换"
 * 一个只被消费一次的标记 `handoff`：`commit` 置位 → Host 下一帧消费。
 *
 * ## 它为什么已经被取代
 *
 * 后来 Host 改成了**结构性判据**（见 `ShellTransitionHost` 的
 * 「路径一：手势提交」）：
 *
 * ```kotlin
 * if (cur.gesture && cur.from != null && cur.to == target && cur.from != target)
 * ```
 *
 * 这组条件只有手势提交能产生 —— 点击导航的舞台 `gesture` 恒为 false。
 * 它比标志位**更强**：标志位会被协程取消、Activity 重建、连续导航打乱，
 * 而结构证据每一帧都由舞台当下的真实内容重新推导，没有"忘记复位"的窗口。
 *
 * ## v1.19.190 删掉了什么
 *
 * 清理前 `handoff` 还留着三层残留，全都是死的：
 *
 * | 残留 | 为什么是死的 |
 * | --- | --- |
 * | `HANDOFF_TTL_MS` + `handoffAt` | 只用于 `consumeHandoff()` 的**返回值**，而整个仓库没有任何调用点使用那个返回值 |
 * | `consumeHandoff()` 的 Boolean 返回 | 唯一调用点 `ShellTransitionHost:234` 裸调、丢弃结果 |
 * | `snapToRest()` | 全仓库零调用 |
 *
 * 更糟的是**注释仍把它写成关键判据**（本类原来的「为什么需要一个额外标志位」
 * 整节），而 Host 那边的注释早已写明"不能用它当主判据"。两处描述互相矛盾，
 * 后来者读哪一个都会形成错误认知 —— 这正是要清理它的真正理由，
 * 不是"零引用所以删掉"。
 *
 * ## 现在保留什么
 *
 * 一个**纯清理函数** `clearGestureHandoff()`：`finishImmediately()` 里调用，
 * 语义是"首帧组合时把可能残留的手势状态清干净"。它不参与任何判断，
 * 也不再有 TTL —— 一个只写不读的标记不需要过期时间。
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
     * 「本次目标变化由手势提交造成」的**纯状态标记**（v1.22.3 引入，
     * v1.19.190 降级为只写不读）。
     *
     * ⚠️ **不要用它做任何判断**。手势提交的识别已经交给 Host 的结构性判据
     *（舞台的 `gesture` / `from` / `to` 三项比对），那个判据没有时序窗口。
     *
     * 保留这个字段只为一件事：`finishImmediately()` 里有地方可以显式清掉它，
     * 让"首帧组合时清干净一切残留"这句话有具体落点。它不参与读取，
     * 因此也没有过期时间的需要 —— 见类注释「手势提交靠结构证据识别」。
     */
    private var handoff = false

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
        // ⚠️ **先**把"上一次是否有动画在跑"取下来（v1.22.9）。
        //
        // 改前这段是：
        //
        // ```
        // isBusy = isGestureDriven
        // ...
        // if (!isBusy) _sep = 1f     // ← 永远为假
        // ```
        //
        // 判据在 `isBusy` 被写成 `true` **之后**才读，所以对真实手势
        // 永远不成立 —— 复位从来没发生过。
        //
        // 后果：上一次手势提交把 `sep` 留在 0，下一次手势开始时
        // 静止舞台（`from == null`）切到「离开页 + 预览页」，
        // 离开页的 `x = +W·(1-0) = +W` —— **当前页瞬间被推到屏幕外**，
        // 露出底下的歌词页，一秒的空白/闪动，直到首个 `onGestureProgress` 到达。
        val wasBusy = isBusy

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

        // 静止态必须把起点摆回 1（`sep` 的静止值）。
        //
        // ## 为什么静止时可能不是 1
        //
        // [commit] 收尾**故意不复位**（复位会让旧页闪回，见其说明），
        // 所以提交之后 `sep` 停在 0。下一次手势若不摆回 1，
        // 舞台切到「离开页 + 预览页」的那一帧，离开页就在 `+W`（屏外）。
        //
        // ## 为什么**不能无条件**置 1
        //
        // settle 动画跑到一半用户重按时（"可打断"），`sep` 可能是 0.4；
        // 置 1 会把它重置，页面跳回原位再重来。
        if (!wasBusy) _sep = 1f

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
 * v1.22.3 修的就是这一行。改前收尾是 `_sep = 1f`，后果是
 * **旧页闪回**：sep 从 0 跳回 1，而此刻画面上主层仍是旧页
 * ⇒ 它的 `x = +W·(1-sep)` 从 +W 跳回 0 —— 刚滑走的页面瞬间闪回满屏。
 *
 * 现在 `sep = 1` 的复位只发生在**下一次转场开始时**
 *（[playEnter] / [beginGesture]），那时舞台已经换好，复位无害。
 *
 * 收尾后画面是「离开页在 +W 屏外、目标页在 0」，与切页后要显示的
 * 完全一致 —— 所以这一刻静止也不会被察觉。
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
            //
            // v1.19.190：这个标记已降级为**只写不读**（见 [handoff] 的说明）。
            // 保留写入是因为"提交后标记已置位"仍是对状态的如实记录，
            // 且 `finishImmediately()` 需要它作为清理对象。
            // 真正的换页判据在 Host 那边，由舞台结构推导。
            handoff = true
            onSettled()

            // ⚠️ 这里**不能**写 `_sep = 1f`（见上面的说明）。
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
     * 清掉手势提交留下的标记（v1.19.190）。
     *
     * ## 它不参与任何判断
     *
     * 手势提交的识别在 `ShellTransitionHost` 里靠舞台结构：
     * `cur.gesture && cur.from != null && cur.to == target && cur.from != target`。
     * 那组条件每一帧都从舞台当下的真实内容重新推导，不存在"标记忘记复位"
     * 的窗口，所以这里不需要（也不该）保留任何返回值或过期时间。
     *
     * 唯一调用点是 [finishImmediately] —— 首帧组合时把可能残留的手势状态
     * 清干净。没有调用点会读它的结果，所以返回类型是 `Unit`。
     */
    fun clearGestureHandoff() {
        handoff = false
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
     * 换页那一步完成 —— 只有那里与"换页"同帧执行，才不会让旧页闪回。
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

    /*
     * v1.19.190：`snapToRest()` 已删除。
     *
     * 它全仓库**零调用**。KDoc 描述的是"手势分支必须复位 sep"，
     * 而那条复位实际由 `ShellTransitionHost` 在换页时直接写 sep 完成。
     * 留着一个没人调用、注释却在解释"必须在这里做"的函数，
     * 只会让人以为复位有两条路径，进而可能去掉对的那一条。
     *
     * 手势提交后的 sep 复位现在只有一处：Host 的换页分支。
     * 见 `ShellTransitionHost` 的「路径一：手势提交」。
     */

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
        // 复用了同一个 controller 实例时会），必须清掉。
        //
        // v1.19.190：改为调 [clearGestureHandoff]。这个标记已不参与判断，
        // 但"首帧清干净一切残留"这句话仍然需要具体的落点 —— 否则它只是
        // 一句注释，而不是一条被执行的约束。
        clearGestureHandoff()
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
        /*
         * 边缘标识（v1.19.192 审查，**故意保留**）。
         *
         * 调用方只用 `EDGE_NONE` 判"是不是手势"。EDGE_LEFT / EDGE_RIGHT
         * 在全仓库（含测试）零引用 —— 但它们决定了 `EDGE_NONE = 2` 这个
         * 取值为什么不是 0。删掉它们，那个 `2` 就变成魔数，
         * 后来者会疑惑"为什么不是 0/1"，也可能顺手改成 0，
         * 那就与"左边缘"撞值了。
         *
         * 任务书 5.6 要求区分「完全无用」与「为兼容/可读性保留」——
         * 这一项属于后者，所以留下并写清理由，而不是机械删除。
         */

        /** 手势起手于屏幕左边缘（当前无调用方，见上方说明）。 */
        const val EDGE_LEFT = 0

        /** 手势起手于屏幕右边缘（当前无调用方，见上方说明）。 */
        const val EDGE_RIGHT = 1

        /** 不是边缘手势（返回键、点击导航）。**唯一被真正使用的值。** */
        const val EDGE_NONE = 2

        // v1.19.190：`HANDOFF_TTL_MS` 已删除。
        //
        // 它只服务于 `consumeHandoff()` 的返回值，而那个返回值从未被使用
        //（唯一调用点裸调后丢弃）。手势提交现在靠 Host 的舞台结构判据识别，
        // 不需要任何时间窗口 —— 见类注释「手势提交靠结构证据识别」。
    }
}