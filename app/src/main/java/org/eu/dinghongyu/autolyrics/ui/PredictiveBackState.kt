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

    /* ---------------------- 速度预测（v1.21.2） ---------------------- */

    /**
     * 最近几个采样点，用于估算手势末速度。
     *
     * ## 为什么自己算而不用 `VelocityTracker`
     *
     * `BackEventCompat` 已经带了 `touchX` 与 `frameTimeMillis`，
     * 直接对这两个量做差分就够了；引入 `VelocityTracker` 需要拿
     * MotionEvent 或手动 addMovement，反而多一层状态。
     *
     * 只保留**最近 4 个点**（约 3 帧）：手势速度要的是"松手前那一下"，
     * 拿整段平均会把加速/减速抹平，预测就不准了。
     */
    private val samples = ArrayDeque<MotionSample>()

    private data class MotionSample(val x: Float, val frameTimeMs: Long)

    /**
     * 松手时的横向速度（px/ms，正 = 沿手势方向离开）。
     *
     * ⚠️ 必须在 [begin] 里清零、在 [update] 里累积、在判断提交时读取。
     * 若忘记清零，上一次手势的速度会污染下一次（表现为"轻轻一碰就返回"）。
     */
    var releaseVelocityPxPerMs: Float = 0f
        private set

    /**
     * 快速甩动（flick）阈值：**0.55 px/ms**。
     *
     * ## 这个数字怎么来的
     *
     * Android 的手势判定里，`ViewConfiguration.getScaledMinimumFlingVelocity()`
     * 一般是 50 dp/s ≈ 0.16 px/ms（在 density 3 上）。但那对
     * **返回手势**来说太容易触发 —— 用户只是稍微快一点地拖，就会
     * 被判成 flick，于是"想拖到一半看看"变成"直接退出"。
     *
     * 0.55 px/ms ≈ 1650 px/s：在 1440px 屏上约等于每秒扫过一屏，
     * 是明确的"甩"而不是"拖"。这与 iOS 的观感接近。
     *
     * ⚠️ 这是**经验值**，真机若不合适只需调这一个数。
     */
    private val flickThreshold = 0.55f

    /**
     * 是否应把本次松手判为「快速提交」。
     *
     * ## 解决什么问题
     *
     * 改造前只看位置不看速度：快甩到 30% 松手，系统会判定未过阈值而取消，
     * 用户明明"甩"了却被弹回去 —— 这就是「拖泥带水」的来源。
     *
     * ## 判定规则
     *
     * | 情况 | 结果 |
     * | --- | --- |
     * | 速度够快且方向正确 | 提交（即使位置不足） |
     * | 速度够快但方向相反 | 取消（即使位置已过阈值） |
     * | 速度慢 | 交给调用方按位置判定 |
     *
     * @return `true` = 应提交；`false` = 应取消；`null` = 速度未达阈值，按位置判定
     */
    fun decideByVelocity(): Boolean? {
        val v = releaseVelocityPxPerMs
        // 速度是沿"手指移动方向"的原始值。左边缘手势向右滑为正，
        // 右边缘手势向左滑为正 —— 两者都表示"朝离开的方向"。
        if (kotlin.math.abs(v) < flickThreshold) return null
        return v > 0f
    }

    /** 供测试注入一个速度值（不经过真实触摸）。 */
    internal fun setReleaseVelocityForTest(v: Float) {
        releaseVelocityPxPerMs = v
    }

    /* ---------------------- 阈值触觉（v1.21.4） ---------------------- */

    /**
     * 判定「跨过提交阈值」用的**原始**进度阈值。
     *
     * ## 为什么用原始进度而不是缓动后的 `d`
     *
     * 一次真实的踩坑：第一版用 `_progress >= 0.5` 判定，
     * 而 `_progress` 是**缓动后**的值。`CubicBezierEasing(0,0,0,1)` 非常激进 ——
     * 原始 0.3 就已经缓动到 **0.744**，于是"跨过阈值"在手指才走了 30%
     * 屏宽时就触发了，与用户感知完全脱节（震得太早）。
     *
     * 阈值应当对应**手指划过的比例**，所以这里用原始 `raw` 比较。
     * 缓动只影响视觉位移，不该影响"走了多远"这件事。
     */
    private val hapticThresholdRaw = 0.5f

    /** 上一次的阈值跨越状态，用于"只在跨越时震一次"。 */
    private var wasPastThreshold = false

    /** 最近一次 update 收到的**原始**进度，供阈值判定使用。 */
    private var lastRawProgress = 0f

    /**
     * 是否刚刚**跨过**阈值（单次脉冲）。
     *
     * ## 为什么必须"只在跨越瞬间"返回 true
     *
     * 手势期间 `update()` 每帧都调用。若每次超过阈值都震，
     * 手指在阈值附近轻微抖动会让手机持续震动 —— 非常廉价且恼人。
     *
     * 返回 true 后内部状态翻转，只有**回落到阈值以下再重新越过**才会再触发。
     *
     * ## 为什么用 `uiHapticsEnabled` 开关控制
     *
     * 那是「界面点击」的偏好（用户明确要求默认关）。这里复用同一个开关：
     * 对用户而言"要不要震动"是一个整体偏好，拆成两个开关只会让人困惑。
     * 默认关闭意味着这个反馈默认不出现，符合用户的要求。
     */
    fun consumeThresholdCrossed(): Boolean {
        val past = lastRawProgress >= hapticThresholdRaw
        val crossed = past && !wasPastThreshold
        wasPastThreshold = past
        return crossed
    }

    /** 复位阈值状态（`begin()` 里调用，避免上一次手势的残留影响判断）。 */
    private fun resetThresholdState() {
        // 用当前**原始**进度初始化：若从可打断的续拖进来且已在阈值之上，
        // 不算"跨过"（用户没有新跨越动作），所以预置为当前状态。
        wasPastThreshold = lastRawProgress >= hapticThresholdRaw
    }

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

        // ⚠️ 速度采样必须清零：否则上一次手势的速度会污染这一次，
        // 表现为"轻轻一碰就返回"。
        samples.clear()
        releaseVelocityPxPerMs = 0f

        // 阈值触觉状态：按当前进度预置，避免"续拖时立刻震一下"。
        resetThresholdState()

        // 非手势来源（返回键）：把进度归 0，让上层走普通转场。
        // 这里同步写是安全的 —— 极少发生，且此时通常本来就在 0。
        if (!isGestureDriven) _progress = 0f
        return isGestureDriven
    }

    /**
     * 手势进度更新（同步，由 `handleOnBackProgressed` 调用）。
     *
     * @param raw 系统给的 `BackEventCompat.progress`（0..1，**线性**）
     * @param touchX 触摸点绝对 X（用于算速度）；不传则本帧不参与速度估算
     * @param frameTimeMs 该事件的帧时间；不传时用 `SystemClock.uptimeMillis()`
     */
    fun update(raw: Float, touchX: Float? = null, frameTimeMs: Long? = null) {
        if (!isInGesture) return

        // 记录**原始**进度：阈值触觉要用它，不能用缓动后的值
        //（缓动 0.3 → 0.744，会让震动过早触发）。
        lastRawProgress = raw.coerceIn(0f, 1f)

        // 官方要求：线性进度不能直接用于预览动画，必须过减速插值。
        // 否则手指前 20% 的位移里页面几乎不动，主观上就是「黏」。
        _progress = StyleTokens.BackEase.transform(lastRawProgress)

        // ---- 速度采样 ----
        if (touchX != null) {
            val t = frameTimeMs ?: android.os.SystemClock.uptimeMillis()
            samples.addLast(MotionSample(touchX, t))
            // 只留 4 个点（约 3 帧）：手势速度关心"松手前那一下"，
            // 拿整段平均会把加速/减速抹平。
            while (samples.size > 4) samples.removeFirst()
            releaseVelocityPxPerMs = estimateVelocity()
        }
    }

    /**
     * 用首尾两点估算速度（px/ms），并**换算成"沿离开方向为正"**。
     *
     * ## 为什么要乘 [edgeSign]
     *
     * `touchX` 的增长方向与"页面离开方向"的关系，取决于从哪边滑：
     *  - 左边缘：手指**向右**滑（touchX 增大）→ 页面**向左**退 → 离开
     *  - 右边缘：手指**向左**滑（touchX 减小）→ 页面**向右**退 → 离开
     *
     * 所以右边缘要把符号翻过来，否则"往离开方向甩"会被判成"往回来"。
     */
    private fun estimateVelocity(): Float {
        if (samples.size < 2) return 0f
        val first = samples.first()
        val last = samples.last()
        val dt = (last.frameTimeMs - first.frameTimeMs).toFloat()
        if (dt <= 0f) return 0f
        // edgeSign = -1（左边缘）时，touchX 增大 → 离开方向 → 需要取负得正。
        return ((last.x - first.x) / dt) * -edgeSign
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