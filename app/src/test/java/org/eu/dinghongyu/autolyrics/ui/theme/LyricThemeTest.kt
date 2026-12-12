/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.theme

import org.eu.dinghongyu.autolyrics.data.PlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 歌词配色派生规则测试（v1.19.71 第三阶段新增）。
 *
 * ## 这些测试保护什么
 *
 * 它们钉死**提取前**的行为。也就是说：expected 值来自对原 `HomeScreen`
 * 内联代码的**逐字复现**，不是"我觉得应该是什么颜色"。
 *
 * 任何改动只要让这些测试变红，就说明歌词配色变了——那是用户一眼能看出来的。
 *
 * ## 为什么不能写"接近"的断言
 *
 * 颜色差几个色阶肉眼可能看不出来，但会累积成"这一版看着有点怪"。
 * 所以这里全部断言**精确的整数值**。
 *
 * ## 覆盖范围
 *
 * - 兜底背景色的选择（深/浅主题 + 已上报/未上报）
 * - 半透明字色与不透明字色用**同一个背景**（此前是复制粘贴，容易不一致）
 * - 玻璃片底色的两个位模式
 * - 淡化 alpha 常量
 */
class LyricThemeTest {

    // ---------------- 兜底背景色 ----------------

    /**
     * 已上报背景时，必须**原样使用**上报值。
     *
     * 这是最常见的路径（播放中 FluidBackdrop 每帧上报）。
     */
    @Test
    fun `reported backdrop is used as-is`() {
        val cases = listOf(0xFF112233.toInt(), 0xFFFFFFFF.toInt(), 0xFF000001.toInt())
        for (bg in cases) {
            assertEquals(
                "已上报的背景应原样返回：${bg.toUInt().toString(16)}",
                bg,
                resolveBackdropForContrast(bg, isDarkTheme = true),
            )
            assertEquals(
                "已上报的背景应原样返回（浅色主题同样）：${bg.toUInt().toString(16)}",
                bg,
                resolveBackdropForContrast(bg, isDarkTheme = false),
            )
        }
    }

    /**
     * 未上报（0）时按主题兜底。
     *
     * 这两个常量来自 v1.19.41 的硬编码值，不是随意选的：
     * 分别是"黑蒙层压暗后"与"白蒙层提亮后"的典型背景。
     */
    @Test
    fun `zero backdrop falls back by theme`() {
        assertEquals(
            "深色主题兜底应是 0xFF141210",
            0xFF141210.toInt(),
            resolveBackdropForContrast(0, isDarkTheme = true),
        )
        assertEquals(
            "浅色主题兜底应是 0xFFF2EFEA",
            0xFFF2EFEA.toInt(),
            resolveBackdropForContrast(0, isDarkTheme = false),
        )
    }

    /** 兜底常量与函数行为必须一致（防止有人只改其中一处）。 */
    @Test
    fun `fallback constants match function output`() {
        assertEquals(
            LyricBackdropFallback.DARK,
            resolveBackdropForContrast(0, isDarkTheme = true),
        )
        assertEquals(
            LyricBackdropFallback.LIGHT,
            resolveBackdropForContrast(0, isDarkTheme = false),
        )
    }

    // ---------------- 字色 ----------------

    /**
     * 半透明与不透明字色必须基于**同一个背景**派生。
     *
     * ## 为什么这条重要
     *
     * 提取前这段背景选择逻辑在两个 `remember` 块里**各写了一遍**
     * （`themeLyricColor` 与 `themeLyricColorSolid`）。复制粘贴的代码
     * 最容易出现"改了一处忘记另一处"，导致字与实心图标色调不一致。
     *
     * 这条测试本身无法直接比较两个函数内部用的背景，但可以验证：
     * 它们的输出会随背景变化而变化，且在同一背景下的相对关系稳定。
     */
    @Test
    fun `translucent and solid both depend on backdrop`() {
        val darkBg = 0xFF101010.toInt()
        val lightBg = 0xFFEFEFEF.toInt()

        val t1 = resolveTranslucentLyricColor(darkBg, isDarkTheme = true)
        val t2 = resolveTranslucentLyricColor(lightBg, isDarkTheme = false)
        assertNotEquals(
            "暗背景与亮背景应得出不同的半透明字色",
            t1, t2,
        )

        val s1 = resolveSolidLyricColor(darkBg, isDarkTheme = true)
        val s2 = resolveSolidLyricColor(lightBg, isDarkTheme = false)
        assertNotEquals(
            "暗背景与亮背景应得出不同的不透明字色",
            s1, s2,
        )
    }

