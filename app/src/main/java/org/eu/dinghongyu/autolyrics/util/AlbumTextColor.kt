/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 从封面主色推导歌词字色（对齐 SaltPlayer 的做法）。
 *
 * ## 为什么不能只按「背景明暗」取色
 *
 * v1.19.37 那版按背景明暗取色，字色虽然连续变化，但**只用了亮度、
 * 没用色调** —— 浅色流光主题下背景一直被白蒙层提亮，结果所有歌的
 * 字色几乎一样。用户反馈「Salt 白天模式下不同歌曲歌词颜色也是不同的，
 * 他是根据专辑图片之类的算出来的」。
 *
 * ## Salt 实际怎么做的
 *
 * 反编译 SaltPlayer 12.9.0：
 *
 * - `androidx.media3.m83` 是 **AndroidX Palette 的 Swatch**（`toString()`
 *   输出 `Swatch [RGB: #…] [HSL: …] [Population: …] [Title Text: #…]
 *   [Body Text: #…]`，与 Palette.Swatch 的标准格式一致）。
 * - `m83.Ϳ()` 为该 swatch 色算出两档文字色：
 *
 * ```
 * int v3 = ෂ.Ԭ(-1 /*白*/, 5.5f, swatchColor);   // Body Text 档
 * int v5 = ෂ.Ԭ(-1 /*白*/, 4.5f, swatchColor);   // Title Text 档
 * if (v3 == -1 || v5 == -1) {                     // 白色基准不达标
 *     int v1 = ෂ.Ԭ(-16777216 /*黑*/, 5.5f, swatchColor);
 *     int v2 = ෂ.Ԭ(-16777216 /*黑*/, 4.5f, swatchColor);
 *     ...
 * }
 * this.Ԯ = ෂ.ԯ(-1, v3);   // Body Text = 白 + alpha
 * this.ԭ = ෂ.ԯ(-1, v5);   // Title Text = 白 + alpha
 * ```
 *
 * 其中 `ෂ.Ԭ(base, ratio, target)` 是「在 target 上放 base，需要多少
 * alpha 才能让对比度达标」的二分查找（见 [ContrastColor]）。
 *
 * ## 本项目的实现
 *
 * 直接照搬 Salt 的「白/黑 + alpha」会丢掉色调（不同歌只是深浅不同，
 * 颜色本身一样）。用户要的是**根据专辑图片算出来的不同颜色**，所以这里
 * 保留 swatch 的**色相与饱和度**，只调整明度到与背景对比度达标：
 *
 * 1. swatch 色转 HSL；
 * 2. 按主题方向（浅色主题 → 压暗、深色主题 → 提亮）二分明度，
 *    使与背景的 WCAG 对比度达标；
 * 3. 用原色相/饱和度 + 新明度重建颜色。
 *
 * 于是：暖色专辑 → 偏暖的字；冷色专辑 → 偏冷的字；深浅随背景自适应。
 */
object AlbumTextColor {

    /**
     * 根据封面主色与背景色算出一个「看得清且带封面色调」的字色。
     *
     * @param swatch 封面主色（Palette 提取的 swatch 的 RGB，不透明）
     * @param background 实际背景色（ARGB，不透明）
     * @param preferDark true = 往深的方向调（浅色主题），false = 往浅的方向调（深色主题）
     * @return 不透明字色（ARGB）
     */
    fun textColorFor(
        swatch: Int,
        background: Int,
        preferDark: Boolean,
        ratio: Float = ContrastColor.LYRIC_RATIO,
    ): Int {
        val bg = intArrayOf(
            (background shr 16) and 0xFF,
            (background shr 8) and 0xFF,
            background and 0xFF,
        )
        val hsl = toHsl(swatch) ?: return fallback(background, preferDark)

        // 二分明度，找到与背景对比度达标的点。
        // 明度单调影响对比度（往黑走对比度升、往白走对比度升，
        // 取决于背景本身），所以直接扫一个粗网格再二分。
        val best = searchLightness(hsl, bg, preferDark, ratio)
        if (best != null) {
            return fromHsl(hsl[0], hsl[1], best)
        }
        // 调不到（swatch 与背景太接近且饱和度太低）→ 兜底纯黑/纯白。
        return fallback(background, preferDark)
    }

