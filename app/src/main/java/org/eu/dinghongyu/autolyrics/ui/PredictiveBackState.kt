/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.eu.dinghongyu.autolyrics.ui.theme.StyleTokens

/**
 * 预测性返回手势的状态与视觉推导（v1.21.1）。
 *
 * ## 这个类解决的核心问题
 *
 * 改造前的实现有三个硬伤，导致「完全不跟手」：
 *
 * ```kotlin
 * override fun handleOnBackPressed() {
 *     backProgress = 0f      // ① 手指在 40% 松手 → 瞬间弹回起点
 *     nav.back()             // ② 再播一套独立的弹簧 → 两套动画交接
 * }
 * // ③ 进度直接线性映射，没过官方要求的减速插值
 * ```
 *
 * 现在的模型：**一个 `d`（0→1）驱动全部视觉**。
 *
 * - `d = 0` → 覆盖页完全就位
 * - `d = 1` → 覆盖页完全离开
 *
 * ## 性能关键：进度**只允许在 `graphicsLayer` 的 lambda 里读**
 *
 * 这是本类最重要的约束。`mutableFloatStateOf` 的读取发生在
 * `Modifier.graphicsLayer { }` 的 block 里时，Compose 把它记为
 * **绘制阶段读取**，值变化只让图层重绘，**不触发重组**。
 *
 * 反之，若在组合作用域里读 `progress`（例如 `val p = state.progress`），
 * 手势期间每帧都会重组整个覆盖页子树 —— 那正是改造前「卡」的根源。
 *
 * ⚠️ 所以对外暴露的 [progress] 是普通 `Float` 读取器，
 * 只应在 `graphicsLayer {}` 内使用。需要「是否正在动」这类布尔判断时，
 * 请用 [isInGesture] / [isSettling]（它们变化频率低，重组代价可忽略）。
 *
 * ## 可打断（用户明确要求）
 *
 * [begin] 先 `cancelSettle()` 再继续，**不清零进度**。于是 settle 动画
 * 进行中若手指再次按到边缘，进度会从当前值续拖 —— 这是 iOS 手感的关键。
 *
 * ## 为什么提交时不清零
 *
 * 提交路径是：`d` 收敛到 1 → 切换页面 → 再把 `d` snap 回 0。
 *
 * 因为 `d = 1` 时覆盖页已完全移出屏幕、底页视差也正好归零，
 * 此刻画面与「覆盖页不存在」**像素级一致** —— 所以切换页面和把 `d`
 * 归零都是肉眼不可见的。这是整套方案能无跳变交接的数学基础。
 */
@Stable
class PredictiveBackState {

    private var _progress by mutableFloatStateOf(0f)

    /**
     * 当前分离进度（0=覆盖页就位，1=已离开）。
     *
     * ⚠️ **只在 `graphicsLayer {}` 里读**，详见类注释。
     */
    val progress: Float get() = _progress

    /** 手势起始边缘：-1 = 左边缘（页面向左退），+1 = 右边缘。 */
    var edgeSign by mutableFloatStateOf(-1f)
        private set

    /**
     * 本次返回是否由**边缘滑动手势**发起。
     *
     * `false` = 三键导航的返回键或硬件返回键（`EDGE_NONE`）。
     * 那种情况没有手指位移可跟，**不播跟手动画**，直接走普通转场 ——
     * 否则会出现「按一下返回键，页面却自己滑了半屏」的怪象。
     */
    var isGestureDriven by mutableStateOf(false)
        private set

    /** 手指是否正按在屏幕上拖。 */
    var isInGesture by mutableStateOf(false)
        private set

    /** 已提交、正在收敛到 1（松手后的收尾阶段）。 */
    var isSettling by mutableStateOf(false)
        private set

    /** settle 动画的 Job，供 [begin] 取消以实现可打断。 */
    private var settleJob: Job? = null

    /** 供测试读取。 */
    fun currentProgress(): Float = _progress

    /**
     * 手势开始。
     *
     * @return `true` 表示应做跟手动画（边缘滑动）；`false` 表示是返回键，
     *   调用方应改走普通转场路径。
     */
    fun begin(swipeEdge: Int): Boolean {
        // 可打断：停掉可能还在跑的 settle，但**保留当前进度**。
        cancelSettle()

        isGestureDriven = swipeEdge != EDGE_NONE
        edgeSign = if (swipeEdge == EDGE_RIGHT) 1f else -1f
        isInGesture = isGestureDriven
        isSettling = false

        // 非手势来源（返回键）：把进度归 0，让上层走普通转场。
        // 这里同步写是安全的 —— 极少发生，且此时通常本来就在 0。
        if (!isGestureDriven) _progress = 0f
        return isGestureDriven
    }

