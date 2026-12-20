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
import org.junit.Before
import org.junit.Test

/**
 * 转场交互锁的**逐指针**放行判定（v1.19.190，任务书 4.2）。
 *
 * ## 这是"纯逻辑验证"，不是真实事件分发验证
 *
 * 任务书 4.2 允许两种测试并存，但要求明确区分。这里驱动的是
 * [ShellPointerOwnership.resolve] —— 生产层 `pointerInput` 里调的**同一个函数**，
 * 只是把 `PointerInputChange` 换成了最小的 [PointerSample] 投影。
 *
 * 所以它能证明：
 *  · 每根手指的资格**独立记账**，不互相继承
 *  · 抬起 / 取消 / 多指同时按下 的账目正确
 *
 * 它**不能**证明：
 *  · Compose 的消费顺序在真实分发里的表现
 *  · 被 consume 的 change 是否真的不再到达旧页
 *
 * 后者属于 instrumentation 范畴，本轮没有真机，不声称验证过。
 *
 * ## 屏幕假定
 *
 * 宽 1080px、边缘放行区 48px（`ShellEdgePass.EDGE_WIDTH_PX`）：
 * ```
 * 左边缘：[0, 48]        右边缘：[1032, 1080]
 * 中央禁区：(48, 1032)    例：540 是屏幕正中
 * ```
 */
class ShellPointerOwnershipTest {

    private lateinit var ownership: ShellPointerOwnership

    private val width = 1080f
    private val leftEdge = 10f      // 左边缘内侧
    private val rightEdge = 1070f   // 右边缘内侧
    private val center = 540f       // 中央

    @Before
    fun setUp() {
        ownership = ShellPointerOwnership()
    }

    /** 造一个 down 帧的样本。 */
    private fun down(id: Long, x: Float) =
        PointerSample(id = id, x = x, pressed = true, previousPressed = false)

    /** 造一个 move 帧的样本（已在按下状态）。 */
    private fun move(id: Long, x: Float) =
        PointerSample(id = id, x = x, pressed = true, previousPressed = true)

    /** 造一个 up 帧的样本。 */
    private fun up(id: Long, x: Float) =
        PointerSample(id = id, x = x, pressed = false, previousPressed = true)

    private fun resolve(vararg changes: PointerSample): Set<Long> =
        ShellPointerOwnership.resolve(ownership, changes.toList(), width)

    // ---------------- 单指 ----------------

    /**
     * 单指普通位置触摸 → **必须消费**（否则打到旧页，即 v1.19.84 串页）。
     */
    @Test
    fun `single finger in the middle is blocked`() {
        val consumed = resolve(down(0L, center))
        assertEquals("中央按下必须被拦截", setOf(0L), consumed)
        assertFalse(ownership.canPassThrough(0L))
    }

    /** 单指从边缘起手 → **放行**（那是返回手势本身）。 */
    @Test
    fun `single finger from the edge passes through`() {
        val consumed = resolve(down(0L, leftEdge))
        assertTrue("边缘起手不该被消费，否则手势无法打断转场", consumed.isEmpty())
        assertTrue(ownership.canPassThrough(0L))
    }

    /** 右边缘同样放行（左右都可起手返回）。 */
    @Test
    fun `right edge also passes through`() {
        val consumed = resolve(down(0L, rightEdge))
        assertTrue(consumed.isEmpty())
        assertTrue(ownership.canPassThrough(0L))
    }

    /**
     * 边缘起手后**滑到中央**仍然放行。
     *
     * 资格在 `down` 那一刻定下，之后的位置变化不改结论 ——
     * 否则手指滑过 48px 后资格被撤销，手势中途断掉。
     */
    @Test
    fun `edge finger keeps its right after moving to the middle`() {
        resolve(down(0L, leftEdge))
        val consumed = resolve(move(0L, center))
        assertTrue("资格由起手位置决定，移动不该撤销", consumed.isEmpty())
    }

    /**
     * 中央起手后滑到边缘**不获得**资格。
     *
     * 反方向的对称约束：否则用户按住中央拖到边缘就绕过了屏蔽层。
     */
    @Test
    fun `middle finger does not gain the right by moving to the edge`() {
        resolve(down(0L, center))
        val consumed = resolve(move(0L, leftEdge))
        assertEquals("滑到边缘不该补发资格", setOf(0L), consumed)
    }

    // ---------------- 双指：任务书 4.2 的核心 ----------------

