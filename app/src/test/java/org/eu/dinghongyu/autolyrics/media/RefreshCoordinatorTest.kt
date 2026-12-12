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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * [RefreshCoordinator] 的行为测试（v1.19.73 第五轮，R5-01 / R5-05 / R5-06）。
 *
 * ## 这个测试与上一版的区别（重要）
 *
 * 上一轮我写过一个 `PlaybackRefreshConcurrencyTest`，里面**复制了一份**
 * `if (inFlight) pending = true else inFlight = true; do{...}while(pending)`
 * 的同步逻辑，然后测那份副本。
 *
 * 那等于**测试自己的规则**，生产代码改了它不会失败。
 * 任务书 9.2 明确禁止这种做法：「禁止测试复制生产逻辑」。
 *
 * 现在 `RefreshCoordinator` 是**生产类**（`PlaybackMonitor` 内部真正持有它），
 * 这个测试直接实例化它 —— 跑的是同一份代码。
 *
 * ## 上一版真正的缺陷（本测试要钉住的东西）
 *
 * `PlaybackMonitor` 里原本是：
 * ```
 * if (refreshInFlight) { pendingRefresh = true; return }
 * refreshInFlight = true          // ← 读-判-写，非原子
 * ```
 * 两个线程可以同时通过 `if`，各自启动一轮 —— "合并"完全失效。
 * `RefreshCoordinator.tryBegin()` 用 CAS 修掉它，本测试验证 CAS 语义。
 */
class RefreshCoordinatorTest {

    // ---------------- 代号（顺序保证） ----------------

    /**
     * ⭐ 任务书指定的核心场景：
     * **A 先发起，B 后发起，B 先返回，A 后返回 → A 的结果必须被丢弃。**
     *
     * 这里用生产类的方法模拟：
     * ```
     * genA = newGeneration()   // A 开始查询
     * genB = newGeneration()   // B 开始查询（A 还没读完 Binder）
     * isStale(genB) == false   // B 有写权限
     * isStale(genA) == true    // A 已过期
     * ```
     */
    @Test
    fun `older generation is stale after a newer one starts`() {
        val c = RefreshCoordinator()
        val genA = c.newGeneration()
        val genB = c.newGeneration()

        assertTrue("A 应已过期（B 已经开始）", c.isStale(genA))
        assertFalse("B 是当前代，不应过期", c.isStale(genB))
    }

    /** 单次查询：自己的代号不过期（不能把所有结果都丢掉）。 */
    @Test
    fun `current generation is never stale`() {
        val c = RefreshCoordinator()
        val gen = c.newGeneration()
        assertFalse(c.isStale(gen))
        // 反复检查仍不过期（isStale 必须无副作用）
        assertFalse(c.isStale(gen))
        assertFalse(c.isStale(gen))
    }

    /** 代号单调递增且唯一（并发下也不能重复）。 */
    @Test
    fun `generation is unique and monotonic under concurrency`() {
        val c = RefreshCoordinator()
        val threads = 8
        val per = 500
        val seen = java.util.Collections.synchronizedSet(HashSet<Int>())
        val latch = CountDownLatch(1)
        val done = CountDownLatch(threads)

        repeat(threads) {
            Thread {
                latch.await()
                repeat(per) { seen.add(c.newGeneration()) }
                done.countDown()
            }.start()
        }
        latch.countDown()
        done.await()

        assertEquals(
            "并发领号必须全部唯一（否则两轮会共享写权限）",
            threads * per, seen.size,
        )
        assertEquals("最大号应等于总数", threads * per, seen.max())
    }

    /**
     * 只有**最后一个**代号有写权限 —— 模拟"多次快速切歌"。
     *
     * 每一代都应让上一代失效，最终只有最后一个能写。
     */
    @Test
    fun `only the last of many rapid updates can write`() {
        val c = RefreshCoordinator()
        val gens = (1..20).map { c.newGeneration() }

        // 除最后一个外，全部过期
        gens.dropLast(1).forEach { g ->
            assertTrue("第 $g 代应已过期", c.isStale(g))
        }
        assertFalse("最后一代应仍有效", c.isStale(gens.last()))
    }

    // ---------------- 合并（tryBegin / pending） ----------------

    /**
     * ⭐ `tryBegin` 必须是**原子 CAS**：并发下只能有一个成功。
     *
     * 这正是修复前 `if (inFlight) ... else inFlight = true` 的失败点 ——
     * 那样的写法会让多个线程同时"成功"。
     */
    @Test
    fun `tryBegin succeeds for exactly one thread`() {
        repeat(20) { round ->
            val c = RefreshCoordinator()
            val threads = 16
            val winners = AtomicInteger(0)
            val latch = CountDownLatch(1)
            val done = CountDownLatch(threads)

            repeat(threads) {
                Thread {
                    latch.await()
                    if (c.tryBegin()) winners.incrementAndGet()
                    done.countDown()
                }.start()
            }
            latch.countDown()
            done.await()

            assertEquals(
                "第 $round 轮：16 个线程并发抢执行权，必须只有 1 个成功（实际 ${winners.get()}）",
                1, winners.get(),
            )
        }
    }