    /**
     * 手势进度更新（同步，由 `handleOnBackProgressed` 调用）。
     *
     * @param raw 系统给的 `BackEventCompat.progress`（0..1，**线性**）
     */
    fun update(raw: Float) {
        if (!isInGesture) return
        // 官方要求：线性进度不能直接用于预览动画，必须过减速插值。
        // 否则手指前 20% 的位移里页面几乎不动，主观上就是「黏」。
        _progress = StyleTokens.BackEase.transform(raw.coerceIn(0f, 1f))
    }

    /** 手势取消（没滑过阈值就松手）：带惯性弹回 0，而不是瞬间清零。 */
    fun cancel(scope: CoroutineScope) {
        isInGesture = false
        isSettling = false
        settleJob = scope.launch {
            animate(
                initialValue = _progress,
                targetValue = 0f,
                animationSpec = spring(
                    // 轻微欠阻尼：像被"拉回去"，比硬切自然。
                    dampingRatio = 0.9f,
                    stiffness = Spring.StiffnessMedium,
                ),
            ) { value, _ -> _progress = value }
        }
    }

    /**
     * 手势提交：从**当前值**收敛到 1，然后执行 [onSettled]（切换页面）。
     *
     * ⚠️ 绝不在这里把进度清零 —— 那是改造前最大的 bug。
     *
     * ## 时序说明（这里很容易出错）
     *
     * ```kotlin
     * onSettled()        // 改 nav 状态 → 触发重组
     * _progress = 0f     // 同一次协程继续执行
     * isSettling = false
     * ```
     *
     * 关键问题：`onSettled()` 里改 Compose 状态不会**立刻**重组，
     * 它只标记"需要重组"，真正的重组发生在下一帧。
     * 而 `_progress = 0f` / `isSettling = false` 紧随其后**同步执行**，
     * 所以下一帧重组时读到的已经是 `d = 0`、`isSettling = false`。
     *
     * 这意味着：**同一帧里既切换了页面、又把进度归了零**。
     * 因为 d=1 与 d=0 在"新页面已就位"的画面上像素一致，肉眼看不到跳变。
     *
     * 但 `instant` 必须在这一帧仍为 true —— 否则 `AnimatedContent`
     * 会用 spring 播一遍转场（而页面已经被拖走了）。
     * 由于 `isSettling` 也在同一帧归 false，存在竞态风险。
     *
     * ## 解法：把清理推到下一帧之后
     *
     * 用一次 `yield()` 让出执行权，让"页面切换"这次重组先发生，
     * 再归零进度与标志位。这样 `instant` 在需要的那个重组里一定是 true。
     */
    fun commit(scope: CoroutineScope, onSettled: () -> Unit) {
        isInGesture = false
        isSettling = true
        settleJob = scope.launch {
            animate(
                initialValue = _progress,
                targetValue = 1f,
                // 提交阶段用临界阻尼：不能过冲。因为到 1 就要立刻切换页面，
                // 越过 1 会让底页视差变成反向（视觉抖动）。
                animationSpec = spring(dampingRatio = 1f, stiffness = 700f),
            ) { value, _ -> _progress = value }

            // 此刻 d=1：覆盖页已完全离屏，底页视差归零 → 切换不可见。
            onSettled()

            // 让出一次执行权：等 Compose 完成"切换页面"那一帧的重组。
            // 这样 `instant = isSettling` 在关键重组里读到 true。
            kotlinx.coroutines.yield()

            // 归零，为下一次返回准备。此时新页面已就位，同样不可见。
            _progress = 0f
            isSettling = false
            isGestureDriven = false
        }
    }

    /** 取消进行中的 settle（可打断的实现点）。 */
    fun cancelSettle() {
        settleJob?.cancel()
        settleJob = null
    }

    companion object {
        /** 对应 `BackEventCompat.EDGE_LEFT`。 */
        const val EDGE_LEFT = 0
        /** 对应 `BackEventCompat.EDGE_RIGHT`。 */
        const val EDGE_RIGHT = 1
        /** 对应 `BackEventCompat.EDGE_NONE`：三键导航/硬件返回键。 */
        const val EDGE_NONE = 2
    }
}

/** 记住一个 [PredictiveBackState]。 */
@Composable
fun rememberPredictiveBackState(): PredictiveBackState = remember { PredictiveBackState() }