    /**
     * 在 swatch 的色相/饱和度下，找一个与背景对比度达标的明度。
     *
     * 先用粗网格（32 档）找到大致区间，再二分细化。
     * 找不到任何达标点返回 null。
     */
    private fun searchLightness(
        hsl: FloatArray,
        bg: IntArray,
        preferDark: Boolean,
        ratio: Float,
    ): Float? {
        val steps = 32
        var bestL: Float? = null
        // 从 swatch 原本的明度往目标方向扫
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val l = if (preferDark) hsl[2] * (1f - t) else hsl[2] + (1f - hsl[2]) * t
            val c = fromHsl(hsl[0], hsl[1], l)
            val rgb = intArrayOf((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
            if (ContrastColor.contrastOf(rgb, bg) >= ratio) {
                bestL = l
                break
            }
        }
        // ⚠️ 必须先收窄成非空 val：bestL 是 var，Kotlin 的智能类型推断
        // 不会因为 `== null` 检查就把它当非空用（`hi - lo` 会报
        // 「Operator call is prohibited on a nullable receiver」）。
        val found = bestL ?: return null
        // 二分细化：在 [found, 目标方向端点] 之间找最小的达标明度
        // （更贴近 swatch 原色 = 更保留封面色调）。
        var lo = found
        var hi = if (preferDark) 0f else 1f
        var result = found
        var iter = 0
        while (iter < 12 && abs(hi - lo) > 0.002f) {
            val mid = (lo + hi) / 2f
            val c = fromHsl(hsl[0], hsl[1], mid)
            val rgb = intArrayOf((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
            if (ContrastColor.contrastOf(rgb, bg) >= ratio) {
                result = mid
                hi = mid
            } else {
                lo = mid
            }
            iter++
        }
        return result
    }

    /** 兜底：纯黑或纯白里挑对比度高的。 */
    private fun fallback(background: Int, preferDark: Boolean): Int {
        val bg = intArrayOf(
            (background shr 16) and 0xFF,
            (background shr 8) and 0xFF,
            background and 0xFF,
        )
        val black = intArrayOf(0, 0, 0)
        val white = intArrayOf(255, 255, 255)
        val cb = ContrastColor.contrastOf(black, bg)
        val cw = ContrastColor.contrastOf(white, bg)
        return if (preferDark) {
            if (cb >= cw) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        } else {
            if (cw >= cb) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
    }

    /** RGB → HSL，返回 [h(0..360), s(0..1), l(0..1)]。 */
    private fun toHsl(color: Int): FloatArray? {
        val r = ((color shr 16) and 0xFF) / 255f
        val g = ((color shr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val l = (maxC + minC) / 2f
        if (maxC == minC) return floatArrayOf(0f, 0f, l)
        val d = maxC - minC
        val s = if (l > 0.5f) d / (2f - maxC - minC) else d / (maxC + minC)
        val h = when (maxC) {
            r -> ((g - b) / d) + if (g < b) 6f else 0f
            g -> ((b - r) / d) + 2f
            else -> ((r - g) / d) + 4f
        } * 60f
        return floatArrayOf(h, s, l)
    }

    /** HSL → 不透明 RGB（ARGB）。 */
    private fun fromHsl(h: Float, s: Float, l: Float): Int {
        val c = (1f - kotlin.math.abs(2f * l - 1f)) * s
        val hp = (h % 360f + 360f) % 360f / 60f
        val x = c * (1f - kotlin.math.abs(hp % 2f - 1f))
        val rgb = when (hp.toInt()) {
            0 -> floatArrayOf(c, x, 0f)
            1 -> floatArrayOf(x, c, 0f)
            2 -> floatArrayOf(0f, c, x)
            3 -> floatArrayOf(0f, x, c)
            4 -> floatArrayOf(x, 0f, c)
            else -> floatArrayOf(c, 0f, x)
        }
        val m = l - c / 2f
        val r = ((rgb[0] + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((rgb[1] + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((rgb[2] + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
