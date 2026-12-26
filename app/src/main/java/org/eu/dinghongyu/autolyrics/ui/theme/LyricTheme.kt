/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.theme

import org.eu.dinghongyu.autolyrics.data.PlayerTheme
import org.eu.dinghongyu.autolyrics.util.AlbumTextColor

/**
 * 歌词页的配色派生规则（v1.19.71 从 HomeScreen 提取）。
 *
 * ## 为什么提取
 *
 * 这些是**纯函数**：输入相同则输出相同，不碰 Compose 状态、不碰 Context。
 * 提取前它们内联在 `HomeScreen` 的 composable 里，导致：
 *
 *  - 无法单测（UI 层此前零测试）
 *  - 「兜底背景色」这段逻辑在 `themeLyricColor` 与 `themeLyricColorSolid`
 *    里**重复了两遍**，改一处容易漏另一处
 *
 * 提取后行为零变化，但可以被 JVM 单测钉死。
 *
 * ## 不改什么（重要）
 *
 * 视觉结果必须与提取前**逐字节一致**。因此这里不做任何"顺手优化"：
 * 没有调整 alpha、没有换色、没有改二分精度。
 * `LyricThemeTest` 用提取前的行为作为 expected 值。
 */

/** 兜底背景色的常量（提取前散落两处，现统一）。 */
internal object LyricBackdropFallback {
    /**
     * 深色流光的典型背景：黑蒙层压暗后的暗底。
     *
     * 来源：v1.19.41 的实现里硬编码为 `0xFF141210`。
     * 这是"封面刚切、Palette 还没算完"时的临时值。
     */
    const val DARK = 0xFF141210.toInt()

    /**
     * 浅色流光的典型背景：白蒙层提亮后的亮底。
     *
     * 来源：同上，硬编码为 `0xFFF2EFEA`。
     */
    const val LIGHT = 0xFFF2EFEA.toInt()
}

/**
 * 选定用于计算歌词字色的背景色。
 *
 * @param reportedBackdrop FluidBackdrop 每帧上报的**实际可见背景色**
 *   （已叠加主题蒙层）。为 0 表示"还没上报"（封面刚切、Palette 未完成）。
 * @param isDarkTheme 当前歌词页主题是否为深色。
 *
 * 为什么需要兜底：切歌瞬间 `backdropColor` 还是 0，若直接拿 0 当黑色去算
 * 对比度，会得出错误的字色，闪一下。用主题的典型背景兜底更稳。
 */
internal fun resolveBackdropForContrast(
    reportedBackdrop: Int,
    isDarkTheme: Boolean,
): Int = if (reportedBackdrop != 0) {
    reportedBackdrop
} else if (isDarkTheme) {
    LyricBackdropFallback.DARK
} else {
    LyricBackdropFallback.LIGHT
}

/**
 * 歌词文字的**半透明**颜色（直接画在流光上，不预合成）。
 *
 * ## 为什么是半透明（这是本项目最容易搞错的一处）
 *
 * v1.19.40 反编译 Salt 12.9.0 的结论：Salt 的字色是「纯白（白不行换黑）基准
 * + 按背景二分求最小 alpha」的**半透明色**，且不做任何预合成——直接画在
 * 流光上，每个像素透出它正下方那块背景的颜色。这就是"字有颜色、每首歌不同、
 * 字面跟着流光起伏"的根源。
 *
 * v1.19.40 及之前把 alpha 预先合成进颜色返回不透明值，结果字色成一块固定平色，
 * 永远不像 Salt。这个函数就是那个修正的落点。
 *
 * @param reportedBackdrop 见 [resolveBackdropForContrast]
 * @param isDarkTheme 当前主题
 */
internal fun resolveTranslucentLyricColor(
    reportedBackdrop: Int,
    isDarkTheme: Boolean,
): Int = AlbumTextColor.translucentTextColorFor(
    background = resolveBackdropForContrast(reportedBackdrop, isDarkTheme),
)

