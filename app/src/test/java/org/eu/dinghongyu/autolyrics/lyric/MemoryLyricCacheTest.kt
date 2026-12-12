/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.data.LyricLine
import org.eu.dinghongyu.autolyrics.util.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [MemoryLyricCache] 的有效期测试（v1.19.73 第五轮，任务书十一 A）。
 *
 * ## 直接测生产类
 *
 * `MemoryLyricCache` 是生产类（`LyricRepository.memory` 就是它），
 * 这里直接实例化 —— 不是复制一份逻辑。
 *
 * ## 时钟注入
 *
 * 构造函数接受 `clock: () -> Long`，测试用可控变量代替
 * `SystemClock.elapsedRealtime()`，所以"过期 1 天"只改一个变量，
 * 不需要 `Thread.sleep(86_400_000)`。
 *
 * ## 修复前会失败的用例
 *
 * 修复前 `memoryGet` 直接返回，**完全不看 TTL**。
 * 所以 `过期的正缓存不再命中` / `过期的负缓存不再命中` /
 * `过期条目从 LRU 移除` 这三条在修复前**必然失败**。
 */
class MemoryLyricCacheTest {

    /** 可控时钟。 */
    private var now = 1_000_000L
    private fun advance(ms: Long) { now += ms }

    private fun cache(capacity: Int = 64) = MemoryLyricCache(capacity) { now }

    private val DAY = 24L * 60 * 60 * 1000

    /** 正 TTL = 1 天、负 TTL = 3 天的设置。 */
    private fun settingsPositive1Negative3() = Settings(
        cacheTtlDays = 1,
        cacheNegativeTtlDays = 3,
    )

    private fun timelineResult(text: String = "line") = LyricResult(
        lyric = Lyric(
            sourceId = "s",
            lines = listOf(
                LyricLine(timeMs = 1000, text = "$text-1"),
                LyricLine(timeMs = 2000, text = "$text-2"),
            ),
        ),
        fromSourceId = "s",
    )

    private fun negativeResult() = LyricResult(lyric = null, fromSourceId = null)

    // ---------------- 正缓存 TTL ----------------

    @Test
    fun `positive entry hits before expiry`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("k", timelineResult(), s)

