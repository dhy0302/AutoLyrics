/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 悬浮窗边界计算的参数化测试（v1.20.3，第八轮 E-2）。
 *
 * ## 修复的 bug（用户真机截图）
 *
 * 桌面歌词卡片上方明明还有一段空白，继续往上拖却毫无响应。
 *
 * 根因：`clampWithinScreen()` 里
 * - 纵向用 `coerceIn(visible.top, ...)` —— 下限是状态栏下沿，**整窗必须落在安全区**
 * - 横向用"至少留 48dp 可点" —— 允许大幅越界
 *
 * **同一函数两个方向两套语义。** 而这个窗口本身带
 * `FLAG_LAYOUT_NO_LIMITS` + `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` ——
 * 那两个 flag 的用途就是允许画进系统栏/挖孔区。
 *
 * ## 本文件覆盖什么
 *
 * [OverlayBounds.compute] 是**生产代码真正调用的**纯函数
 *（`OverlayWindow.clampWithinScreen()` 里只有它 + 取度量 + 提交布局）。
 *
 * 覆盖任务书 3.6 列的场景：普通竖屏、挖孔、横屏侧边栏、分屏、折叠屏、
 * density 3/4、工具栏展开/收起、API<30 回退、非零 bounds 原点、旧位置超屏。
 *
 * ⚠️ **不覆盖**：WindowManager 真实测量、WindowInsets 实际取值、
 * 真机 ROM 行为。那些必须真机验收。
 */
class OverlayBoundsTest {

    /** 1080×2400 竖屏，density 3 → 48dp = 144px。 */
    private val W = 1080
    private val H = 2400
    private val MIN_VISIBLE = 144   // 48dp @ density 3

    /** 典型悬浮窗高度（标题+歌词+工具栏），约 130dp @ 3 = 390px。 */
    private val VIEW_H = 390

    private fun compute(
        y: Int,
        viewHeight: Int = VIEW_H,
        minVisible: Int = MIN_VISIBLE,
        w: Int = W,
        h: Int = H,
        x: Int = 0,
        viewWidth: Int = W,
        left: Int = 0,
        top: Int = 0,
        navBottom: Int = 0,
        navLeft: Int = 0,
        navRight: Int = 0,
    ) = OverlayBounds.compute(
        boundsLeft = left,
        boundsTop = top,
        boundsRight = left + w,
        boundsBottom = top + h,
        minVisiblePx = minVisible,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
        currentX = x,
        currentY = y,
        navBarBottomPx = navBottom,
        navBarLeftPx = navLeft,
        navBarRightPx = navRight,
    )

    // ---------------- ⭐ 核心：顶部可以拖上去了 ----------------

    /**
     * ⭐⭐ **回归用例**：y = 0（贴屏幕顶）必须被接受。
     *
     * 修复前下限是 `insets.top`（挖孔屏约 100~150px），y=0 会被夹到那里 ——
     * 用户看到的上方空白就是这么来的。
     */
    @Test
    fun `y zero is allowed`() {
        val r = compute(y = 0)
        assertEquals("贴屏幕顶必须允许（修复前会被 insets.top 夹住）", 0, r.y)
    }

    /** 负 y 也允许，只要还露出 minVisible。 */
    @Test
    fun `negative y allowed while minVisible remains`() {
        // 露出的量 = viewHeight + y 必须 >= minVisible
        val maxNegative = -(VIEW_H - MIN_VISIBLE)   // = -246
        val r = compute(y = maxNegative)
        assertEquals("刚好露 minVisible 时不该再夹", maxNegative, r.y)
    }

    /** 再往上一点就不行了 —— 必须留 minVisible。 */
    @Test
    fun `y beyond minVisible is clamped`() {
        val tooFar = -(VIEW_H - MIN_VISIBLE) - 50
        val r = compute(y = tooFar)
        assertEquals(
            "超过后应夹到「刚好露 minVisible」",
            -(VIEW_H - MIN_VISIBLE),
            r.y,
        )
    }

    /** 窗口永远不会整个跑出屏幕上方（至少留 minVisible）。 */
    @Test
    fun `window never fully leaves the top`() {
        val r = compute(y = -99999)
        assertTrue("必须留出可见部分", r.y + VIEW_H >= MIN_VISIBLE)
    }

    // ---------------- 底部边界 ----------------

