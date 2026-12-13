/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 封面指纹与传输能力（第十二轮任务六）。
 *
 * 两个都是"判错了不会崩，只会静默出错"的类型：
 * - 指纹错 → 封面闪一下（或永远复用旧图，看起来像"封面不更新"）
 * - 能力错 → 按钮灰掉或点了没反应
 *
 * 所以边界必须钉死。
 */
class CoverFingerprintTest {

    // ---------------- 采样坐标 ----------------

    /**
     * ⭐ **采样点必须落在图内，且不贴边**。
     *
     * 公式 `(i+1) * size / 7`：把边长分 7 段，取第 1~6 段的端点。
     * 若写成 `(i+1) * size / 6`，i=5 时会得到 size（**越界**）——
     * 这正是本测试要防的错误。
     *
     * ⚠️ "不贴边"只在图足够大时成立：size=7 时最后一点正好落在 size-1。
     * 那种尺寸不用于封面（实际会降采样到 320），所以只对常规尺寸断言。
     */
    @Test
    fun samplePointsAreInsideAndNotOnEdge() {
        val w = 320
        for (i in 0 until CoverFingerprint.GRID) {
            val x = CoverFingerprint.sampleX(i, w)
            assertTrue("x=$x 必须 >= 0", x >= 0)
            assertTrue("x=$x 必须 < $w（否则 getPixel 越界）", x < w)
            assertTrue("x=$x 不能是 0（贴左边缘）", x > 0)
            assertTrue("x=$x 不能是 w-1（贴右边缘）", x < w - 1)
        }
    }

    /**
     * ⭐⭐ **绝不能越界** —— 这是 `/6` 与 `/7` 的分界。
     *
     * 用极大与极小尺寸各测一遍：`getPixel` 越界会直接抛
     * `IllegalArgumentException`，而它发生在渲染路径上。
     */
    @Test
    fun samplePointsNeverGoOutOfBounds() {
        listOf(1, 2, 6, 7, 8, 9, 13, 32, 320, 1080, 4096).forEach { size ->
            for (i in 0 until CoverFingerprint.GRID) {
                val p = CoverFingerprint.sampleX(i, size)
                assertTrue(
                    "size=$size i=$i → $p 必须落在 [0,$size)",
                    p in 0 until size,
                )
            }
        }
    }

    /** 采样点必须**严格递增**（否则会重复采样同一个像素，降低判别力）。 */
    @Test
    fun samplePointsAreStrictlyIncreasing() {
        val w = 320
        val xs = (0 until CoverFingerprint.GRID).map { CoverFingerprint.sampleX(it, w) }
        xs.zipWithNext().forEach { (a, b) ->
            assertTrue("采样点必须递增：$a → $b", b > a)
        }
    }

    /** 小尺寸图也要能取到合法坐标（封面降采样到 320，但缩略图可能更小）。 */
    @Test
    fun smallImageStillProducesValidPoints() {
        listOf(7, 8, 13, 32).forEach { size ->
            for (i in 0 until CoverFingerprint.GRID) {
                val p = CoverFingerprint.sampleX(i, size)
                assertTrue("size=$size i=$i → $p 必须落在 [0,$size)", p in 0 until size)
            }
        }
    }

    // ---------------- 哈希稳定性 ----------------

    /**
     * ⭐⭐ **同一张图必须算出同一个指纹**。
     *
     * 这是整个机制的立身之本：若不稳定，每帧都会认为"封面换了"，
     * 于是不停重建 Bitmap —— 表现为封面闪烁 + CPU 飙高。
     */
    @Test
    fun sameImageGivesSameFingerprint() {
        val px = checkerboard(320, 320)
        val a = CoverFingerprint.compute(320, 320) { x, y -> px[y][x] }
        val b = CoverFingerprint.compute(320, 320) { x, y -> px[y][x] }
        assertEquals("同一张图两次计算必须一致", a, b)
        assertNotEquals("正常图不该算出 0（0 是失败哨兵）", 0L, a)
    }

