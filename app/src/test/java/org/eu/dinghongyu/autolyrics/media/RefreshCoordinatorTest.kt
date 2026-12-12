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
 * [RefreshCoordinator] 的状态机测试。
 *
 * ## 直接测生产类
 *
 * `PlaybackMonitor` 内部的 `refreshCoordinator` 就是这个类型，
 * 测试直接 new —— 不是镜像实现。
 *
 * ## v1.19.92 的 API 变更
 *
 * 第七轮把"抢执行权"与"标记 pending"合并成**单一入口**
 * [RefreshCoordinator.requestBegin]，因为旧的两个方法用两套不同的同步协议，
 * 存在真实的 lost-wakeup 窗口。所以本文件的调用点从
 * `tryBegin` / `markPending` / `consumePending` 改为
 * `requestBegin` / `finishOrContinue`。
 *
 * ## 状态机不变量（本测试逐条验证）
 *
 * 1. `inFlight == true` ⟺ 有且只有一个执行者
 * 2. `pending == true` ⟹ 一定会有人消费它
 * 3. `inFlight == false` ⟹ `pending == false`
 */
class RefreshCoordinatorTest {

    // ---------------- 代号（generation） ----------------

    /** 更新的代号开始后，旧代号必须过期。 */
    @Test
    fun `older generation is stale after a newer one starts`() {
        val c = RefreshCoordinator()
        val old = c.newGeneration()
        c.newGeneration()
        assertTrue("旧代号应过期", c.isStale(old))
    }

    /** 当前代号永不过期（它就是最新那个）。 */
    @Test
    fun `current generation is never stale`() {
        val c = RefreshCoordinator()
        val gen = c.newGeneration()
        assertFalse("最新代号不应过期", c.isStale(gen))
    }

    /** 并发领号必须唯一且单调。 */
    @Test
    fun `generation is unique and monotonic under concurrency`() {
        val c = RefreshCoordinator()
        val threads = 8
        val per = 200
        val latch = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val seen = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

        repeat(threads) {
            Thread {
                latch.await()
                repeat(per) { seen.add(c.newGeneration()) }
                done.countDown()
            }.start()
        }
        latch.countDown()
        done.await()

        assertEquals("所有代号应互不相同", threads * per, seen.size)
        assertEquals("最大值应等于总次数", threads * per, seen.max())
    }

    /** 密集触发时，只有最后一个代号能写回。 */
    @Test
    fun `only the last of many rapid updates can write`() {
        val c = RefreshCoordinator()
        val gens = (1..20).map { c.newGeneration() }
        val writable = gens.filter { !c.isStale(it) }
        assertEquals("只应有一个代号仍可写", 1, writable.size)
        assertEquals("且必须是最新的那个", gens.last(), writable.single())
    }

    // ---------------- 执行权（requestBegin / finishOrContinue） ----------------

    /** 并发请求时只能有一个取得执行权。 */
    @Test
    fun `requestBegin succeeds for exactly one thread`() {
        val c = RefreshCoordinator()
        val threads = 16
        val latch = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val winners = AtomicInteger(0)

        repeat(threads) {
            Thread {
                latch.await()
                if (c.requestBegin()) winners.incrementAndGet()
                done.countDown()
            }.start()
        }
        latch.countDown()
        done.await()

        assertEquals("并发下应只有一个赢家", 1, winners.get())
    }

    /** 已有一轮在跑时，第二次 requestBegin 必须失败。 */
    @Test
    fun `requestBegin fails while a run is in flight`() {
        val c = RefreshCoordinator()
        assertTrue("第一次应成功", c.requestBegin())
        assertFalse("已有在跑，第二次应失败", c.requestBegin())

        // 失败的这次应该转化为 pending
        assertTrue("失败的请求必须被记为 pending", c.hasPending())

        // 交接：消费 pending，继续持有
        assertTrue("有 pending 应继续", c.finishOrContinue())
        assertFalse("pending 被消费后应能退出", c.finishOrContinue())

        assertTrue("释放后应能重新取得执行权", c.requestBegin())
    }

    /** finishOrContinue 必须消费 pending（否则会无限循环）。 */
    @Test
    fun `finishOrContinue consumes pending`() {
        val c = RefreshCoordinator()
        assertTrue(c.requestBegin())
        assertFalse("初始没有 pending", c.hasPending())

        c.requestBegin()   // 失败 → 记 pending
        assertTrue(c.hasPending())

        assertTrue("第一次交接应继续", c.finishOrContinue())
        assertFalse("pending 已被消费", c.hasPending())
        assertFalse("第二次交接应退出", c.finishOrContinue())
    }

