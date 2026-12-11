/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.ui.unit.IntOffset

/**
 * v1.19.48：界面风格动效 token。
 *
 * Emil 原则（emilkowalski/skills 的动效篇）落在 App 里的具体数字：
 *  - **曲线**：EASE_OUT_QUART `cubic-bezier(0.23, 1, 0.32, 1)`——起步快、
 *    收尾长而缓，界面感觉「灵敏但不弹」；
 *  - **时长**：微交互 ≤200ms，页面转场 ≤300ms——超过 300ms 用户会开始
 *    等待动画而不是使用它；
 *  - **进出不对称**：退出比进入快（用户关注点已在新页面上，旧页面
 *    早点走开）；Emil 的经验值是退出约为进入时长的 60-70%；
 *  - **只动 transform 与 opacity**：绝不动画布局属性（宽高、padding），
 *    那会触发整页重排。
 *
 * Glass（Glasmio）的动效是 iOS 弹簧：无固定时长，靠 dampingRatio /
 * stiffness 表达「带一点回弹的吸附感」。
 */
@Stable
object StyleTokens {

    /** Emil：EASE_OUT_QUART。所有 Emil 风格动画共用这一条曲线。 */
    val EmilEasing: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** 按压缩放幅度：0.97 是「按下去了一点点」，0.9 以上不显笨重。 */
    const val PRESS_SCALE = 0.97f

    /** Emil：按压回弹时长。 */
    const val PRESS_DURATION_MS = 150

    /** Emil：页面进入时长（滑入 + 淡入）。 */
    const val PAGE_ENTER_MS = 250

    /** Emil：页面退出时长——约为进入的 65%，进出不对称。 */
    const val PAGE_EXIT_MS = 160

    /** Emil：列表错峰入场的基准延迟与步进（非均匀：首项立即出，后面渐慢拉开）。 */
    const val STAGGER_BASE_MS = 30
    const val STAGGER_STEP_MS = 45
    const val STAGGER_MAX_MS = 280

    /** Salt 经典：一律线性瞬时，等于「没有动效层」。 */
    val SaltTween = tween<Float>(durationMillis = 0, easing = LinearEasing)

    /** Emil 的统一 tween。 */
    fun emilTween(durationMs: Int) = tween<Float>(durationMillis = durationMs, easing = EmilEasing)

    /**
     * Emil tween 的 IntOffset 版（slideInHorizontally 要 FiniteAnimationSpec<IntOffset>）。
     * 曲线/时长与 [emilTween] 一致，保证位移与透明度同频。
     */
    fun emilTweenOffset(durationMs: Int) = tween<IntOffset>(
        durationMillis = durationMs,
        easing = EmilEasing,
    )

    /** Glass 的弹簧：dampingRatio 0.75（轻微回弹）/ 中等刚度。 */
    fun glassSpring() = spring<Float>(
        dampingRatio = 0.75f,
        stiffness = Spring.StiffnessMediumLow,
    )

    /**
     * Glass 弹簧的 IntOffset 版（slideInHorizontally 要 FiniteAnimationSpec<IntOffset>）。
     * 参数与 [glassSpring] 完全一致，保证位移与透明度同频。
     */
    fun glassSpringOffset() = androidx.compose.animation.core.spring<IntOffset>(
        dampingRatio = 0.75f,
        stiffness = Spring.StiffnessMediumLow,
    )
}
