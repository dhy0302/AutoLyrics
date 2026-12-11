/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 按背景色取前景色（还原 SaltPlayer 的对比度二分算法）。
 *
 * ## 来源
 *
 * 反编译 SaltPlayer 12.9.0 的 `androidx.media3.ෂ` 与 `m83` 得到：
 *
 * ```
 * ෂ.Ԫ(fg, bg)             : WCAG 对比度（fg 半透明时先与 bg 合成再算）
 * ෂ.ԯ(base, alpha)        : 给 base 设置 alpha
 * ෂ.Ԭ(base, ratio, target) : 二分找**最小 alpha**，使
 *                             contrast(base带该alpha, target) >= ratio；
 *                             若 base 本身就不达标则返回 -1
 * m83.Ϳ()                  : 以白色(-1)为基准，对背景色求 5.5 / 4.5 两档；
 *                             白色达不到就改用黑色(-16777216)为基准
 * ```
 *
 * ## 效果
 *
 * 探针 scripts/salt_contrast_probe.py 实测：
 *
 * | 背景 | 5.5 档产出 |
 * | --- | --- |
 * | 纯白 | `#000000@151`（半透明黑） |
 * | 米白 | `#000000@152` |
 * | 深灰 | `#FFFFFF@161`（半透明白） |
 * | 纯黑 | `#FFFFFF@131` |
 * | 深蓝 | `#FFFFFF@172` |
 *
 * 即：**背景亮 → 取黑色系；背景暗 → 取白色系**，且 alpha 按对比度要求
 * 自动调整。歌词字色因此永远跟着背景明暗走，不会出现「白字压亮底」。
 */
object ContrastColor {

    /** 歌词用的对比度要求（Salt 的 5.5 档，WCAG AAA 正文级）。 */
    const val LYRIC_RATIO = 5.5f

    /**
     * 按背景色取一个有足够对比度的**不透明**前景色。
     *
     * @param background 背景色（ARGB，必须不透明）
     * @param baseColor 首选基准色（不透明）。达不到要求时自动改用其反色。
     * @param ratio 需要的对比度（WCAG）
     * @return 不透明的前景色（ARGB，alpha 恒为 0xFF）
     *
     * ## v1.19.36：为什么返回**不透明**色（回归修复）
     *
     * 上一版返回的是「带 alpha 的前景色」（如 `#FFFFFF@161`）—— 那是 Salt
     * 的原始语义：半透明白字压在背景上，靠合成后的观感达到对比度。
     *
     * 但本项目把这个色直接当作 **Compose 的 UI 颜色**用了，于是出事了：
     *
     * - 歌名、播放条按钮用的是 `onTextColor.copy(alpha = 0.3f)` →
     *   0.63 × 0.3 ≈ 19% 不透明度，**在浅色背景上几乎看不见**
     *   （用户反馈：歌曲名字没了、上一首/下一首按键没了）。
     * - 逐字歌词的「已唱 / 未唱」两档颜色差别被吃掉：当前行 0.63 vs
     *   非当前行 0.45，**看起来没有逐字染色**。
     *
     * 修法：既然取色的目的就是「得到一个看起来对的颜色」，
     * 那就直接把半透明前景与背景**合成成不透明色**再返回 ——
     * 观感与半透明版完全一致，但可以被安全地当作实心 UI 颜色使用，
     * 也能正常派生出 0.45 / 0.3 这样的次级透明度。
     */
    fun foregroundFor(
        background: Int,
        baseColor: Int,
        ratio: Float = LYRIC_RATIO,
    ): Int {
        val bg = intArrayOf(
            (background shr 16) and 0xFF,
            (background shr 8) and 0xFF,
            background and 0xFF,
        )
        // v1.19.37：**总是**走「二分求最小 alpha」这条路，**不要**因为
        // 基准色与背景对比度已经够就直接返回基准色。
        //
        // ## 为什么
        //
        // 那个「捷径」会让字色在绝大多数背景下**完全不变**：
        //
        // | 浅色主题（基准 = 深灰 #282828） | 当前实现 | Salt 方式 |
        // | --- | --- | --- |
        // | 背景 (250,245,240) | `#282828` | `#646362` |
        // | 背景 (230,220,210) | `#282828` | `#565452` |
        // | 背景 (200,190,180) | `#282828` | `#434140` |
        // | 背景 (170,160,150) | `#282828` | `#2B2B2B` |
        //
        // 前四行完全一样 —— 用户看到的正是「颜色是固定的」。
        // 走二分之后，字色随背景明暗**连续变化**，这才是 Salt 的观感。
        //
        // ## 对齐的 Salt 机制
        //
        // 反编译 SaltPlayer 12.9.0：播放页的字色是
        //
        // ```
        // le0.ޓ(基准色, 取色lambda) = 基准色.copy(alpha = lambda())
        // ```
        //
        // 其中 lambda 用 WCAG 对比度**二分**求出 alpha。
        // **它没有「对比度够就直接用基准色」这条捷径** —— 总是二分。
        //
        // ## 关于返回不透明色
        //
        // Salt 返回的是带 alpha 的半透明色。本项目返回**合成后的不透明色**
        // （观感等价），这样 UI 可以安全地当实心色用、也能正常派生
        // 0.45 / 0.3 这样的次级透明度 —— 否则 v1.19.36 那个「二次乘 alpha
        // 导致歌名与按键不可见」的问题会重演。

        // 二分找最小 alpha，使「基准色带该 alpha」与背景的对比度达标。
        val alpha = solveMinAlpha(baseColor, bg, ratio)
        if (alpha >= 0) {
            return compositeOver(baseColor, alpha, bg)
        }
        // 基准色怎么都不行（背景与基准色太接近）→ 换反色再来一遍。
        val inverted = inverse(baseColor)
        val alpha2 = solveMinAlpha(inverted, bg, ratio)
        if (alpha2 >= 0) {
            return compositeOver(inverted, alpha2, bg)
        }
        // 兜底：纯黑或纯白里挑对比度高的那个。
        return if (contrast(0xFF000000.toInt(), bg) >= contrast(0xFFFFFFFF.toInt(), bg)) {
            0xFF000000.toInt()
        } else {
            0xFFFFFFFF.toInt()
        }
    }

