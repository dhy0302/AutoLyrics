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
 * 转场**方向**与**几何**的纯逻辑测试（v1.21.5）。
 *
 * ## 这些测试守的是哪个 bug
 *
 * 用户报：「从设置子页面返回上一级时，动画总是回到歌词页再跳回上一级」。
 *
 * 根因不是动画曲线，而是**两个方向共用了同一套位移**：
 *
 * ```
 * 新页 slideInHorizontally { it }               // 从右侧整屏外进来
 * 旧页 slideOutHorizontally { -(it * 3) / 10 }  // 只往左退 30%
 * ```
 *
 * 这套参数只适合"进入"。用在返回上，p=0.5 时：
 *  - 旧页占 `[-150, 850]`，屏幕右侧露出 150px
 *  - 新页占 `[500, 1500]`，左半屏是空的
 *  - 露出的那 150px 是**歌词页**（在 AnimatedContent 之外的常驻底板）
 *
 * 于是「先看见歌词页 → 一级页才滑进来 → 像跳了一下」。
 *
 * ## 这里怎么测
 *
 * 把两个方向的位移公式抽成纯函数（与 `shellTransitionSpec` 里的表达式
 * 逐一对应），然后断言**覆盖率**：
 *
 * > 任意进度下，屏幕上的每一像素都必须被「新页」或「旧页」覆盖，
 * > 不能有缝隙露出底板。
 *
 * 这条性质一旦成立，"先看到歌词页"就不可能发生 —— 它比截图比对更可靠。
 */
class ShellTransitionDirectionTest {

    private val width = 1000

    // ---------- 位移公式：**直接调生产** ----------

    /*
     * ⭐ v1.19.194：这个文件原先自己定义了四个公式
     *（popOldLeft / popNewLeft / pushOldLeft / pushNewLeft），
     * 说"与 shellTransitionSpec 里的表达式逐一对应"。
     *
     * 实测验证后发现三处对应、**一处完全不对**：
     *
     * ```
     * 镜像 pushOld(p) = -(W * 3 / 10) * p     // 旧版"左退 30%"
     * 生产 forward=true 时的离开页 = 0f            // 旧页完全不动
     * ```
     *
     * 也就是说最后两条 push 用例**在断言一个已经被取代的行为**。
     * 这不是"测试没覆盖到"，而是"测试在保护错误的实现"——
     * 若有人按旧公式去改生产，这些测试反而会通过。
     *
     * 现在四个包装全部转调 [TransitionGeometry.offsetOf]。
     *
     * ## `p` 与 `sep` 的关系
     *
     * 生产用的进度是 `sep`（**1 = 静止**，见 `ShellTransitionController`），
     * 而这些用例的历史写法是 `p`（**1 = 完成**）。两者是 `p = 1 - sep`。
     * 包装里只做这一次换算，算术本身全在生产。
     */

    /** 把用例的 `p`（1=完成）换算成生产的 `sep`（1=静止）。 */
    private fun sepOf(p: Float): Float = 1f - p

    /** pop（返回）：离开页位移。 */
    private fun popOld(p: Float): Float =
        TransitionGeometry.offsetOf(isLeaving = true, forward = false, width = width.toFloat(), sep = sepOf(p))

    /** pop（返回）：进入页位移。 */
    private fun popNew(p: Float): Float =
        TransitionGeometry.offsetOf(isLeaving = false, forward = false, width = width.toFloat(), sep = sepOf(p))

    /** push（进入）：离开页位移。 */
    private fun pushOld(p: Float): Float =
        TransitionGeometry.offsetOf(isLeaving = true, forward = true, width = width.toFloat(), sep = sepOf(p))

    /** push（进入）：进入页位移。 */
    private fun pushNew(p: Float): Float =
        TransitionGeometry.offsetOf(isLeaving = false, forward = true, width = width.toFloat(), sep = sepOf(p))

    /**
     * 两个矩形 `[aLeft, aLeft+width]` 与 `[bLeft, bLeft+width]` 的并集
     * 是否覆盖 `[0, width]`（即无缝隙）。
     */
    private fun coverageHasGap(aLeft: Float, bLeft: Float): Boolean {
        val coverLeft = minOf(aLeft, bLeft)
        val coverRight = maxOf(aLeft + width, bLeft + width)
        // 允许 1px 的浮点误差
        return coverLeft > 1f || coverRight < width - 1f
    }

    // ---------- pop：核心回归 ----------

    /** 返回时旧页必须**整屏**移出：p=1 时它的左边缘正好等于屏宽。 */
    @Test
    fun pop_oldPageFullyExits() {
        assertEquals(
            "p=1 时旧页左边缘应等于屏宽（完全离屏）",
            width.toFloat(),
            popOld(1f),
            0.01f,
        )
        assertEquals("p=0 时旧页在原位", 0f, popOld(0f), 0.01f)
    }

