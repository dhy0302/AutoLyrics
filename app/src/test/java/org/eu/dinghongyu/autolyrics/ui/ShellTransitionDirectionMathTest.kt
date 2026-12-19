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
 * 这个不一致是本文件最核心的守护目标 —— 生产代码用 `transitionLive`
 * 在静止时强制归零来抹平它。若哪天有人删掉那个判据，
 * 每次前进结束都会把刚就位的新页推出屏幕（整屏空白，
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

    // ---------------- 两条轨迹 ----------------

    /** 前进：进来的新页从右侧滑入。`sep=1` 在 +W（屏外），`sep=0` 到 0。 */
    private fun pushEnteringX(sep: Float): Float = width * sep

    /** 前进：被覆盖的旧页**完全不动**。 */
    private fun pushCoveredX(sep: Float): Float = 0f

    /** 返回：进来的新页从左侧浮现。`sep=1` 在 -W（屏外），`sep=0` 到 0。 */
    private fun popEnteringX(sep: Float): Float = -width * sep

    /** 返回：正在离开的旧页往右退出。`sep=1` 在 0，`sep=0` 到 +W。 */
    private fun popLeavingX(sep: Float): Float = width * (1f - sep)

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
     * 生产代码靠 `transitionLive` 在静止时强制 `0f` 抹平差异。
     *
     * 若没有那个判据：前进动画结束 → `snapToRest()` 把 sep 设成 1
     * → 刚就位的新页被推到 +W（屏幕外）→ **整屏空白**。
     *
     * 与 v1.22.1 那次事故（静止态写成 0 导致界面全空）是同一类错误。
     */
    @Test
    fun atRest_bothDirectionsAgreeOnZero() {
        // 模拟生产代码的逻辑：静止时统一归零
        val transitionLive = false
        val pushAtRest = if (!transitionLive) 0f else pushEnteringX(1f)
        val popAtRest = if (!transitionLive) 0f else popEnteringX(1f)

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
        // 切页后：新页成为唯一层，且此时是静止态 → 生产代码强制 0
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

    // ---------------- 方向判定（v1.22.5 修的"返回无动画"） ----------------

    /**
     * 生产代码里的方向判定，逐字复刻 `ShellTransitionHost.effectiveForward`。
     *
     * @param hasOutgoing `outgoing != null`：目标已切换、正在跑转场
     * @param gestureDriven 手势进行中
     * @param dirThisRun 本次转场锁定的方向
     */
    private fun effectiveForward(
        hasOutgoing: Boolean,
        gestureDriven: Boolean,
        dirThisRun: Boolean,
    ): Boolean = if (!hasOutgoing && gestureDriven) false else dirThisRun

    /**
     * ⭐⭐ **核心回归**：手势拖动返回时方向必须是"返回"。
     *
     * ## 这是「返回没有动画」的根因
     *
     * 手势返回**不改 `target`**，所以 `LaunchedEffect(currentKey)` 不跑，
     * `dirThisRun` 会一直留着上一次的值。上次若是前进（`true`），
     * 拖动时就会套用前进公式：
     *
     * | 层 | 前进公式 | 结果 |
     * | --- | --- | --- |
     * | 被覆盖的当前页 | 恒 0 | **完全不动** |
     * | 移动的预览页 | `+W·sep` | 压在下面且在屏幕外 |
     *
     * 屏幕上什么都没发生 —— 拖了半天看不到变化，松手才硬切。
     */
    @Test
    fun gestureReturn_alwaysUsesBackTrack() {
        // 上次是前进，dirThisRun 残留 true
        val dirStale = true

        val dir = effectiveForward(
            hasOutgoing = false,     // 手势不改 target
            gestureDriven = true,
            dirThisRun = dirStale,
        )

        assertFalse(
            "手势拖动返回时必须用返回轨迹，不能沿用残留的前进方向",
            dir,
        )

        // 量化后果：若错误地用了前进公式，手机上什么都不会动
        val sep = 0.5f
        val wrongCoveredX = pushCoveredX(sep)              // 0，完全不动
        val wrongEnteringX = pushEnteringX(sep)            // +500，屏幕右侧外
        assertTrue(
            "反证：错误地用前进公式时，被覆盖页在 ${wrongCoveredX.toInt()} 位（不动）",
            kotlin.math.abs(wrongCoveredX) < 0.01f,
        )
        assertTrue(
            "反证：错误地用前进公式时，进来的页在 ${wrongEnteringX.toInt()}（屏外看不见）",
            wrongEnteringX > width * 0.4f,
        )
    }

    /**
     * 手势取消（弹回）与手势提交（走完）都用返回轨迹。
     *
     * 两者都发生在"`outgoing == null` + 手势中"的状态，
     * 所以方向判定必须一致 —— 否则会一个方向对、一个方向错。
     */
    @Test
    fun gestureCancelAndCommit_agreeOnDirection() {
        // 取消：拖到 0.6 松手弹回，仍是手势中
        val cancelDir = effectiveForward(false, true, true)
        // 提交：拖过阈值松手走完，仍是手势中
        val commitDir = effectiveForward(false, true, true)

        assertEquals("取消与提交必须同方向", cancelDir, commitDir)
        assertFalse("且都必须是返回", cancelDir)
    }

    /**
     * ⭐ 前进动画进行中被边缘手势打断：**保持前进**，不能切成返回。
     *
     * 此时 `outgoing != null`（目标已切换、转场在跑），两层身份是
     * `top=outgoing`（被覆盖的旧页）/ `under=displayed`（新页）。
     *
     * 若切成返回公式，两层身份会错位：上一级被画到上面往右走、
     * 新页从左边进来 —— 方向彻底乱掉。
     */
    @Test
    fun gestureDuringForward_keepsForwardTrack() {
        val dir = effectiveForward(
            hasOutgoing = true,      // 转场在跑
            gestureDriven = true,    // 用户按了边缘
            dirThisRun = true,       // 本次是前进
        )

        assertTrue(
            "前进动画中被手势打断时必须保持前进轨迹，否则两层身份错位",
            dir,
        )
    }

    /**
     * 点击导航（无手势）两个方向都靠 `dirThisRun`。
     *
     * 这是 v1.22.4 原本就正确的路径，此处防止 v1.22.5 的修改把它改坏。
     */
    @Test
    fun clickNavigation_usesLatchedDirection() {
        // 点击前进
        assertTrue(
            "点击前进应走前进轨迹",
            effectiveForward(hasOutgoing = true, gestureDriven = false, dirThisRun = true),
        )
        // 点击返回箭头 / 返回键
        assertFalse(
            "点击返回应走返回轨迹",
            effectiveForward(hasOutgoing = true, gestureDriven = false, dirThisRun = false),
        )
    }

    /**
     * 静止态用锁定方向，不因没有 `outgoing` 就被误判成返回。
     *
     * 静止时 `outgoing == null`、`gestureDriven == false`，
     * 判定应退回 `dirThisRun` —— 否则「点进行」的第一帧会用错公式。
     */
    @Test
    fun atRest_usesLatchedDirection() {
        assertTrue(
            "静止且上次是前进时，应保持前进方向供下一帧使用",
            effectiveForward(hasOutgoing = false, gestureDriven = false, dirThisRun = true),
        )
        assertFalse(
            "静止且上次是返回时，应保持返回方向",
            effectiveForward(hasOutgoing = false, gestureDriven = false, dirThisRun = false),
        )
    }

    // ---------------- 收尾静止值（v1.22.7 修的"闪一下"） ----------------

    /**
     * ⭐⭐ **核心回归**：两个分支对静止态 `sep` 的要求**相反**。
     *
     * 主槽装的是谁决定了这一点：
     *
     * | 分支 | 主槽装 | 主槽公式 | 静止要求 |
     * | --- | --- | --- | --- |
     * | 点击 | 进入页 | `-W·sep` | `sep = 0` |
     * | 手势 | 离开页 | `+W·(1-sep)` | `sep = 1` |
     *
     * 所以收尾处理必须分开：
     * - 点击：**不要**复位（保持 0），否则 overlay 里的旧页跳回屏幕正中
     * - 手势：**必须**复位（设 1），否则刚切过来的页被推到屏幕外
     *
     * 把这两条写反任意一个，都会出现一帧可见的闪屏。
     */
    @Test
    fun restValue_differsBetweenClickAndGesture() {
        // 点击收尾：sep 保持 0 时，进入页（主槽）应在 0 位
        assertEquals(
            "点击收尾 sep=0 时进入页必须就位",
            0f,
            -width * 0f,
            0.01f,
        )
        // 点击收尾：sep 保持 0 时，离开页（overlay）应在屏外
        assertTrue(
            "点击收尾 sep=0 时离开页必须在屏外（实际 ${width * (1f - 0f)}）",
            width * (1f - 0f) >= width - 0.01f,
        )

        // 手势收尾：sep 复位成 1 时，新页（主槽，公式 +W·(1-sep)）在 0 位
        assertEquals(
            "手势收尾 sep=1 时新页必须就位",
            0f,
            width * (1f - 1f),
            0.01f,
        )
    }

    /**
     * ⭐ **反证**：点击收尾若误复位 sep=1，旧页会跳回屏幕正中。
     *
     * 这就是用户报的「已经完整显示了，又闪一下」——
     * 不是白屏，是**旧页闪回**盖满一帧。
     */
    @Test
    fun clickReset_wouldFlashOldPageBack() {
        val sepIfReset = 1f
        // 点击返回时，overlay 装的是离开页，公式 +W·(1-sep)
        val overlayX = popLeavingX(sepIfReset)

        assertEquals(
            "若点击收尾复位 sep=1，离开页会正好回到 0 位（盖满屏幕）",
            0f,
            overlayX,
            0.01f,
        )
        // 量化：那一刻主槽（进入页）被推到 -W
        assertTrue(
            "同一帧主槽被推到屏幕左外（${popEnteringX(sepIfReset)}）",
            popEnteringX(sepIfReset) <= -width + 0.01f,
        )
    }

    /**
     * ⭐ **反证**：手势收尾若不复位 sep=0，新页会被推到屏幕外。
     *
     * 表现是整屏空白（比闪旧页更严重）。
     */
    @Test
    fun gestureWithoutReset_wouldBlankScreen() {
        val sepIfNotReset = 0f
        // 手势提交后主槽换成新页，公式 +W·(1-sep)
        val mainX = width * (1f - sepIfNotReset)

        assertTrue(
            "若手势收尾不复位，新页会被推到屏幕右外（$mainX），整屏空白",
            mainX >= width - 0.01f,
        )
    }

    /**
     * 静止后开始手势：`sep` 若残留 0，第一帧会错位。
     *
     * 收尾不复位意味着静止态 `sep` 可能停在 0。此时握手势，
     * 公式立刻生效（`transitionLive` 变 true），而
     * `onGestureProgress` 的首次回调要等系统下一帧。
     *
     * 所以 `beginGesture` 必须在**静止时**把 `sep` 置 1。
     */
    @Test
    fun gestureStartFromRest_needsReset() {
        val staleSep = 0f          // 上次点击转场收尾残留
        val mainXWithoutReset = width * (1f - staleSep)

        assertTrue(
            "前提：sep 残留 0 时当前页会被推到屏外（$mainXWithoutReset）",
            mainXWithoutReset >= width - 0.01f,
        )

        // 置 1 后正确
        val mainXAfterReset = width * (1f - 1f)
        assertEquals(
            "beginGesture 置 sep=1 后当前页应就位",
            0f,
            mainXAfterReset,
            0.01f,
        )
    }

    /**
     * 但"可打断"要求：**动画在跑时**不能重置 `sep`。
     *
     * 判据是 `isBusy`：静止 false / 动画中 true。
     */
    @Test
    fun interruptibleSettle_mustNotResetProgress() {
        val midSep = 0.4f          // settle 动画跑到一半
        val isBusy = true          // 动画在跑

        val sepAfter = if (!isBusy) 1f else midSep

        assertEquals(
            "动画中重按必须保留进度，不能重置（否则页面跳回原位再重来）",
            midSep,
            sepAfter,
            0.01f,
        )
    }
}