    /** 已经开始一轮时，第二次 `tryBegin` 必须失败。 */
    @Test
    fun `tryBegin fails while a run is in flight`() {
        val c = RefreshCoordinator()
        assertTrue("第一次应成功", c.tryBegin())
        assertFalse("已有在跑，第二次应失败", c.tryBegin())
        c.finish()
        assertTrue("结束后应能再次成功（finish 必须复位）", c.tryBegin())
    }

    /**
     * `consumePending` 必须**消费**标记。
     *
     * 若只读不清，`do { ... } while (pending)` 会无限循环。
     */
    @Test
    fun `consumePending clears the flag`() {
        val c = RefreshCoordinator()
        assertFalse("初始没有 pending", c.consumePending())

        c.markPending()
        assertTrue("标记后应有 pending", c.consumePending())
        assertFalse("被消费后应清空（否则 while 会死循环）", c.consumePending())
    }

    /** 多次 markPending 只产生一次补跑（合并语义）。 */
    @Test
    fun `multiple markPending coalesce into one`() {
        val c = RefreshCoordinator()
        repeat(10) { c.markPending() }
        assertTrue("应有补跑", c.consumePending())
        assertFalse("但只能有一次", c.consumePending())
    }

    /**
     * 完整调度循环：模拟 `requestRefresh` 的生产逻辑。
     *
     * 注意：下面这段循环体是**调用方**的代码（PlaybackMonitor 里的写法），
     * 不是被替换的机制本身 —— 机制（tryBegin/markPending/consumePending/finish）
     * 全部来自生产类。
     */
    @Test
    fun `dense triggers execute twice not ten times`() {
        val c = RefreshCoordinator()
        val executed = AtomicInteger(0)
        val queue: MutableList<() -> Unit> = mutableListOf()

        fun trigger() {
            if (!c.tryBegin()) {
                c.markPending()
                return
            }
            try {
                do {
                    executed.incrementAndGet()
                    // 执行期间涌进来的触发
                    while (queue.isNotEmpty()) queue.removeAt(0).invoke()
                } while (c.consumePending())
            } finally {
                c.finish()
            }
        }

        repeat(9) { queue.add { trigger() } }
        trigger()

        assertEquals(
            "10 次密集触发应合并成 2 次（1 次在跑 + 1 次补跑），实际 ${executed.get()}",
            2, executed.get(),
        )
        assertTrue("结束后应能重新开始（finish 已复位）", c.tryBegin())
    }

    /** 异常也必须复位，否则永久卡死。 */
    @Test
    fun `finish in finally keeps coordinator usable after failure`() {
        val c = RefreshCoordinator()
        runCatching {
            if (c.tryBegin()) {
                try {
                    throw IllegalStateException("模拟 update 失败")
                } finally {
                    c.finish()
                }
            }
        }
        assertTrue("失败后仍应能开始新一轮（这依赖 finally 里的 finish）", c.tryBegin())
    }

    // ---------------- 组合：代号与合并互不干扰 ----------------

    /**
     * 合并之后仍有代号保护：被合并掉的请求不会留下"幽灵代号"。
     *
     * 场景：10 次触发合并成 2 轮 → 只应产生 2 个代号（每轮一个），
     * 而不是 10 个。否则大量无用代号会让正常结果被误判为过期。
     */
    @Test
    fun `coalesced triggers consume only one generation per actual run`() {
        val c = RefreshCoordinator()
        val gens = mutableListOf<Int>()
        val queue: MutableList<() -> Unit> = mutableListOf()

        fun trigger() {
            if (!c.tryBegin()) { c.markPending(); return }
            try {
                do {
                    gens.add(c.newGeneration())   // 每轮真正跑时才领号
                    while (queue.isNotEmpty()) queue.removeAt(0).invoke()
                } while (c.consumePending())
            } finally { c.finish() }
        }

        repeat(9) { queue.add { trigger() } }
        trigger()

        assertEquals("2 轮应只领 2 个代号（实际 ${gens.size}）", 2, gens.size)
        assertNotEquals("两轮的代号必须不同", gens[0], gens[1])
        assertTrue("第一轮应已过期", c.isStale(gens[0]))
        assertFalse("第二轮仍有效", c.isStale(gens[1]))
    }
}