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
 * sep = 0   旧页完全就位（静止态 / 没有转场）
 * sep = 1   旧页完全离开（新页就位）
 * ```
 *
 * 这个方向的选择很关键：**静止态是 0，不是 1**。
 * 因为「没有转场」和「转场被取消、退回原处」是同一个状态，
 * 用 0 表示它，取消时就只是「回 0」，不需要额外换页面。
 *
 * # 谁在写
 *
 * | 阶段 | 方法 | 方式 |
 * | --- | --- | --- |
 * | 手指拖动 | [onGestureProgress] | 同步 `snap`（严格跟手） |
 * | 松手提交 | [commit] | 从当前值 tween 到 1 |
 * | 松手取消 | [cancel] | 从当前值弹回 0 |
 * | 点击导航 | [playEnter] | 从 0 tween 到 1 |
 */
@Stable
class ShellTransitionController {

    /**
     * 旧页的分离度（0 = 旧页就位，1 = 旧页已离开）。
     *
     * ⚠️ **只应在 `graphicsLayer {}` 的 lambda 里读**。
     * 那是绘制阶段读取，值变化只重绘不重组 —— 手势期间能保持满帧。
     * 在组合作用域里读它会让整棵转场树每帧重组。
     */
    private var _sep by mutableFloatStateOf(0f)

    /** 供 `graphicsLayer` 使用的读取器。 */
    val sep: Float get() = _sep

    /** 是否有转场/手势正在进行（交互锁判据）。 */
    var isBusy by mutableStateOf(false)
        private set

    /** 已提交、正在收敛（区别于"手指还按着"）。 */
    var isSettling by mutableStateOf(false)
        private set

    /** 本次返回是否由边缘滑动手势发起（`EDGE_NONE` = 返回键）。 */
    var isGestureDriven by mutableStateOf(false)
        private set

    /** 手势起始边缘：-1 左（页面向左退），+1 右。 */
    var edgeSign by mutableFloatStateOf(-1f)
        private set

    /** 正在跑的动画，用于可打断。 */
    private var job: Job? = null

    /** 动画载体：`Animatable` 负责插值，每帧回写到 [_sep]。 */
    private val anim = Animatable(0f)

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

        isGestureDriven = swipeEdge != EDGE_NONE
        edgeSign = if (swipeEdge == EDGE_RIGHT) 1f else -1f
        isSettling = false
        isBusy = isGestureDriven

        if (!isGestureDriven) {
            // 返回键：没有跟手过程，确保停在 0
            _sep = 0f
        }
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
        _sep = StyleTokens.BackEase.transform(raw.coerceIn(0f, 1f))
    }

    // ---------------- 收敛 ----------------

    /** 松手提交：从当前 sep 走到 1，然后执行 [onSettled]（切换页面）。 */
    fun commit(scope: CoroutineScope, onSettled: () -> Unit) {
        isSettling = true
        isBusy = true
        job = scope.launch {
            animateTo(1f)
            onSettled()
            // ⚠️ 切换页面后必须**立刻**把 sep 归 0。
            // 因为新画面在 sep=1 时与 sep=0 时像素一致
            //（旧页已完全离屏），所以这个跳变是看不到的。
            _sep = 0f
            isSettling = false
            isBusy = false
            isGestureDriven = false
        }
    }

    /** 松手取消：从当前 sep 弹回 0（不切换页面）。 */
    fun cancel(scope: CoroutineScope) {
        isSettling = false
        isBusy = true
        job = scope.launch {
            // 取消用轻微欠阻尼的弹簧：像被"拉回去"，比线性回退自然
            animateTo(
                target = 0f,
                spec = spring(dampingRatio = 0.9f, stiffness = 400f),
            )
            isBusy = false
            isGestureDriven = false
        }
    }

    /** 点击导航（无手势）：从 0 播到 1。 */
    fun playEnter(scope: CoroutineScope, onSettled: () -> Unit) {
        job?.cancel()
        isBusy = true
        _sep = 0f
        job = scope.launch {
            animateTo(1f)
            onSettled()
            _sep = 0f
            isBusy = false
        }
    }

    /** 立即结束（手势提交后的瞬时切换用）。 */
    fun finishImmediately() {
        job?.cancel()
        _sep = 0f
        isBusy = false
        isSettling = false
        isGestureDriven = false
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
    }
}