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
import org.eu.dinghongyu.autolyrics.util.ContrastColor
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
     * ⭐⭐ v1.19.202：不透明版必须是**真的合成**，不是把 alpha 掰成 255。
     *
     * ## 这条测试原来写错了，而且错得很典型
     *
     * 修复前它叫 `solid and translucent share rgb for same background`，
     * 断言两者 RGB 相同（容差 1）。注释里还"证明"了一遍：
     *
     * ```
     * textColorFor 内部是 compositeOver(fg = t, alpha = t.alpha, bg = t.rgb)
     *   r = t.r × a + t.r × (1 − a) = t.r
     * 所以 RGB 恒等于半透明版的 RGB。
     * ```
     *
     * 那个式子是**对的** —— 但它证明的是「恒等」，而恒等恰恰是 bug：
     * 第三个参数是背景，传了 `t` 自己的 RGB，于是合成什么都不做，
     * 只是把 alpha 强制成 255。而 `t` 的 RGB 恒为纯黑或纯白，
     * 所以 `textColorFor` 永远返回 `#000000` / `#FFFFFF`，
     * 二分求出的最小 alpha 被整条丢弃。
     *
     * 实测过冲：纯白背景应返回 `#686868`（对比度 5.57），实际 `#000000`（21.00）；
     * 深蓝背景应返回 `#9DA2B7`（5.53），实际 `#FFFFFF`（13.94）。
     *
     * ## 现在断言什么
     *
     * 三条，都能**区分**修复前后：
     * 1. 不透明版与半透明版的 RGB **应当不同**（除极少数恰好重合的背景）
     * 2. 不透明版与背景的对比度仍达标（≥ ratio × 0.95，容忍整数截断与 float32）
     * 3. 不透明版是"介于前景与背景之间"的颜色 —— 不是纯黑纯白冲天
     *
     * 第 3 条是关键：它把「非空合成」这件事本身钉住，
     * 而不是只钉住某个具体色值（那样换个背景就失效）。
     */
    @Test
    fun `solid version is a real composite not just alpha=255`() {
        // 覆盖亮/中/暗三档，且都远离纯黑白边界（那两种情况下
        // 合成结果可能恰好接近纯色，无法区分实现）。
        val backgrounds = listOf(
            0xFFEFEFEF.toInt(),   // 亮
            0xFFB4A08C.toInt(),   // 中（米黄）
            0xFF3050A0.toInt(),   // 暗蓝
            0xFF141210.toInt(),   // 深色兜底
        )
        val ratio = 5.5

        for (bg in backgrounds) {
            val t = resolveTranslucentLyricColor(bg, isDarkTheme = true)
            val s = resolveSolidLyricColor(bg, isDarkTheme = true)
            val label = "bg=${bg.toUInt().toString(16)}"

            // 1) 必须真的不同 —— 修复前这里恒等
            val trgb = t and 0x00FFFFFF
            val srgb = s and 0x00FFFFFF
            assertNotEquals(
                "$label：不透明版不能等于半透明版的 RGB（恒等说明合成参数传错了）",
                trgb, srgb,
            )

            // 2) 对比度仍必须达标
            val bgArr = intArrayOf((bg shr 16) and 0xFF, (bg shr 8) and 0xFF, bg and 0xFF)
            val fgArr = intArrayOf((s shr 16) and 0xFF, (s shr 8) and 0xFF, s and 0xFF)
            val c = ContrastColor.contrastOf(fgArr, bgArr)
            assertTrue(
                "$label：合成后对比度应仍达标（实际 $c，要求 ≥ ${ratio * 0.95}）",
                c >= ratio * 0.95f,
            )

            // 3) 每个通道都应落在「前景值」与「背景值」之间 —— 真合成的特征
            for ((name, shift) in listOf("R" to 16, "G" to 8, "B" to 0)) {
                val fgC = (t shr shift) and 0xFF
                val bgC = (bg shr shift) and 0xFF
                val sC = (s shr shift) and 0xFF
                val lo = minOf(fgC, bgC)
                val hi = maxOf(fgC, bgC)
                assertTrue(
                    "$label 的 $name 通道 = $sC 不在 [$lo, $hi] 内 —— " +
                        "说明没和背景合成（前景 $fgC / 背景 $bgC）",
                    sC in lo..hi,
                )
            }
        }
    }

    /**
     * 亮背景 → 深字，暗背景 → 浅字（方向不能反）。
     *
     * 这是"实心 UI 可读"的最低要求：修复前返回纯黑白时方向也是对的
     * （纯黑对白底当然可读），所以这条**不**能区分修复前后 ——
     * 它防的是另一种错：某人把 compositeOver 的 fg/bg 参数彻底对调。
     * 与上面那条配合，两条一起才能覆盖两个方向。
     */
    @Test
    fun `solid color direction follows background luminance`() {
        fun luminance(c: Int): Double {
            fun lin(v: Int): Double {
                val x = v / 255.0
                return if (x <= 0.04045) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * lin((c shr 16) and 0xFF) +
                0.7152 * lin((c shr 8) and 0xFF) +
                0.0722 * lin(c and 0xFF)
        }
        val lightBg = 0xFFEFEFEF.toInt()
        val darkBg = 0xFF141210.toInt()

        val sLight = resolveSolidLyricColor(lightBg, isDarkTheme = false)
        val sDark = resolveSolidLyricColor(darkBg, isDarkTheme = true)

        // 亮底上的字必须比亮底**更暗**，暗底上的字必须比暗底**更亮**。
        assertTrue(
            "亮底上的字应比亮底更暗：字发光=${luminance(sLight)}，" +
                "亮底发光=${luminance(lightBg)}（字=${sLight.toUInt().toString(16)}）",
            luminance(sLight) < luminance(lightBg),
        )
        assertTrue(
            "暗底上的字应比暗底更亮：字发光=${luminance(sDark)}，" +
                "暗底发光=${luminance(darkBg)}（字=${sDark.toUInt().toString(16)}）",
            luminance(sDark) > luminance(darkBg),
        )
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

    // ==================== v1.20.1：色轮"确认初值"判据 ====================

    /**
     * ⭐⭐⭐ **点开色轮、不动、点确定，必须被识别为"没做选择"**。
     *
     * ## 这个 bug 的实际症状
     *
     * 用户报告「每首歌歌词颜色都一样」，设置里写着「已固定为 #605F5D」，
     * 但坚称从未手动改过颜色 —— **确实没改**，只是点开色轮看了一眼、
     * 点了确定。因为色轮的初值就是 `autoColor`，`onConfirm` 回传的
     * 就是它，旧实现当成"用户自选色"永久存下。
     *
     * `#605F5D` 正是浅色主题（背景 `#F2EFEA`）的 autoColor —— 与
     * 用户截图里的 RGB 96,95,93 完全吻合。
     */
    @Test
    fun `confirming the initial color is not a choice`() {
        // 浅色主题的代表背景 → autoColor
        val autoLight = AlbumTextColor.textColorFor(0xFFF2EFEA.toInt())
        // 深色主题
        val autoDark = AlbumTextColor.textColorFor(0xFF141210.toInt())

        for ((label, auto) in listOf("浅色" to autoLight, "深色" to autoDark)) {
            assertTrue(
                "$label 主题：回传 autoColor 本身时必须判为「恢复自动」",
                AlbumTextColor.isSameAsAutoColor(picked = auto, autoColor = auto),
            )
        }
    }

    /**
     * ⭐⭐ **透明度不该参与这个判断**。
     *
     * 色轮面板自带透明度滑条（默认 255，可拖到任意值）。
     * 用户没动颜色、只把透明度拖了一下再确定，语义上仍然是"没选颜色"。
     * 若比较时把 alpha 也算进去，那次确定又会被当成自选色钉死。
     */
    @Test
    fun `alpha does not affect the comparison`() {
        val auto = AlbumTextColor.textColorFor(0xFFF2EFEA.toInt())
        val rgb = auto and 0x00FFFFFF

        for (a in listOf(0x00, 0x40, 0x80, 0xFF)) {
            val picked = (a shl 24) or rgb
            assertTrue(
                "alpha=0x${a.toString(16)}：RGB 相同就该判为同一颜色",
                AlbumTextColor.isSameAsAutoColor(picked, auto),
            )
        }
    }

    /**
     * ⭐⭐ **真正的自选色不能被误判成自动色**。
     *
     * 这条防的是"判据写成恒真"（例如漏掉 `and 0x00FFFFFF` 之外的比较，
     * 或者误用 `==` 比整个 Int）。一个明显不同的颜色必须判 false，
     * 否则用户每次选色都会失效。
     */
    @Test
    fun `a genuinely different color is not mistaken for auto`() {
        val auto = AlbumTextColor.textColorFor(0xFFF2EFEA.toInt())
        // 换成明显不同的颜色（纯红 / 纯蓝 / 白 / 黑）
        for (picked in listOf(
            0xFFFF0000.toInt(),
            0xFF0000FF.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF000000.toInt(),
        )) {
            assertEquals(
                "picked=#${picked.toUInt().toString(16)} 与 auto 不同，不该判为自动",
                false,
                AlbumTextColor.isSameAsAutoColor(picked, auto),
            )
        }
    }

    /**
     * ⭐ **自动色自身在不同背景下确实不同** —— 这条保证上面几条不是
     * 在测一个恒定值。
     *
     * 如果 `textColorFor` 对所有背景返回同一个色，那么
     * "确认初值 = 恢复自动" 这条规则会把**任何**选择都判成自动，
     * 那些用例就会变成假绿。
     */
    @Test
    fun `auto color differs across backgrounds`() {
        val light = AlbumTextColor.textColorFor(0xFFF2EFEA.toInt())
        val dark = AlbumTextColor.textColorFor(0xFF141210.toInt())
        assertNotEquals(
            "亮底与暗底的 autoColor 必须不同（否则判据失去意义）",
            light,
            dark,
        )
        // ⚠️ `textColorFor` 返回的是**把基准色合成到背景之后**的不透明色，
        // 不是纯黑/纯白的基准色本身。亮底上得到的是深灰（如 #605F5D）、
        // 暗底上是浅灰（如 #8C8B8A）—— 这一点我第一版断言写错了
        // （以为 R 分量会是 0 或 255），被这条比较当场纠正。
        //
        // 所以判据只能用"亮底的字比暗底的字更深"，不能用分量等于某个值。
        fun luminance(c: Int): Double {
            fun lin(v: Int): Double {
                val x = v / 255.0
                return if (x <= 0.04045) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * lin((c shr 16) and 0xFF) +
                0.7152 * lin((c shr 8) and 0xFF) +
                0.0722 * lin(c and 0xFF)
        }
        assertTrue(
            "亮底上的字必须比暗底上的字更深" +
                "（亮=#${light.toUInt().toString(16)}, 暗=#${dark.toUInt().toString(16)}）",
            luminance(light) < luminance(dark),
        )
    }

    // ==================== v1.20.9：整行当前行对齐逐字已擦过的字 ====================

    /**
     * ⭐⭐ 整行当前行的等效 alpha 必须等于「dimColor 底层 + highlightColor 上层」
     * 的源-over 合成 alpha，且白天/夜间两套模式都成立。
     *
     * 逐字路径在 `LyricText` 里画两层同 RGB 半透明文字；整行原本只画一层
     * `highlightColor`，所以看起来偏淡。改前本函数若不存在（直接用 a），
     * 这条断言会立刻失败（a < a + a×0.45×(1−a)）。
     */
    @Test
    fun `active line alpha equals two-layer sung words composite`() {
        for (a in listOf(0f, 0.25f, 0.5f, 0.6f, 0.75f, 1f)) {
            val expected = a + (a * LYRIC_DIM_ALPHA) * (1f - a)
            assertEquals(
                "alpha=$a：应等于两层源-over 合成",
                expected,
                activeLineAlphaMatchingSungWords(a),
                0.00001f,
            )
            assertTrue(
                "alpha=$a：增强后不能比原 alpha 更淡",
                activeLineAlphaMatchingSungWords(a) >= a - 0.00001f,
            )
        }
        assertEquals(0f, activeLineAlphaMatchingSungWords(0f), 0.00001f)
        assertEquals(1f, activeLineAlphaMatchingSungWords(1f), 0.00001f)
    }

    /**
     * ⭐⭐⭐ 真实像素等价：把「单层增强色」和「双层叠加」都合成到同一背景上，
     * 白天（亮底黑字）与夜间（暗底白字）逐通道差必须 ≤2（仅整数取整误差）。
     *
     * 这条能区分"只把 alpha 设成 1"之类的错误修法：那种修法在暗底白字上
     * 会过亮、在亮底黑字上会过硬，与逐字已擦过的字并不等价。
     */
    @Test
    fun `active line matches sung words on both light and dark backgrounds`() {
        val cases = listOf(
            "夜间（暗棕）" to 0xFF5A4528.toInt(),
            "夜间（暗蓝）" to 0xFF173A5C.toInt(),
            "白天（亮米白）" to 0xFFF2EFEA.toInt(),
            "白天（亮灰）" to 0xFFD8DDE2.toInt(),
        )
        for ((label, bg) in cases) {
            val t = resolveTranslucentLyricColor(bg, isDarkTheme = label.startsWith("夜间"))
            val rgb = t and 0x00FFFFFF
            val hiA = (t ushr 24) and 0xFF
            val dimA = (hiA * LYRIC_DIM_ALPHA).toInt()
            val outA = (activeLineAlphaMatchingSungWords(hiA / 255f) * 255f).toInt()
            val bgArr = intArrayOf((bg shr 16) and 0xFF, (bg shr 8) and 0xFF, bg and 0xFF)

            // 逐字已擦过的字：底层 dimColor + 上层 highlightColor
            val under = ContrastColor.compositeOver(rgb, dimA, bgArr)
            val twoLayer = ContrastColor.compositeOver(
                rgb, hiA,
                intArrayOf((under shr 16) and 0xFF, (under shr 8) and 0xFF, under and 0xFF),
            )
            // 整行当前行：单层等效色
            val oneLayer = ContrastColor.compositeOver(rgb, outA, bgArr)

            for ((name, shift) in listOf("R" to 16, "G" to 8, "B" to 0)) {
                val a = (twoLayer shr shift) and 0xFF
                val b = (oneLayer shr shift) and 0xFF
                assertTrue(
                    "$label $name 通道不等价：双层=$a，单层增强=$b",
                    kotlin.math.abs(a - b) <= 2,
                )
            }
            assertTrue(
                "$label：整行增强后应比原来的单层 highlightColor 更浓（hi=$hiA, out=$outA）",
                outA > hiA,
            )
        }
    }
}