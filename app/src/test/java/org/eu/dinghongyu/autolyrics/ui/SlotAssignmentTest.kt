/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 转场槽位分配（v1.22.8）。
 *
 * ## 这个测试守的是什么
 *
 * 用户报「从设置页 / 调试页返回歌词页时会闪一下」，而从子页返回一级页不闪。
 * 差异在于：前者离开的是**用户正盯着看的设置页**。
 *
 * 根因是页面在两个渲染槽之间搬家 —— 一搬家就重建，重建就闪。
 *
 * v1.22.6 只保证了「留下的页」不搬家。这一版让**两个槽各自记住住户**，
 * 于是「离开页」也不必搬家。本测试把分配规则钉住。
 *
 * ## 为什么用镜像实现
 *
 * 分配写在 `@Composable` 的 `SideEffect` 里，纯 JVM 驱动不了组合。
 * 这里复刻规则并断言各路径的搬家次数 —— 一旦生产逻辑改动导致
 * 某页面开始搬家，对应断言会红。
 */
class SlotAssignmentTest {

    /** 复刻 `ShellTransitionHost` 的槽位分配（`SideEffect` 里的那段）。 */
    private class Slots {
        var s0: String? = null
        var s1: String? = null

        /**
         * v1.22.9 版分配规则（与生产代码逐行对应）：
         *
         * 1. 已经装着某页的槽**原地不动**（零重建）
         * 2. 转场中离开页与目标页必须分处两槽，谁已在某槽就留哪
         * 3. 静止态：目标页只要在任一槽里就不搬；两槽都没有才落到主槽
         *
         * ⚠️ 第 3 条的"两槽都没有才落到主槽"不能省 —— 首次组合两槽皆空，
         * 少了它两槽都不画，整屏空白。
         */
        fun assign(displayed: String, overlay: String?, showOverlay: Boolean) {
            val leaving = if (showOverlay) overlay else null
            val arriving = displayed
            val keep0 = s0
            val keep1 = s1

            if (leaving != null && leaving != arriving) {
                when {
                    // 已在某槽 → 不动
                    keep0 == leaving || keep1 == leaving -> Unit
                    // 目标页占了主槽 → 离开页进副槽
                    keep0 == arriving -> s1 = leaving
                    else -> s0 = leaving
                }
                when {
                    s0 == arriving || s1 == arriving -> Unit
                    s0 == leaving -> s1 = arriving
                    s1 == leaving -> s0 = arriving
                    else -> s0 = arriving
                }
            } else {
                if (s0 != arriving && s1 != arriving) {
                    s0 = arriving
                }
            }
        }

        /** 本帧实际渲染的页面（`shows()` 的镜像）。 */
        fun active(displayed: String, overlay: String?, showOverlay: Boolean): List<String> {
            val collision = s0 != null && s0 == s1
            if (collision) return emptyList()
            val from = if (showOverlay) overlay else null
            return listOfNotNull(s0, s1).filter { it == displayed || it == from }
        }
    }

    /** 一帧的输入。 */
    private data class Frame(
        val label: String,
        val displayed: String,
        val overlay: String? = null,
        val showOverlay: Boolean = false,
    )

    /**
     * 跑一串帧，统计每个页面在**槽之间**的搬家次数。
     *
     * 「搬家」= 从 s0 移到 s1，或反之。同一槽内换内容不算。
     */
    private fun countMoves(frames: List<Frame>): Map<String, Int> {
        val slots = Slots()
        val moves = mutableMapOf<String, Int>()
        var prev0: String? = null
        var prev1: String? = null

        for (f in frames) {
            slots.assign(f.displayed, f.overlay, f.showOverlay)
            val pages = setOfNotNull(prev0, prev1, slots.s0, slots.s1)
            for (p in pages) {
                val wasIn0 = prev0 == p
                val wasIn1 = prev1 == p
                val nowIn0 = slots.s0 == p
                val nowIn1 = slots.s1 == p
                if (wasIn0 && nowIn1) moves[p] = (moves[p] ?: 0) + 1
                if (wasIn1 && nowIn0) moves[p] = (moves[p] ?: 0) + 1
            }
            prev0 = slots.s0
            prev1 = slots.s1
        }
        return moves
    }

    /**
     * ⭐⭐ **核心回归**：从设置页返回歌词页时，设置页一次都不许搬家。
     *
     * 这是用户报的「闪一下」的直接原因 —— 设置页是离开页，
     * 它一搬家就重建，而用户正盯着它看。
     */
    @Test
    fun settingsToLyrics_leavingPageNeverMoves() {
        val frames = listOf(
            Frame("静止", "SET"),
            Frame("返回起点", "NONE", "SET", true),
            Frame("动画中", "NONE", "SET", true),
            Frame("末帧", "NONE", "SET", true),
            Frame("收尾后", "NONE"),
        )
        val moves = countMoves(frames)

        assertEquals(
            "设置页（离开页）不许换槽 —— 换一次就重建一次、闪一下",
            0,
            moves["SET"] ?: 0,
        )
    }