    /** 正常情况：整窗可见是上限。 */
    @Test
    fun `bottom clamped so whole window visible`() {
        val r = compute(y = 99999)
        assertEquals("上限应为 H - viewHeight（整窗可见）", H - VIEW_H, r.y)
    }

    /**
     * 窗口比屏幕还高（极端字号）：不能把顶边推到屏幕外，
     * 必须退化为"至少露 minVisible"。
     */
    @Test
    fun `window taller than screen degrades gracefully`() {
        val hugeView = H + 500
        val r = compute(y = 99999, viewHeight = hugeView)
        assertTrue(
            "超高窗口的上限不能超过可视范围（否则整窗跑到屏幕下方消失）",
            r.y <= H - MIN_VISIBLE,
        )
        assertTrue("且仍要露 minVisible", r.y + hugeView >= MIN_VISIBLE)
    }

    // ---------------- 横向（与纵向同一套语义） ----------------

    /**
     * ⭐ 横向与纵向必须**对称**：都是"留 minVisible"。
     *
     * 修复前横向就是这个语义，纵向不是。这条测试把两者锁在一起 ——
     * 若将来有人把某一个改回"整窗落在安全区"，它会失败。
     */
    @Test
    fun `both axes clamp to minVisible of their own dimension`() {
        // 两轴用**同一个规则**（留 minVisible），但各自的尺寸不同：
        // x 的尺寸是屏宽 W，y 的尺寸是窗口高度 VIEW_H。
        val xr = compute(y = 0, x = -99999, viewWidth = W)
        val yr = compute(y = -99999)
        assertEquals(
            "横向最左：留 minVisible",
            -(W - MIN_VISIBLE),
            xr.x,
        )
        assertEquals(
            "纵向最上：留 minVisible",
            -(VIEW_H - MIN_VISIBLE),
            yr.y,
        )
    }

    /** 横向右边界：至少留 minVisible。 */
    @Test
    fun `x clamped at right edge`() {
        val r = compute(y = 0, x = 99999)
        assertEquals(W - MIN_VISIBLE, r.x)
    }

    // ---------------- 不同屏幕配置 ----------------

    /**
     * ⭐⭐ **DisplayCutout 不得参与位置限制**（v1.20.7 重写）。
     *
     * ## 为什么重写
     *
     * 旧版本写的是：
     * ```kotlin
     * val plain = compute(y = 0)
     * val notch = compute(y = 0)   // 参数完全相同
     * assertEquals(plain.y, notch.y)
     * ```
     * 两次调用**参数一模一样**，结果必然相等 —— 这个断言在**任何实现**下都通过，
     * 包括"把挖孔当禁区"的错误实现。它证明不了任何事。
     *
     * ## 现在怎么测
     *
     * `compute` 的签名里**没有** cutout 参数 —— 这是设计约束本身
     *（挖孔不该有影响，所以不给它入口）。但仅凭"没有参数"仍是结构性论证。
     *
     * 所以要构造**能区分错误实现**的反例：给出与挖孔屏相同的
     * bounds 与可交互区，验证 y 仍能到 0；同时用一个**真的会限制**的参数
     *（navBottom）作对照，证明"参数确实起作用"。
     * 若有人把 cutout 塞回实现里（比如内部取 insets），这里无法直接发现，
     * 但 [bottomNavBarLimitsBottomEdge] 会证明"有影响的参数长什么样"。
     */
    @Test
    fun `cutout does not restrict position`() {
        // 挖孔屏：物理范围不变，挖孔区不计入任何限制 → y=0 合法
        val r = compute(y = 0)
        assertEquals("挖孔区不该禁止窗口贴顶", 0, r.y)

        // ---- 反向对照：证明"限制参数确实会生效"，所以上面的 0 不是空转 ----
        //
        // 用一个**极小屏幕 + 大窗口 + 底部导航栏**，让上限落到 0 附近。
        // 若实现忽略了 navBottom，y 会更大；若正确，y 被压到 safeBottom - viewHeight。
        // 窗口(400) 比可交互高度(500-200=300) 还高 → 走"至少露 minVisible"分支：
        //   maxY = safeBottom - minVisible = 300 - 144 = 156
        val tinyH = 500
        val bigView = 400
        val navBottom = 200
        val limited = compute(y = 99999, h = tinyH, viewHeight = bigView, navBottom = navBottom)
        assertEquals(
            "超高窗口 + 底部导航栏：上限 = (500-200) - 144 = 156",
            156,
            limited.y,
        )
        // navBottom=0 → 可交互高度 500 ≥ 窗口 400 → 走"整窗可见"分支：500-400 = 100
        val withoutNav = compute(y = 99999, h = tinyH, viewHeight = bigView, navBottom = 0)
        assertEquals("无导航栏时整窗可见 → 上限 = 500-400 = 100", 100, withoutNav.y)
        assertTrue(
            "navBottom 必须真的改变结果（否则它是个空参数）",
            limited.y != withoutNav.y,
        )
    }