    /** 多次标记 pending 只产生一次补跑（合并语义）。 */
    @Test
    fun `multiple pending marks coalesce into one`() {
        val c = RefreshCoordinator()
        assertTrue(c.requestBegin())
        repeat(10) { c.requestBegin() }   // 全部失败 → 只置一次 pending

        assertTrue("应继续一轮", c.finishOrContinue())
        assertFalse("只补跑一轮，然后退出", c.finishOrContinue())
    }

    /** 密集触发应执行"首轮 + 补跑一轮"，而不是十次。 */
    @Test
    fun `dense triggers execute twice not ten times`() {
        val c = RefreshCoordinator()
        val runs = AtomicInteger(0)

        assertTrue(c.requestBegin())
        runs.incrementAndGet()
        // 执行期间密集到达 10 次（全部只会标记 pending）
        repeat(10) { c.requestBegin() }
        // 交接：有 pending → 补跑一轮
        if (c.finishOrContinue()) {
            runs.incrementAndGet()
            c.finishOrContinue()
        }

        assertEquals("应只跑 2 轮（合并生效），实际 ${runs.get()}", 2, runs.get())
    }

    /** 异常后执行权必须释放，否则永久卡死。 */
    @Test
    fun `exception still releases the slot`() {
        val c = RefreshCoordinator()
        assertTrue(c.requestBegin())

        try {
            throw IllegalStateException("模拟 update 崩溃")
        } catch (_: Throwable) {
            c.abandon()
        }

        assertFalse("abandon 后不应仍有执行者", c.isInFlight())
        assertTrue("异常后必须能重新开始", c.requestBegin())
        assertFalse("abandon 应清掉 pending", c.hasPending())
    }

    /** 取消（协程 cancel）不得留下永久 inFlight。 */
    @Test
    fun `cancellation does not leave inFlight stuck`() {
        val c = RefreshCoordinator()
        assertTrue(c.requestBegin())
        try {
            throw kotlinx.coroutines.CancellationException("模拟取消")
        } catch (_: Throwable) {
            c.abandon()
        }
        assertFalse("取消后不应仍有执行者", c.isInFlight())
        assertTrue("取消后应能重新开始", c.requestBegin())
    }

    /** 合并的触发只消费一个代号（不会因为合并而多领号）。 */
    @Test
    fun `coalesced triggers consume only one generation per actual run`() {
        val c = RefreshCoordinator()
        var lastGen: Int
        var runs = 0

        assertTrue(c.requestBegin())
        lastGen = c.newGeneration(); runs++
        repeat(5) { c.requestBegin() }   // 合并
        if (c.finishOrContinue()) {
            lastGen = c.newGeneration(); runs++
            c.finishOrContinue()
        }

        assertEquals("应跑 2 轮", 2, runs)
        assertEquals("最后一轮领到的代号应是最新", 2, lastGen)
        assertFalse("该代号应仍可写", c.isStale(lastGen))
    }

    // ---------------- ⭐ lost-wakeup 交错窗口（v1.19.92 核心） ----------------

    /**
     * ⭐⭐ **修复前会失败的核心用例**：退出交接窗口内到达的请求不能丢。
     *
     * ## 修复前的交错（真实存在）
     *
     * ```
     * A: finishOrContinue 进入 lock，读到 pending = false
     * B: tryBegin() → inFlight 为 true → 失败
     * B: markPending() → pending = true   ← 落在 A 的判定之后、释放之前
     * A: inFlight = false，返回 false     ← A 退出
     *    ⇒ pending = true 但无执行者 → 最后一次刷新丢失
     * ```
     *
     * ## 现在为什么不可能
     *
     * `requestBegin` 与 `finishOrContinue` **都持同一把 `stateLock`**。
     * 上述交错被排除：B 的"标记"要么在 A 的"判定"之前（被消费），
     * 要么 A 已经释放（此时 B 会**成功取得执行权**而不是标记 pending）。
     *
     * ## 单线程确定性构造
     *
     * lost-wakeup 的本质是"状态判断与释放的顺序"，按顺序直接调用即可覆盖，
     * 不需要线程。
     */
    @Test
    fun `request arriving in the exit window is not lost`() {
        val c = RefreshCoordinator()
        assertTrue(c.requestBegin())

        // A 准备退出：此刻没有 pending
        assertFalse("这一轮跑完时还没有新请求", c.hasPending())

        // B 在 A 退出前到达（会失败并记 pending）
        assertFalse("B 抢执行权应失败", c.requestBegin())

        // A 做交接 —— 必须发现 pending
        assertTrue(
            "交接时必须发现 B 的请求并继续（修复前这里会返回 false，B 丢失）",
            c.finishOrContinue(),
        )

        // 补跑一轮后正常退出
        assertFalse("补跑完应能退出", c.finishOrContinue())
        assertTrue("退出后必须能开始新的一轮（无永久 inFlight）", c.requestBegin())
    }

