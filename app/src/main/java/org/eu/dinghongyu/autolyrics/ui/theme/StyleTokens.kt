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
import androidx.compose.animation.core.tween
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
     *
     * ⚠️ v1.21.0 起**无调用点**：页面转场已统一改用 [pageSpringOffset]。
     * 保留它是因为 [styleSpring] 仍被 `pressScale` / `staggerIn` 使用，
     * 删掉 Offset 版会让"想恢复风格化位移"时还得重写一遍。
     * 若后续确认永不恢复，可与 [m3eSpringOffset] 一并删除。
     */
    fun styleSpringOffset() = spring<IntOffset>(
        dampingRatio = 0.75f,
        stiffness = Spring.StiffnessMediumLow,
    )

    /**
     * v1.19.51：M3 Expressive 弹簧（Float）。
     * 0.8 / 380 = ExpressiveMotionTokens.SpringDefaultSpatial{Damping,Stiffness}。
     * 比 MIUIX 略欠阻尼、更「弹」，符合 M3E 的 bouncy 动效语言。
     *
     * ⚠️ v1.21.0 起**不再用于页面转场**（转场改用 [pageSpring]）：
     * 它 2% 的过冲会让整页落点反向越界再回弹，用户明确反馈「来回弹」。
     * 现存用途只有按压缩放（[org.eu.dinghongyu.autolyrics.ui.theme.pressScale]）
     * 与错峰入场（`staggerIn`）—— 那两处是元素级动效，回弹是设计意图。
     */
    fun m3eSpring() = spring<Float>(
        dampingRatio = 0.8f,
        stiffness = 380f,
    )

    /** [m3eSpring] 的 IntOffset 版，参数一致保证位移与透明度同频。
     *
     * ⚠️ v1.21.0 起**无调用点**（页面转场改用 [pageSpringOffset]）。
     * 保留理由与 [styleSpringOffset] 相同。 */
    fun m3eSpringOffset() = spring<IntOffset>(
        dampingRatio = 0.8f,
        stiffness = 380f,
    )

    /* ------------------------- 页面转场专用（v1.21.0） ------------------------- */

    /**
     * **页面转场**的位移弹簧：**临界阻尼（dampingRatio = 1f）→ 数学上永不越过目标值**。
     *
     * ## 为什么不再用 [m3eSpring] / [styleSpring]
     *
     * 那两条都是 0.8 / 0.75 阻尼，按官方数据会有 **2%~4% 过冲**。
     * 元素级动效（按钮按压缩放、列表行入场）有回弹是设计意图；
     * 但**整页转场**不是 —— 一屏内容一起越界再弹回，肉眼非常明显，
     * 用户的原话是「弹簧来回弹的效果我不喜欢」。
     *
     * 临界阻尼下位移单调收敛，不会出现反向越界，落点干净。
     *
     * ## 为什么 stiffness = 700
     *
     * 该组合与 Material 3 **Standard** motion scheme 的
     * `defaultSpatial` token 同档（官方口径：*calm and barely overshoots*），
     * Compose 估算 settle ≈ 300ms —— 与 iOS `UINavigationController`
     * 的 push/pop 时长（0.35s）同一量级。
     *
     * 对照：改前 M3E 是 0.8/380 ≈ 436ms、MIUIX 是 0.75/400 可达 700ms。
     *
     * ⚠️ 改这个值会让 `ShellTransitionHostTest` 里几处「推进 N 毫秒后
     * 仍应在转场中」的断言余量变化 —— 那些时间常量必须同步复核，
     * 具体见该测试文件里的注释。
     */
    fun pageSpring() = spring<Float>(
        dampingRatio = 1f,
        stiffness = 700f,
    )

    /** [pageSpring] 的 IntOffset 版：位移与占位动画必须**同一条曲线**，否则屏蔽层会与真实动画错位。
     *
     * ⚠️ v1.21.5 起**无调用点** —— 页面转场已改为时间驱动的 `tween`
     * （见 [pageTweenOffset]），因为用户明确要求「不要弹簧效果」。
     * 保留它只作为"若要回退到弹簧"的参考实现，可随时删除。 */
    fun pageSpringOffset() = spring<IntOffset>(
        dampingRatio = 1f,
        stiffness = 700f,
    )

    /**
     * **透明度专用**弹簧：M3 `default-effects` token（1 / 1600，官方 settle ≈ 212ms）。
     *
     * ## 为什么透明度不能复用位移弹簧
     *
     * Material 规范把动画分成两类，明确不可混用：
     *
     * > *Spatial springs move things and may overshoot; effects springs
     * > fade and recolor, and **never do**.*
     *
     * 透明度没有任何"过冲"的语义 —— alpha 被代码 clamp 在 [0,1]，
     * 一旦弹簧试图越过 1 或 0，曲线尾部会被**截断**，
     * 表现为「淡到一半突然没了」。这正是改前 `fadeIn(spatialSpring)` 的问题。
     *
     * effects 弹簧用 dampingRatio = 1 且刚度更高（收敛更快），
     * 与位移的 212ms / 300ms 错开也正是 M3 的设计（先淡入、后到位）。
     *
     * ⚠️ v1.21.5 起**无调用点** —— 转场的透明度已改用 `tween`
     * （见 [pageTweenFloat]），与位移共享同一条时间轴。
     * 保留作为参考实现，可随时删除。
     */
    fun pageFadeSpring() = spring<Float>(
        dampingRatio = 1f,
        stiffness = 1600f,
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

    /** 位移用的 tween 规格（IntOffset）。 */
    fun pageTweenOffset() = tween<IntOffset>(
        durationMillis = PAGE_TRANSITION_MS,
        easing = PageEase,
    )

    /** 透明度用的 tween 规格（Float）。与位移同源，保证同时结束。 */
    fun pageTweenFloat() = tween<Float>(
        durationMillis = PAGE_TRANSITION_MS,
        easing = PageEase,
    )
}