/**
 * 歌词文字的**不透明**版本，用于实心 UI（播放条按钮、图标等）。
 *
 * ## 为什么不能直接用半透明色
 *
 * v1.19.36 的教训：半透明色再叠上控件自身的透明度，会淡到看不清。
 * 所以实心控件用预合成的不透明版，观感等价于把字画在平均背景色上。
 *
 * 注意它与 [resolveTranslucentLyricColor] 用的是**同一个背景**，
 * 只是合成方式不同——两处背景逻辑此前是复制粘贴的，现在共用
 * [resolveBackdropForContrast]。
 */
internal fun resolveSolidLyricColor(
    reportedBackdrop: Int,
    isDarkTheme: Boolean,
): Int = AlbumTextColor.textColorFor(
    background = resolveBackdropForContrast(reportedBackdrop, isDarkTheme),
)

/**
 * 玻璃片底色（按钮、权限卡片等半透明块）。
 *
 * 跟随主题：深色主题压黑、浅色主题提白。
 * 若深色主题用白、浅色主题用黑，浅底上会留下突兀黑斑（这是原始注释记录的问题）。
 */
internal fun resolveGlassColor(isDarkTheme: Boolean): Long = if (isDarkTheme) {
    // Color.Black.copy(alpha = 0.22f) 的 argb 位模式
    // 0.22f * 255 = 56.1 → 56 = 0x38
    0x38000000L
} else {
    // Color.White.copy(alpha = 0.34f)
    // 0.34f * 255 = 86.7 → 87 = 0x57
    0x57FFFFFFL
}

/**
 * 歌词"未唱部分"的淡化色：高亮色降 alpha 到 0.45。
 *
 * 这个 0.45 是 v1.19.x 长期使用的值，不要凭感觉改——
 * 它决定"已唱/未唱"的对比强度，改了用户一眼能看出来。
 */
internal const val LYRIC_DIM_ALPHA = 0.45f

/**
 * 整行（非逐字）当前行要画出的 alpha，使其与「逐字已擦过的字」亮度、颜色完全一致。
 *
 * ## 为什么会不一致（v1.20.9 修）
 *
 * `LyricText` 的逐字路径是**两层同 RGB 半透明文字叠加**：
 * 底层铺满 `dimColor = highlightColor × LYRIC_DIM_ALPHA`，
 * 已擦过区域再在其上画一层 `highlightColor`（`drawBehindSoftEdge` 裁剪）。
 * 源-over 合成后，已擦过字的等效 alpha 是：
 *
 * ```
 * a_out = a_hi + a_dim × (1 − a_hi)
 *       = a_hi + (a_hi × LYRIC_DIM_ALPHA) × (1 − a_hi)
 * ```
 *
 * 而整行当前行原本只画单层 `highlightColor`，少了底下那层 dimColor，
 * 因此看起来比逐字已擦过的字淡（夜间白字不够亮、白天黑字不够浓）。
 *
 * 两层同色半透明叠加在数学上等价于一层 `a_out` 的纯色，所以这里直接
 * 返回等效 alpha：不增加绘制层数、不改动逐字路径、不改变背景透出效果。
 * 公式只依赖 alpha，不依赖 RGB 或主题方向，因此夜间（半透明白）、
 * 白天（半透明黑）以及用户自选色全部自动对齐。
 */
internal fun activeLineAlphaMatchingSungWords(highlightAlpha: Float): Float =
    (highlightAlpha + highlightAlpha * LYRIC_DIM_ALPHA * (1f - highlightAlpha))
        .coerceIn(0f, 1f)

/**
 * 判断主题是否为深色。
 *
 * 提取成一个具名函数而不是直接读 `playerTheme.isDarkTheme`，
 * 是为了让测试能覆盖"主题 → 深色布尔"这条映射（它影响上面所有颜色选择）。
 */
internal fun isDarkTheme(theme: PlayerTheme): Boolean = theme.isDarkTheme