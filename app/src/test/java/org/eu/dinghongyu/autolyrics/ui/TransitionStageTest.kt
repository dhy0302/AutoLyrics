/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 转场舞台的两条不变式（v1.22.9）。
 *
 * ## 这个文件守的是什么
 *
 * 用户报：「从设置页 / 调试页返回歌词页，**歌词页已经出来了**，
 * 上一页又闪一下，然后才回到歌词页。」
 *
 * 根因不是位移公式，而是**角色判据比"换人"早了一帧**：
 * `isGestureDriven` 在 `commit()` 的 `finally` 里先翻 false，
 * 而舞台要等下一次重组才换人。夹在中间那一帧，离开页的角色翻成"进入"，
 * 位移从 `+W` 跳回 `0`、zIndex 翻成最上层 —— 满屏闪回。
 *
 * ## 两条不变式
 *
 * ### ① 静止态与 `sep` 无关
 *
 * 只要 `from == null`，那一页的位移恒为 0，与方向、与 `sep` 都无关。
 * 这条保证"切页 / 换舞台晚一帧"永远不会造成位移跳变。
 *
 * ### ② 换舞台的前后一帧必须像素相同
 *
 * 每一次 [Stage] 的切换，新舞台的坐标映射都必须与旧舞台给出同样的画面。
 * 这条一旦成立，"换舞台早一帧还是晚一帧"就完全不可见 ——
 * 于是所有时序竞态都被隔离在"看不见"的范围内。
 *
 * ## 关于"镜像实现"（v1.19.194 已消除）
 *
 * 位移与层级原先在这里被逐行复刻（`xOf` / `zOf` 各一份）。那份注释说
 * "一旦生产公式改了而这里没改，端点断言会一起失效，不会静默假绿" ——
 * **这句话是错的**：生产改了而镜像没改时，端点断言仍然基于镜像计算，
 * 照样通过。真正失效的只有"测试与产品之间的一致性"，而这一点没有任何
 * 断言能发现。
 *
 * 现在两者都调 [TransitionGeometry]，同一份代码。
 */
class TransitionStageTest {

    private val width = 1000f

    /** 一页在屏幕上的呈现（复刻 `xOf` / `zOf`）。 */
    private data class Look(val x: Float, val z: Float)

    /**
     * 渲染两页各自的坐标（静止时只返回 [to]）。
     *
     * ⭐ v1.19.194：`xOf` / `zOf` 不再手写，改为调生产 [TransitionGeometry]。
     *
     * 原先这里把两个公式逐行抄了一遍。抄对的版本与生产一致，
     * 但**生产改了对这里毫无影响** —— 测试继续绿，用户看到转场穿透或错位。
     * 这就是任务书 5.3 说的镜像测试。
     *
     * 现在唯一实现是 `TransitionGeometry`，生产与测试跑同一份代码。
     */
    private fun render(from: String?, to: String, forward: Boolean, sep: Float): Map<String, Look> {
        val running = from != null
        fun xOf(p: String): Float = TransitionGeometry.offsetOfRendered(
            isLeaving = p == from,
            forward = forward,
            width = width,
            sep = sep,
            running = running,
        )
        fun zOf(p: String): Float = TransitionGeometry.zOf(
            isLeaving = p == from,
            forward = forward,
            running = running,
        )
        return if (from == null) {
            mapOf(to to Look(xOf(to), zOf(to)))
        } else {
            mapOf(from to Look(xOf(from), zOf(from)), to to Look(xOf(to), zOf(to)))
        }
    }

    /**
     * 舞台切换是否**完全不可见**。
     *
     * 三条判据：
     * 1. 切换后仍在画面上的页，坐标必须与切换前一致。
     * 2. 页与页之间的**前后关系**必须保持（zIndex 的绝对值在只剩一页时
     *    没有意义，只有相对顺序有意义 —— 所以比的是 compareTo）。
     * 3. 切换前在、切换后消失的页必须**看不见**：要么已滑出屏幕，
     *    要么被一张「切换前就在它上面、且切换后仍铺满全屏」的页盖住。
     */
    private fun switchIsInvisible(
        before: Map<String, Look>,
        after: Map<String, Look>,
        label: String,
    ) {
        // ① 留下来的页坐标不变
        for ((page, look) in after) {
            val prev = before[page] ?: continue
            assertEquals("$label：$page 的 x 变了（${prev.x} → ${look.x}）", prev.x, look.x, 0.01f)
        }

        // ② 前后关系不变
        val common = after.keys.filter { before.containsKey(it) }
        for (i in common.indices) {
            for (j in i + 1 until common.size) {
                val a = common[i]
                val b = common[j]
                val orderBefore = before[a]!!.z.compareTo(before[b]!!.z)
                val orderAfter = after[a]!!.z.compareTo(after[b]!!.z)
                assertEquals(
                    "$label：$a 与 $b 的前后关系变了",
                    orderBefore,
                    orderAfter,
                )
            }
        }

        // ③ 被移除的页必须看不见
        for ((page, look) in before) {
            if (page in after) continue
            val offScreen = look.x >= width - 0.01f || look.x <= -width + 0.01f
            // 被盖住：切换后有页铺满全屏，且它切换前就在这一页上面
            val covered = after.any { (other, otherLook) ->
                other != page &&
                    otherLook.x == 0f &&
                    before[other] != null &&
                    before[other]!!.z > look.z
            }
            assertTrue(
                "$label：$page 被移除时仍可见（x=${look.x}, z=${look.z}）—— 会闪",
                offScreen || covered,
            )
        }
    }

