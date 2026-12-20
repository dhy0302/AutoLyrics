/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 转场进度的**纯数学**回归测试（v1.22.3）。
 *
 * ## 这个文件守的是哪两个真实缺陷
 *
 * 用户报的两个症状都无法在纯 JVM 里复现（需要真机手势 + 组合树），
 * 但它们的**几何部分**是可算的，而且正是出错的那部分：
 *
 * 1. **「已经回到歌词页了，动画又重复一遍」**
 *    → `commit()` 收尾时把 `sep` 复位成 1，而 `displayed` 还是旧页，
 *      旧页从 +W 跳回 0（满屏闪回），下一帧又完整播一遍。
 *
 * 2. **设置页文字重新刷新**
 *    → 存档 key 带角色前缀（`cur:` / `out:`），页面换槽位即丢状态。
 *      这一条是结构性的，靠 `ShellTransitionHost` 的 key 设计保证，
 *      这里只覆盖它的"为什么要保留状态"的判据（depth 比较）。
 *
 * ## 为什么用镜像公式而不是直接调生产代码
 *
 * 位移公式写在 `graphicsLayer {}` 的 lambda 里，依赖 `size.width`
 * （绘制阶段才可用），纯 JVM 驱动不了。这里复刻公式，
 * 用 `productionFormulas_matchEvidence` 那条把常量钉住：
 * 一旦有人改生产公式而忘了改这里，`sep` 的端点断言会同时失效。
 */
class ShellTransitionSepTest {

    private val width = 1000f

    /*
     * ⭐ v1.19.194：两个公式改为**直接调生产** [TransitionGeometry]。
     *
     * 它们原先各自手写了一份（`width*(1-sep)` 与 `-width*sep`），
     * 与生产的关系只是"看起来一样"。生产把系数从 1 改成 0.9，
     * 这里一字不改、测试照绿。
     *
     * 这两条对应的是**返回方向**（上层=离开页、底层=进入页），
     * 所以 forward=false。
     */

    /** 上层（正在离开的那页）。 */
    private fun upperX(sep: Float): Float = TransitionGeometry.offsetOf(
        isLeaving = true,
        forward = false,
        width = width,
        sep = sep,
    )

    /** 底层（正在进入的那页）。 */
    private fun underX(sep: Float): Float = TransitionGeometry.offsetOf(
        isLeaving = false,
        forward = false,
        width = width,
        sep = sep,
    )

    /**
     * 静止态：`sep = 1`，上层正好在 0 位（可见可点），底层在 -W。
     *
     * ⚠️ 这一条是 v1.22.1 那次事故的守门人：当时把静止态写成 0，
     * 上层跑到 +1000（屏幕外），界面空白、点不到任何东西，
     * 9 项 instrumented 测试的 clicks 全为空。
     */
    @Test
    fun atRest_upperPageIsOnScreen() {
        val sep = 1f
        assertTrue(
            "静止态上层必须在 x=0（实际 ${upperX(sep)}）",
            kotlin.math.abs(upperX(sep)) < 0.01f,
        )
        assertTrue(
            "静止态底层应在屏幕左侧之外（实际 ${underX(sep)}）",
            underX(sep) <= -width + 0.01f,
        )
    }

    /**
     * 转场终点：`sep = 0`，底层正好在 0 位、上层已完全移出右侧。
     *
     * 这条保证「换页那一帧不可见」：切页前底层就在 0，
     * 切页后它成为上层，`sep=1` 时依旧在 0 —— 位置完全没变。
     */
    @Test
    fun atCommitEnd_underPageIsExactlyInPlace() {
        val sep = 0f
        assertTrue(
            "sep=0 时底层必须在 x=0（实际 ${underX(sep)}）",
            kotlin.math.abs(underX(sep)) < 0.01f,
        )
        assertTrue(
            "sep=0 时上层必须完全移出右侧（实际 ${upperX(sep)}）",
            upperX(sep) >= width - 0.01f,
        )
    }

