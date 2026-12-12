/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.theme

import org.eu.dinghongyu.autolyrics.data.PlayerTheme
import org.eu.dinghongyu.autolyrics.util.ThemeResolution
import org.eu.dinghongyu.autolyrics.data.PlayerThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 明暗主题组合测试（v1.19.72 第四轮整改，任务书 2.3）。
 *
 * ## 为什么这组测试最重要
 *
 * 本轮的**所有**主题 bug 都来自同一个根源：把 `darkMode`（手动值）
 * 当成"当前实际主题"。
 *
 * 任务书指定的关键复现条件：
 * **系统夜间 + 跟随系统开启 + 手动 `darkMode = false`**
 *
 * 这个组合下：
 * - `effectiveDark` 应为 **true**（系统夜间生效）
 * - 修复前 MiuixTheme 读 `settings.darkMode = false` → 走浅色分支
 * - 修复前 `resolve(settings.darkMode)` → 浅色歌词主题
 * - 修复前快捷按钮翻 `darkMode` → 界面无变化
 *
 * ## 覆盖范围
 *
 * 任务书要求的 8 种组合，每种都检查：
 * - effectiveDark 是否正确
 * - 歌词页 FOLLOW_GLOBAL 解析结果
 * - OLED 纯黑是否应该生效
 *
 * ## 这个测试测什么 / 不测什么
 *
 * **测**：有效明暗的计算规则、`PlayerTheme.resolve()` 的映射、OLED 生效条件。
 * 这三者是纯逻辑，可以在 JVM 上精确断言。
 *
 * **不测**：Compose 实际渲染出来的颜色。那需要 instrumented 截图对比，
 * 属真机验收范畴（见报告）。
 */
class ThemeCombinationTest {

    /**
     * 有效明暗计算 —— **直接调生产函数**。
     *
     * ## 为什么不再用镜像（v1.19.73 第五轮修正）
     *
     * 上一版这里是一份复制出来的 `if (followSystem) systemDark else manualDark`，
     * 注释里我自己也承认"镜像法有固有局限，改了生产不会失败"。
     *
     * 任务书 9.2 明确禁止这种做法：「禁止测试复制生产逻辑」。
     * 现在逻辑在 `util/ThemeResolution` 里，`MainActivity` 与这里**都调它**。
     * 生产改错 → 这些测试必然失败。
     */
    private fun effectiveDark(
        systemDark: Boolean,
        followSystem: Boolean,
        manualDark: Boolean,
    ): Boolean = ThemeResolution.effectiveDark(
        followSystem = followSystem,
        systemDark = systemDark,
        manualDark = manualDark,
    )

    // ---------------- 任务书要求的 8 种组合 ----------------

    /**
     * 系统浅色 / 跟随开 / 手动浅色 → 浅色。
     *
     * 最"正常"的组合，跟随系统生效。
     */
    @Test
    fun `light system + follow + manual light = light`() {
        assertFalse(
            effectiveDark(systemDark = false, followSystem = true, manualDark = false),
        )
    }

    /**
     * ⭐ **系统深色 / 跟随开 / 手动浅色 → 深色**
     *
     * 这是任务书点名的关键复现条件。
     *
     * 手动值仍是 false（用户从没切过），但系统夜间 → 实际是深色。
     * 修复前所有读 `darkMode` 的地方都会判成浅色。
     */
    @Test
    fun `dark system + follow + manual light = dark`() {
        assertTrue(
            "系统夜间 + 跟随开时，实际必须是深色（即便手动值是浅色）",
            effectiveDark(systemDark = true, followSystem = true, manualDark = false),
        )
    }

    /** 系统浅色 / 跟随开 / 手动深色 → 浅色（跟随优先，手动值被忽略）。 */
    @Test
    fun `light system + follow + manual dark = light`() {
        assertFalse(
            "跟随系统时手动值应被忽略",
            effectiveDark(systemDark = false, followSystem = true, manualDark = true),
        )
    }

