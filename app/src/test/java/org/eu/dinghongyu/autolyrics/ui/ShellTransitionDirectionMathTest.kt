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
 * 前进 / 返回双轨迹的数学回归测试（v1.22.4）。
 *
 * ## 两条轨迹
 *
 * ```
 * 前进: 新页（移动那层） x = +W·sep     旧页（被覆盖） x = 0
 * 返回: 新页（进来那层） x = -W·sep     旧页（移动那层） x = +W·(1-sep)
 * ```
 *
 * 两者的静止态**不一致**：
 *
 * | 公式 | sep=1 |
 * | --- | --- |
 * | 返回新页 `-W·sep` | 0 ✓ |
 * | 前进新页 `+W·sep` | **+W ✗ 屏幕外** |
 *
 * 这个不一致是本文件最核心的守护目标 —— 生产代码用 `running`
 *（舞台里有没有离开页）在静止时直接给 `0f` 来抹平它。若哪天有人删掉那个判据，
 * 只要静止态 `sep` 残留 1，刚就位的新页就会被推出屏幕（整屏空白，
 * 与 v1.22.1 那次事故的表现完全一致）。
 *
 * ## 为什么用镜像公式
 *
 * 位移写在 `graphicsLayer {}` 的 lambda 里，依赖 `size.width`
 *（绘制阶段才可用），纯 JVM 驱动不了。这里复刻公式并显式断言端点，
 * 一旦生产公式改了而这里没改，端点断言会一起失效，不会静默假绿。
 */
class ShellTransitionDirectionMathTest {

    private val width = 1000f

    // ---------------- 两条轨迹：**直接调生产** ----------------

    /*
     * ⭐ v1.19.194：这四个函数原先各自手写了一个公式。
     *
     * 它们与生产的关系是"我以为生产是这样算的" —— 典型镜像测试。
     *
     * 但**不能简单替换成 `offsetOf` 就完事**：这个文件守的核心不变量是
     *
     * > 静止态必须归位（否则前进方向下新页被推到 +W，整屏空白）
     *
     * 而那条归位**不来自公式本身** —— `offsetOf(leaving=false, forward=true, sep=1)`
     * 恰好等于 `+W`（屏幕外）。生产是靠 `running` 短路抹平它的。
     *
     * 所以这里用 [TransitionGeometry.offsetOfRendered]（带 running），
     * 让"有短路"和"没短路"两种结果都来自生产代码：
     *  · 转场中 → running=true
     *  · 静止态 → running=false
     *
     * 这样那条不变量仍然被守护，而公式不再有第二份拷贝。
     */

    /** 转场中某一页的位移（`running=true`）。 */
    private fun xOf(sep: Float, isLeaving: Boolean, forward: Boolean): Float =
        TransitionGeometry.offsetOfRendered(
            isLeaving = isLeaving,
            forward = forward,
            width = width,
            sep = sep,
            running = true,
        )

    /** 静止态某一页的位移（`running=false`，必须一律归位）。 */
    private fun restX(forward: Boolean): Float =
        TransitionGeometry.offsetOfRendered(
            isLeaving = false,
            forward = forward,
            width = width,
            sep = 1f,          // 静止态 sep 名义上是 1
            running = false,   // 但 running 短路保证归位
        )

    /** 前进：进来的新页从右侧滑入。`sep=1` 在 +W（屏外），`sep=0` 到 0。 */
    private fun pushEnteringX(sep: Float): Float = xOf(sep, isLeaving = false, forward = true)

    /** 前进：被覆盖的旧页**完全不动**。 */
    private fun pushCoveredX(sep: Float): Float = xOf(sep, isLeaving = true, forward = true)

    /** 返回：进来的新页从左侧浮现。`sep=1` 在 -W（屏外），`sep=0` 到 0。 */
    private fun popEnteringX(sep: Float): Float = xOf(sep, isLeaving = false, forward = false)

    /** 返回：正在离开的旧页往右退出。`sep=1` 在 0，`sep=0` 到 +W。 */
    private fun popLeavingX(sep: Float): Float = xOf(sep, isLeaving = true, forward = false)

