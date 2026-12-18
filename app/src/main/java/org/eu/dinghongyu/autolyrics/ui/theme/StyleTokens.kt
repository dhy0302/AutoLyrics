/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable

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
     * v1.19.51：M3 Expressive 弹簧（Float）。
     * 0.8 / 380 = ExpressiveMotionTokens.SpringDefaultSpatial{Damping,Stiffness}。
     * 比 MIUIX 略欠阻尼、更「弹」，符合 M3E 的 bouncy 动效语言。
     *
     * ⚠️ v1.21.0 起**不再用于页面转场**（转场改用 tween，见 PAGE_TRANSITION_MS）：
     * 它 2% 的过冲会让整页落点反向越界再回弹，用户明确反馈「来回弹」。
     * 现存用途只有按压缩放（[org.eu.dinghongyu.autolyrics.ui.theme.pressScale]）
     * 与错峰入场（`staggerIn`）—— 那两处是元素级动效，回弹是设计意图。
     */
    fun m3eSpring() = spring<Float>(
        dampingRatio = 0.8f,
        stiffness = 380f,
    )


    /* ---------------------- 预测性返回手势（v1.21.1） ---------------------- */

    /**
     * 预测性返回的手势缓动：`PathInterpolator(0, 0, 0, 1)`。
     *
     * ## 为什么手势进度不能直接线性使用
     *
     * Android 官方《预测性返回设计》明确要求：
     *
     * > 线性进度值可以从用户的手势导出，但**不应该直接用于预览动画**……
     * > 使用 `STANDARD_DECELERATE` 令牌或 `PathInterpolator(0f, 0f, 0f, 1f)`
     * > 为进度值提供数据。
     *
     * 原因：手指在起始阶段的有效位移很小（系统要判定方向），
     * 若线性映射，页面在前 20% 的手势里几乎不动 —— 主观感受就是「黏」、
     * 「拖不动」。这条曲线让起步更跟手、末段减速收尾。
     *
     * ## 为什么用 `CubicBezierEasing(0,0,0,1)` 而不是 `FastOutSlowInEasing`
     *
     * 前者正是官方给出的 `PathInterpolator(0,0,0,1)` 的等价表达。
     * 后者是 `(0.4, 0, 0.2, 1)`，起步不如它灵敏。
     */
    val BackEase: CubicBezierEasing = CubicBezierEasing(0f, 0f, 0f, 1f)

    /* ---------------------- 页面转场：平滑 tween（v1.21.5） ---------------------- */

    /**
     * 页面转场的时长（毫秒）。
     *
     * 300ms 是用户明确选定的值。参照：iOS `UINavigationController` 的
     * push/pop 约 0.35s；本值略快一档，在"干净利落"和"看得清"之间。
     */
    const val PAGE_TRANSITION_MS = 300

    /**
     * 页面转场的缓动：`STANDARD_DECELERATE` 语义（先快后慢，收尾平顺）。
     *
     * ## 为什么位移不再用 `spring`
     *
     * 用户反馈很明确：「不要现在的弹簧效果」。
     *
     * 之前用的是 `spring(dampingRatio = 1f, stiffness = 700f)`。
     * 临界阻尼确实**不过冲**，但弹簧的位移-时间曲线在前段偏缓、
     * 且**由物理参数决定时长**（≈344ms），无法精确对齐；
     * 更关键的是 push 与 pop 两页的位移距离不同（30% vs 100%）时，
     * 同一条弹簧会让两页速度差 3 倍 —— 观感就是"弹"和"不同步"。
     *
     * `tween` 是**时间驱动**：两页共享同一条时间轴，无论距离多远都在
     * 同一时刻到达，因此永远同步。这正是"平滑"的来源。
     *
     * ## 为什么用 `(0.2, 0, 0, 1)` 而不是 `(0, 0, 0, 1)`
     *
     * `(0,0,0,1)` 是给**手势跟手**用的（`BackEase`）—— 它起步极快，
     * 因为手指起初的有效位移小，需要放大。但对**自动播放的转场**，
     * 起步过快会显得"窜"。
     *
     * `(0.2, 0, 0, 1)` 就是 Material 的 `LinearOutSlowInEasing` 的邻域，
     * 起步有一点点加速、末段长距离减速，是最常见的"页面推入"手感。
     */
    val PageEase: CubicBezierEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

}
