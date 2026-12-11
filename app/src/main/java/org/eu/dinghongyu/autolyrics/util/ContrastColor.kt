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
        // 首选基准色；若它本身与背景的对比度就够，则直接用它。
        //
        // ⚠️ 这里**必须显式补上 alpha**。旧写法是 `baseColor and 0x00FFFFFF`，
        // 注释写着「返回不透明的基准色」，实际却把 alpha 清成了 0 ——
        // 返回的是**完全透明**的颜色。
        //
        // 而这是**最常见的分支**（基准色与背景对比度本来就够），于是：
        //   - 歌名（lyricColor）完全透明 → 看不见
        //   - 上一首/下一首按钮：tint = onTextColor.copy(alpha = 0.3f)
        //     ⇒ 仍是透明的 30% → 看不见（中间那个用 accent，所以看得见）
        //   - 逐字歌词：highlightColor 透明、dimColor 0.45
        //     ⇒ **高亮部分反而比已唱部分更淡**，看起来就是「逐字不亮」
        //
        // Kotlin 里 `and` 与 `or` 同为中缀函数且优先级相同（从左到右结合），
        // 写成 `baseColor and 0x00FFFFFF or 0xFF000000.toInt()` 虽然结果正确，
        // 但极易被后人改错 —— 这里拆成两步写清楚。
        if (contrast(baseColor, bg) >= ratio) {
            val rgb = baseColor and 0x00FFFFFF
            return 0xFF000000.toInt() or rgb
        }
        // 否则：二分找最小 alpha，使「基准色带该 alpha」与背景的对比度达标。
        val alpha = solveMinAlpha(baseColor, bg, ratio)
        if (alpha >= 0) {
            return compositeOver(baseColor, alpha, bg)
        }
        // 基准色怎么都不行 → 换反色再来一遍。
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
    private fun compositeOver(fg: Int, alpha: Int, bg: IntArray): Int {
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
    private fun solveMinAlpha(base: Int, bg: IntArray, ratio: Float): Int {
        if (contrast(base, bg) >= ratio) return 255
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