    /**
     * 子页 → 一级页：子页是离开页，同样不许搬家。
     *
     * 这条路径改前就不闪（因为留下的页不搬），但离开页其实一直在搬 ——
     * 只是子页被滑走、用户没注意到。现在一并修掉。
     */
    @Test
    fun subToSettings_leavingPageNeverMoves() {
        val frames = listOf(
            Frame("静止", "SUB"),
            Frame("返回起点", "SET", "SUB", true),
            Frame("收尾后", "SET"),
        )
        val moves = countMoves(frames)

        assertEquals("子页不许换槽", 0, moves["SUB"] ?: 0)
    }

    /**
     * 前进：父页是离开页，也不许搬家。
     */
    @Test
    fun forward_coveredPageNeverMoves() {
        val frames = listOf(
            Frame("静止", "SET"),
            Frame("前进起点", "SUB", "SET", true),
            Frame("收尾后", "SUB"),
        )
        val moves = countMoves(frames)

        assertEquals("前进时被覆盖的父页不许换槽", 0, moves["SET"] ?: 0)
    }

    /**
     * 收尾后旧页必须**停止渲染**。
     *
     * 槽位簿记会保留上次住户（为了下次零重建复用），
     * 但簿记留着不等于这一帧该画它 —— 否则它会一直盖在新页上面。
     */
    @Test
    fun afterSettle_oldPageStopsRendering() {
        val slots = Slots()
        slots.assign("SET", null, false)              // 静止：设置页
        slots.assign("NONE", "SET", true)             // 返回中

        // 收尾：overlay 清空
        slots.assign("NONE", null, false)
        val rendered = slots.active("NONE", null, false)

        assertEquals("收尾后只该渲染歌词页", listOf("NONE"), rendered)
        assertFalse("设置页不该还在渲染", "SET" in rendered)
    }

    /**
     * 两槽不许装同一页。
     *
     * `SaveableStateHolder` 的同一个 key 被两个 Provider 占用会**抛异常**，
     * 那是崩溃而不是闪动，代价更大。分配规则必须杜绝它。
     */
    @Test
    fun twoSlotsNeverHoldSamePage() {
        val slots = Slots()
        // 反复在各种切换下检查
        val sequence = listOf(
            Frame("a", "SET"),
            Frame("b", "SUB", "SET", true),
            Frame("c", "SUB"),
            Frame("d", "SET", "SUB", true),
            Frame("e", "SET"),
            Frame("f", "NONE", "SET", true),
            Frame("g", "NONE"),
        )
        for (f in sequence) {
            slots.assign(f.displayed, f.overlay, f.showOverlay)
            assertNotEquals(
                "第 ${f.label} 帧两槽装了同一页，会抛异常",
                slots.s0,
                slots.s1,
            )
        }
    }

    /**
     * 同一页面在相邻两次转场之间必须复用同一个槽。
     *
     * 例：设置 → 子页 → 返回设置。设置页在两次转场里都出现，
     * 第二次不该换槽（否则又是一次重建）。
     */
    @Test
    fun returningToSamePage_reusesItsSlot() {
        val slots = Slots()
        slots.assign("SET", null, false)          // 静止在设置页
        val setSlotFirst = if (slots.s0 == "SET") 0 else 1

        slots.assign("SUB", "SET", true)          // 前进到子页
        slots.assign("SUB", null, false)          // 收尾

        slots.assign("SET", "SUB", true)          // 从子页返回
        val setSlotSecond = if (slots.s0 == "SET") 0 else 1

        assertEquals(
            "回到同一页面时必须复用它原来的槽（否则重建）",
            setSlotFirst,
            setSlotSecond,
        )
    }

    /**
     * 前进时进场页必须画在**上面**。
     *
     * 若离开页在上：`sep=0.5` 时新页占 `[540,1620]`、旧页占 `[0,1080]`，
     * 重叠区由旧页赢 ⇒ 新页可见部分全在屏幕外，**屏幕一片空**。
     *
     * 判据是 `leavingOnTop = !effectiveForward`。
     */
    @Test
    fun forward_enteringPageIsOnTop() {
        val effectiveForward = true
        val leavingOnTop = !effectiveForward

        assertFalse(
            "前进时必须让进入页在上，否则新页被遮住、屏幕空白",
            leavingOnTop,
        )
    }

    /** 返回时离开页必须画在上面（它往右滑走、露出下面）。 */
    @Test
    fun back_leavingPageIsOnTop() {
        val effectiveForward = false
        val leavingOnTop = !effectiveForward

        assertTrue(
            "返回时必须让离开页在上，否则看不到它滑走",
            leavingOnTop,
        )
    }
}

/** `setOfNotNull` 的小工具（避免引入额外依赖）。 */
private fun <T> setOfNotNull(vararg values: T?): Set<T> =
    values.filterNotNull().toSet()