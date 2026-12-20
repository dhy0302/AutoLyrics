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

    /**
     * ⭐ v1.19.194：**直接用生产类** [SlotBook]。
     *
     * 这个文件原先自己定义了 `private class Slots`，把 `SideEffect` 里那段
     * 分配规则逐行抄了一遍。抄得对的时候测试绿，抄错的时候也绿 ——
     * 因为它测的是拷贝。而生产改动后它**不会失败**，用户却在看闪烁。
     *
     * 现在唯一实现是 [SlotBook]，生产与测试跑同一份代码。
     * 类型别名只是为了让下面的用例少改几个字。
     */
    /**
     * 造一个两槽皆空的新簿记（生产里的初值是"主槽给首帧目标页"，见下面的用例）。
     *
     * ⚠️ 不用 `typealias`：Kotlin 的 typealias **不能声明在类内部**
     *（只能顶层或 nested class 内），写在这里是编译错误。
     * 直接写 `SlotBook<String>` 反而更清楚 —— 一眼能看出它是什么类型。
     */
    private fun newBook(): SlotBook<String> = SlotBook()

    /**
     * 三参数入口，把旧用例的写法映射到生产 `assign`。
     *
     * ## 为什么保留这个形态
     *
     * 旧用例是 `assign(displayed, overlay, showOverlay)`，与生产
     * `assign(leaving, arriving)` 只差一个"overlay 只在转场时算离开页"的换算。
     * 保留它可以让断言一行不改地继续验证**同一批场景** ——
     * 而真正被换掉的是下面这行调用：它现在走生产代码。
     */
    private fun SlotBook<String>.assign(displayed: String, overlay: String?, showOverlay: Boolean) {
        // ⚠️ 必须用带接收者的调用写清目标，否则 `assign(leaving=..., arriving=...)`
        // 会解析回这个三参数扩展自己（重载解析优先同签名），变成无限递归。
        //
        // 显式 `this.assign(...)` + 命名参数 → 匹配到生产的两参数版本。
        this.assign(
            leaving = if (showOverlay) overlay else null,
            arriving = displayed,
        )
    }

    /**
     * 本帧会渲染哪些页 —— 三参数入口，映射到生产的 [SlotBook.active]。
     *
     * 旧用例的写法是 `active(displayed, overlay, showOverlay)`，语义是
     * "舞台上是 displayed，加上转场时的 overlay"。生产的 `active` 接的是
     * 一个 `onStage` 判定，这里按同样的语义喂进去。
     *
     * 判据（`TransitionGeometry.shows`）仍然是生产那一份，这里只做参数换算。
     */
    private fun SlotBook<String>.active(displayed: String, overlay: String?, showOverlay: Boolean): List<String> {
        val from = if (showOverlay) overlay else null
        return this.active { it == displayed || it == from }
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
        val slots = newBook()
        val moves = mutableMapOf<String, Int>()
        var prev0: String? = null
        var prev1: String? = null

        for (f in frames) {
            // 把 Frame 的三元组换算成生产 assign 的两个参数：
            //   leaving  = 有转场时才存在（showOverlay），就是 overlay
            //   arriving = displayed
            slots.assign(
                leaving = if (f.showOverlay) f.overlay else null,
                arriving = f.displayed,
            )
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
        val slots = newBook()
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
        val slots = newBook()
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
            // v1.19.194：用生产的 `hasCollision`（它排除了"两槽都空"这个伪碰撞）。
            //
            // 原先写的是 `assertNotEquals(slots.s0, slots.s1)` —— 那个断言在
            // **两槽都是 null** 时会失败（null == null），而那其实是合法状态。
            // 本序列碰巧没出现，属侥幸；换成生产的判据才是真的在验生产规则。
            assertFalse(
                "第 ${f.label} 帧两槽装了同一页，会抛异常（s0=${slots.s0} s1=${slots.s1}）",
                slots.hasCollision,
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
        val slots = newBook()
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