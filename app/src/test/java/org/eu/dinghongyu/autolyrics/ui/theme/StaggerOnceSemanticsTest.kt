/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 错峰入场的「每进程一次」语义（v1.22.6）。
 *
 * ## 这个测试守的是什么
 *
 * 用户报「从设置子页返回时，设置页的字重新刷新」——
 * 页面目录行的错峰入场被重复播放。前两版分别用 `remember` 和
 * `rememberSaveable` 都没修好，因为真正的原因不是"状态没保存"，
 * 而是**跨渲染位置时，状态的读取早于写回**。
 *
 * 现在的实现不再依赖任何 Compose 状态恢复机制，而是问一个与组合树
 * 无关的集合：这一行播过没有。本测试就验证这个判断语义。
 *
 * ## 为什么测这个而不是测 staggerIn 本身
 *
 * `staggerIn` 是 `@Composable`，需要组合环境；纯 JVM 驱动不了。
 * 但它的正确性完全取决于"播放记录的判定规则"，那部分是纯逻辑。
 */
class StaggerOnceSemanticsTest {

    /**
     * 模拟 `StaggerPlayed` 的判定：初值直接来自记录。
     *
     * 复刻生产代码的两行：
     * ```
     * var shown by remember(k) { mutableStateOf(contains(k)) }
     * LaunchedEffect(k) { if (shown) return; mark(k); delay(...); shown = true }
     * ```
     */
    private class Fake(
        private val played: MutableSet<String>,
    ) {
        /** 返回这一行是否"一出现就应该是显示状态"。 */
        fun initialShown(key: String): Boolean = key in played

        /** 首次组合时排不排队（即要不要播动画）。 */
        fun shouldPlay(key: String): Boolean = key !in played

        /** 排队（生产代码在 delay 之前调用）。 */
        fun mark(key: String) {
            played.add(key)
        }
    }

    /**
     * ⭐ **核心回归**：第二次出现时必须直接显示，不再播动画。
     *
     * 这就是"字刷新"的修复点。若这里返回 true（还要播），
     * 用户就会看到目录行从淡到实、从下往上浮一遍。
     */
    @Test
    fun secondAppearance_doesNotReplay() {
        val played = mutableSetOf<String>()
        val sut = Fake(played)
        val key = "stagger:THEME:0"

        // 第一次进入设置页
        assertTrue("首次出现应排队播放", sut.shouldPlay(key))
        assertFalse("首次出现不应一开始就显示", sut.initialShown(key))
        sut.mark(key)

        // 返回后再次出现（页面被重建 / 换渲染位置）
        assertFalse(
            "第二次出现不能再播 —— 否则就是用户报的「字刷新」",
            sut.shouldPlay(key),
        )
        assertTrue(
            "第二次出现必须直接是显示状态",
            sut.initialShown(key),
        )
    }

    /**
     * 延迟期间被打断（页面被销毁重建）也不能重播。
     *
     * 生产代码在 `delay` **之前**调用 `mark`，正是为了这个场景：
     * 否则新实例查记录还是"没播过"，会重新排队、延迟被重置，
     * 表现为"字迟迟不出现"。
     */
    @Test
    fun interruptedDuringDelay_doesNotRequeue() {
        val played = mutableSetOf<String>()
        val sut = Fake(played)
        val key = "stagger:DISPLAY:2"

        assertTrue("首次应排队", sut.shouldPlay(key))
        sut.mark(key)
        // 此刻还没有真正播放（delay 中），但账已记

        // 页面被重建
        assertFalse(
            "延迟期间被打断后，新实例不应再排队（否则延迟被重置）",
            sut.shouldPlay(key),
        )
        assertTrue(
            "且应直接显示，避免永远停在 alpha=0",
            sut.initialShown(key),
        )
    }

    /**
     * 不同行互不影响。
     *
     * 若 key 设计有误（例如只用了 index），换页面时
     * 「第 0 行」的记录会串到另一个页面的第 0 行。
     */
    @Test
    fun differentRowsAreIndependent() {
        val played = mutableSetOf<String>()
        val sut = Fake(played)

        val theme = "stagger:THEME:0"
        val display = "stagger:DISPLAY:0"

        sut.mark(theme)

        assertFalse("THEME 已播，不该再播", sut.shouldPlay(theme))
        assertTrue(
            "DISPLAY 是另一行，必须仍能播放",
            sut.shouldPlay(display),
        )
    }

    /**
     * 同一行在不同页面位置算不同条目。
     *
     * 生产代码用 `rowKey` + `index` 组合，不同页面的枚举名不同，
     * 所以不会互相污染。
     */
    @Test
    fun sameIndexDifferentPage_isDifferentEntry() {
        val played = mutableSetOf<String>()
        val sut = Fake(played)

        sut.mark("stagger:THEME:0")

        assertFalse(
            "同 index 但不同页面的行不应被误认为已播",
            "stagger:TYPE_LANGUAGE:0" in played,
        )
        assertTrue(
            "另一个页面的第 0 行应可独立播放",
            sut.shouldPlay("stagger:TYPE_LANGUAGE:0"),
        )
    }

    /**
     * `rowKey` 不能用可翻译的文案 —— 切语言后会重播。
     *
     * 这条是给未来的提醒：生产代码的 `NavigationRow.staggerKey`
     * 默认值是 `title`，调用方（`SettingsScreen`）显式传了
     * `page.name`。若有人"简化"回去，这条会说明代价。
     */
    @Test
    fun stableKey_survivesLanguageChange() {
        val played = mutableSetOf<String>()

        // 用枚举名：切语言后仍是同一个 key
        val beforeLanguage = "stagger:" + FakePage.THEME.name + ":0"
        val afterLanguage = "stagger:" + FakePage.THEME.name + ":0"
        assertTrue(
            "枚举名不随语言变化，切语言后应命中同一条记录",
            beforeLanguage == afterLanguage,
        )

        played.add(beforeLanguage)
        assertFalse(
            "切语言后不应重播",
            afterLanguage !in played,
        )

        // 反例：若用文案
        val titleZh = "stagger:主题:0"
        val titleEn = "stagger:Theme:0"
        assertFalse(
            "前提：文案会变，若用它做 key 就会重播",
            titleZh == titleEn,
        )
    }

    private enum class FakePage { THEME }
}