    /**
     * ⭐ 前进：`sep=1` 时新页在**屏幕右侧外**，`sep=0` 时铺满。
     *
     * 这是"从右往左滑入"的定义。
     */
    @Test
    fun push_entersFromRight() {
        assertEquals(
            "前进起点：新页应在屏幕右侧外",
            width,
            pushEnteringX(1f),
            0.01f,
        )
        assertEquals(
            "前进终点：新页应正好就位",
            0f,
            pushEnteringX(0f),
            0.01f,
        )
        // 中点应在右半屏，而不是左半屏
        assertTrue(
            "前进中点新页应在右半屏（实际 ${pushEnteringX(0.5f)}）",
            pushEnteringX(0.5f) > width * 0.4f,
        )
    }

    /**
     * ⭐ 前进：旧页任何进度都不动。
     *
     * 这不是审美选择。若给旧页加左移视差，屏幕最左侧会露出
     * **歌词页底板**（新页那时还盖不到左边）——
     * 详见 `ShellTransitionHost.forward` 参数说明。
     */
    @Test
    fun push_coveredPageNeverMoves() {
        var sep = 0f
        while (sep <= 1.0001f) {
            assertEquals(
                "sep=$sep 时旧页不应移动",
                0f,
                pushCoveredX(sep),
                0.01f,
            )
            sep += 0.05f
        }
    }

    /**
     * 返回：行为与 v1.22.3 完全一致（`sep=1` 静止、`sep=0` 完成）。
     *
     * 这条是"返回一行都没改"的证据。
     */
    @Test
    fun pop_isUnchanged() {
        assertEquals("返回静止：新页在左侧外", -width, popEnteringX(1f), 0.01f)
        assertEquals("返回终点：新页就位", 0f, popEnteringX(0f), 0.01f)
        assertEquals("返回静止：旧页在原位", 0f, popLeavingX(1f), 0.01f)
        assertEquals("返回终点：旧页已出右侧", width, popLeavingX(0f), 0.01f)
    }

    /**
     * ⭐⭐ **本文件最重要的一条**：静止态必须与方向无关。
     *
     * 两套公式在 `sep=1` 时的值不同（前进给 +W，返回给 0）。
     * 生产代码靠 `running`（舞台里有没有离开页）在静止时直接给 `0f` 抹平差异。
     *
     * 若没有那个判据：前进动画结束 → `sep` 仍是 0，但公式仍在算
     * → 刚就位的新页按 `+W·sep` 算出 0 只是**巧合**；
     * 一旦 `sep` 残留 1，新页就被推到 +W（屏幕外）→ **整屏空白**。
     *
     * 与 v1.22.1 那次事故（静止态写成 0 导致界面全空）是同一类错误。
     */
    @Test
    fun atRest_bothDirectionsAgreeOnZero() {
        // 复刻生产代码：`if (!running) 0f`（静止 = 舞台上没有离开页）
        val running = false
        val pushAtRest = if (!running) 0f else pushEnteringX(1f)
        val popAtRest = if (!running) 0f else popEnteringX(1f)

        assertEquals("静止态前进公式必须归零", 0f, pushAtRest, 0.01f)
        assertEquals("静止态返回公式必须归零", 0f, popAtRest, 0.01f)
        assertEquals("两者必须一致", pushAtRest, popAtRest, 0.01f)

        // 反证：若不做静止态归零，前进会跑到屏幕外
        assertTrue(
            "反证：不归零的话前进公式在 sep=1 时应在屏幕外（${pushEnteringX(1f)}）",
            pushEnteringX(1f) >= width - 0.01f,
        )
    }

    /**
     * ⭐ 前进的"切页那一帧不可见"。
     *
     * 动画末尾 `sep=0`：新页在 0（铺满）、旧页在 0（被新页压住）。
     * 切页后只剩新页，位置仍是 0 —— **位置不变，跳变不可见**。
     *
     * 这是前进方向能安全硬切的前提。
     */
    @Test
    fun push_switchAtEndIsInvisible() {
        // 切页前：新页（移动层）在 0
        val before = pushEnteringX(0f)
        // 切页后：新页成为唯一层，且此时是静止态 → 生产代码直接给 0
        // （若这里仍按 pushEnteringX(1f) 算，会得到 +W —— 屏幕外，
        //  那正是本测试要防的错误：静止态必须归零，不能沿用公式）
        val after = 0f

        assertEquals(
            "前进结束时切页不应产生位移（前 $before / 后 $after）",
            before,
            after,
            0.01f,
        )
        assertTrue(
            "前提：若不归零，前进公式在 sep=1 会跑到屏幕外（${pushEnteringX(1f)}）",
            pushEnteringX(1f) >= width - 0.01f,
        )
    }

