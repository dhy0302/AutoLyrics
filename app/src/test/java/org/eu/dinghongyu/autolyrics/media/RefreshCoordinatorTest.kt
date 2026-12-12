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
import java.util.concurrent.atomic.AtomicBoolean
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

    // ---------------- P1-D：lost-wakeup（v1.19.79 新增） ----------------

    /**
     * ⭐⭐ 任务书场景一：**退出交接窗口内到达的请求必须最终被执行**。
     *
     * 这是修复前真实丢失的那一类请求。构造方式完全确定：
     *
     * ```
     * 1. A 取得执行权、跑完一轮
     * 2. 在 A 即将退出时（finishOrContinue 之前）B 到达
     * 3. B tryBegin 失败 → markPending
     * 4. A 调 finishOrContinue
     * ```
     *
     * 修复前：`consumePending()` 已经返回过 false，B 的 pending 无人消费
     *        → A 直接 finish 退出 → **B 永久丢失**。
     * 修复后：`finishOrContinue` 看到 pending=true → 返回 true → A 继续跑。
     *
     * 注意这里**不用线程、不用 sleep**：直接在单线程里按上述顺序调用即可，
     * 因为 lost-wakeup 的本质是"状态判断与释放的顺序"，与是否真并发无关。
     */
    @Test
    fun `request arriving during exit handoff is not lost`() {
        val c = RefreshCoordinator()

        // 1) A 取得执行权
        assertTrue(c.tryBegin())

        // 2) A 跑完一轮；此时没有 pending
        assertFalse("这一轮跑完时还没有新请求", c.consumePending())

        // 3) B 在 A 退出前到达
        assertFalse("B 抢执行权应失败（A 还在）", c.tryBegin())
        c.markPending()

        // 4) A 做原子交接
        assertTrue(
            "交接时必须发现 pending，A 应继续跑（修复前这里返回 false → B 丢失）",
            c.finishOrContinue(),
        )

        // 再问一次：pending 已被消费，应该可以退出
        assertFalse("补跑一轮后应能正常退出", c.finishOrContinue())

        // 释放后新请求可以正常开始（没有永久 inFlight）
        assertTrue("退出后必须能开始新的一轮", c.tryBegin())
    }

    /**
     * ⭐ 任务书场景二：密集到达 → 不丢最终状态，也不大量重复执行。
     *
     * 用同步循环确定性地模拟：每轮执行期间到达 3 个请求。
     * 期望：3 轮 shell（首轮 + 每次补跑），而不是 1 + 9 次。
     */
    @Test
    fun `dense arrivals converge without losing the last one`() {
        val c = RefreshCoordinator()
        val runs = AtomicInteger(0)
        var arrivalsDuringRun = 3

        assertTrue(c.tryBegin())
        while (true) {
            runs.incrementAndGet()
            // 本轮执行期间到达若干请求
            repeat(arrivalsDuringRun) {
                if (!c.tryBegin()) c.markPending() else c.finish()
            }
            if (!c.finishOrContinue()) break
            // 下一轮期间的到达数降为 0，避免无限循环（模拟"用户停手"）
            arrivalsDuringRun = 0
        }

        assertEquals(
            "第一轮期间到达 3 个请求，应只补跑 1 轮（合并），实际跑了 ${runs.get()} 轮",
            2, runs.get(),
        )
        assertTrue("结束后应能重新开始", c.tryBegin())
    }

    /** 任务书场景三：update 抛异常后执行权必须正确释放。 */
    @Test
    fun `exception still releases the slot`() {
        val c = RefreshCoordinator()
        assertTrue(c.tryBegin())
        // 模拟 update 抛异常 → 调用方在 catch/finally 里调 finishOrContinue
        val continued = try {
            throw IllegalStateException("模拟 update 崩溃")
        } catch (_: Throwable) {
            c.finishOrContinue()
        }
        assertFalse("无 pending 时应释放", continued)
        assertTrue("异常后必须能重新开始（否则永久卡死）", c.tryBegin())
    }

    /** 任务书场景四：任务取消（协程被 cancel）不得留下永久 inFlight。 */
    @Test
    fun `cancellation does not leave inFlight stuck`() {
        val c = RefreshCoordinator()
        assertTrue(c.tryBegin())
        // CancellationException 也会走 catch/finally 路径
        val continued = try {
            throw kotlinx.coroutines.CancellationException("模拟取消")
        } catch (_: Throwable) {
            c.finishOrContinue()
        }
        assertFalse(continued)
        assertTrue("取消后必须能重新开始", c.tryBegin())
    }

    /**
     * 真实多线程版：A 在跑，B 在 A 调 finishOrContinue **之前**到达。
     *
     * 用 CountDownLatch 保证顺序确定（不是靠运气）：
     * - `aRunning` 让 B 知道 A 已在执行
     * - `bArrived` 让 A 知道 B 已经 markPending 完成
     * 所以 finishOrContinue 必然在 markPending 之后执行。
     */
    @Test
    fun `threaded handoff keeps the late request`() {
        val c = RefreshCoordinator()
        val aRunning = CountDownLatch(1)
        val bArrived = CountDownLatch(1)
        val aDone = CountDownLatch(1)
        val executed = AtomicInteger(0)
        val aContinued = AtomicBoolean(false)

        assertTrue(c.tryBegin())

        val a = Thread {
            aRunning.countDown()
            // 等 B 完成 markPending，确保进入交接窗口
            bArrived.await()
            executed.incrementAndGet()          // 模拟 update()
            aContinued.set(c.finishOrContinue()) // 交接
            if (aContinued.get()) {
                // 补跑一轮
                executed.incrementAndGet()
                c.finishOrContinue()
            }
            aDone.countDown()
        }
        a.start()

        aRunning.await()
        // B 到达：抢不到执行权 → 标记 pending
        if (!c.tryBegin()) c.markPending()
        bArrived.countDown()

        aDone.await()
        a.join()

        assertTrue("A 的交接必须发现 B 的请求并继续", aContinued.get())
        assertEquals("总执行轮数应为 2（原轮 + 补跑）", 2, executed.get())
        assertTrue("最终应能重新开始（无永久 inFlight）", c.tryBegin())
    }

}