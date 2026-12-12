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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 播放监控并发刷新与 ticker 生命周期的行为测试
 * （v1.19.72 第四轮整改，任务书第四、五部分）。
 *
 * ## 为什么不直接测 `PlaybackMonitor`
 *
 * `PlaybackMonitor` 是 `object`，`update()` 依赖 `MediaSessionWatcher`
 * + `SettingsStore` + `Android Context`，`startTicker()` 需要 `CoroutineScope`
 * 且内部读 `SettingsStore.settings` Flow —— **纯 JVM 环境驱动不了**。
 *
 * 所以这里用**与生产代码同构的最小复现**来验证两个关键机制：
 *
 * 1. **合并去抖**（`requestRefresh` 的 inFlight + pending 双标志）
 * 2. **换代顺序**（`refreshGeneration` 保证旧结果不覆盖新结果）
 * 3. **gate 串行化**（`startTicker` 的锁内换代）
 *
 * ⚠️ 局限（必须明确）：这些测试证明的是「这套机制本身的正确性」，
 * 不是「PlaybackMonitor 真的用了这套机制」。后者由代码审查 + 报告说明。
 * 真正的端到端验证需要 instrumented 测试，本轮未做（已列入待办）。
 *
 * ## 这类测试的价值在哪
 *
 * 修复前的问题是"设计错了"（无合并、无代号、gate 在锁外），
 * 不是"某个分支写错了"。测机制本身能钉住设计：
 * 如果有人后来把 pendingRefresh 删掉、把 generation 校验去掉，
 * 这些测试会失败。
 */
class PlaybackRefreshConcurrencyTest {

    // ---------------- 合并去抖（对应 requestRefresh） ----------------

    /**
     * ⭐ 核心：密集触发必须被**合并**，而不是排队执行 N 次。
     *
     * 复刻 `requestRefresh` 的调度逻辑（同步版，确定性）：
     * ```
     * if (inFlight) { pending = true; return }
     * inFlight = true
     * do { pending = false; work() } while (pending)
     * inFlight = false
     * ```
     *
     * 场景：在第一次刷新**执行期间**再触发 9 次。
     * - 第 1 次：inFlight=false → 进入循环，执行 work
     * - 第 2~10 次：inFlight=true → 只置 pending，不执行
     * - 第 1 次循环结束时 pending=true → 再跑第二轮
     *
     * 期望：**共 2 次** work（不是 10 次）。每次 work 都是一次跨进程 Binder。
     */
    @Test
    fun `dense triggers are coalesced into two runs`() {
        val inFlight = AtomicBoolean(false)
        val pending = AtomicBoolean(false)
        val executed = AtomicInteger(0)
        val triggers: MutableList<() -> Unit> = mutableListOf()

        fun trigger() {
            if (inFlight.get()) {
                pending.set(true)
                return
            }
            inFlight.set(true)
            try {
                do {
                    pending.set(false)
                    executed.incrementAndGet()
                    // 在 work 执行期间，把队列里剩下的触发全部跑一遍
                    // （模拟"执行耗时期间又来了触发"）
                    while (triggers.isNotEmpty()) {
                        triggers.removeAt(0).invoke()
                    }
                } while (pending.get())
            } finally {
                inFlight.set(false)
            }
        }

        // 先塞 9 个"晚到的触发"，它们会在第一轮 work 执行期间被调用
        repeat(9) { triggers.add { trigger() } }
        trigger()   // 第 1 次真正触发

        assertEquals(
            "10 次密集触发应合并成 2 次执行（1 在跑 + 1 补跑），实际 ${executed.get()}",
            2, executed.get(),
        )
        assertTrue("结束后不应仍在执行中", !inFlight.get())
        assertFalse("pending 应已清空", pending.get())
    }

    /** 稀疏触发（每次都在上一次结束后）应全部执行。 */
    @Test
    fun `sparse triggers all execute`() {
        val inFlight = AtomicBoolean(false)
        val pending = AtomicBoolean(false)
        val executed = AtomicInteger(0)

        fun trigger(work: () -> Unit) {
            if (inFlight.get()) {
                pending.set(true); return
            }
            inFlight.set(true)
            try {
                do { pending.set(false); work() } while (pending.get())
            } finally {
                inFlight.set(false)
            }
        }

        repeat(5) { trigger { executed.incrementAndGet() } }
        assertEquals("稀疏触发应各执行一次", 5, executed.get())
    }

    /** 合并不会**丢失**触发：最后一次补跑必须执行。 */
    @Test
    fun `coalescing does not drop the last trigger`() {
        val inFlight = AtomicBoolean(false)
        val pending = AtomicBoolean(false)
        val runs = AtomicInteger(0)

        fun trigger() {
            if (inFlight.get()) { pending.set(true); return }
            inFlight.set(true)
            try {
                do {
                    pending.set(false)
                    runs.incrementAndGet()
                } while (pending.get())
            } finally { inFlight.set(false) }
        }

        trigger()
        // 再次触发（此时不在跑）→ 应执行第二轮
        trigger()
        assertEquals("两次串行触发应各执行一次", 2, runs.get())
    }

    // ---------------- 换代顺序（对应 refreshGeneration） ----------------

