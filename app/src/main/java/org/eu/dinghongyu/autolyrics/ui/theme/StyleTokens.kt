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
 * 现在只剩 MIUIX 一套弹簧动效（MIUI 的动效语言本来就是弹簧）：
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
}
