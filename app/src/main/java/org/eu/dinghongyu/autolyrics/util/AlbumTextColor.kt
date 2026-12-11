/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

/**
 * 歌词字色：**半透明白/黑直接画在流光上**（严格对齐 SaltPlayer 的做法）。
 *
 * ## 反编译 SaltPlayer 12.9.0 的完整证据链
 *
 * 1. **播放页歌词入口接收封面**：
 *    `k81.Ԯ(ʝ, fa0, float, boolean, Song, Bitmap 封面, long, qa0, fa0, tb0, int)`
 *
 * 2. **封面 → AndroidX Palette**：
 *    `v7_14 = new …(p29)` —— 该类字段是 Bitmap、`Ϳ()` 返回
 *    `Bitmap.getConfig()`、`Ԩ(...)` 内部取像素，与
 *    `androidx.palette.graphics.Palette` 的结构完全一致。
 *
 * 3. **颜色与封面绑定**（`f25.Ԩ`，滚动歌词视图）：
 *    ```java
 *    lp5 v9_3 = nh0.ޢ(state, "Cover artwork", tb0, 48);
 *    ৡ v15_3 = (tb0.Բ(Palette) | tb0.Ԭ(v9_3));   // remember(Palette, 封面)
 *    ```
 *
 * 4. **字色 = 半透明色 + 动态 alpha**：
 *    `ʝ.Ԩ(default, 范围)` = `default.copy(alpha = 由范围算出)`，
 *    基准色来自 `m83.Ϳ()`（Material Color Utilities 的 `TextColorUtil` 变体）：
 *    ```java
 *    int body  = ෂ.Ԭ(-1 /*白*/, 5.5f, 背景色);   // 二分求最小 alpha
 *    int title = ෂ.Ԭ(-1 /*白*/, 4.5f, 背景色);
 *    // 白基准不达标时换黑基准 -16777216
 *    this.Ԯ = ෂ.ԯ(-1, body);
 *    ```
 *
 * 5. **取主色的算法**是 Material Color Utilities 的 swatch 选择
 *    （`l92.ԩ` 比较 population 与 saturation）。
 *
 * ## ⭐ 关键：为什么 Salt 的字「有颜色、每首歌不同」
 *
 * 因为字色是**半透明**的 —— 半透明白压在彩色封面上，合成发生在**绘制时**：
 * 字的每个像素直接透出它正下方那块流光的颜色，所以字色跟着流光逐像素
 * 变化（每首歌不同、字面内有明暗起伏、看起来是「活」的）。
 *
 * **基准色是纯白**（不是 #282828、也不是按主题切黑白）——
 * `PlayerTheme.playerActivityMainColor`（深色=纯白 / 浅色=#282828）
 * 在 12.9.0 里**零调用**，播放页根本没拿它做字色。
 *
 * ## 本类做什么（v1.19.41 起与 Salt 完全同构）
 *
 * 1. 以**白**为基准，二分求最小 alpha，使「白带该 alpha」与背景的
 *    WCAG 对比度达标；白不行就换**黑**基准（Salt 同款兜底）；
 * 2. [translucentTextColorFor] 返回**保留 alpha 的半透明色** ——
 *    调用方把它直接当字色画在流光上，合成发生在绘制时（Salt 同款）。
 *    之前把 alpha 预先合成进颜色再返回不透明值，字色就变成一块
 *    固定平色，失去了「跟着流光走」的观感 —— 那正是与 Salt 不像的根源；
 * 3. [textColorFor] 仍返回**不透明合成色**，供不能吃半透明的实心 UI
 *    （播放条按钮 tint、设置页色轮预览）使用。
 */
object AlbumTextColor {

    /** 纯白（Salt 的首选基准）。 */
    private const val WHITE = 0xFFFFFFFF.toInt()

    /** 纯黑（白基准不达标时的兜底基准，与 Salt 的 -16777216 一致）。 */
    private const val BLACK = 0xFF000000.toInt()

    /**
     * 按背景色算**半透明**歌词字色（Salt 同款）。
     *
     * @param background 实际背景色（ARGB，不透明）—— 必须是**叠加主题蒙层之后**
     *   的颜色，也就是用户真正看到的那一层。
     * @param ratio 需要的 WCAG 对比度（Salt 用 5.5 / 4.5 两档）
     * @return **半透明**字色（高 8 位是 alpha 的 ARGB），直接当字色画在背景上。
     */
    fun translucentTextColorFor(
        background: Int,
        ratio: Float = ContrastColor.LYRIC_RATIO,
    ): Int {
        val bg = intArrayOf(
            (background shr 16) and 0xFF,
            (background shr 8) and 0xFF,
            background and 0xFF,
        )
        // 与 Salt 同款：先试白基准，不达标再换黑基准。
        val alpha = ContrastColor.minAlphaFor(WHITE, bg, ratio)
        if (alpha >= 0) {
            return pack(WHITE, alpha)
        }
        val alphaBlack = ContrastColor.minAlphaFor(BLACK, bg, ratio)
        if (alphaBlack >= 0) {
            return pack(BLACK, alphaBlack)
        }
        // 黑白都无解（背景正好在中间灰）：取对比度更高的纯色兜底。
        // 兜底色是全不透明的 —— 半透明没有任何余量时，可读性优先。
        val cb = ContrastColor.contrastOf(intArrayOf(0, 0, 0), bg)
        val cw = ContrastColor.contrastOf(intArrayOf(255, 255, 255), bg)
        return if (cb >= cw) BLACK else WHITE
    }

    /**
     * 按背景色算**不透明**歌词字色 —— [translucentTextColorFor] 的结果
     * 与背景预合成后的版本。
     *
     * 供**不能吃半透明**的实心 UI 使用（播放条按钮 tint、设置页色轮预览）：
     * 那些控件如果直接拿半透明色再叠加自己的透明度，字会淡到看不清
     * （v1.19.36 的教训）。观感上等价于把字画在「平均背景色」上。
     */
    fun textColorFor(
        background: Int,
        ratio: Float = ContrastColor.LYRIC_RATIO,
    ): Int {
        val t = translucentTextColorFor(background, ratio)
        val alpha = (t ushr 24) and 0xFF
        val rgb = intArrayOf(
            (t shr 16) and 0xFF,
            (t shr 8) and 0xFF,
            t and 0xFF,
        )
        return ContrastColor.compositeOver(t, alpha, rgb)
    }

    /** 把基准色（RGB 有效）与 alpha 打包成 ARGB。 */
    private fun pack(base: Int, alpha: Int): Int =
        (alpha shl 24) or (base and 0x00FFFFFF)
}