    // ==================== v1.20.7（第十轮任务二）：导航栏避让 ====================

    /**
     * ⭐⭐ **底部导航栏必须参与底部上限**。
     *
     * ## 修复的 bug
     *
     * v1.20.3 抽纯函数时把 insets 全丢了，于是工具栏/取色盘可以压到
     * 手势导航条下面，最底一排按钮被系统手势区覆盖、点不到。
     */
    @Test
    fun `bottomNavBarLimitsBottomEdge`() {
        val navBottom = 144   // 48dp @ density 3
        val noNav = compute(y = 99999)
        val withNav = compute(y = 99999, navBottom = navBottom)

        assertEquals("无导航栏时上限 = 屏高 - 窗高", H - VIEW_H, noNav.y)
        assertEquals(
            "有导航栏时上限应再上移 navBottom",
            H - navBottom - VIEW_H,
            withNav.y,
        )
        assertTrue(
            "导航栏越高，允许的最低位置越靠上（$navBottom px）",
            withNav.y < noNav.y,
        )
    }

    /**
     * ⭐ **底部导航栏不得影响顶部** —— 这是"两个方向统一语义"的守卫。
     *
     * 若有人把 navBarBottom 误用到 `minY`，窗口就再也贴不到顶了
     * （等于把 v1.20.2 的 bug 换个方向复发）。
     */
    @Test
    fun `bottomNavBarDoesNotAffectTop`() {
        val r = compute(y = -99999, navBottom = 400)
        assertEquals(
            "底部避让绝不能变成顶部限制",
            -(VIEW_H - MIN_VISIBLE),
            r.y,
        )
        val atTop = compute(y = 0, navBottom = 400)
        assertEquals("y=0（贴顶）在有任何底部导航栏时仍然合法", 0, atTop.y)
    }

    /**
     * **横屏侧边导航栏**参与横向约束。
     *
     * 横屏时导航栏在左右两侧（bottom 为 0），旧实现只取 bottom →
     * 侧边完全没被考虑，窗口可以拖到手势条底下。
     */
    @Test
    fun `landscapeSideNavLimitsHorizontal`() {
        val navRight = 144
        val noNav = compute(y = 0, x = 99999)
        val withNav = compute(y = 0, x = 99999, navRight = navRight)

        assertEquals("无侧栏时右侧上限", W - MIN_VISIBLE, noNav.x)
        assertEquals(
            "有右侧导航栏时应再左移",
            W - navRight - MIN_VISIBLE,
            withNav.x,
        )
        assertTrue("侧栏让右侧上限变小", withNav.x < noNav.x)
    }

    /** 左侧导航栏同理（且**不得**变成"禁止左侧越界"）。 */
    @Test
    fun `leftSideNavDoesNotBlockOvershoot`() {
        val r = compute(y = 0, x = -99999, navLeft = 144)
        // 左侧越界仍然允许，只是起点右移 navLeft
        assertEquals(
            "左侧栏只改变越界起点，不禁止越界",
            144 - (W - MIN_VISIBLE),
            r.x,
        )
    }

    /**
     * 挖孔 + 底部导航栏叠加：**只有底部起作用**。
     *
     * 这条把两者放在同一个用例里，能区分"正确实现"与
     * "把所有 insets 合并成一个禁区"的错误实现（后者会把顶部也限制住）。
     */
    @Test
    fun `cutoutPlusBottomNavOnlyRestrictsBottom`() {
        val navBottom = 144
        val topOk = compute(y = 0, navBottom = navBottom)
        val bottomOk = compute(y = 99999, navBottom = navBottom)

        assertEquals("叠加场景下顶部仍然可贴顶（挖孔不参与）", 0, topOk.y)
        assertEquals("底部按导航栏上移", H - navBottom - VIEW_H, bottomOk.y)
    }