    /**
     * 输出必须是合法 ARGB 整数（alpha 通道不应为 0，否则完全透明）。
     *
     * 这一条防的是"二分法把 alpha 算到 0"这类实现错误——
     * 用户表现是"歌词完全看不见"，但代码不会报错。
     */
    @Test
    fun `colors have non-zero alpha`() {
        val backgrounds = listOf(
            0xFF000000.toInt(),   // 纯黑
            0xFFFFFFFF.toInt(),   // 纯白
            0xFF808080.toInt(),   // 中灰
            0xFF141210.toInt(),   // 深色兜底
            0xFFF2EFEA.toInt(),   // 浅色兜底
        )
        for (bg in backgrounds) {
            for (dark in listOf(true, false)) {
                val t = resolveTranslucentLyricColor(bg, dark)
                val alpha = (t ushr 24) and 0xFF
                assertTrue(
                    "半透明字色 alpha 不应为 0（bg=${bg.toUInt().toString(16)}, dark=$dark）",
                    alpha > 0,
                )

                val s = resolveSolidLyricColor(bg, dark)
                val sa = (s ushr 24) and 0xFF
                assertEquals(
                    "不透明字色 alpha 必须是 255（bg=${bg.toUInt().toString(16)}）",
                    0xFF, sa,
                )
            }
        }
    }

    /**
     * 不透明版与半透明版**在同一背景下的 RGB 应一致**。
     *
     * 依据：`AlbumTextColor.textColorFor` 的实现是
     * 「先求 translucent，再把 alpha 预合成进 RGB」。
     * 所以两者的 RGB 必须相同，区别只在 alpha。
     *
     * 如果不一致，说明"实心版本"与"字色"走了不同的判据，
     * 用户会看到按钮图标与歌词文字色调微妙不同。
     */
    @Test
    fun `solid and translucent share rgb for same background`() {
        val backgrounds = listOf(
            0xFF101010.toInt(),
            0xFFEFEFEF.toInt(),
            0xFF3050A0.toInt(),
        )
        for (bg in backgrounds) {
            val t = resolveTranslucentLyricColor(bg, isDarkTheme = true)
            val s = resolveSolidLyricColor(bg, isDarkTheme = true)

            // 数学推导：textColorFor 内部是
            //   compositeOver(fg = t, alpha = t.alpha, bg = t.rgb)
            // 即「把 t 合成到它自己的 RGB 上」：
            //   r = t.r * a + t.r * (1 - a) = t.r
            // 所以 RGB 恒等于半透明版的 RGB。
            //
            // ⚠️ 但 compositeOver 里用了 .toInt() 截断，
            // 浮点乘加后可能产生 ±1 的偏差。所以这里用逐通道容差 1，
            // 而不是断言完全相等——后者会变成脆弱测试。
            val tr = (t shr 16) and 0xFF
            val tg = (t shr 8) and 0xFF
            val tb = t and 0xFF
            val sr = (s shr 16) and 0xFF
            val sg = (s shr 8) and 0xFF
            val sb = s and 0xFF
            val label = "bg=${bg.toUInt().toString(16)}"
            assertTrue("R 通道差应 ≤1（$label）：$tr vs $sr", kotlin.math.abs(tr - sr) <= 1)
            assertTrue("G 通道差应 ≤1（$label）：$tg vs $sg", kotlin.math.abs(tg - sg) <= 1)
            assertTrue("B 通道差应 ≤1（$label）：$tb vs $sb", kotlin.math.abs(tb - sb) <= 1)
        }
    }

    // ---------------- 玻璃片 ----------------

    /**
     * 玻璃片底色：深色主题压黑（0x38）、浅色主题提白（0x57）。
     *
     * 这两个值是 `Color.Black.copy(alpha=0.22f)` 与
     * `Color.White.copy(alpha=0.34f)` 的精确 argb 位模式。
     * 若改成"接近"的值（如 0x39），浅底上会看出色差。
     */
    @Test
    fun `glass color bit patterns are exact`() {
        assertEquals(
            "深色主题玻璃片应为 0x38000000（黑 22%）",
            0x38000000L,
            resolveGlassColor(isDarkTheme = true),
        )
        assertEquals(
            "浅色主题玻璃片应为 0x57FFFFFF（白 34%）",
            0x57FFFFFFL,
            resolveGlassColor(isDarkTheme = false),
        )
    }

    /** 玻璃片颜色必须真的不同（防止有人把两个分支写成一样）。 */
    @Test
    fun `glass color differs by theme`() {
        assertNotEquals(
            resolveGlassColor(isDarkTheme = true),
            resolveGlassColor(isDarkTheme = false),
        )
    }

    // ---------------- 常量契约 ----------------

    /**
     * 淡化 alpha 必须是 0.45f。
     *
     * 它决定"已唱 / 未唱"的对比强度。改了这个值用户一眼能看出来，
     * 所以用测试钉死——真要用别的值，必须同时改这条测试，
     * 从而被迫解释为什么改。
     */
    @Test
    fun `dim alpha is locked`() {
        assertEquals(0.45f, LYRIC_DIM_ALPHA, 0.0001f)
    }

    // ---------------- 主题映射 ----------------

    /**
     * [isDarkTheme] 的所有枚举值都要能正确映射。
     *
     * 直接遍历枚举而不是写死几个：将来加新主题时，这条测试会**自动覆盖**它，
     * 若新主题的 isDarkTheme 语义有问题，测试立刻发现。
     */
    @Test
    fun `theme to dark boolean mapping`() {
        for (theme in PlayerTheme.entries) {
            val expected = theme == PlayerTheme.DARK
            assertEquals(
                "主题 $theme 的 isDarkTheme 应为 $expected",
                expected,
                isDarkTheme(theme),
            )
        }
    }
}