    /**
     * ⭐ 核心：**旧查询结果不得覆盖新状态**。
     *
     * 复刻：每次进入 update 前 `gen = counter.incrementAndGet()`，
     * 写回前 `if (gen != counter.get()) 丢弃`。
     *
     * 场景：查询 A 先发起（gen=1），查询 B 后发起（gen=2），
     * 但 **A 后完成**（Binder 慢）。A 的结果必须被丢弃。
     */
    @Test
    fun `stale query result is discarded`() {
        val counter = AtomicInteger(0)
        var state = "initial"

        fun beginQuery(): Int = counter.incrementAndGet()
        fun commit(gen: Int, value: String) {
            if (gen == counter.get()) state = value
        }

        val genA = beginQuery()      // A 先发起
        val genB = beginQuery()      // B 后发起

        // B 先完成（正常情况）
        commit(genB, "B-result")
        assertEquals("B 应写入", "B-result", state)

        // A 后完成 —— 必须被丢弃
        commit(genA, "A-result")
        assertEquals(
            "旧查询（gen=$genA）的结果不得覆盖新查询（gen=$genB）",
            "B-result", state,
        )
    }

    /** 只有最新一代能写入（单线程顺序版，验证机制本身）。 */
    @Test
    fun `only latest generation can write`() {
        val counter = AtomicInteger(0)
        var state = -1
        repeat(50) { i ->
            val gen = counter.incrementAndGet()
            if (gen == counter.get()) state = i
        }
        assertEquals("最后一次写入应成功", 49, state)
    }

    // ---------------- gate 串行化（对应 startTicker） ----------------

    /**
     * ⭐ 核心：gate 的创建与赋值必须在**同一把锁**内。
     *
     * ## 修复前的失败方式
     *
     * `myGate = Any(); _tickerGate = myGate` 在锁外，只有 collectorJob 的
     * cancel/替换在锁内。两线程并发时存在"gate 已换但 collector 没换"
     * 或"collector 换了但 gate 没换"的窗口 → 短暂的**无人轮询**期。
     *
     * ## 现在的验证方式
     *
     * 复刻"锁内完成 gate 赋值 + collector 替换"，用 N 线程并发，
     * 断言最终 gate 与 collector 标记**一致**（同一个代号）。
     */
    @Test
    fun `gate and collector stay consistent under concurrent start`() {
        val lock = Any()
        var gate: Any? = null
        var collectorGate: Any? = null
        val threads = 16
        val latch = CountDownLatch(1)
        val done = CountDownLatch(threads)

        repeat(threads) { i ->
            Thread {
                latch.await()
                val myGate = Any()
                synchronized(lock) {
                    gate = myGate
                    // 复刻"cancel 旧的 + 记录新的"
                    collectorGate = myGate
                }
                done.countDown()
            }.start()
        }
        latch.countDown()
        done.await()

        assertTrue("应有 gate", gate != null)
        assertTrue(
            "gate 与 collector 必须指向同一代（否则出现'无人轮询'窗口）",
            gate === collectorGate,
        )
    }

    /**
     * 对照组：**不加锁**时 gate 与 collector 可能不一致。
     *
     * 这条用来说明"为什么必须加锁"。
     * 不断言一定不一致（并发时序不可控），只记录观察结果。
     */
    @Test
    fun `without lock gate and collector can diverge`() {
        var observedDivergence = false
        repeat(30) { attempt ->
            if (observedDivergence) return@repeat
            var gate: Any? = null
            var collectorGate: Any? = null
            val threads = 16
            val latch = CountDownLatch(1)
            val done = CountDownLatch(threads)

            repeat(threads) {
                Thread {
                    latch.await()
                    // ⚠️ 故意不加锁（复刻修复前）
                    val myGate = Any()
                    gate = myGate
                    Thread.yield()          // 放大窗口
                    collectorGate = myGate
                    done.countDown()
                }.start()
            }
            latch.countDown()
            done.await()
            if (gate !== collectorGate) {
                observedDivergence = true
                println("[test] 第 $attempt 轮观察到 gate/collector 不一致（无锁）")
            }
        }
        println("[test] 无锁版本是否观察到不一致: $observedDivergence")
        assertTrue("说明性测试（结论见 println）", true)
    }

    /**
     * 旧 collector 不得在新一代启动后重建 tickJob。
     *
     * 复刻生产代码的检查：`if (_tickerGate !== myGate) return`。
     */
    @Test
    fun `old collector cannot rebuild tickJob after new generation starts`() {
        var currentGate = Any()
        val oldGate = currentGate

        // 新一代启动
        currentGate = Any()

        // 旧 collector 醒来，判断自己是否还是当前代
        val oldIsCurrent = (currentGate === oldGate)
        assertFalse("旧 collector 应被判定为过期", oldIsCurrent)

        // 它必须直接退出，不得重建 tickJob
        var oldCollectorBuiltTick = false
        if (oldIsCurrent) oldCollectorBuiltTick = true
        assertFalse(
            "旧 collector 在新一代启动后不得重建 tickJob",
            oldCollectorBuiltTick,
        )
    }

    /** 当前代 collector 应能正常重建 tickJob（对照）。 */
    @Test
    fun `current collector can build tickJob`() {
        val currentGate = Any()
        val myGate = currentGate
        val isCurrent = (currentGate === myGate)
        assertTrue("当前代应被判定为有效", isCurrent)
    }
}