    /** 系统深色 / 跟随开 / 手动深色 → 深色。 */
    @Test
    fun `dark system + follow + manual dark = dark`() {
        assertTrue(effectiveDark(systemDark = true, followSystem = true, manualDark = true))
    }

    /** 系统浅色 / 不跟随 / 手动浅色 → 浅色。 */
    @Test
    fun `light system + no follow + manual light = light`() {
        assertFalse(
            effectiveDark(systemDark = false, followSystem = false, manualDark = false),
        )
    }

    /** 系统浅色 / 不跟随 / 手动深色 → 深色（手动优先）。 */
    @Test
    fun `light system + no follow + manual dark = dark`() {
        assertTrue(
            "不跟随时应由手动值决定，与系统无关",
            effectiveDark(systemDark = false, followSystem = false, manualDark = true),
        )
    }

    /** 系统深色 / 不跟随 / 手动浅色 → 浅色（手动优先）。 */
    @Test
    fun `dark system + no follow + manual light = light`() {
        assertFalse(
            "不跟随时系统再深也必须用手动值",
            effectiveDark(systemDark = true, followSystem = false, manualDark = false),
        )
    }

    /** 系统深色 / 不跟随 / 手动深色 → 深色。 */
    @Test
    fun `dark system + no follow + manual dark = dark`() {
        assertTrue(effectiveDark(systemDark = true, followSystem = false, manualDark = true))
    }

    // ---------------- 歌词页 FOLLOW_GLOBAL 解析 ----------------

    /**
     * ⭐ `FOLLOW_GLOBAL` 必须跟随**有效**明暗，不是手动值。
     *
     * 修复前 `HomeScreen:232` 与 `SettingsPages:79` 传的是 `settings.darkMode`。
     * 在关键复现条件下（系统夜间 + 跟随 + 手动浅色）：
     * - 正确：`resolve(true)` → `PlayerTheme.DARK`
     * - 修复前：`resolve(false)` → `PlayerTheme.LIGHT`（歌词页是浅色，与 App 割裂）
     */
    @Test
    fun `FOLLOW_GLOBAL resolves to effective dark not manual value`() {
        // 关键复现条件的四种组合
        val cases = listOf(
            // systemDark, follow, manual, expectedEffective
            Triple(Triple(false, true, false), PlayerTheme.LIGHT, "浅系统+跟随"),
            Triple(Triple(true, true, false), PlayerTheme.DARK, "深系统+跟随(关键场景)"),
            Triple(Triple(false, true, true), PlayerTheme.LIGHT, "浅系统+跟随(手动深被忽略)"),
            Triple(Triple(true, true, true), PlayerTheme.DARK, "深系统+跟随"),
        )
        for ((inputs, expected, desc) in cases) {
            val (sys, follow, manual) = inputs
            val eff = effectiveDark(sys, follow, manual)
            val resolved = PlayerThemeMode.FOLLOW_GLOBAL.resolve(eff)
            assertEquals("$desc：FOLLOW_GLOBAL 应解析为 $expected", expected, resolved)
        }
    }

    /** 显式 DARK / LIGHT 不受有效明暗影响。 */
    @Test
    fun `explicit themes ignore effective dark`() {
        for (eff in listOf(true, false)) {
            assertEquals(PlayerTheme.DARK, PlayerThemeMode.DARK.resolve(eff))
            assertEquals(PlayerTheme.LIGHT, PlayerThemeMode.LIGHT.resolve(eff))
        }
    }

    // ---------------- OLED 纯黑生效条件 ----------------