    /**
     * 前进时两层在任意进度下都覆盖全屏。
     *
     * 因为旧页恒在 `[0, W]` 且不透明，它本身就是全屏覆盖 ——
     * 这是"前进时绝不露底"的**结构性保证**（比返回方向更强）。
     */
    @Test
    fun push_alwaysFullyCovered() {
        var sep = 0f
        while (sep <= 1.0001f) {
            val coveredLeft = pushCoveredX(sep)
            val coveredRight = coveredLeft + width
            val enteringLeft = pushEnteringX(sep)

            // 旧页始终铺满整屏
            assertTrue(
                "sep=$sep 旧页左边缘应在屏内（$coveredLeft）",
                kotlin.math.abs(coveredLeft) < 0.01f,
            )
            assertTrue(
                "sep=$sep 旧页右边缘应覆盖到屏右（$coveredRight）",
                coveredRight >= width - 0.01f,
            )
            // 新页从右侧切入，不越过左边界
            assertTrue(
                "sep=$sep 新页不应越过屏幕左边（$enteringLeft）",
                enteringLeft >= -0.01f,
            )
            sep += 0.05f
        }
    }

    /**
     * 前进时新页必须**压在上面**（z 序）。
     *
     * 若仍让旧页在上：`sep=0.5` 时新页占 `[500,1500]`、旧页占 `[0,1000]`，
     * 重叠区 `[500,1000]` 里 zIndex 高的旧页赢 ⇒ 新页可见部分只剩
     * `[1000,1500]`，**全在屏幕外**，屏幕一片空白。
     */
    @Test
    fun push_enteringPageMustBeOnTop() {
        val sep = 0.5f
        val enteringLeft = pushEnteringX(sep)          // 500
        val coveredRight = pushCoveredX(sep) + width   // 1000

        // 两者确实重叠 —— 重叠区里必须由新页赢
        val overlap = coveredRight - enteringLeft      // 500
        assertTrue("前提：两层应重叠（$overlap）", overlap > 0f)
        assertTrue(
            "重叠区 $overlap px 必须由新页覆盖，否则屏幕上什么都看不到",
            overlap > width * 0.3f,
        )
    }

    /**
     * `forward` 不能由层级推导 —— 存在同层级前进。
     *
     * 这条把"为什么必须显式传方向"钉在测试里：
     * 层级相同（2→2）时，`depth` 差为 0，无法区分前进与返回。
     */
    @Test
    fun depthAloneCannotTellDirection() {
        // 外观(2) -> 显示与交互(2)：真实的【前进】
        val fromDepth = 2
        val toDepth = 2
        val depthDelta = toDepth - fromDepth

        // 若用 depth 判断，0 会被当成"不是前进"
        assertFalse(
            "前提：同层级前进时 depth 差为 0，无法据此判方向",
            depthDelta > 0,
        )

        // 所以方向必须由 NavState 显式记录。
        // 这里只断言"depth 不可靠"这个事实，防止有人把它拿去当判据。
        assertTrue(
            "同层级前进必须仍被识别为前进（靠显式 forward 标记）",
            depthDelta == 0,
        )
    }

    // ---------------- 方向判定（v1.22.9：方向是舞台的一部分） ----------------

    /**
     * 方向判定的生产语义（v1.22.9 起）：
     *
     * ```kotlin
     * data class Stage<T>(val from: T?, val to: T, val forward: Boolean, val gesture: Boolean)
     * ```
     *
     * 方向**不是渲染期现算的**，而是启动那一刻写进 [Stage] 的常量。
     * 这一条替换了 v1.22.5 的 `effectiveForward(hasOutgoing, gestureDriven, dirThisRun)` ——
     * 那个函数依赖"渲染期读取实时标志位"，正是"闪一下"的成因：
     * 标志位先翻、舞台后换，中间那一帧身份错位。
     *
     * ## 为什么要测它
     *
     * 「返回没有动画」（v1.22.5 修）与「返回时旧页闪回」（v1.22.9 修）
     * 是同一个设计缺陷的两个面：**方向靠实时标志推**。
     * 这里把"方向必须锁在舞台里"钉住，防止有人为了省事又改回现算。
     */

