/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.overlay

/**
 * 拖动位移的**小数残差累积器**（v1.19.201，悬浮窗"不跟手"修复之一）。
 *
 * ## 修复的 bug（用户反馈：「很难被拖动，但可以被拖动，就是不太跟手」）
 *
 * `WindowManager.LayoutParams.x/y` 是 **Int**（像素），而 Compose 的
 * `detectDragGestures` 每帧给的是 **Float** 位移。修复前的写法是：
 *
 * ```kotlin
 * params.x += dx.toInt()
 * params.y += dy.toInt()
 * ```
 *
 * `Float.toInt()` 是**向零截断**，不是四舍五入。于是每帧丢掉的零头
 * **直接消失**，不会被带到下一帧：
 *
 * | 手指每帧位移 | `toInt()` 结果 | 窗口实际移动 | 后果 |
 * | --- | --- | --- | --- |
 * | 0.8 px | 0 | **0** | 慢速拖**完全不动** |
 * | 2.6 px | 2 | 丢 0.6 px | 拖 60 帧少走 36 px ≈ 12 dp |
 * | −0.6 px | 0 | **0** | 反向同样卡住 |
 *
 * 这就是"能拖动但不跟手"的**主要来源**：手指慢慢移动时窗口纹丝不动，
 * 移动快一点才勉强跟上，且始终落后于手指。
 *
 * 注意这与"窗口位置更新有延迟"不是一回事 —— 后者会表现为**匀速落后**，
 * 而截断丢失表现为**速度越慢偏差越大**，低于 1 px/帧时直接归零。
 *
 * ## 现在
 *
 * 把零头留在累加器里，跨帧累积，攒够 1 px 再交出去：
 *
 * ```
 * 帧1: 0.4 → step 0，余 0.4
 * 帧2: 0.4 → step 0，余 0.8
 * 帧3: 0.4 → step 1，余 0.0   （0.8+0.4 = 1.2 → 1，余 0.2）
 * ```
 *
 * 总位移与手指总位移**严格守恒**（每一帧的零头都不会丢），
 * 单帧误差上限从「最多丢 0.99 px × 帧数」降到「≤ 0.99 px」。
 *
 * ## 为什么不用 `roundToInt()`
 *
 * 那会把 0.5 px 变成 1 px，是**凭空多走**，方向恒定向上偏 ——
 * 累加起来就是缓慢漂移（拖动距离越长偏得越多）。
 * 累积残差没有这个问题：它只在真的攒满 1 px 时才移动。
 *
 * ## 为什么单独成类
 *
 * 这段逻辑是纯算术，零 Android 依赖，可以 JVM 单测覆盖 ——
 * 而它恰恰是"手感"类 bug 里最容易回归的部分（写回一行 `toInt()`
 * 就复发，编译照样通过、单测若无覆盖则无人发现）。
 */
internal class OverlayDragAccumulator {

    private var remainderX = 0f
    private var remainderY = 0f

    /**
     * 把本帧的 Float 位移并入累积量，返回**可以立即应用**的整数像素位移。
     *
     * 调用方拿到 [Step] 后应当直接加到 `LayoutParams.x/y` 上；
     * 返回 `Step(0, 0)` 表示本帧累积不足 1 px，位置**不应改变**
     *（此时也不该提交 `updateViewLayout`，见 [Step.isZero]）。
     */
    fun consume(dx: Float, dy: Float): Step {
        // `NaN` / `Infinity` 会把累加器永久污染成 NaN（`NaN + x` 恒为 NaN），
        // 之后 `toInt()` 恒返回 0 —— 窗口再也拖不动，且**重启前无法自愈**。
        // 这类值理论上不该出现，但一次污染就是永久失效，代价不对称，先挡掉。
        if (!dx.isFinite() || !dy.isFinite()) return Step(0, 0)

        remainderX += dx
        remainderY += dy

        // 向零截断 —— 对负数同样成立：
        //   remainderX = -1.2 → step = -1，余 -0.2（不是 -2，那会多走）
        val stepX = remainderX.toInt()
        val stepY = remainderY.toInt()

        // 减掉已经交出去的部分，只留零头。
        remainderX -= stepX
        remainderY -= stepY

        return Step(stepX, stepY)
    }

    /**
     * 清空残差。
     *
     * 在窗口 `show()` / `hide()` 时调用：一次拖动结束后残留的零头
     *（一定 < 1 px）不该跨到下一次拖动，否则"上一次拖动的尾巴"
     * 会在下一次拖动**第一帧**就被兑现成 1 px 台阶。
     */
    fun reset() {
        remainderX = 0f
        remainderY = 0f
    }

    /** 一帧的整数像素位移。 */
    data class Step(val x: Int, val y: Int) {
        /** 本帧没有任何位移（累积不足 1 px）—— 位置没变，不必提交布局。 */
        val isZero: Boolean get() = x == 0 && y == 0
    }
}