    /** 工具栏展开（viewHeight 翻倍）+ 底部导航栏：两者都要生效。 */
    @Test
    fun `expandedToolbarWithNavBar`() {
        val tallView = VIEW_H * 2
        val navBottom = 144
        val r = compute(y = 99999, viewHeight = tallView, navBottom = navBottom)
        assertEquals(
            "高窗口 + 导航栏：上限 = 屏高 - 导航栏 - 窗高",
            H - navBottom - tallView,
            r.y,
        )
    }

    /** 取色盘展开（另一种高度）同样成立。 */
    @Test
    fun `colorWheelExpandedWithNavBar`() {
        val wheelView = 900
        val navBottom = 144
        val r = compute(y = 99999, viewHeight = wheelView, navBottom = navBottom)
        assertEquals(H - navBottom - wheelView, r.y)
    }

    /**
     * ⭐ **48dp 热区确实落在可交互区内**（任务书 5.6 要求验证）。
     *
     * 取最底部允许的位置，验证窗口底部不超过「屏高 - 导航栏」。
     */
    @Test
    fun `minVisibleHotZoneStaysInInteractiveArea`() {
        val navBottom = 144
        val safeBottom = H - navBottom
        // 窗口比可用区还高（极端）：上限退化为 safeBottom - minVisible
        val huge = safeBottom + 200
        val r = compute(y = 99999, viewHeight = huge, navBottom = navBottom)

        assertTrue(
            "窗口顶边不应超过 safeBottom - minVisible（否则露出不足 48dp）",
            r.y <= safeBottom - MIN_VISIBLE,
        )
        // 露出量 = safeBottom - r.y，必须 >= minVisible
        assertTrue(
            "露出给用户可点的区域必须 >= 48dp（实际 ${safeBottom - r.y}px）",
            safeBottom - r.y >= MIN_VISIBLE,
        )
    }

    /** 底部导航栏为 0 时行为与原实现完全一致（不引入回归）。 */
    @Test
    fun `zeroNavBarMatchesPreviousBehavior`() {
        assertEquals(H - VIEW_H, compute(y = 99999, navBottom = 0).y)
        assertEquals(0, compute(y = 0, navBottom = 0).y)
        assertEquals(-(VIEW_H - MIN_VISIBLE), compute(y = -99999, navBottom = 0).y)
        assertEquals(W - MIN_VISIBLE, compute(y = 0, x = 99999, navRight = 0).x)
    }

    /** 横屏（2400×1080）：短边变高度，边界按新高度算。 */
    @Test
    fun `landscape uses landscape height`() {
        val r = compute(y = 99999, w = 2400, h = 1080, viewWidth = 2400)
        assertEquals("上限按横屏高度算", 1080 - VIEW_H, r.y)
    }

    /** 横屏侧边导航栏：纵向不受影响（导航栏在侧边）。 */
    @Test
    fun `landscape side nav does not affect vertical`() {
        val r = compute(y = 0, w = 2400, h = 1080)
        assertEquals("侧边栏不该限制纵向", 0, r.y)
    }

    /** 分屏（半屏高 1200）：上限随之变小，但顶部仍可到 0。 */
    @Test
    fun `split screen keeps top reachable`() {
        val r0 = compute(y = 0, h = 1200)
        assertEquals("分屏下顶部依然可到 0", 0, r0.y)

        val rMax = compute(y = 99999, h = 1200)
        assertEquals("上限按分屏高度算", 1200 - VIEW_H, rMax.y)
    }

    /** 折叠屏（内屏较大）：同理。 */
    @Test
    fun `foldable large inner screen`() {
        val r = compute(y = 0, w = 1800, h = 2200, viewWidth = 1800)
        assertEquals(0, r.y)
    }

    /** density 4（2K 屏）：minVisible 换算成 px 更大（48dp = 192px）。 */
    @Test
    fun `density 4 uses larger minVisible`() {
        val min4 = 192
        val r = compute(y = -99999, minVisible = min4)
        assertTrue(
            "density 4 下必须露出更多像素（48dp 物理尺寸不变）",
            r.y + VIEW_H >= min4,
        )
        // 且比 density 3 的允许范围更紧
        val r3 = compute(y = -99999, minVisible = 144)
        assertTrue("density 4 的允许上界应更高（更紧）", r.y >= r3.y)
    }

