/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 屏幕度量缓存的测试（v1.19.201）。
 *
 * ## 这组测试要锁住什么
 *
 * 缓存类本身只有几行，但它的**价值全在"少查"**。而这个属性有个特点：
 * 一旦有人把 `get()` 改成每次都调 `load()`，功能上**完全正确**
 *（永远拿到最新度量），只是把每帧 3 次 Binder 调用又还回去了 ——
 * 编译通过、跑起来不崩、行为看不出差别，只有手感退化。
 *
 * 所以这里的核心断言是**调用计数**：给 N 次 `get`，`load` 只能跑预期的次数。
 * 没有这条断言，这次修复等于没有保护。
 */
class ScreenMetricsCacheTest {

    private fun metrics(w: Int = 1080, h: Int = 2400, navB: Int = 0) =
        ScreenMetricsCache.Metrics(
            width = w, height = h,
            navBarLeft = 0, navBarRight = 0, navBarBottom = navB,
        )

    /**
     * ⭐⭐ 核心：TTL 内重复读取只能查一次。
     *
     * 场景就是拖动：60 帧连续调 `get`，只该有 1 次真实查询。
     * 修复前是 60 帧 × 3 次 = 180 次。
     */
    @Test
    fun `repeated reads within ttl hit cache`() {
        val cache = ScreenMetricsCache(ttlMs = 500)
        var loads = 0
        repeat(60) { i ->
            cache.get(i.toLong()) { loads++; metrics() }
        }
        assertEquals("500ms 内的 60 次读取只能真实查询 1 次", 1, loads)
    }

    /** 过期后必须重查 —— 缓存不能变成"永不更新"。 */
    @Test
    fun `read after ttl reloads`() {
        val cache = ScreenMetricsCache(ttlMs = 500)
        var loads = 0
        cache.get(0) { loads++; metrics() }
        cache.get(499) { loads++; metrics() }
        assertEquals("499ms 仍在有效期内", 1, loads)
        cache.get(500) { loads++; metrics() }
        assertEquals("恰好 500ms 应判定过期并重查", 2, loads)
    }

    /**
     * ⭐ 过期后的重查必须**返回新值**，不能只更新内部状态。
     *
     * 旋转屏幕的场景：TTL 到期，`load` 返回横屏尺寸，调用方必须拿到横屏。
     */
    @Test
    fun `expiry returns the fresh value`() {
        val cache = ScreenMetricsCache(ttlMs = 100)
        val first = cache.get(0) { metrics(w = 1080, h = 2400) }
        assertNotNull("首次必须拿到度量", first)
        assertEquals(2400, first!!.height)

        // 转过屏了
        val second = cache.get(200) { metrics(w = 2400, h = 1080) }
        assertNotNull("过期后必须拿到度量", second)
        assertEquals("过期后必须拿到横屏高度", 1080, second!!.height)
        assertEquals("宽度同理", 2400, second.width)
    }

    /**
     * ⭐⭐ `load` 返回 null（度量未就绪）时**不得缓存空值**。
     *
     * 窗口刚 attach 时部分 ROM 会抛异常/返回空。若把 null 缓存 500ms，
     * 那 500ms 内所有 clamp 都直接 return，窗口位置完全不受约束
     *（用户能把它拖出屏幕）。
     *
     * 所以要求：null 不写入缓存，下一次 `get` 会重试。
     */
    @Test
    fun `null result is not cached`() {
        val cache = ScreenMetricsCache(ttlMs = 500)
        var loads = 0
        assertNull("首次未就绪应返回 null", cache.get(0) { loads++; null })
        val after = cache.get(1) { loads++; metrics() }
        assertNotNull("就绪后必须能拿到度量（说明 null 没被缓存）", after)
        assertEquals("两次都要真实查询", 2, loads)
    }

    /**
     * 已有缓存时若重查失败，应退回**旧值**而不是 null。
     *
     * 理由：旧值虽然可能陈旧，但"按旧屏幕尺寸夹一下"远好于
     * "完全不管，让窗口跑出屏幕"。这是刻意的降级方向。
     */
    @Test
    fun `load failure falls back to stale value`() {
        val cache = ScreenMetricsCache(ttlMs = 100)
        val good = cache.get(0) { metrics(h = 2400) }
        assertNotNull("首次必须拿到度量", good)
        assertEquals(2400, good!!.height)

        // 过期后查询失败
        val stale = cache.get(200) { null }
        assertNotNull("查询失败应退回旧值", stale)
        assertEquals("查询失败应退回旧值（保位置约束不失效）", 2400, stale!!.height)
    }

    /**
     * `invalidate()` 必须让下一次读取真的重查。
     *
     * 用在 `show()` —— 新窗口 attach 时不能让上一轮的缓存生效
     *（期间可能转过屏 / 改过分屏比例）。
     */
    @Test
    fun `invalidate forces reload`() {
        val cache = ScreenMetricsCache(ttlMs = 10_000)
        var loads = 0
        cache.get(0) { loads++; metrics(h = 2400) }
        assertEquals(1, loads)

        cache.invalidate()
        val after = cache.get(1) { loads++; metrics(h = 1080) }
        assertEquals("invalidate 后必须重查", 2, loads)
        assertNotNull("作废后重查必须拿到值", after)
        assertEquals("且拿到的是新值", 1080, after!!.height)
    }

    /**
     * `invalidate()` 之后再查询失败 → 返回 null（而不是旧值）。
     *
     * 与 [load failure falls back to stale value] 的区别：那边是"缓存还在，
     * 只是过期"，这边是"调用方明确宣布缓存作废"。作废后还返回旧值
     * 等于让 `invalidate` 失去意义。
     */
    @Test
    fun `invalidated cache returns null when load fails`() {
        val cache = ScreenMetricsCache(ttlMs = 10_000)
        cache.get(0) { metrics() }
        cache.invalidate()
        assertNull("明确作废之后不该再吐旧值", cache.get(1) { null })
    }

    /**
     * 时钟回拨（`nowMs` 变小）不得让缓存永久失效。
     *
     * 我们传的是 `SystemClock.uptimeMillis()`，它单调递增，正常不会回拨。
     * 但若有人换成 `currentTimeMillis()`（用户改系统时间就会回拨），
     * `nowMs - cachedAtMs` 会是负数 —— 那个条件下 "< ttlMs" 恒为 true，
     * 缓存**永不失效**。这里断言的是"回拨时行为保守"：
     * 要么重查、要么继续用旧值，但**不能崩溃或返回错乱值**。
     */
    @Test
    fun `clock going backwards does not corrupt`() {
        val cache = ScreenMetricsCache(ttlMs = 500)
        cache.get(1000) { metrics(h = 2400) }
        val r = cache.get(1) { metrics(h = 1080) }
        assertNotNull("回拨后必须还能拿到度量", r)
        val h = r!!.height
        assertTrue("值必须是两个合法高度之一，实际 $h", h == 2400 || h == 1080)
    }

    /**
     * `ttlMs = 0`（禁用缓存）时每次都要重查 —— 这条保证超时机制本身没写死。
     *
     * 顺带证明 `get` 的时间比较用的是参数而不是"恒真"的常量。
     */
    @Test
    fun `zero ttl disables caching`() {
        val cache = ScreenMetricsCache(ttlMs = 0)
        var loads = 0
        repeat(3) { cache.get(it.toLong()) { loads++; metrics() } }
        assertEquals("ttl=0 应当每次都查", 3, loads)
    }
}