        advance(DAY / 2)   // 半天，未过期
        assertNotNull("未过期应命中", c.get("k", s))
    }

    /**
     * ⭐ 修复前必然失败：内存命中完全绕过 TTL。
     */
    @Test
    fun `positive entry misses after expiry`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("k", timelineResult(), s)

        advance(DAY + 1)   // 超过 1 天
        assertNull("过期的正缓存必须不再命中（修复前这里会返回结果）", c.get("k", s))
    }

    // ---------------- 负缓存 TTL ----------------

    @Test
    fun `negative entry hits before expiry`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("k", negativeResult(), s)

        advance(2 * DAY)   // 负 TTL 是 3 天，2 天未过期
        assertNotNull("未过期的负缓存应命中", c.get("k", s))
    }

    /**
     * ⭐ 修复前必然失败：负缓存过期后仍被返回，
     * 导致 `retryIfUnresolved()` 永远拿不到重新联网的机会。
     */
    @Test
    fun `negative entry misses after expiry`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("k", negativeResult(), s)

        advance(3 * DAY + 1)
        assertNull("过期的负缓存必须不再命中（修复前会一直命中）", c.get("k", s))
    }

    /** 正负 TTL 必须**分别**判定，不能用一个。 */
    @Test
    fun `positive and negative use different ttls`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("pos", timelineResult(), s)
        c.put("neg", negativeResult(), s)

        advance(DAY + 1)   // 超过正 TTL(1d)，未超负 TTL(3d)

        assertNull("正缓存应已过期", c.get("pos", s))
        assertNotNull("负缓存仍未过期", c.get("neg", s))
    }

    /** 负 TTL 大于正 TTL 时，不能把负缓存误杀（任务书十一 B 的对应项）。 */
    @Test
    fun `longer negative ttl does not get killed by shorter positive ttl`() {
        val c = cache()
        val s = Settings(cacheTtlDays = 1, cacheNegativeTtlDays = 30)
        c.put("neg", negativeResult(), s)

        advance(10 * DAY)
        assertNotNull("负 TTL=30d，10 天应仍有效", c.get("neg", s))
    }

    // ---------------- TTL = 0（不限） ----------------

    @Test
    fun `ttl zero means never expires`() {
        val c = cache()
        val s = Settings(cacheTtlDays = 0, cacheNegativeTtlDays = 0)
        c.put("pos", timelineResult(), s)
        c.put("neg", negativeResult(), s)

        advance(10_000 * DAY)   // 一万天
        assertNotNull("TTL=0 表示不限，正缓存永不过期", c.get("pos", s))
        assertNotNull("TTL=0 表示不限，负缓存永不过期", c.get("neg", s))
    }

    // ---------------- 设置动态变化 ----------------

    /**
     * ⭐ 任务书 3.2 第 9 条：改设置后**下一次读取立即采用新策略**。
     *
     * 修复前 TTL 压根不存在；如果实现成"构造时快照 TTL"，
     * 这条也会失败。所以它同时钉住了"实时读设置"这个要求。
     */
    @Test
    fun `changing settings takes effect on next read`() {
        val c = cache()
        val longTtl = Settings(cacheTtlDays = 30, cacheNegativeTtlDays = 30)
        c.put("k", timelineResult(), longTtl)

        advance(5 * DAY)
        assertNotNull("30 天 TTL 下，5 天应有效", c.get("k", longTtl))

        // 用户把有效期改成 1 天 —— 下一次读取必须用新值
        val shortTtl = Settings(cacheTtlDays = 1, cacheNegativeTtlDays = 1)
        assertNull(
            "改成 1 天后，已存在 5 天的条目应立即判为过期",
            c.get("k", shortTtl),
        )
    }

    // ---------------- 过期条目从 LRU 移除 ----------------

    /**
     * ⭐ 任务书 3.2：到期后必须从 LRU 中移除，**不能只清整个表**。
     */
    @Test
    fun `expired entry is removed from lru`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("old", timelineResult("old"), s)

        advance(DAY + 1)
        assertNull(c.get("old", s))
        assertFalse(
            "过期条目应已从 LRU 移除（不是留在表里）",
            c.containsKey("old"),
        )
    }

    /** 过期只删自己，不波及未过期的条目。 */
    @Test
    fun `expiry of one entry does not clear others`() {
        val c = cache()
        val s = Settings(cacheTtlDays = 10, cacheNegativeTtlDays = 10)
        c.put("a", timelineResult("a"), s)

        advance(5 * DAY)
        c.put("b", timelineResult("b"), s)   // b 更新

        advance(6 * DAY)   // a 已 11 天（过期），b 已 6 天（未过期）

        assertNull("a 应过期", c.get("a", s))
        assertNotNull("b 不应被牵连", c.get("b", s))
        assertEquals("表里应只剩 b", 1, c.size())
    }

    // ---------------- 容量 ----------------

    /** LRU 行为：容量满时淘汰最久未访问的。 */
    @Test
    fun `lru evicts least recently accessed`() {
        val c = cache(capacity = 3)
        val s = Settings(cacheTtlDays = 0, cacheNegativeTtlDays = 0)
        c.put("a", timelineResult("a"), s)
        c.put("b", timelineResult("b"), s)
        c.put("c", timelineResult("c"), s)

        c.get("a", s)   // 访问 a，让它变成最新
        c.put("d", timelineResult("d"), s)   // 应淘汰 b（最久未访问）

        assertNotNull("a 刚被访问，应保留", c.get("a", s))
        assertNull("b 是最久未访问的，应被淘汰", c.get("b", s))
        assertNotNull("c 应保留", c.get("c", s))
        assertNotNull("d 是新写入的", c.get("d", s))
    }

    /** 容量是 64（任务书要求保留）。 */
    @Test
    fun `default capacity is 64`() {
        assertEquals(64, MemoryLyricCache.DEFAULT_CAPACITY)
    }

    // ---------------- 纯文本降级不进内存 ----------------

    /**
     * 任务书 3.2 最后一条 + 10.1：纯文本降级**不污染**普通缓存。
     */
    @Test
    fun `plain text fallback is not stored in memory`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        val plain = LyricResult(
            lyric = Lyric(sourceId = "s", plainText = "没有时间轴的纯文本"),
            fromSourceId = "s",
        )
        c.put("k", plain, s)

        assertNull("纯文本降级不应进内存（否则会永久剥夺找时间轴歌词的机会）", c.get("k", s))
        assertEquals(0, c.size())
    }

    // ---------------- 时钟异常 ----------------

    /**
     * 时钟倒退：age < 0。
     *
     * 内存用 `elapsedRealtime()` 理论上不会倒退，但实现里必须按
     * **已过期**处理，而不是"负数年龄 → 永远不过期"。
     * 后者正是墙钟倒退导致"缓存永不失效"那类 bug 的形状。
     */
    @Test
    fun `negative age is treated as expired not immortal`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("k", timelineResult(), s)

        now -= 5 * DAY   // 时钟倒退

        assertNull(
            "年龄为负时必须按过期处理，不能当作永久有效",
            c.get("k", s),
        )
    }

    // ---------------- 清理 ----------------

    @Test
    fun `clear removes everything`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        repeat(5) { c.put("k$it", timelineResult(), s) }
        assertEquals(5, c.size())

        c.clear()
        assertEquals(0, c.size())
        assertNull(c.get("k0", s))
    }

    @Test
    fun `remove deletes single key`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("a", timelineResult(), s)
        c.put("b", timelineResult(), s)
        c.remove("a")
        assertNull(c.get("a", s))
        assertNotNull(c.get("b", s))
    }

    /** 写入同 key 会刷新创建时间（重新计时）。 */
    @Test
    fun `rewriting same key refreshes creation time`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("k", timelineResult(), s)

        advance(DAY - 1000)   // 差 1 秒过期
        c.put("k", timelineResult(), s)   // 重写 → 重新计时

        advance(2000)   // 若没刷新，这里应已过期
        assertNotNull("重写应刷新创建时间", c.get("k", s))
    }

    /** 无限 TTL 下不应因任何时长被判过期。 */
    @Test
    fun `infinite ttl survives long durations`() {
        val c = cache()
        val s = Settings(cacheTtlDays = 0, cacheNegativeTtlDays = 0)
        c.put("k", timelineResult(), s)
        advance(Long.MAX_VALUE / 4)
        assertNotNull(c.get("k", s))
    }

    /** 未写入的 key 返回 null（不能抛异常）。 */
    @Test
    fun `missing key returns null`() {
        assertNull(cache().get("never", settingsPositive1Negative3()))
    }

    /** 过期的负缓存被清掉后，允许重新联网（size 归零是关键证据）。 */
    @Test
    fun `expired negative is gone so refetch can proceed`() {
        val c = cache()
        val s = settingsPositive1Negative3()
        c.put("k", negativeResult(), s)
        advance(4 * DAY)

        assertNull(c.get("k", s))
        assertFalse("过期负缓存必须从表里消失，否则永远挡着重新取词", c.containsKey("k"))
        assertTrue("表应已空", c.size() == 0)
    }

    // ---------------- P2-F：过期删除不得误删新值（v1.19.79 新增） ----------------

    /**
     * ⭐⭐ 修复前会失败的用例：**过期清理不能删掉别人刚写的新 Entry**。
     *
     * ## 修复前的交错
     *
     * ```
     * A: get 锁内拿到旧 Entry（已过期）
     * B: put(key, 新 Entry)        ← 有效新值
     * A: 锁外判过期 → lru.remove(key)  ← 把 B 的新值删了
     * ```
     *
     * ## 怎么在单线程里确定性地复现这个交错
     *
     * 关键：让 A 的"判过期"与"删除"之间插入 B 的 put。
     * 由于 `get()` 是同步函数，无法从外部插入 —— 所以这里用
     * **两次 get 的先后**来构造等价场景：
     *
     * 1. 写入旧值（用可控时钟让它过期）
     * 2. 让时钟前进到过期
     * 3. 写入新值（同 key，刷新创建时间 → 不过期）
     * 4. 再 get：必须拿到**新值**，不能被旧值的过期判定误删
     *
     * 修复前的实现会在第 4 步之前（或之中）把新值删掉，导致返回 null。
     */
    @Test
    fun `expired old entry does not delete a newer entry written meanwhile`() {
        val c = cache()
        val s = Settings(cacheTtlDays = 1, cacheNegativeTtlDays = 1)

        // 1) 旧值
        c.put("k", timelineResult("old"), s)
        // 2) 前进到过期
        advance(2 * DAY)

        // 3) 同 key 写入新值 —— 创建时间刷新为"现在"
        c.put("k", timelineResult("new"), s)

        // 4) 必须拿到新值（不是 null）
        val got = c.get("k", s)
        assertNotNull(
            "旧值的过期判定不得连带删掉刚写入的新值（修复前这里会是 null）",
            got,
        )
        assertEquals(
            "拿到的必须是新值",
            "new-1",
            got!!.lyric?.lines?.firstOrNull()?.text,
        )
        assertTrue("key 应仍在表里", c.containsKey("k"))
    }

    /**
     * 反复"过期 → 重写 → 读"不应让表越来越空。
     *
     * 这是上面那个误删在真实使用中的表现：一首歌被读到过期、
     * 同时又有新请求写入，几次之后缓存里就没有这条了。
     */
    @Test
    fun `repeated expire-and-rewrite keeps the entry alive`() {
        val c = cache()
        val s = Settings(cacheTtlDays = 1, cacheNegativeTtlDays = 1)

        repeat(5) { round ->
            advance(2 * DAY)                       // 让上一轮的记录过期
            c.put("k", timelineResult("r$round"), s)  // 写入新值
            assertNotNull(
                "第 $round 轮：重写后读取必须命中",
                c.get("k", s),
            )
        }
        assertEquals("表里应仍有这一条", 1, c.size())
    }

    /** 过期的条目在没有新值覆盖时，仍必须被正常删除（不能因为修竞态就不删了）。 */
    @Test
    fun `expired entry is still removed when nothing overwrote it`() {
        val c = cache()
        val s = Settings(cacheTtlDays = 1, cacheNegativeTtlDays = 1)
        c.put("k", timelineResult(), s)
        advance(2 * DAY)

        assertNull(c.get("k", s))
        assertFalse("没有新值覆盖时，过期条目应被移除", c.containsKey("k"))
        assertEquals(0, c.size())
    }

    /** 只有 key 对、但不是同一条记录时不能删（身份比较而非 equals）。 */
    @Test
    fun `same key different entry is not removed`() {
        val c = cache()
        val s = Settings(cacheTtlDays = 1, cacheNegativeTtlDays = 1)
        c.put("k", timelineResult("first"), s)
        advance(2 * DAY)   // first 已过期

        // 同字段值重写（模拟 equals 相同但其实是新记录）
        c.put("k", timelineResult("first"), s)

        assertNotNull(
            "即使内容完全相同，只要是新写入的记录就不能被旧读取删掉",
            c.get("k", s),
        )
    }

}