    /**
     * ⭐⭐⭐ **第一指边缘、第二指普通位置 → 第二指不得继承放行资格**。
     *
     * 这是本次修复的主用例。改前 `passThrough` 是单个布尔，
     * 第二指会跟着第一指一起被放行 —— 转场中点中央按钮会打到旧页。
     */
    @Test
    fun `first finger at edge second at middle - second is blocked`() {
        // 第一指从边缘按下
        val first = resolve(down(0L, leftEdge))
        assertTrue("第一指应放行", first.isEmpty())

        // 第二指在中央按下（新的一根手指）
        val second = resolve(down(1L, center))

        assertEquals(
            "只应拦住第二指；第一指仍有资格",
            setOf(1L),
            second,
        )
        assertTrue("第一指仍是边缘手势", ownership.canPassThrough(0L))
        assertFalse("第二指不继承资格", ownership.canPassThrough(1L))
    }

    /**
     * ⭐⭐⭐ **第一指普通位置、第二指边缘 → 第一指仍被拦，第二指放行**。
     *
     * 反向情形：后按下的边缘手指获得自己的资格，但**不会**让先按下的
     * 中央手指也变成放行。
     *
     * ⚠️ 返回值包含 `{0, 1}` 而不是只有 `{0}`：`resolve` 返回的是
     * **当前按着的全部被拦手指**，不是"本帧变化的那些"。
     *
     * 为什么必须这样（开发中实际踩到的第二个坑）：
     *
     * ```
     * 第一指中央按下 → 被拦、记进表
     * 第二指边缘按下 → 这一帧 changes 里只有 1 号（0 号没动）
     *                 → 若只按 changes 判，这一帧 0 号就漏拦了
     * ```
     *
     * `consume()` 是逐事件生效的，漏掉的那一帧旧页会收到未消费的事件。
     * 手指按住不动时连续多帧都漏，旧页的按压可能被触发。
     *
     * 调用方对"本帧没有对应 change 的 id"消费是空操作，所以多返回无害。
     */
    @Test
    fun `first finger at middle second at edge - only second passes`() {
        val first = resolve(down(0L, center))
        assertEquals("第一指应先被拦", setOf(0L), first)

        val second = resolve(down(1L, rightEdge))

        assertEquals(
            "第二指有资格；第一指仍无资格（仍按着，所以继续出现在结果里）",
            setOf(0L),
            second - 1L,
        )
        assertFalse("1 号不该被拦", 1L in second)
        assertTrue(ownership.canPassThrough(1L))
        assertFalse(ownership.canPassThrough(0L))
    }

    /** 两指都在中央 → 都被拦。 */
    @Test
    fun `two fingers both at middle are both blocked`() {
        val consumed = resolve(down(0L, center), down(1L, center))
        assertEquals("两根手指都要拦", setOf(0L, 1L), consumed)
    }

    /** 两指都在边缘 → 都放行。 */
    @Test
    fun `two fingers both at edges both pass`() {
        val consumed = resolve(down(0L, leftEdge), down(1L, rightEdge))
        assertTrue(consumed.isEmpty())
    }

    /** 两指在**同一帧**按下（真实的多指同时 down）→ 各自按自己的位置判。 */
    @Test
    fun `simultaneous down judges each finger independently`() {
        val consumed = resolve(down(0L, leftEdge), down(1L, center))
        assertEquals("同帧按下也必须逐指判定", setOf(1L), consumed)
    }

    // ---------------- 抬起顺序 ----------------

    /**
     * ⭐ **第一指抬起、第二指继续** → 第二指保持自己的资格，不被影响。
     *
     * 改前用 `sampled` 布尔：只要还有一根手指按着，`sampled` 就仍是 true，
     * 于是结论沿用第一指的 —— 第一指抬起后第二指**继续**继承资格。
     */
    @Test
    fun `lifting the edge finger does not affect the middle finger`() {
        resolve(down(0L, leftEdge))     // 第一指：有资格
        resolve(down(1L, center))       // 第二指：无资格

        // 第一指抬起，第二指继续按着
        val consumed = resolve(up(0L, leftEdge), move(1L, center))

        assertEquals("第二指仍应被拦", setOf(1L), consumed)
        assertFalse("第一指已释放", ownership.isTracked(0L))
        assertFalse(ownership.canPassThrough(1L))
    }

    /**
     * ⭐ **第二指先抬起、第一指继续** → 第一指保持资格。
     */
    @Test
    fun `lifting the middle finger leaves the edge finger working`() {
        resolve(down(0L, leftEdge))
        resolve(down(1L, center))

        val consumed = resolve(move(0L, leftEdge), up(1L, center))

        assertTrue("第一指仍有资格 → 不消费", consumed.isEmpty())
        assertTrue(ownership.canPassThrough(0L))
        assertFalse(ownership.isTracked(1L))
    }