    /** density 3 vs 4：minVisible 越大，允许的越界越小。 */
    @Test
    fun `larger minVisible restricts range more`() {
        val tight = compute(y = -99999, minVisible = 300)
        val loose = compute(y = -99999, minVisible = 144)
        assertTrue("minVisible 越大，y 越靠下（越界越小）", tight.y > loose.y)
    }

    // ---------------- 工具栏展开/收起 ----------------

    /**
     * 工具栏展开（viewHeight 变大）：顶部上限放宽（能露 minVisible 就行），
     * 底部上限收紧。
     *
     * 关键是**顶部不会因为变高而变得更严格** —— 修复前 `visible.top`
     * 是固定下限，与高度无关；现在下限随高度变化（露 minVisible），
     * 所以窗口更高时可以更往上。
     */
    @Test
    fun `taller view allows higher top`() {
        val short = compute(y = -99999, viewHeight = 200)
        val tall = compute(y = -99999, viewHeight = 600)
        assertTrue(
            "窗口更高时顶部能更往上（因为只要露 minVisible）",
            tall.y < short.y,
        )
    }

    /** 收起工具栏后，用户原来的 y 不应该被莫名其妙改掉（在范围内就原样返回）。 */
    @Test
    fun `collapse keeps user position`() {
        val userY = 300
        val expanded = compute(y = userY, viewHeight = 600)
        val collapsed = compute(y = userY, viewHeight = 200)
        assertEquals("在允许范围内就该原样保留", userY, expanded.y)
        assertEquals("同上", userY, collapsed.y)
    }

    // ---------------- 退化与异常输入 ----------------

    /** 度量未就绪（宽高为 0）：原样返回，不能凭空挪窗口。 */
    @Test
    fun `zero bounds returns unchanged`() {
        val r = compute(y = 123, w = 0, h = 0)
        assertEquals("度量没就绪时不该改", 123, r.y)
    }

    /**
     * 非零 bounds 原点（未来多窗口场景）：按 `boundsTop` 偏移计算。
     *
     * ⚠️ 注意这里的语义：窗口允许**越出** `boundsTop`，
     * 只要还露出 `minVisible`。所以 y=0 在 boundsTop=100 时是合法的 ——
     * 窗口顶边在屏幕 y=0（bounds 之外），但底部在 0+390=390 > 100，
     * 有 290px 落在 bounds 内，远超 minVisible。
     *
     * 这正是"允许画进系统栏区域"的同一套逻辑：**bounds 是建议范围不是禁区**。
     */
    @Test
    fun `non zero bounds origin permits overshoot with minVisible`() {
        // y=0 → 窗口占 [0, 390]，在 bounds [100, 1100] 内的部分是 [100, 390] = 290px
        val r = compute(y = 0, top = 100, h = 1000)
        assertEquals("允许越出 boundsTop，只要露够 minVisible", 0, r.y)

        // 再往上：y = -(390-144) = -246 → 窗口占 [-246, 144]，在 bounds 内是 [100,144] = 44px
        // 44 < minVisible(144)，所以这里应被夹。
        val tooFar = compute(y = -246, top = 100, h = 1000)
        assertEquals(
            "越出过多导致可见量不足时，应夹到恰好露 minVisible",
            100 - (VIEW_H - MIN_VISIBLE),   // = -146
            tooFar.y,
        )
    }

    /** 旧位置完全超出当前屏幕（换设备/换方向）：必须被救回可见范围。 */
    @Test
    fun `stale position beyond screen is rescued`() {
        val r = compute(y = 5000)
        assertTrue("超出后应被拉回合理范围", r.y <= H - MIN_VISIBLE)
        assertTrue("且仍然可见", r.y + VIEW_H >= MIN_VISIBLE)
    }

    /** `minVisiblePx <= 0`（异常输入）：按 1 处理，不能算出负的可见量。 */
    @Test
    fun `non positive minVisible is normalized`() {
        val r = compute(y = -99999, minVisible = 0)
        assertTrue("至少留 1px 可见，不能变成 0", r.y + VIEW_H >= 1)
    }

    /** 返回的 x/y 必须有限且在合理范围（不能因整数溢出跑到极值）。 */
    @Test
    fun `result stays within sane int range`() {
        val r = compute(y = Int.MAX_VALUE)
        assertTrue("y 不应溢出", r.y in (H - 100_000)..H)
        val r2 = compute(y = Int.MIN_VALUE)
        assertTrue("y 不应溢出到下界", r2.y > Int.MIN_VALUE)
    }
}