    /**
     * ⭐ **不同图应算出不同指纹**。
     *
     * 只需要"几乎不可能撞" —— 理论上会撞，实务上 36 个采样点
     * 足够区分真实场景里的不同封面。
     */
    @Test
    fun differentImagesGiveDifferentFingerprints() {
        // ⚠️ 图案必须选得**在采样点上真正不同**。
        //
        // 第一版用 (x+y)%2 与 (x/8+y/8)%2 做对比，结果撞了 ——
        // 不是哈希有问题，而是这两个图案在 36 个采样点上**取值完全一样**
        // （采样点固定为 45,91,137,182,228,274，两种周期性恰好同奇偶）。
        // 那次失败是测试设计错误，不是实现缺陷。

        // 左半黑 / 右半白 —— 采样点横跨中线，必然前几列与后几列不同
        val a = CoverFingerprint.compute(320, 320) { x, _ -> if (x < 160) 0 else 0xFFFFFFFF.toInt() }
        // 上半黑 / 下半白
        val b = CoverFingerprint.compute(320, 320) { _, y -> if (y < 160) 0 else 0xFFFFFFFF.toInt() }

        assertNotEquals("左右分界与上下分界不应撞指纹", a, b)
    }

    /** 同一张图但**整体反色**，也必须区分（这是真实场景：不同专辑的不同封面）。 */
    @Test
    fun invertedImageGivesDifferentFingerprint() {
        val a = CoverFingerprint.compute(320, 320) { x, y -> (x * 3 + y * 5) and 0xFF }
        val b = CoverFingerprint.compute(320, 320) { x, y -> ((x * 3 + y * 5) and 0xFF) xor 0xFF }
        assertNotEquals("整体反色必须改变指纹", a, b)
    }

    /**
     * ⭐ **单点差异也必须能区分**。
     *
     * 若哈希只对"大面积变化"敏感，两张相似封面（同一专辑不同曲目）
     * 会被判成同一张 —— 于是封面不更新。
     */
    @Test
    fun singlePixelDifferenceIsDetected() {
        val base = Array(320) { y -> IntArray(320) { x -> (x * 7 + y * 13) and 0xFF } }
        val a = CoverFingerprint.compute(320, 320) { x, y -> base[y][x] }

        // 只改第一个采样点的颜色
        val sx = CoverFingerprint.sampleX(0, 320)
        val sy = CoverFingerprint.sampleY(0, 320)
        val mutated = Array(320) { y -> base[y].copyOf() }
        mutated[sy][sx] = base[sy][sx] xor 0x00FF0000

        val b = CoverFingerprint.compute(320, 320) { x, y -> mutated[y][x] }
        assertNotEquals("单个采样点变化必须改变指纹", a, b)
    }

    // ---------------- 失败路径 ----------------

    /**
     * ⭐ **尺寸非法 → 返回 0**（不是抛异常）。
     *
     * 硬件位图的 `getPixel` 会抛；封面处理必须容错，
     * 一张图读不出来不该让整个悬浮窗重建流程崩掉。
     */
    @Test
    fun invalidSizeReturnsZero() {
        assertEquals("宽 0 → 0", 0L, CoverFingerprint.compute(0, 320) { _, _ -> 1 })
        assertEquals("高 0 → 0", 0L, CoverFingerprint.compute(320, 0) { _, _ -> 1 })
        assertEquals("负宽 → 0", 0L, CoverFingerprint.compute(-5, 320) { _, _ -> 1 })
    }

    /** 取像素抛异常 → 返回 0（哨兵），不向外传播。 */
    @Test
    fun exceptionReturnsZero() {
        val r = CoverFingerprint.compute(320, 320) { _, _ -> error("hardware bitmap") }
        assertEquals("异常时必须返回 0 而不是崩溃", 0L, r)
    }

    /**
     * 0 是"未知"哨兵 —— 调用方据此**不复用**旧封面。
     *
     * 若把 0 当成正常指纹，两张都算失败的封面会被判成"同一张"。
     */
    @Test
    fun zeroMeansUnknownNotAValidFingerprint() {
        val failed = CoverFingerprint.compute(0, 0) { _, _ -> 0 }
        assertEquals("失败必须是 0", 0L, failed)
    }

    private fun checkerboard(w: Int, h: Int): Array<IntArray> =
        Array(h) { y -> IntArray(w) { x -> if ((x / 4 + y / 4) % 2 == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() } }
}

/**
 * 传输能力位判定。
 *
 * 位运算最容易错的是优先级，而这里错一位就是"按钮灰了/点了没反应"。
 */
class TransportActionsTest {