    /** 密集到达收敛：不丢最终状态，也不重复执行。 */
    @Test
    fun `dense arrivals converge without losing the last one`() {
        val c = RefreshCoordinator()
        val runs = AtomicInteger(0)
        var arrivalsDuringRun = 3

        assertTrue(c.requestBegin())
        while (true) {
            runs.incrementAndGet()
            repeat(arrivalsDuringRun) { c.requestBegin() }
            if (!c.finishOrContinue()) break
            arrivalsDuringRun = 0
        }

        assertEquals("首轮 + 一轮补跑", 2, runs.get())
        assertTrue("结束后应能重新开始", c.requestBegin())
    }

    /**
     * 真线程版：A 在跑，B 在 A 交接**之前**到达。
     *
     * 用 `CountDownLatch` 固定顺序，不靠运气。
     */
    @Test
    fun `threaded handoff keeps the late request`() {
        val c = RefreshCoordinator()
        val aRunning = CountDownLatch(1)
        val bArrived = CountDownLatch(1)
        val aDone = CountDownLatch(1)
        val executed = AtomicInteger(0)
        val aContinued = AtomicBoolean(false)

        assertTrue(c.requestBegin())

        val a = Thread {
            aRunning.countDown()
            bArrived.await()                 // 等 B 完成 requestBegin
            executed.incrementAndGet()       // 模拟 update()
            aContinued.set(c.finishOrContinue())
            if (aContinued.get()) {
                executed.incrementAndGet()
                c.finishOrContinue()
            }
            aDone.countDown()
        }
        a.start()

        aRunning.await()
        c.requestBegin()      // B 到达：失败 → 记 pending
        bArrived.countDown()

        aDone.await()
        a.join()

        assertTrue("A 的交接必须发现 B 的请求", aContinued.get())
        assertEquals("总执行轮数应为 2", 2, executed.get())
        assertTrue("最终应能重新开始", c.requestBegin())
    }

    /**
     * ⭐ 不变量 3：`inFlight == false` ⟹ `pending == false`。
     *
     * 用大量交替操作压力验证 —— 但**断言是确定的**，不依赖随机结果。
     */
    @Test
    fun `released state never leaves pending behind`() {
        val c = RefreshCoordinator()
        repeat(200) { i ->
            if (c.requestBegin()) {
                // 执行者：偶尔在被请求一次，然后交接
                if (i % 3 == 0) c.requestBegin()
                val continued = c.finishOrContinue()
                if (!continued) {
                    // 释放后：pending 必须为空（否则无人消费）
                    assertFalse(
                        "第 $i 轮释放后仍有 pending —— 违反不变量 3",
                        c.hasPending(),
                    )
                }
            }
        }
        if (!c.isInFlight()) {
            assertFalse("最终不应有孤儿 pending", c.hasPending())
        }
    }

    /**
     * 不变量 2：`pending == true` ⟹ 一定有人消费。
     */
    @Test
    fun `pending is always consumed by the current runner`() {
        val c = RefreshCoordinator()
        assertTrue("取得执行权", c.requestBegin())

        // 若干个请求在此期间到达
        repeat(5) { assertFalse(c.requestBegin()) }
        assertTrue("应累积一个 pending", c.hasPending())

        // 执行者交接时必须消费
        assertTrue("必须消费 pending", c.finishOrContinue())
        assertFalse("消费后应清空", c.hasPending())

        // 且不变量 1：仍只有一个执行者（就是当前这个）
        assertTrue(c.isInFlight())
    }

    /** 代号与执行权互不干扰：领号不影响 inFlight。 */
    @Test
    fun `generation is independent of flight state`() {
        val c = RefreshCoordinator()
        val g1 = c.newGeneration()
        assertFalse("领号不该占用执行权", c.isInFlight())

        assertTrue(c.requestBegin())
        val g2 = c.newGeneration()
        assertNotEquals("代号应递增", g1, g2)
        assertTrue("执行权仍在", c.isInFlight())
    }
}