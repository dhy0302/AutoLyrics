/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.ui.unit.IntOffset

/**
 * v1.19.50：界面风格动效 token。
 *
 * v1.19.48~49 曾有 Emil（EASE_OUT tween 体系）与 Glass（Glasmio）两套，
 * 因 Glasmio 依赖链把 release APK 从 2.8MB 撑到 74.9MB 被整体移除。
 * 现在有两套弹簧：
 *  - [styleSpring]：MIUIX —— dampingRatio 0.75 / 中低刚度，MIUI 的吸附感；
 *  - [m3eSpring]：M3 Expressive —— 官方 expressive 空间动效的精确数值
 *    （dampingRatio 0.8 / stiffness 380，取自 androidx ExpressiveMotionTokens，
 *    与 material3 1.4.0 MotionScheme.expressive() 内部参数一字不差）。
 * 无固定时长，靠 dampingRatio / stiffness 表达「带一点回弹的吸附感」。
 */
@Stable
object StyleTokens {

    /** 按压缩放幅度：0.97 是「按下去了一点点」，不显笨重。 */
    const val PRESS_SCALE = 0.97f

    /** 列表错峰入场的基准延迟与步进。 */
    const val STAGGER_BASE_MS = 30
    const val STAGGER_STEP_MS = 45
    const val STAGGER_MAX_MS = 280

    /** MIUIX 弹簧（Float）：dampingRatio 0.75（轻微回弹）/ 中等刚度。 */
    fun styleSpring() = spring<Float>(
        dampingRatio = 0.75f,
        stiffness = Spring.StiffnessMediumLow,
    )

    /**
     * MIUIX 弹簧的 IntOffset 版（slideInHorizontally 要 FiniteAnimationSpec<IntOffset>）。
     * 参数与 [styleSpring] 完全一致，保证位移与透明度同频。
     */
    fun styleSpringOffset() = spring<IntOffset>(
        dampingRatio = 0.75f,
        stiffness = Spring.StiffnessMediumLow,
    )

    /**
     * v1.19.51：M3 Expressive 弹簧（Float）。
     * 0.8 / 380 = ExpressiveMotionTokens.SpringDefaultSpatial{Damping,Stiffness}。
     * 比 MIUIX 略欠阻尼、更「弹」，符合 M3E 的 bouncy 动效语言。
     */
    fun m3eSpring() = spring<Float>(
        dampingRatio = 0.8f,
        stiffness = 380f,
    )

    /** [m3eSpring] 的 IntOffset 版，参数一致保证位移与透明度同频。 */
    fun m3eSpringOffset() = spring<IntOffset>(
        dampingRatio = 0.8f,
        stiffness = 380f,
    )
}