    // ---------------- ① 静止态与 sep 无关 ----------------

    /**
     * ⭐ 静止态：无论 `sep` 停在哪、方向是哪，唯一那一页都必须正好在 0。
     *
     * 这是 v1.22.9 的核心解耦。旧实现在静止时仍按公式算，于是
     * "静止态 `sep` 该是 0 还是 1"变成必须靠时序保证的隐性契约 ——
     * 时序一错位，页面就从 0 跳到 ±W（整屏空白或闪回）。
     */
    @Test
    fun atRest_positionIsIndependentOfSepAndDirection() {
        for (sep in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            for (forward in listOf(true, false)) {
                val look = render(from = null, to = "A", forward = forward, sep = sep)["A"]!!
                assertEquals(
                    "静止态 sep=$sep forward=$forward 时页面必须正好在 0",
                    0f,
                    look.x,
                    0.01f,
                )
            }
        }
    }

    /** 静止态必须只渲染一页 —— 否则另一页停在半路就是"半屏旧页"。 */
    @Test
    fun atRest_onlyOnePageIsDrawn() {
        val scene = render(from = null, to = "A", forward = false, sep = 0f)
        assertEquals("静止态只该有一页", setOf("A"), scene.keys)
    }

    // ---------------- ② 换舞台必须像素不变 ----------------

    /**
     * ⭐⭐ **本文件最重要的一条**：手势提交后收拢成一页，画面必须完全不变。
     *
     * 这就是"歌词页已经出现了、上一页又闪一下"的直接守门人。
     *
     * 提交时 `sep = 0`：
     * ```
     * 收拢前  离开页 @+W（屏外，z=1）  目标页 @0（z=0）
     * 收拢后  只有目标页 @0
     * ```
     * 目标页坐标不变、离开页已在屏外 → 不可见。
     */
    @Test
    fun gestureCommit_collapseIsInvisible() {
        val before = render(from = "SET", to = "NONE", forward = false, sep = 0f)
        val after = render(from = null, to = "NONE", forward = false, sep = 0f)
        switchIsInvisible(before, after, "手势提交")
    }

    /**
     * ⭐⭐ **反向验证**：假如提交时收拢**不是**在 `sep = 0` 完成的，就会闪。
     *
     * 这条把"为什么必须等动画走到 0"量化下来。`sep` 停在 0.4 时收拢，
     * 离开页从 `+600` 直接消失 —— 屏幕上少了一大块正在移动的内容。
     */
    @Test
    fun gestureCommit_atMidSep_wouldBeVisible() {
        val before = render(from = "SET", to = "NONE", forward = false, sep = 0.4f)
        val after = render(from = null, to = "NONE", forward = false, sep = 0.4f)

        val leaving = before["SET"]!!
        assertTrue(
            "反证：sep=0.4 时离开页仍在屏内（x=${leaving.x}），此刻收拢必然可见",
            leaving.x < width - 0.01f,
        )
        assertNotEquals(
            "反证：此刻收拢会丢掉屏内内容",
            before.keys,
            after.keys,
        )
    }

    /**
     * ⭐ 点击导航的收尾：动画走到 0 后丢掉离开页，像素必须不变。
     *
     * 返回方向：离开页在 `+W`（屏外）；前进方向：离开页在 `0` 但**被新页盖住**。
     * 两种都必须不可见 —— 后者靠 z 序（新页 z=1 > 旧页 z=0）。
     */
    @Test
    fun clickNavigationSettle_isInvisible() {
        // 返回
        switchIsInvisible(
            render(from = "SET", to = "NONE", forward = false, sep = 0f),
            render(from = null, to = "NONE", forward = false, sep = 0f),
            "返回收尾",
        )
        // 前进：离开页在 0，但被进入页压住
        switchIsInvisible(
            render(from = "SET", to = "SUB", forward = true, sep = 0f),
            render(from = null, to = "SUB", forward = true, sep = 0f),
            "前进收尾",
        )
    }