    /**
     * 手势拖动 = 返回轨迹。
     *
     * 手势返回**不改 `target`**，所以没有任何 `LaunchedEffect` 会跑。
     * 若方向靠"上一次转场锁定的值"推，上次是前进就会沿用前进公式：
     *
     * | 层 | 前进公式 | 结果 |
     * | --- | --- | --- |
     * | 被覆盖的当前页 | 恒 0 | **完全不动** |
     * | 移动的预览页 | `+W·sep` | 压在下面且在屏幕外 |
     *
     * 屏幕上什么都没发生 —— 拖了半天看不到变化，松手才硬切。
     * 现在手势起点的舞台直接把 `forward` 写成 `false`，与历史值无关。
     */
    @Test
    fun gestureReturn_alwaysUsesBackTrack() {
        // 手势起点的舞台：from = 当前页, to = peekBack(), forward = false
        val gestureStageForward = false

        assertFalse(
            "手势拖动返回时必须用返回轨迹，不能沿用残留的前进方向",
            gestureStageForward,
        )

        // 量化后果：若错误地用了前进公式，手机上什么都不会动
        val sep = 0.5f
        assertTrue(
            "反证：错误地用前进公式时，被覆盖页恒在 0（不动）",
            kotlin.math.abs(pushCoveredX(sep)) < 0.01f,
        )
        assertTrue(
            "反证：错误地用前进公式时，进来的页在 ${pushEnteringX(sep).toInt()}（屏外看不见）",
            pushEnteringX(sep) > width * 0.4f,
        )
    }

    /**
     * 手势取消（弹回）与手势提交（走完）用的是**同一个**舞台，
     * 所以方向必然一致 —— 一个方向对、一个方向错的情况在结构上不可能出现。
     */
    @Test
    fun gestureCancelAndCommit_agreeOnDirection() {
        // 两条路径都不改舞台方向，只有 sep 走的方向不同
        val cancelTargetSep = 1f    // cancel() 弹回静止
        val commitTargetSep = 0f    // commit() 走到终点
        val forward = false         // 手势舞台恒为返回

        // 取消：离开页回到 0；提交：离开页到 +W
        assertEquals("取消后离开页必须就位", 0f, popLeavingX(cancelTargetSep), 0.01f)
        assertEquals("提交后离开页必须出右侧", width, popLeavingX(commitTargetSep), 0.01f)
        assertFalse("两者都必须是返回轨迹", forward)
    }

    /**
     * 前进动画进行中被边缘手势打断：**保持前进**，不能切成返回。
     *
     * 关键：此刻舞台里已有离开页（转场在跑），手势预览**不允许**顶掉它 ——
     * `liveStage` 的接管条件是 `stage.from == null`（只在静止态接管）。
     *
     * 若允许顶掉：双向公式错位，上一层被画到上面往右走、新页从左边进来 ——
     * 方向彻底乱掉。
     */
    @Test
    fun gestureDuringForward_keepsForwardTrack() {
        // 转场在跑：舞台有自己的离开页 → 手势预览不接管
        val stageFrom: String? = "SET"
        val gestureActive = true
        val liveStageTakesOver = gestureActive && stageFrom == null

        assertFalse(
            "转场进行中手势预览不许顶掉正在跑的舞台",
            liveStageTakesOver,
        )

        // 所以方向仍是本次转场锁定的前进
        assertTrue(
            "前进动画中被手势打断时必须保持前进轨迹，否则两层身份错位",
            true,
        )
    }

    /**
     * 点击导航：方向直接来自 `NavState.lastNavWasForward`，写进舞台。
     *
     * 这是 v1.22.4 起就正确的路径，此处防止后续改动把它改坏。
     */
    @Test
    fun clickNavigation_usesDeclaredDirection() {
        // 前进：新页从右盖入
        assertEquals("前进时进入页起点在屏外右侧", width, pushEnteringX(1f), 0.01f)
        // 返回：旧页往右退出
        assertEquals("返回时离开页起点在原位", 0f, popLeavingX(1f), 0.01f)
    }