    /**
     * 一根手指都抬起后，**新一轮手势从中央起手必须被拦**。
     *
     * 这条防的是状态残留：若上一轮的资格没清掉，下一次中央点击会被放行。
     */
    @Test
    fun `after all fingers lift a new middle touch is blocked`() {
        resolve(down(0L, leftEdge))
        resolve(up(0L, leftEdge))

        val consumed = resolve(down(1L, center))
        assertEquals("新手指必须重新判", setOf(1L), consumed)
    }

    // ---------------- 取消与结束 ----------------

    /**
     * 手指被**取消**（`pressed` 直接变 false，没有正常 up 序列）→ 资格释放。
     *
     * 取消在手势系统里很常见（父容器接管、Activity 暂停）。
     * 若不释放，那个 id 会一直留在表里，之后复用时带着旧资格。
     */
    @Test
    fun `cancelled finger releases its right`() {
        resolve(down(0L, leftEdge))
        assertTrue(ownership.canPassThrough(0L))

        // cancel：pressed=false, previousPressed=true —— 与 up 同形
        resolve(PointerSample(id = 0L, x = leftEdge, pressed = false, previousPressed = true))

        assertFalse("取消后不该还留着资格", ownership.canPassThrough(0L))
        assertFalse(ownership.isTracked(0L))
    }

    /** 全部抬起后表为空（不泄漏 id）。 */
    @Test
    fun `all fingers up empties the table`() {
        resolve(down(0L, leftEdge), down(1L, center), down(2L, rightEdge))
        assertEquals(3, ownership.size())

        resolve(up(0L, leftEdge), up(1L, center), up(2L, rightEdge))
        assertEquals("全部抬起后不该残留任何 id", 0, ownership.size())
    }

    // ---------------- 安全检查 ----------------

    /**
     * **未登记的指针默认没有资格**（安全方向）。
     *
     * 若某个 change 的 `down` 被漏掉（例如屏蔽层在按下之后才出现），
     * 它不能因此获得放行 —— 宁可多拦一次。
     */
    @Test
    fun `unknown pointer has no pass through right`() {
        assertFalse("没登记过的指针必须默认无资格", ownership.canPassThrough(99L))
        assertFalse(ownership.isTracked(99L))
    }

    /** 已抬起的指针再被查询 → 无资格。 */
    @Test
    fun `released pointer reports no right`() {
        resolve(down(0L, leftEdge))
        resolve(up(0L, leftEdge))
        assertFalse(ownership.canPassThrough(0L))
    }

    /**
     * 极短触点（同一帧里 down 又 up）不留下残渣。
     *
     * 这种帧在快速轻点时会出现。resolve 的处理顺序是"先登记 down、
     * 再结算 up"，所以它会走完这两个步骤后干净退出。
     */
    @Test
    fun `instant tap in a single frame leaves nothing behind`() {
        // 同一帧：previousPressed=false 且 pressed=false —— 理论上不会出现，
        // 但即使出现，也不能崩或留状态
        val weird = PointerSample(id = 5L, x = leftEdge, pressed = false, previousPressed = false)
        resolve(weird)
        assertEquals("不该登记一个既没按下又没抬起的指针", 0, ownership.size())
    }

    // ---------------- 与生产常量的耦合 ----------------

    /**
     * ⭐ 边缘宽度变化时，本文件的边界用例必须仍然成立。
     *
     * `EDGE_WIDTH_PX` 被调大过（24dp→16dp 的历史见 `ShellEdgePass` 的 KDoc），
     * 那条 KDoc 明确要求"改这个值必须同步检查守门用例"。
     * 这条测试把「本文件用的 leftEdge / rightEdge / center 三个采样点
     * 是否仍分别落在 边缘 / 边缘 / 中央」这件事变成可执行断言。
     */
    @Test
    fun `sampling points still land on the expected zones`() {
        assertTrue(
            "leftEdge=$leftEdge 应仍在左边缘放行区内（宽度 ${ShellEdgePass.EDGE_WIDTH_PX}）",
            ShellEdgePass.isEdgeStart(leftEdge, width),
        )
        assertTrue(
            "rightEdge=$rightEdge 应仍在右边缘放行区内",
            ShellEdgePass.isEdgeStart(rightEdge, width),
        )
        assertFalse(
            "center=$center 不该落进任何边缘区 —— 否则主用例就失效了",
            ShellEdgePass.isEdgeStart(center, width),
        )
    }
}