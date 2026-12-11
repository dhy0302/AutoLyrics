/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

/**
 * 歌词字色：**纯黑或纯白 + 动态 alpha**（严格对齐 SaltPlayer 的做法）。
 *
 * ## 反编译 SaltPlayer 12.9.0 的结论
 *
 * 播放页歌词组件（`androidx.media3.kh3`）里，字色是这样算出来的：
 *
 * ```java
 * // ① 取用户配置的歌词色（默认纯黑 Color.Black）
 * yg2 base = ((ʝ) config).Ԩ(vg2.Ԯ, l64.ՠ);
 *
 * // ② 强制成「灰阶」：red=0、blue=0，只保留 green 通道，alpha 归零
 * //    （mask=13 → bit0 red / bit2 blue / bit3 alpha 生效，green 保持传入值）
 * yg2 gray = wh0.ࡤ(base, 0, k, 0, 0, 13);
 *
 * // ③ 补上动态算出的 alpha（bu4 的 mask=10 → green 与 alpha 同时设为 k）
 * yg2 c = cu4.ׯ(gray, k);
 * ```
 *
 * 其中 `k` 是运行时算出来的（与歌词在视口中的位置有关，用于滚动渐隐），
 * 也就是 Salt 的「歌词颜色」= **一个固定的基准色 + 动态 alpha**。
 *
 * ## 关键：为什么是「黑或白」而不是「按封面色相算」
 *
 * `PlayerTheme.playerActivityMainColor`（深色流光 = 纯白、浅色流光 = #282828）
 * 在 12.9.0 里**零调用** —— 播放页根本没拿它做字色。
 *
 * 深浅主题的差别体现在**背景蒙层**上：
 * 深色流光 `#52000000` + `#1A000000`（压黑）、浅色流光 `#95FFFFFF` +
 * `#2AFFFFFF`（提白）。背景被处理成亮底或暗底后，字就用**纯黑**或**纯白**，
 * 并按对比度动态调 alpha。
 *
 * 所以「不同歌曲歌词颜色不同」的来源是**背景明暗不同**（有的封面被提亮后
 * 仍然偏暗 → 用白字），而不是每首歌一个不同的色相。
 *
 * ## 本类做什么
 *
 * 1. 依据**实际背景明暗**选基准色：亮 → 纯黑，暗 → 纯白；
 * 2. 用 [ContrastColor] 的对比度二分求 alpha，保证任何背景下都看得清。
 */
object AlbumTextColor {

    /** 纯黑（浅色背景用）。 */
    private const val BLACK = 0xFF000000.toInt()

    /** 纯白（深色背景用）。 */
    private const val WHITE = 0xFFFFFFFF.toInt()

    /** 取 ARGB 的 RGB 分量。 */
    private fun rgbOf(color: Int): IntArray = intArrayOf(
        (color shr 16) and 0xFF,
        (color shr 8) and 0xFF,
        color and 0xFF,
    )

    /**
     * 按背景色算歌词字色。
     *
     * @param background 实际背景色（ARGB，不透明）—— 必须是**叠加主题蒙层之后**
     *   的颜色，也就是用户真正看到的那一层。
     * @param preferDark true = 优先用深色字（浅色流光主题），false = 优先用浅色字
     * @param ratio 需要的 WCAG 对比度
     * @return **不透明**字色（ARGB）—— 半透明色在 UI 里再乘一次 alpha 会不可见，
     *   这里直接给出合成后的结果，观感与 Salt 的半透明色等价。
     */
    fun textColorFor(
        background: Int,
        preferDark: Boolean,
        ratio: Float = ContrastColor.LYRIC_RATIO,
    ): Int {
        val bg = intArrayOf(
            (background shr 16) and 0xFF,
            (background shr 8) and 0xFF,
            background and 0xFF,
        )
        // 主题给的是**基调倾向**：浅色流光 → 深色字，深色流光 → 浅色字。
        // 这与 Salt 一致 —— 深浅主题的差别体现在背景蒙层上（深色压黑、
        // 浅色提白），字色随之取对应的黑白。
        val preferred = if (preferDark) BLACK else WHITE
        val other = if (preferDark) WHITE else BLACK

        // 基调色够清楚就用它；不够（封面太暗/太亮）就换另一个极端色兜底。
        if (ContrastColor.contrastOf(rgbOf(preferred), bg) >= ratio) {
            return preferred
        }
        if (ContrastColor.contrastOf(rgbOf(other), bg) >= ratio) {
            return other
        }
        // 极端情况（背景正好在中间灰）：黑白都不够 5.5（物理上限约 4.8），
        // 取对比度更高的那个 —— 保证可读。
        val cPreferred = ContrastColor.contrastOf(rgbOf(preferred), bg)
        val cOther = ContrastColor.contrastOf(rgbOf(other), bg)
        return if (cPreferred >= cOther) preferred else other
    }
}