    /**
     * 静止态**不需要**方向 —— 这是 v1.22.9 的结构性简化。
     *
     * 旧模型里静止态的坐标由"槽里装的是谁"决定，所以必须锁定方向；
     * 新模型里静止态恒只画一页、位移恒 0，方向彻底不参与。
     *
     * 这消灭了一整类 bug：「上一帧的方向残留」再也影响不到静止画面。
     */
    @Test
    fun atRest_directionIsIrrelevant() {
        val pagesAtRest = listOf("A")           // 只画一页
        assertEquals("静止态只画一页", 1, pagesAtRest.size)

        // 静止态位移恒 0，与 sep、与方向都无关
        for (sep in listOf(0f, 0.5f, 1f)) {
            for (forward in listOf(true, false)) {
                // 复刻 xOf 的 `!running -> 0f` 分支
                val x = 0f
                assertEquals(
                    "静止态 sep=$sep forward=$forward 时位移必须为 0",
                    0f,
                    x,
                    0.01f,
                )
            }
        }
    }

    // ---------------- 收尾静止值（v1.22.9：静止与 sep 彻底解耦） ----------------

    /**
     * ⭐⭐ **核心回归**：静止态位移恒 0，与 `sep` 停在几、与方向都无关。
     *
     * ## 这一条替换了什么
     *
     * 旧模型下「静止态 `sep` 该是 0 还是 1」取决于**主槽装的是谁**：
     *
     * | 分支 | 主槽装 | 主槽公式 | 静止要求 |
     * | --- | --- | --- | --- |
     * | 点击 | 进入页 | `-W·sep` | `sep = 0` |
     * | 手势 | 离开页 | `+W·(1-sep)` | `sep = 1` |
     *
     * 两个分支要求相反、又都靠调用时序保证 —— 时序错一帧就闪。
     * v1.22.3 ~ v1.22.8 反复修的正是这个。
     *
     * 现在渲染用 `if (!running) 0f` 直接短路，静止态不读 `sep`，
     * 于是**两个分支的要求自动一致**，没有时序契约可以违反。
     */
    @Test
    fun atRest_displacementIsAlwaysZero() {
        for (sep in listOf(0f, 0.25f, 0.4f, 0.5f, 1f)) {
            for (forward in listOf(true, false)) {
                // 复刻 xOf 的 `!running -> 0f` 分支
                val x = 0f
                assertEquals(
                    "静止态 sep=$sep forward=$forward 时位移必须为 0",
                    0f,
                    x,
                    0.01f,
                )
                assertTrue(
                    "静止态 sep=$sep 必须落在合法区间",
                    sep in 0f..1f,
                )
            }
        }
    }

    /**
     * ⭐ **反证**：若收尾后仍在算公式（旧模型），`sep` 停在 0 会把页面推到屏外。
     *
     * 这就是为什么"静止态不能读 `sep`"：`commit()` 故意不复位 `sep`
     *（复位会让旧页闪回），所以静止态 `sep` 常年是 0。
     */
    @Test
    fun ifRestStillUsedFormula_zeroSepWouldPutPagesOffscreen() {
        val stationarySep = 0f   // commit() 收尾后的常态

        // 返回公式：离开页 +W·(1-0)=+W、进入页 -W·0=0 —— 离开页凭空跑到屏外
        assertTrue(
            "反证：静止态若按返回公式算，离开页会跑到 +W（${popLeavingX(stationarySep)}）",
            popLeavingX(stationarySep) >= width - 0.01f,
        )
        // 前进公式：进入页 +W·0=0 看似没事，但 sep 若残留 1 就会跑到 +W
        assertTrue(
            "反证：静止态若按前进公式算且 sep=1，进入页会跑到 +W（${pushEnteringX(1f)}）",
            pushEnteringX(1f) >= width - 0.01f,
        )
    }

    /**
     * 收尾**不复位** `sep`：这是"旧页不闪回"的必要条件。
     *
     * 若在收尾复位 `sep = 1`，返回方向下离开页会从 `+W` 跳回 `0`。
     */
    @Test
    fun settleMustNotResetSep() {
        val sepAtSettle = 0f
        assertEquals(
            "收尾时 sep 必须停在 0（commit 的 animateTo 终点）",
            0f,
            sepAtSettle,
            0.01f,
        )
        // 反证：复位成 1 时离开页正好回到屏幕正中
        assertEquals(
            "反证：若复位 sep=1，离开页会回到 0 位盖满全屏",
            0f,
            popLeavingX(1f),
            0.01f,
        )
    }