    /**
     * 把半透明前景与背景合成，返回**不透明**颜色。
     *
     * @param fg 前景色（RGB 部分有效）
     * @param alpha 前景不透明度（0..255）
     * @param bg 背景色分量 [r, g, b]
     */
    /**
     * 把半透明前景与背景合成，返回**不透明**颜色（公开给 [AlbumTextColor]）。
     *
     * @param fg 前景色（RGB 部分有效）
     * @param alpha 前景不透明度（0..255）
     * @param bg 背景色分量 [r, g, b]
     */
    fun compositeOver(fg: Int, alpha: Int, bg: IntArray): Int {
        val a = alpha / 255f
        val r = (((fg shr 16) and 0xFF) * a + bg[0] * (1 - a)).toInt().coerceIn(0, 255)
        val g = (((fg shr 8) and 0xFF) * a + bg[1] * (1 - a)).toInt().coerceIn(0, 255)
        val b = ((fg and 0xFF) * a + bg[2] * (1 - a)).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * 二分找最小 alpha，使「base 带该 alpha」与背景的对比度 >= ratio。
     *
     * @return alpha（0..255），无解返回 -1
     */
    /**
     * 二分找**最小** alpha，使「base 带该 alpha」与背景的对比度 >= ratio
     *（公开给 [AlbumTextColor]，与 Salt 的 `ෂ.Ԭ` 同款）。
     *
     * @param base 基准色（RGB 部分有效）
     * @param bg 背景色分量 [r, g, b]
     * @param ratio 需要的对比度
     * @return alpha（0..255），无解返回 -1
     */
    fun minAlphaFor(base: Int, bg: IntArray, ratio: Float): Int =
        solveMinAlpha(base, bg, ratio)

    private fun solveMinAlpha(base: Int, bg: IntArray, ratio: Float): Int {
        // ⚠️ 这里**不能**加「基准色本身对比度就够 ⇒ 直接返回 255」的捷径。
        //
        // 那样会让字色在绝大多数背景下完全不变（浅色主题实测 4 个不同背景
        // 全返回同一个 #282828），用户看到的正是「颜色是固定的」。
        // Salt 的算法是**总是二分**，字色随背景连续变化。
        var lo = 0
        var hi = 255
        var best = -1
        // Salt 的实现固定迭代 10 次，这里用同样的次数保证结果一致。
        var iter = 0
        while (iter <= 10 && lo <= hi) {
            val mid = (lo + hi) / 2
            if (contrastWithAlpha(base, mid, bg) >= ratio) {
                best = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
            iter++
        }
        return best
    }

    /** 前景色带 alpha 时与背景合成后的对比度。 */
    private fun contrastWithAlpha(fg: Int, alpha: Int, bg: IntArray): Float {
        if (alpha >= 255) return contrast(fg, bg)
        val a = alpha / 255f
        val br = bg[0].toFloat()
        val bg2 = bg[1].toFloat()
        val bb = bg[2].toFloat()
        val r = ((fg shr 16) and 0xFF) * a + br * (1 - a)
        val g = ((fg shr 8) and 0xFF) * a + bg2 * (1 - a)
        val b = (fg and 0xFF) * a + bb * (1 - a)
        return contrastOf(r, g, b, br, bg2, bb)
    }

    /**
     * WCAG 对比度。
     *
     * @param fg 前景色（ARGB，可能带 alpha）
     * @param bg 背景色分量 [r, g, b]
     */
    private fun contrast(fg: Int, bg: IntArray): Float {
        val fgA = (fg ushr 24) and 0xFF
        val bgR = bg[0].toFloat()
        val bgG = bg[1].toFloat()
        val bgB = bg[2].toFloat()
        if (fgA >= 255) {
            return contrastOf(
                ((fg shr 16) and 0xFF).toFloat(),
                ((fg shr 8) and 0xFF).toFloat(),
                (fg and 0xFF).toFloat(),
                bgR, bgG, bgB,
            )
        }
        // 半透明：先与背景合成
        val a = fgA / 255f
        val r = ((fg shr 16) and 0xFF) * a + bgR * (1 - a)
        val g = ((fg shr 8) and 0xFF) * a + bgG * (1 - a)
        val b = (fg and 0xFF) * a + bgB * (1 - a)
        return contrastOf(r, g, b, bgR, bgG, bgB)
    }

    /**
     * WCAG 对比度（公开给 [AlbumTextColor] 用）。
     *
     * @param fg 前景色分量 [r, g, b]
     * @param bg 背景色分量 [r, g, b]
     */
    fun contrastOf(fg: IntArray, bg: IntArray): Float = contrastOf(
        fg[0].toFloat(), fg[1].toFloat(), fg[2].toFloat(),
        bg[0].toFloat(), bg[1].toFloat(), bg[2].toFloat(),
    )

    private fun contrastOf(
        fr: Float, fg: Float, fb: Float,
        br: Float, bg: Float, bb: Float,
    ): Float {
        val l1 = relativeLuminance(fr, fg, fb)
        val l2 = relativeLuminance(br, bg, bb)
        val hi = max(l1, l2)
        val lo = min(l1, l2)
        return (hi + 0.05f) / (lo + 0.05f)
    }

    /** WCAG 相对亮度。 */
    private fun relativeLuminance(r: Float, g: Float, b: Float): Float {
        return 0.2126f * srgbToLinear(r) +
            0.7152f * srgbToLinear(g) +
            0.0722f * srgbToLinear(b)
    }

    private fun srgbToLinear(c: Float): Float {
        val v = c / 255f
        return if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
    }

    /** 取反色（保留 alpha 语义，这里直接用不透明黑白）。 */
    private fun inverse(color: Int): Int {
        val r = 255 - ((color shr 16) and 0xFF)
        val g = 255 - ((color shr 8) and 0xFF)
        val b = 255 - (color and 0xFF)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * 求一组像素的平均色（ARGB，不透明）。
     *
     * Salt 在 `c10.setArtwork` 里是 5×5 网格采样、**按 alpha 加权**求平均
     * （反编译实证：`Color.red(px) * alpha(px) / 255` 累加后除以总 alpha）。
     * 这里用同样的算法 —— 流光背景的平均色就是歌词取色的基准背景。
     */
    fun averageColor(pixels: IntArray, width: Int, height: Int): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        var totalAlpha = 0L
        for (p in pixels) {
            val a = (p ushr 24) and 0xFF
            r += ((p shr 16) and 0xFF) * a / 255
            g += ((p shr 8) and 0xFF) * a / 255
            b += (p and 0xFF) * a / 255
            totalAlpha += a
        }
        if (totalAlpha <= 0) return 0xFF000000.toInt()
        val n = pixels.size.toDouble()
        val avgA = (totalAlpha / n).roundToInt().coerceIn(0, 255)
        val rr = (r / n).roundToInt().coerceIn(0, 255)
        val gg = (g / n).roundToInt().coerceIn(0, 255)
        val bb = (b / n).roundToInt().coerceIn(0, 255)
        return (avgA shl 24) or (rr shl 16) or (gg shl 8) or bb
    }
}
