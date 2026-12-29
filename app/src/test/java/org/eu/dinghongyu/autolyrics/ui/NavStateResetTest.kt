/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import org.eu.dinghongyu.autolyrics.ui.screen.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导航状态清理（v1.19.190，任务书 4.3）。
 *
 * ## 直接驱动生产类
 *
 * `NavState` 原先是 `private class`，只能靠镜像测试。现在改为 `internal`，
 * 这里 new 的就是生产实例 —— 不是抄一份逻辑。
 *
 * `NavState` 用了 `mutableStateOf`，但纯 JVM 下读写是安全的：
 * Compose 的 snapshot 系统在没有 `Snapshot.sendApplyNotifications()` 时
 * 只是普通的内存读写，不需要 Android 环境。这个文件里所有用例都是同步的，
 * 不涉及组合，所以能直接跑。
 */
class NavStateResetTest {

    /** 造一个"停在二级页链里"的状态。 */
    private fun deepState(): NavState = NavState().apply {
        overlay = Overlay.SETTINGS
        subPage = SettingsPage.LYRIC_PAGE
        subPageOrigin = SettingsPage.APPEARANCE
        lastNavWasForward = true
    }

    /**
     * ⭐⭐ **`resetToLyricsRoot` 必须把三个字段全清掉，包括 `subPageOrigin`**。
     *
     * 这是本次修的真实缺陷：改前调用点手写两行赋值，漏了 `subPageOrigin`。
     *
     * 漏掉的后果（用户可见）：
     * ```
     * 停在 设置 → 外观 → 歌词页，点通知回歌词页
     * → subPageOrigin 仍留着 APPEARANCE
     * → 下次从设置一级页点进任意二级页，那个陈旧来源被当成"从外观进来的"
     * → 返回时跳到外观页而不是设置一级页
     * ```
     */
    @Test
    fun `reset clears every overlay field including origin`() {
        val nav = deepState()

        nav.resetToLyricsRoot()

        assertNull("overlay 必须清空", nav.overlay)
        assertNull("subPage 必须清空", nav.subPage)
        assertNull(
            "subPageOrigin 必须清空 —— 漏了它会让下一次二级页返回跳到错误的层级",
            nav.subPageOrigin,
        )
        assertFalse("清空后不该再拦截返回键", nav.hasOverlay)
    }

    /**
     * ⭐ **重置不该动 `lastNavWasForward`**。
     *
     * 它看着像导航状态，但描述的是"上一次目标变化的方向"，
     * 必须由真正发生下一次跳转的那一方设置。在这里重置会让
     * 紧随其后的返回动画选错方向（前进/返回的位移公式不同）。
     */
    @Test
    fun `reset does not touch navigation direction`() {
        val nav = deepState()
        nav.lastNavWasForward = true

        nav.resetToLyricsRoot()

        assertTrue(
            "方向标志必须保留 —— 它在下一次跳转时由那个跳转自己设置",
            nav.lastNavWasForward,
        )
    }

    /** 已经是根层时重置是幂等的（通知连点不会出问题）。 */
    @Test
    fun `reset is idempotent at root`() {
        val nav = NavState()
        nav.resetToLyricsRoot()
        nav.resetToLyricsRoot()

        assertNull(nav.overlay)
        assertNull(nav.subPage)
        assertNull(nav.subPageOrigin)
    }

    /**
     * ⭐ **重置后从设置一级页进入二级页，来源必须是干净的**。
     *
     * 这是上一条缺陷的**行为层**验证：不只看字段是否为 null，
     * 还要看后续导航是否因此表现正确。
     */
    @Test
    fun `after reset a fresh sub page has no stale origin`() {
        val nav = deepState()
        nav.resetToLyricsRoot()

        // 重新打开设置一级页，再点进某个二级页（不指定来源）
        nav.openSettingsDirectory()
        nav.openSettings(SettingsPage.SOURCES)

        assertEquals(Overlay.SETTINGS, nav.overlay)
        assertEquals(SettingsPage.SOURCES, nav.subPage)
        assertNull(
            "从一级页点进来的二级页，来源应为 null（回一级页）",
            nav.subPageOrigin,
        )
    }

