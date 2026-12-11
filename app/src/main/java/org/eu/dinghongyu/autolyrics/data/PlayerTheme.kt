/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.data

/**
 * 歌词页（播放页）主题。
 *
 * ## 这是什么
 *
 * SaltPlayer 的播放页有**两套独立主题**（官网写「分控主题：主页与播放界面
 * 分开设置主题色」），每套主题把「背景蒙层色」与「歌词字色」**成套绑定**：
 *
 * | 主题 | 蒙层 | 字色 |
 * | --- | --- | --- |
 * | 深色流光 | 黑 `#52000000` + `#1A000000` | 白 |
 * | 浅色流光 | 白 `#95FFFFFF` + `#2AFFFFFF` | 深灰 |
 *
 * 反编译自 SaltPlayer 12.9.0 的 `com.salt.music.ui.player.PlayerTheme` 与
 * `androidx.media3.qj3`（主题预设表）：
 *
 * ```
 * PlayerTheme("✨深色流光✨…", resId, -1,
 *             [#52000000, #1A000000])            // 主色 -1 = 白
 * PlayerTheme("🍉浅色流光（2021 💕 夏日留念）", resId, rgb(40,40,40),
 *             [#95FFFFFF, #2AFFFFFF])            // 主色 0xFF282828
 * ```
 *
 * ## 字色其实是「按背景取色」（v1.19.34）
 *
 * 继续反编译发现：`PlayerTheme.playerActivityMainColor`（那个固定的
 * `#282828`）在 12.9.0 里**零调用点** —— Salt 播放页早已不用固定字色，
 * 改成按**当前背景的实际明暗**动态取色。
 *
 * 取色算法（`androidx.media3.ෂ` + `m83.Ϳ()`）：
 *
 * ```
 * ෂ.Ԫ(fg, bg)            : WCAG 对比度
 * ෂ.ԯ(base, alpha)       : 给 base 设 alpha
 * ෂ.Ԭ(base, ratio, target): 二分找**最小 alpha**，
 *                            使 contrast(base带alpha, target) >= ratio
 * m83.Ϳ()                : 以白为基准，对背景色求 5.5 / 4.5 两档；
 *                            白色达不到就改用黑色基准
 * ```
 *
 * 效果（探针 scripts/salt_contrast_probe.py 实测）：
 * 背景亮 → 产出半透明黑字；背景暗 → 产出半透明白字。
 * **字色永远跟着背景明暗走**，这才是「根据背景取色」。
 *
 * 所以本类只决定**蒙层方向**（压黑还是压白），字色交给
 * [org.eu.dinghongyu.autolyrics.util.ContrastColor] 按实际背景算。
 */
enum class PlayerTheme(
    /** 界面上的名字。 */
    val label: String,
    /** 一句话说明这套装下来是什么观感。 */
    val desc: String,
    /**
     * 歌词字色（已唱 / 逐字擦亮）。ARGB 整型。
     *
     * v1.19.34 起这不再是「直接用」的值，而是**按背景取色的基准**：
     * 深色主题以白为基准、浅色主题以深灰为基准，实际字色由
     * [org.eu.dinghongyu.autolyrics.util.ContrastColor] 结合背景明暗算出。
     */
    val lyricColor: Int,
    /**
     * 背景蒙层色，叠在流光背景之上，ARGB 整型。
     * 第一个是整体压暗/提亮，第二个是叠加在上面的第二层。
     */
    val overlayColors: List<Int>,
    /**
     * v1.19.33：屏幕上实际施加的蒙层浓度（0..1）。
     *
     * Salt 的 `flowingLightAdditionalColors` 是 `#95FFFFFF`/`#2AFFFFFF`（59%+16%
     * 白），但那两个色**画在离屏 buffer 上、且随后被 r=25 大模糊柔化**，最终
     * 观感远没有 59% 白那么强。本项目在屏幕上直接叠蒙层，若照搬同样的
     * 不透明度会把封面颜色洗掉 —— 探针 scripts/salt_sat_probe.py 实测：
     * 蒙层 0.95 → 色相桶 12→4（所有歌看起来同色，正是用户反馈的现象）。
     *
     * 故按「屏幕上等效浓度」重新定标：0.30/0.12 时色相桶保持 12，颜色仍在，
     * 同时底色被提亮到足以承载深色字。
     */
    val overlayStrength: Float,
) {
    /** 深色流光：压黑 + 白字基准（Salt 默认主题）。 */
    DARK(
        label = "深色流光",
        desc = "封面被压暗，歌词按背景取白色系",
        lyricColor = 0xFFFFFFFF.toInt(),
        overlayColors = listOf(0x52000000.toInt(), 0x1A000000.toInt()),
        overlayStrength = 0.30f,
    ),

    /** 浅色流光：提白 + 深灰字基准（Salt「2021 夏日留念」主题）。 */
    LIGHT(
        label = "浅色流光",
        desc = "封面被提亮成亮底，歌词按背景取深色系",
        lyricColor = 0xFF282828.toInt(),
        overlayColors = listOf(0x95FFFFFF.toInt(), 0x2AFFFFFF.toInt()),
        overlayStrength = 0.30f,
    );

    /** 蒙层用哪种颜色压：深色主题压黑，浅色主题压白。 */
    val isDarkTheme: Boolean get() = this == DARK
}

/**
 * 歌词页主题的**选取方式**（v1.19.34）。
 *
 * 默认跟随全局白天/夜间（设置页右上角那个太阳/月亮），用户可手动覆盖。
 */
enum class PlayerThemeMode(
    val label: String,
    val desc: String,
) {
    /** 跟随全局：白天→浅色流光，夜间→深色流光。 */
    FOLLOW_GLOBAL(
        label = "跟随全局",
        desc = "白天模式用浅色流光，夜间模式用深色流光",
    ),

    /** 强制深色流光。 */
    DARK(
        label = "深色流光",
        desc = "始终压暗封面，用浅色歌词",
    ),

    /** 强制浅色流光。 */
    LIGHT(
        label = "浅色流光",
        desc = "始终提亮封面，用深色歌词",
    );

    /** 按全局深浅求出实际生效的主题。 */
    fun resolve(globalDark: Boolean): PlayerTheme = when (this) {
        FOLLOW_GLOBAL -> if (globalDark) PlayerTheme.DARK else PlayerTheme.LIGHT
        DARK -> PlayerTheme.DARK
        LIGHT -> PlayerTheme.LIGHT
    }
}