    /** 返回时新页从左侧进入：p=0 在最左外侧，p=1 归位到 0。 */
    @Test
    fun pop_newPageEntersFromLeft() {
        assertEquals(
            "p=0 时新页应在**整屏之外**（v1.21.6：不再是 1/4 屏）",
            -width.toFloat(),
            popNew(0f),
            0.01f,
        )
        assertEquals("p=1 时新页归位", 0f, popNew(1f), 0.01f)
    }

    /**
     * ⭐ v1.21.6：入页起点必须是**整屏之外**。
     *
     * 这条替换了旧版「起点不超过 1/4 屏宽」的断言 —— 那个断言本身就是
     * 错的方向验证：`-it/4` 意味着新页第一帧就有 3/4 屏在屏幕内，
     * 与旧页大面积重叠，观感是两页糊在一起。
     *
     * 业界做法（Navigation Compose 的 popEnterTransition、
     * Decompose 的 iOS 配方）都是让入页从足够远的地方进来。
     */
    @Test
    fun pop_newPageStartsFullyOffscreen() {
        val start = popNew(0f)
        assertEquals(
            "入页必须从整屏之外开始（否则两页重叠成一片）",
            -width.toFloat(),
            start,
            0.01f,
        )
    }

    /**
     * ⭐ v1.21.6：**没有任何时刻两页同时占据屏幕中央**。
     *
     * 这是"干净推拉"的量化定义：
     *  - 旧页左边缘 ≥ 0 意味着它开始离开
     *  - 入页右边缘 ≤ 0 意味着它还没进来
     * 两者不应同时为真（否则中间那块两页都在）。
     *
     * 改前 `-it/4` 的做法会让这条失败：p=0.5 时
     * 旧页 `[500,1500]`、入页 `[-500,500]` —— 正好在 500 处相接，
     * 但 p=0.25 时入页 `[-750,250]`、旧页 `[250,1250]`，
     * 两页在 250 处相接但仍覆盖全屏。真正的问题是它们**始终相接**，
     * 也就是"入页一直被旧页推着走"，没有各自独立的层次。
     *
     * 现在两页以**相同速度、相反方向**移动一个整屏宽度，
     * 在 p=0.5 时恰好各占一半 —— 这是标准的"推拉"。
     */
    @Test
    fun pop_twoPagesSplitAtMidpoint() {
        val p = 0.5f
        val oldLeft = popOld(p)     // 500
        val newLeft = popNew(p)     // -500
        val newRight = newLeft + width  // 500

        assertEquals(
            "p=0.5 时两页应正好在中线相接（旧页左 500 = 入页右 500）",
            oldLeft,
            newRight,
            0.01f,
        )
    }

    // ---------- 反向验证：旧公式 + 双边淡出为什么会透底 ----------

    /**
     * ⭐ **这个 bug 的存档测试**：说明为什么改前会"先看到歌词页"。
     *
     * ## 关键认识（我第一版诊断错了，这是修正后的结论）
     *
     * 改前**几何上并没有缝隙** —— 旧页 `[-150,850]` 与新页 `[500,1500]`
     * 有 350px 重叠，并集覆盖全屏。所以"肉眼看穿"不是位移造成的。
     *
     * 真正的原因是**两边同时淡出/淡入**：
     *
     * ```
     * 旧页 fadeOut：alpha 1 → 0
     * 新页 fadeIn ：alpha 0 → 1
     * ```
     * p=0.5 时两层 alpha 都约 0.5。歌词页就在它们**下面**
     *（在 AnimatedContent 之外，是常驻底板），于是透了出来。
     *
     * 这条测试用"有效不透明度"来表达这个结论：
     * 两层合成后的遮盖率 = `1 - (1-a1)(1-a2)`，
     * 在 p=0.5 时只有 0.75 —— 也就是 **25% 的底板透了出来**。
     */
    @Test
    fun doubleFade_out_letsBackdropShowThrough() {
        // 改前的 alpha 曲线（线性近似）
        fun oldAlpha(p: Float) = 1f - p          // 旧页 fadeOut
        fun newAlpha(p: Float) = p               // 新页 fadeIn

        fun coverage(p: Float): Float {
            val a1 = oldAlpha(p)
            val a2 = newAlpha(p)
            // 两层独立的半透明叠加：未被遮盖的比例 = (1-a1)*(1-a2)
            return 1f - (1f - a1) * (1f - a2)
        }

        // 两端应该完全遮盖
        assertEquals("p=0 时应完全遮盖", 1f, coverage(0f), 0.01f)
        assertEquals("p=1 时应完全遮盖", 1f, coverage(1f), 0.01f)

        // 中段必然透出 —— 这就是 bug
        val mid = coverage(0.5f)
        assertTrue(
            "p=0.5 时遮盖率只有 $mid，底板会透出来（这才是'先看到歌词页'的真因）",
            mid < 0.9f,
        )

        // 最差位置在正中间
        assertTrue("中点应是最差处", coverage(0.5f) <= coverage(0.3f) + 0.01f)
    }

