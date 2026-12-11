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
 * 分开设置主题色」），每套主题把「歌词字色」和「背景蒙层色」**成套绑定**：
 *
 * | 主题 | 字色 | 背景蒙层 | 效果 |
 * | --- | --- | --- | --- |
 * | 深色流光 | 白 `#FFFFFF` | 黑 `#52000000` + `#1A000000` | 白字压暗底 |
 * | 浅色流光 | 深灰 `#282828` | 白 `#95FFFFFF` + `#2AFFFFFF` | 深字压亮底 |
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
 * 关键机制：**蒙层先叠在流光背景上，把封面压成暗底或亮底，字色再配套**。
 * 这样无论封面本身多深多浅，字都看得清。
 *
 * ## 与本项目既有开关的关系
 *
 * 这与 [org.eu.dinghongyu.autolyrics.util.SettingsStore.darkMode]（全局白天/夜间）
 * **无关** —— Salt 的播放页主题是用户单独选的，不由系统深浅色触发。
 * 本项目照此实现：歌词页主题独立于全局主题。
 */
enum class PlayerTheme(
    /** 界面上的名字。 */
    val label: String,
    /** 一句话说明这套装下来是什么观感。 */
    val desc: String,
    /** 歌词字色（已唱 / 逐字擦亮）。ARGB 整型。 */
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
     * 同时底色被提亮到足以承载深灰字。
     */
    val overlayStrength: Float,
) {
    /** 深色流光：白字 + 黑色蒙层（Salt 默认主题）。 */
    DARK(
        label = "深色流光",
        desc = "白字 + 黑色蒙层，封面被压暗，任何封面都看得清",
        lyricColor = 0xFFFFFFFF.toInt(),
        overlayColors = listOf(0x52000000.toInt(), 0x1A000000.toInt()),
        overlayStrength = 0.30f,
    ),

    /** 浅色流光：深灰字 + 白色蒙层（Salt「2021 夏日留念」主题）。 */
    LIGHT(
        label = "浅色流光",
        desc = "深灰字 + 白色蒙层，封面被提亮成亮底，观感清爽",
        lyricColor = 0xFF282828.toInt(),
        overlayColors = listOf(0x95FFFFFF.toInt(), 0x2AFFFFFF.toInt()),
        overlayStrength = 0.30f,
    );

    /** 蒙层用哪种颜色压：深色主题压黑，浅色主题压白。 */
    val isDarkTheme: Boolean get() = this == DARK
}