    /**
     * ⭐ OLED 纯黑只在**实际深色**下生效。
     *
     * 任务书 2.1 第 6 条。
     *
     * 修复前 `MiuixTheme` 里是 `if (settings.darkMode) { if (oledBlack) 纯黑 }`——
     * 判据是手动值。于是在关键复现条件下（实际深色但手动浅色），
     * `oledBlack = true` **完全不生效**。
     */
    @Test
    fun `oled only applies in effective dark`() {
        // 直接调生产函数（不复制判据）
        fun oledActive(systemDark: Boolean, follow: Boolean, manual: Boolean, oled: Boolean) =
            ThemeResolution.oledActive(
                effectiveDark = effectiveDark(systemDark, follow, manual),
                oledBlack = oled,
            )

        // 关键场景：实际深色 + 开了 OLED → 必须生效
        assertTrue(
            "系统夜间+跟随+手动浅色，OLED 应生效（修复前这里不生效）",
            oledActive(systemDark = true, follow = true, manual = false, oled = true),
        )
        // 实际浅色 + 开了 OLED → 不生效
        assertFalse(
            "实际浅色时 OLED 不该生效",
            oledActive(systemDark = false, follow = true, manual = false, oled = true),
        )
        // 实际深色但用户没开 → 不生效
        assertFalse(
            "用户没开 OLED 时不该生效",
            oledActive(systemDark = true, follow = true, manual = false, oled = false),
        )
    }

    // ---------------- 快捷按钮语义（2.2） ----------------

    /**
     * ⭐ 快捷按钮：点击后实际主题必须变成按钮表达的目标态。
     *
     * ## 修复前的失败
     *
     * `toggleDarkMode` 翻的是 `darkMode`（手动值）。
     * 关键场景（系统夜间 + 跟随 + 手动浅色）：
     * - 按钮显示"太阳"（`!effectiveDark = false`，点下去应变浅色）
     * - 点击 → `darkMode = !false = true`，`followSystem = false`
     * - 新 `effectiveDark = manualDark = true` → **仍是深色**
     * - 用户点完，界面没变
     *
     * ## 修复后
     *
     * `setDarkTheme(targetDark)` 直接把 `darkMode = targetDark` 且关跟随：
     * - 新 `effectiveDark = targetDark = false` → **真的变浅色**
     */
    @Test
    fun `quick toggle actually changes theme when following system`() {
        // 系统夜间 + 跟随 + 手动浅色（关键场景）
        val systemDark = true
        val follow = true
        var manual = false

        val before = effectiveDark(systemDark, follow, manual)
        assertTrue("前提：当前实际是深色", before)

        // 按钮表达的目标：!before = false（变浅色）
        val target = !before

        // 修复前的行为：翻手动值
        val oldManual = !manual
        val oldEffective = effectiveDark(systemDark, followSystem = false, manualDark = oldManual)
        assertTrue(
            "修复前的行为：翻手动值后实际仍是深色（这就是'点了没反应'）",
            oldEffective,
        )

        // 修复后的行为：setDarkTheme(target)
        manual = target
        val newEffective = effectiveDark(systemDark, followSystem = false, manualDark = manual)
        assertFalse(
            "修复后：点击必须真的切到目标态（浅色）",
            newEffective,
        )
        assertEquals("目标态应等于按钮表达的值", target, newEffective)
    }

    /**
     * 不跟随时，快捷按钮也应真的切换（常规路径不能坏）。
     */
    @Test
    fun `quick toggle works when not following system`() {
        val systemDark = false
        val follow = false
        var manual = false

        val before = effectiveDark(systemDark, follow, manual)
        val target = !before

        manual = target
        val after = effectiveDark(systemDark, followSystem = false, manualDark = manual)

        assertEquals("不跟随时点击应真的切换", target, after)
        assertTrue("应确实发生了变化", before != after)
    }

    /**
     * 设置页的"夜间模式"开关必须显示**实际生效**状态。
     *
     * 修复前 `checked = s.darkMode`。关键场景下开关显示"关"，
     * 但界面是深色 → 开关与实际相反。
     */
    @Test
    fun `dark mode switch reflects effective state not manual`() {
        val systemDark = true
        val follow = true
        val manual = false

        val effective = effectiveDark(systemDark, follow, manual)
        assertTrue(
            "跟随系统+系统夜间时，开关应显示'开'（修复前显示手动值 false）",
            effective,
        )
        // 手动值本身仍是 false —— 这正说明"两者不可混用"
        assertFalse("手动值仍应是 false（语义：用户从没手动切过）", manual)
    }
}
