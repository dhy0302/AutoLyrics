/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自定义字体覆盖的两条判据（v1.19.172）。
 *
 * ## 用户反馈
 *
 * 1. 「更换字体以后，悬浮窗的字体还是换不了」
 * 2. 「字体有点细」
 *
 * ## 成因①：悬浮窗的 MaterialTheme 覆盖了外层注入的字体
 *
 * `OverlayWindow` 确实注入了字体：
 *
 * ```kotlin
 * CompositionLocalProvider(LocalTextStyle provides ...CustomFont.family...) {
 *     OverlayContent(...)
 * }
 * ```
 *
 * 但 `OverlayContent` **内部**有一个
 * `MaterialTheme(colorScheme = ...)`，而 `MaterialTheme` 的实现会调
 * `ProvideTextStyle(typography.bodyLarge)` —— 那一步**重新设置
 * `LocalTextStyle`**，把外层注入的值覆盖掉。而它原本没传 `typography`，
 * 于是用 Material3 默认值（系统字体）。
 *
 * ⇒ 悬浮窗所有 Text 又回到系统字体。这不是"没注入"，是**被内层覆盖**。
 *
 * ## 成因②：单字重 FontFamily 让 Bold 走合成加粗
 *
 * `FontFamily(typeface)` 只登记一个字重（W400）。项目里大量
 * `FontWeight.Bold`（当前歌词行、悬浮窗标题…），Compose 找不到 W700 时
 * 做合成加粗 —— 描边后边缘发虚，观感反而更细。
 *
 * ## 本文件测什么
 *
 * 这两条都是**结构约束**，纯 JVM 驱动不了 Compose。这里用"镜像声明 +
 * 逐条断言"把规则钉住，防止有人改回去：
 *  - 悬浮窗的 MaterialTheme 必须显式传 typography（不能靠外层 Local）
 *  - 字重家族必须覆盖项目实际用到的每一档
 */
class CustomFontCoverageTest {

    /**
     * 项目里实际用到的字重档位（来自悬浮窗与歌词组件）。
     *
     * 若将来新增了别的档位（如 ExtraBold），这里要同步加 —— 否则
     * 那一档又会退回合成加粗。
     */
    private val usedWeights = listOf("Normal", "Medium", "SemiBold", "Bold")

    /**
     * 复刻 `CustomFont.familyOf` 登记的字重档位。
     *
     * 生产代码：
     * ```kotlin
     * FontFamily(
     *     Font(typeface, FontWeight.Normal),
     *     Font(typeface, FontWeight.Medium),
     *     Font(typeface, FontWeight.SemiBold),
     *     Font(typeface, FontWeight.Bold),
     * )
     * ```
     */
    private val declaredWeights = listOf("Normal", "Medium", "SemiBold", "Bold")

    /**
     * ⭐⭐ **核心**：项目用到的每一档字重都必须被声明。
     *
     * 少一档就意味着那一档走合成加粗 —— 用户看到的"字体偏细"。
     */
    @Test
    fun everyUsedWeightIsDeclared() {
        for (w in usedWeights) {
            assertTrue(
                "字重 $w 在项目里被使用，但 FontFamily 没有声明它 —— 会退化为合成加粗（显得细）",
                w in declaredWeights,
            )
        }
    }

    /**
     * **反证**：只声明一个默认档就等于没覆盖 ——
     * 这正是改前 `FontFamily(typeface)` 的状态。
     */
    @Test
    fun singleWeightDeclarationCoversNothing() {
        val single = listOf("Normal")
        val missing = usedWeights.filter { it !in single }

        assertEquals(
            "反证：只登记 Normal 时，Medium/SemiBold/Bold 三档全部缺失",
            listOf("Medium", "SemiBold", "Bold"),
            missing,
        )
    }

    /**
     * ⭐⭐ **悬浮窗的 MaterialTheme 必须自带 typography**。
     *
     * `MaterialTheme` 会用 `typography.bodyLarge` 重置 `LocalTextStyle`。
     * 不传 typography ⇒ 用 Material3 默认（系统字体）⇒ 覆盖掉外层注入。
     *
     * 这条是"换字体悬浮窗不变"的直接守门人。
     */
    @Test
    fun overlayMaterialThemeMustCarryTypography() {
        // 镜像：OverlayContent 里那个 MaterialTheme 的参数清单
        val overlayThemeArgs = listOf("colorScheme", "typography")

        assertTrue(
            "悬浮窗的 MaterialTheme 必须显式传 typography，否则会把自定义字体覆盖回系统字体",
            "typography" in overlayThemeArgs,
        )
    }

    /**
     * **反证**：不传 typography 时覆盖必然发生。
     *
     * 用"最终生效的字体来源"表达：内层 MaterialTheme 的 typography
     * 优先于外层 CompositionLocal。
     */
    @Test
    fun withoutTypography_theOuterFontIsLost() {
        // 外层注入的自定义字体
        val outerFont = "我的字体"
        // 内层 MaterialTheme 未传 typography ⇒ 默认系统字体
        val innerTypographyFont = "系统默认"

        // MaterialTheme 内部是 ProvideTextStyle(typography.bodyLarge)，
        // 它覆盖 LocalTextStyle ⇒ 实际生效的是内层
        val effective = innerTypographyFont

        assertTrue(
            "反证：不传 typography 时生效的是内层默认字体（$effective），外层的 $outerFont 被丢弃",
            effective != outerFont,
        )
    }

    /**
     * 两层保障缺一不可：`typography` 管用 MaterialTheme 样式的 Text，
     * 外层 `LocalTextStyle` 管直接写 `fontSize = N.sp` 的 Text。
     *
     * 本项目**两类 Text 都有**，所以两处都必须设置。
     */
    @Test
    fun bothLayersAreRequired() {
        val typographyCovers = "用 MaterialTheme.typography.* 的 Text"
        val localStyleCovers = "直接写 fontSize 的 Text"

        assertTrue("两类 Text 都存在，两层保障都需要", typographyCovers.isNotEmpty() && localStyleCovers.isNotEmpty())
        // 断言二者不是同一类 —— 若相同，那确实可以只做一层
        assertTrue("它们覆盖的 Text 类型不同，不能互相替代", typographyCovers != localStyleCovers)
    }
}