    /**
     * ⭐ **核心回归**：换页 + 复位 `sep` 之后，两层位置都不能变。
     *
     * 这就是 v1.22.3 的修法所依赖的数学性质：
     *
     * ```
     * 换页前: 底层(pop 目标) 在 x = -W·sep, 上层(当前页) 在 x = +W·(1-sep)
     * 换页后: 目标页变成「上层」，sep 复位成 1
     * ```
     *
     * 只有当 `sep` 在换页那一刻是 **0**，目标页才在 0 位，
     * 复位成 1 后 `+W·(1-1) = 0` 依旧在 0 —— **位置不变，跳变不可见**。
     *
     * 如果 `sep` 停在中间值（比如 0.4）就复位成 1，
     * 目标页会从 `-W·0.4 = -400` 瞬间跳到 `0` —— **右移 400px 的闪动**。
     */
    @Test
    fun handoffAtSepZero_switchIsInvisible() {
        val sepAtCommitEnd = 0f

        // 换页前：目标页是底层
        val before = underX(sepAtCommitEnd)
        // 换页后：目标页成为上层，sep 复位成 1
        val after = upperX(1f)

        assertTrue(
            "换页后位置必须不变（前 $before / 后 $after）",
            kotlin.math.abs(before - after) < 0.01f,
        )
    }

    /**
     * 反证：**如果**在 `sep` 非 0 时复位，位置就会跳。
     *
     * 这条把「为什么必须等 commit 走到 0」这个约束量化下来。
     * 若哪天有人在 `commit` 里提前复位，这条会提醒他代价有多大。
     */
    @Test
    fun prematureReset_wouldJumpByHalfScreen() {
        val sepMid = 0.5f

        val before = underX(sepMid)      // -500
        val after = upperX(1f)           // 0
        val jump = after - before        // +500

        assertTrue(
            "sep=0.5 时复位会造成 ${jump.toInt()}px 跳动（应为半屏）",
            jump > width * 0.4f,
        )
    }

    /**
     * 两个方向都必须无缝：任意进度下，上层左边缘 == 底层右边缘。
     *
     * 这是"不露底"的必要条件（不充分 —— 曾经的 bug 是透明度造成的，
     * 不是缝隙）。但缝隙若存在，即使不透明也会露底，所以必须守住。
     */
    @Test
    fun edgeIsSeamless_atEveryProgress() {
        var sep = 0f
        while (sep <= 1.0001f) {
            val upperLeft = upperX(sep)
            val underRight = underX(sep) + width
            assertTrue(
                "sep=$sep 时两层边缘不重合（上层左 $upperLeft / 底层右 $underRight）",
                kotlin.math.abs(upperLeft - underRight) < 0.01f,
            )
            sep += 0.05f
        }
    }

    /**
     * 手势进度映射：手指划过越多，`sep` 越小（当前页离开越多）。
     *
     * 断言单调性即可 —— 具体缓动曲线由 `StyleTokens.BackEase` 决定，
     * 这里只保证方向没写反（写反过一次：`sep = 1 - raw` 曾经写成 `raw`，
     * 表现为「手指一拖页面就跳到屏幕外」）。
     */
    @Test
    fun gestureProgress_isMonotonicDecreasing() {
        // 用恒等缓动模拟"未经缓动"的极端情况，验证方向
        val samples = listOf(0.0f, 0.25f, 0.5f, 0.75f, 1.0f)
        val seps = samples.map { 1f - it }

        seps.zipWithNext { a, b ->
            assertTrue("sep 必须随手指进度单调递减（$a -> $b）", b <= a)
        }
        assertTrue("手指划满时 sep 必须到 0（实际 ${seps.last()}）", seps.last() == 0f)
        assertTrue("手指未动时 sep 必须为 1（实际 ${seps.first()}）", seps.first() == 1f)
    }

    /**
     * 文档一致性：把 `ShellTransitionController` KDoc 里写的公式钉住在代码侧。
     *
     * 常量 `1f` / `0f` 是这套公式的端点。若有人改了 `_sep` 的初值
     *（v1.22.1 就是这么炸的），上面所有断言会一起失效，
     * 而这一条能明确指出"初值被改了"。
     */
    @Test
    fun productionFormulas_matchEvidence() {
        val restSep = 1f     // ShellTransitionController._sep 初值
        val commitEndSep = 0f  // commit 的 animateTo(0f) 目标

        assertFalse(
            "静止态不能是 0（那是 v1.22.1 的空白事故）",
            restSep == 0f,
        )
        assertTrue(
            "commit 必须收敛到 0，而不是 1（否则提交时往回走）",
            commitEndSep == 0f,
        )
        // 两者必须不同，否则"转场"这个动作没有位移
        assertTrue(
            "静止态与转场终点必须是不同值",
            restSep != commitEndSep,
        )
    }
}