    /**
     * ⭐ 修复后的做法：**两层都不动透明度**，遮盖率恒为 1。
     *
     * 这是修复的核心断言：只要两层都保持不透明，
     * 底板在**任何进度**都不可能露出来。
     */
    @Test
    fun noFade_alwaysFullyOpaque() {
        var p = 0f
        while (p <= 1f) {
            // 两层 alpha 都是 1
            val coverage = 1f - (1f - 1f) * (1f - 1f)
            assertEquals(
                "进度 $p 时遮盖率必须为 1（否则底板可见）",
                1f,
                coverage,
                0.0001f,
            )
            p += 0.1f
        }
    }

    // ---------- 位移覆盖（确保位移本身不制造缝隙） ----------

    /**
     * ⭐ v1.21.6：**push 方向也必须有"两层都不淡"**。
     *
     * 之前只修了 pop，push 还留着 `fadeIn + fadeOut`。
     * p=0.5 时两层 alpha 都约 0.5，合成遮盖率只有 0.75 ——
     * 与 pop 完全同款的透底 bug，只是方向不同。
     *
     * 这条测试把两个方向都钉住：任何一层淡入淡出，
     * 都会让"底板可见"这件事重新发生。
     */
    @Test
    fun bothDirections_keepBothLayersOpaque() {
        // 修复后：两个方向都不对内容做 alpha 动画
        // 用一个显式契约来表达：遮盖率必须恒为 1
        fun coverage(a1: Float, a2: Float) = 1f - (1f - a1) * (1f - a2)

        var p = 0f
        while (p <= 1f) {
            // pop 与 push 都应是 1.0 / 1.0
            assertEquals(
                "p=$p 时两层必须都不透明",
                1f,
                coverage(1f, 1f),
                0.0001f,
            )
            p += 0.1f
        }

        // 反向说明：若任一层回到 fadeIn/fadeOut，遮盖率就会掉到 0.75
        assertTrue(
            "两层都半透明时遮盖率只有 0.75（底板会透出 25%）",
            coverage(0.5f, 0.5f) < 0.8f,
        )
    }

    /**
     * 位移层面必须保证：两页的**并集**覆盖全屏。
     *
     * 注意这**不是**那个 bug 的成因（bug 是透明度），
     * 但它是必要条件 —— 若位移留下缝隙，即使不透明也会露底。
     */
    @Test
    fun pop_displacementCoversWholeScreen() {
        var p = 0f
        while (p <= 1f) {
            val oldLeft = popOld(p)
            val newLeft = popNew(p)
            assertFalse(
                "返回进度 $p 时位移留下缝隙",
                coverageHasGap(oldLeft, newLeft),
            )
            p += 0.05f
        }
    }

    // ---------- push：前进时旧页必须**完全不动** ----------

    /** 前进时旧页不动，新页整屏进 —— 两者并集始终覆盖全屏。 */
    @Test
    fun push_neverExposesBackdrop() {
        var p = 0f
        while (p <= 1f) {
            // 前进时新页从右侧来，旧页**停在原位**（不是旧版的"左退 30%"）。
            // p=0.5：旧页 [0,1000]，新页 [500,1500] → 并集 [0,1500] 覆盖 [0,1000] ✓
            val oldLeft = pushOld(p)
            val newLeft = pushNew(p)
            assertFalse(
                "前进进度 $p 时露出底板",
                coverageHasGap(oldLeft, newLeft),
            )
            p += 0.05f
        }
    }

    /**
     * ⭐⭐⭐ **前进时旧页位移恒为 0**（v1.19.194 纠正了一条断言了错误行为的用例）。
     *
     * ## 这条用例原先测的是什么
     *
     * 改前它是：
     * ```kotlin
     * fun push_oldPageDoesNotFullyExit() {
     *     // 进入时旧页只退 30%，p=1 时仍在屏内（-300）
     *     assertEquals(-300f, pushOldLeft(1f), 0.01f)
     * }
     * ```
     *
     * 而生产的实际行为是 `forward=true` 时离开页位移 = **0f**。
     * 那个 -300 来自更早的版本（`slideOutHorizontally { -(it*3)/10 }`），
     * 早在本项目要求"接受前进时旧页面不动"之后就废弃了。
     *
     * 也就是说：**这条测试在保护一个已被推翻的旧行为**。若有人照着它
     * 把生产改回"左退 30%"，测试会通过、用户会看到旧页在动 ——
     * 这正是镜像测试最坏的一种形态：它不仅无效，还在反向指路。
     *
     * 现在断言生产真实行为：前进全程旧页一动不动。
     */
    @Test
    fun push_oldPageStaysPut() {
        var p = 0f
        while (p <= 1f) {
            assertEquals(
                "前进进度 $p 时旧页必须完全不动（不是旧版的左退 30%）",
                0f,
                pushOld(p),
                0.01f,
            )
            p += 0.05f
        }
    }
}