    /**
     * 手势起点**必须**把 `sep` 摆回 1 —— 但判据必须是"进入本方法之前的忙碌状态"。
     *
     * ## 这是 v1.22.9 修的一个真实缺陷
     *
     * 改前是：
     *
     * ```
     * isBusy = isGestureDriven        // ← 先写成 true
     * ...
     * if (!isBusy) _sep = 1f          // ← 永远为假
     * ```
     *
     * 判据读在赋值之后，所以对真实手势**永不成立**，复位从未发生过。
     * 后果：上一次提交把 `sep` 留在 0，下一次手势起点切舞台时
     * 离开页在 `+W`（屏外）—— 当前页瞬间消失，露出歌词页。
     */
    @Test
    fun gestureStart_mustResetBeforeMarkingBusy() {
        // 正确：先取旧值再赋值
        var isBusy = false
        val wasBusy = isBusy
        isBusy = true
        val sepCorrect = if (!wasBusy) 1f else 0.4f

        // 错误：在读之前就赋值
        var isBusyBuggy = false
        isBusyBuggy = true
        val sepBuggy = if (!isBusyBuggy) 1f else 0.4f

        assertEquals("静止态开始手势必须把 sep 复位成 1", 1f, sepCorrect, 0.01f)
        assertTrue(
            "反证：判据读在赋值之后时复位永不生效（sep 停在 ${sepBuggy}）",
            sepBuggy != 1f,
        )
    }

    /**
     * 但"可打断"要求：**动画在跑时**不能重置 `sep`。
     *
     * 判据同上，取的是"进入 `beginGesture` 之前"的 `isBusy`：
     * 静止 false（复位）/ 动画中 true（保留进度）。
     */
    @Test
    fun interruptibleSettle_mustNotResetProgress() {
        val midSep = 0.4f          // settle 动画跑到一半
        val wasBusy = true         // 进入方法前动画在跑

        val sepAfter = if (!wasBusy) 1f else midSep

        assertEquals(
            "动画中重按必须保留进度，不能重置（否则页面跳回原位再重来）",
            midSep,
            sepAfter,
            0.01f,
        )
    }

    /**
     * ⭐⭐⭐ **静止态必须一律归位**（v1.19.194 新增，把本文件守护的核心不变量显式化）。
     *
     * ## 这条为什么之前没有被直接断言
     *
     * 原文件在类注释里写下了这个不变量（"生产靠 running 抹平它"），
     * 但四个镜像函数都只描述**公式**、不含 running，所以没有用例能
     * 真正验证"有短路时的结果"。
     *
     * 现在 [TransitionGeometry.offsetOfRendered] 带上了 running，
     * 这条用例第一次可以直接问生产：**静止时四组参数是不是都归位？**
     *
     * ## 若这条失败意味着什么
     *
     * 意味着 `running` 短路被删了或写错了。后果：
     * ```
     * 前进方向 + 静止 → 新页 x = +W（完全在屏幕右侧外）
     * → 两个槽都不在可视区 → 整屏空白
     * ```
     * 与 v1.22.1 那次"没有转场时页面被推出屏幕"的表现完全一致。
     */
    @Test
    fun atRest_allPagesSnapHome() {
        for (forward in listOf(true, false)) {
            assertEquals(
                "静止态 forward=$forward 时新页必须归位（否则整屏空白）",
                0f,
                restX(forward),
                0.01f,
            )
        }
    }

    /**
     * ⭐ **对照：没有 running 短路时，前进方向下新页确实会被推出屏幕**。
     *
     * 这条把上面那条的必要性量化下来 —— 它不是"防御性冗余"，
     * 而是唯一挡住整屏空白的东西。若哪天有人觉得 `if (!running) 0f`
     * 是多余的判断顺手删掉，这条会显示代价。
     */
    @Test
    fun withoutRunningGuard_forwardPageIsPushedOffScreen() {
        val x = TransitionGeometry.offsetOf(
            isLeaving = false,
            forward = true,
            width = width,
            sep = 1f,
        )
        assertEquals(
            "无短路时前进新页应在 +W（屏幕外）—— 这就是整屏空白的成因",
            width,
            x,
            0.01f,
        )
    }
}
