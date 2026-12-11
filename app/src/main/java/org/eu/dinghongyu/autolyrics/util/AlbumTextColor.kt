/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

/**
 * 歌词字色：**半透明白/黑压在封面上**（严格对齐 SaltPlayer 的做法）。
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
 * 因为字色是**半透明**的 —— 半透明白压在彩色封面上，合成后自然带上
 * 封面的色调；每张封面不同 ⇒ 每首歌的字色不同。
 *
 * **基准色是纯白**（不是 #282828、也不是按主题切黑白）——
 * `PlayerTheme.playerActivityMainColor`（深色=纯白 / 浅色=#282828）
 * 在 12.9.0 里**零调用**，播放页根本没拿它做字色。
 *
 * ## 本类做什么
 *
 * 完整复刻 Salt 的两步：
 *
 * 1. 以**白**为基准，二分求最小 alpha，使「白带该 alpha」与背景的
 *    WCAG 对比度达标；白不行就换**黑**基准（Salt 同款兜底）；
 * 2. 把半透明色与背景**合成**，返回**不透明**色 ——
 *    观感与 Salt 的半透明版完全一致，但可以安全地当实心 UI 颜色用
 *    （UI 里再乘一次 alpha 会让字看不见，v1.19.36 踩过这个坑）。
 */
object AlbumTextColor {

    /** 纯白（Salt 的首选基准）。 */
    private const val WHITE = 0xFFFFFFFF.toInt()

    /** 纯黑（白基准不达标时的兜底基准，与 Salt 的 -16777216 一致）。 */
    private const val BLACK = 0xFF000000.toInt()

    /**
     * 按背景色算歌词字色。
     *
     * @param background 实际背景色（ARGB，不透明）—— 必须是**叠加主题蒙层之后**
     *   的颜色，也就是用户真正看到的那一层。
     * @param ratio 需要的 WCAG 对比度（Salt 用 5.5 / 4.5 两档）
     * @return **不透明**字色（ARGB）
     */
    fun textColorFor(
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
            return ContrastColor.compositeOver(WHITE, alpha, bg)
        }
        val alphaBlack = ContrastColor.minAlphaFor(BLACK, bg, ratio)
        if (alphaBlack >= 0) {
            return ContrastColor.compositeOver(BLACK, alphaBlack, bg)
        }
        // 黑白都无解（背景正好在中间灰）：取对比度更高的纯色兜底。
        val cb = ContrastColor.contrastOf(intArrayOf(0, 0, 0), bg)
        val cw = ContrastColor.contrastOf(intArrayOf(255, 255, 255), bg)
        return if (cb >= cw) BLACK else WHITE
    }
}