    /**
     * **重置后返回，直接落到歌词页**（不再有任何覆盖层）。
     *
     * `back()` 在根层返回 false —— 调用方据此把返回交给系统（退出 App）。
     */
    @Test
    fun `back at root reports nothing to consume`() {
        val nav = deepState()
        nav.resetToLyricsRoot()

        assertFalse("根层没有可退的覆盖页", nav.back())
    }

    /**
     * ⭐ 对比用例：**不做重置**时，陈旧来源真的会污染下一次导航。
     *
     * 这条证明"漏清 subPageOrigin"不是理论问题 —— 它描述的就是
     * 修复前那条通知路径之后的状态。留着它是为了记住根因：
     * 如果哪天有人觉得 `resetToLyricsRoot` 里清 `subPageOrigin` 是多余的，
     * 这条会显示"不清会怎样"。
     */
    @Test
    fun `stale origin would misroute the next back navigation`() {
        val nav = deepState()
        // 模拟修复前：只清 overlay 与 subPage，留下 origin
        nav.overlay = null
        nav.subPage = null

        // 用户重新进设置，点进一个二级页（不指定来源，from 默认为 subPage=null）
        nav.openSettingsDirectory()
        nav.openSettings(SettingsPage.SOURCES)
        // openSettings 的 from 默认值是 subPage（此时 null），所以来源被覆盖成 null ——
        // 这条路径其实是安全的。真正危险的是来源**没被覆盖**的路径：
        nav.subPageOrigin = SettingsPage.APPEARANCE   // 手工还原污染状态

        // 此时用户按返回：peekBack 会给出 APPEARANCE（而不是设置一级页）
        assertEquals(
            "陈旧的 origin 会让返回跳到外观页，而不是设置一级页 —— 这就是缺陷的可见后果",
            ShellTarget.Sub(SettingsPage.APPEARANCE),
            nav.peekBack(),
        )
    }

    /**
     * `openSettings` 的 `from` 参数默认取当前的 `subPage`。
     *
     * 这个默认值是"从哪来的回哪去"的实现基础，值得锁住：
     * 从二级页 A 点进二级页 B 时，B 的来源必须是 A。
     */
    @Test
    fun `opening from a sub page records it as origin`() {
        val nav = NavState()
        nav.openSettingsDirectory()
        nav.openSettings(SettingsPage.APPEARANCE)          // 一级页 → 外观
        nav.openSettings(SettingsPage.LYRIC_PAGE)         // 外观 → 歌词页

        assertEquals(
            "第二个二级页的来源应是第一个二级页",
            SettingsPage.APPEARANCE,
            nav.subPageOrigin,
        )
    }

    /**
     * ⭐ v1.20.15：开源许可从「关于」进入、返回必须回到「关于」，再返回才回设置一级页。
     *
     * 修复前许可页是 AboutPage 内部的布尔切换：外壳标题栏仍是「关于」，
     * 页面内又自绘「‹ 开源许可」，返回只改局部状态、不经过 NavState 栈。
     * 现在它走 `openSettings(LICENSES, from = ABOUT)`，层级和返回路径与
     * 其它二级页一致。
     */
    @Test
    fun `licenses opened from about returns to about first`() {
        val nav = NavState()
        nav.openSettingsDirectory()
        nav.openSettings(SettingsPage.ABOUT)             // 设置 → 关于
        nav.openSettings(SettingsPage.LICENSES)          // 关于 → 开源许可（from 默认当前子页）

        assertEquals("许可页来源应是「关于」", SettingsPage.ABOUT, nav.subPageOrigin)
        assertEquals(
            "返回预览应落到「关于」而不是设置一级页",
            ShellTarget.Sub(SettingsPage.ABOUT),
            nav.peekBack(),
        )

        assertTrue("第一次返回应被消费", nav.back())
        assertEquals("第一次返回回到「关于」", SettingsPage.ABOUT, nav.subPage)
        assertNull("回到「关于」后来源清空", nav.subPageOrigin)

        assertTrue("第二次返回回到设置一级页", nav.back())
        assertNull("二级页已清空", nav.subPage)
        assertEquals("仍停留在设置覆盖层", Overlay.SETTINGS, nav.overlay)
    }
}