    /**
     * ⭐ 转场**开始**也必须像素不变（静止 → 双页舞台）。
     *
     * 起点 `sep = 1`：
     * - 返回：离开页 `+W·(1-1) = 0`（原来就在 0）、进入页 `-W`（屏外）
     * - 前进：离开页恒 0（原来就在 0）、进入页 `+W`（屏外）
     */
    @Test
    fun transitionStart_isInvisible() {
        switchIsInvisible(
            render(from = null, to = "A", forward = false, sep = 1f),
            render(from = "A", to = "B", forward = false, sep = 1f),
            "返回起始",
        )
        switchIsInvisible(
            render(from = null, to = "A", forward = true, sep = 1f),
            render(from = "A", to = "B", forward = true, sep = 1f),
            "前进起始",
        )
    }

    /**
     * ⭐ 手势**起点的舞台切换**必须像素不变。
     *
     * 手势起点 `sep = 1`（[ShellTransitionController.beginGesture] 保证）：
     * 切换后离开页在 `+W·(1-1) = 0`、预览页在 `-W`（屏外）→ 不可见。
     *
     * ⚠️ 这条同时是 `beginGesture` 里那个"复位判据读在赋值之后"缺陷的守门人：
     * 若 `sep` 停在 0，切到双页舞台会让离开页跑到 `+W` → 本节直接红。
     */
    @Test
    fun gestureStart_requiresSepAtRest() {
        // 正确：sep=1 时切换不可见
        switchIsInvisible(
            render(from = null, to = "SET", forward = false, sep = 1f),
            render(from = "SET", to = "NONE", forward = false, sep = 1f),
            "手势起点(sep=1)",
        )

        // 反证：sep 停在 0 时切换，离开页会被推到屏幕外 —— 当前页瞬间消失
        val broken = render(from = "SET", to = "NONE", forward = false, sep = 0f)
        assertEquals(
            "反证：sep=0 时离开页会被推到 +W（当前页瞬间消失，露出歌词页）",
            width,
            broken["SET"]!!.x,
            0.01f,
        )
    }

    /**
     * ⭐ 手势取消（松手弹回）：收拢成一页也必须像素不变。
     *
     * 取消后 `cancel()` 把 `sep` 弹回 1，此时离开页在 0、预览页在 `-W`。
     */
    @Test
    fun gestureCancel_collapseIsInvisible() {
        switchIsInvisible(
            render(from = "SET", to = "NONE", forward = false, sep = 1f),
            render(from = null, to = "SET", forward = false, sep = 1f),
            "手势取消",
        )
    }

    // ---------------- 几何：任意进度不露底 ----------------

    /**
     * 任意进度下屏幕都被完整覆盖（两层都不透明，加位移没有缝隙）。
     *
     * 前进时离开页恒 0、进入页 `+W·sep`：并集 `[0, W·(1+sep)]` ⊇ `[0, W]` ✓
     * 返回时离开页 `+W·(1-sep)`、进入页 `-W·sep`：边缘恒相接 ✓
     */
    @Test
    fun everyProgress_coversWholeScreen() {
        var sep = 0f
        while (sep <= 1.0001f) {
            for (forward in listOf(true, false)) {
                val scene = render(from = "A", to = "B", forward = forward, sep = sep)
                val left = scene.values.minOf { it.x }
                val right = scene.values.maxOf { it.x + width }
                assertTrue(
                    "sep=$sep forward=$forward 时露出底板（覆盖 [$left, $right]）",
                    left <= 1f && right >= width - 1f,
                )
            }
            sep += 0.05f
        }
    }

    /** 返回方向：`sep=0.5` 时两页正好在中线相接（干净的推拉，不是"叠在一起"）。 */
    @Test
    fun pop_splitsAtMidpoint() {
        val scene = render(from = "A", to = "B", forward = false, sep = 0.5f)
        assertEquals("离开页左边缘", 500f, scene["A"]!!.x, 0.01f)
        assertEquals("进入页右边缘", 500f, scene["B"]!!.x + width, 0.01f)
    }

    /** 前进方向：被覆盖的旧页任何进度都不动（否则左边缘会露出歌词页）。 */
    @Test
    fun push_coveredPageNeverMoves() {
        var sep = 0f
        while (sep <= 1.0001f) {
            val scene = render(from = "A", to = "B", forward = true, sep = sep)
            assertEquals("sep=$sep 时被覆盖的旧页必须停在 0", 0f, scene["A"]!!.x, 0.01f)
            sep += 0.05f
        }
    }
}