    /** 标准的 action 位（与 `PlaybackState.ACTION_*` 同值，此处不引用 Android 类型）。 */
    private val SEEK = 256L
    private val SKIP_PREV = 16L
    private val SKIP_NEXT = 32L
    private val PLAY_PAUSE = 512L

    /** 正常情况：多个能力同时存在。 */
    @Test
    fun detectsPresentAction() {
        val actions = SEEK or SKIP_NEXT or PLAY_PAUSE
        assertTrue("SEEK 在掩码里", TransportActions.has(actions, SEEK))
        assertTrue("SKIP_NEXT 在掩码里", TransportActions.has(actions, SKIP_NEXT))
        assertTrue("PLAY_PAUSE 在掩码里", TransportActions.has(actions, PLAY_PAUSE))
    }

    /** 能力不存在时返回 false（否则按钮可点但没反应）。 */
    @Test
    fun detectsAbsentAction() {
        val actions = SEEK or PLAY_PAUSE
        assertFalse("SKIP_PREV 不在掩码里", TransportActions.has(actions, SKIP_PREV))
    }

    /**
     * ⭐⭐ **`null` 必须返回 false**。
     *
     * 播放器没上报能力时，宁可按钮灰掉，也不要"点了没反应" ——
     * 后者会让用户以为 App 坏了。
     */
    @Test
    fun nullActionsMeansNoCapability() {
        assertFalse(TransportActions.has(null, SEEK))
        assertFalse(TransportActions.has(null, PLAY_PAUSE))
    }

    /**
     * ⭐ **`actions == 0` 与 `null` 是两种不同状态**。
     *
     * - `null`：没上报 → 保留按钮但禁用
     * - `0`：报了，但什么都不会 → 可以隐藏整个传输栏
     */
    @Test
    fun zeroIsReportedEmptyButDifferentFromNull() {
        assertTrue("0 = 报了但为空", TransportActions.isReportedEmpty(0L))
        assertFalse("null = 没报，不是'报空'", TransportActions.isReportedEmpty(null))
        assertFalse("有值就不是空", TransportActions.isReportedEmpty(SEEK))

        // 两者对 has() 的效果相同，但语义不同
        assertFalse(TransportActions.has(0L, SEEK))
        assertFalse(TransportActions.has(null, SEEK))
    }

    /**
     * 位运算不能串位 —— 借一位不应误判成另一项能力。
     *
     * 这条覆盖"掩码构造写错"的经典 bug：把 `1 shl n` 写成相邻位。
     */
    @Test
    fun bitsAreNotConfused() {
        // 只有 SKIP_PREV 这一位
        val onlyPrev = SKIP_PREV
        assertTrue(TransportActions.has(onlyPrev, SKIP_PREV))
        assertFalse("不应误判 SKIP_NEXT", TransportActions.has(onlyPrev, SKIP_NEXT))
        assertFalse("不应误判 SEEK", TransportActions.has(onlyPrev, SEEK))
        assertFalse("不应误判 PLAY_PAUSE", TransportActions.has(onlyPrev, PLAY_PAUSE))
    }

    /** 全部位都置上时应全部为 true。 */
    @Test
    fun allBitsSet() {
        val all = SEEK or SKIP_PREV or SKIP_NEXT or PLAY_PAUSE
        listOf(SEEK, SKIP_PREV, SKIP_NEXT, PLAY_PAUSE).forEach {
            assertTrue("位 $it 应存在", TransportActions.has(all, it))
        }
    }

    /**
     * 判据不能用 `==` 代替 `and`。
     *
     * 若写成 `actions == action`，那么"多种能力并存"时全部判假 ——
     * 这是最隐蔽的错误形态：单个能力的播放器正常，多能力的全灰。
     */
    @Test
    fun multipleCapabilitiesDoNotBreakDetection() {
        val actions = SEEK or PLAY_PAUSE
        assertFalse(
            "actions 有多位时，用 == 判定会漏（这里验证实现用的是 and）",
            actions == SEEK,
        )
        assertTrue("但 and 判定应正确", TransportActions.has(actions, SEEK))
    }
}