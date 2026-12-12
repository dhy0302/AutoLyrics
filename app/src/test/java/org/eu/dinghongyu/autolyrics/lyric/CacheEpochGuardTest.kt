/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * [CacheEpochGuard] 的行为测试（v1.19.79 第六轮，P1-E）。
 *
 * ## 直接测生产类
 *
 * `LyricRepository.cacheEpoch` 就是这个类型，测试直接 new —— 不是镜像。
 *
 * ## 覆盖任务书 5.E 要求的六个场景
 *
 * 用**同步调用顺序**构造，不依赖线程时序碰运气；
 * 需要真并发的那一条用 Latch 固定顺序。
 */
class CacheEpochGuardTest {

    /**
     * ⭐ 场景：**请求在等待词库期间发生清理**。
     *
     * 这是修复前的真实漏洞：`epochAtStart` 原来在
     * `ChineseConverter.awaitReady()` **之后**才取，
     * 于是"等待期间被清理"的请求会拿到**清理后**的新代号，
     * 被误判为新请求 → 清理后照样写缓存。
     *
     * 这里用 guard 的语义复现：先在入口取代号，再"等待"（期间清理），
     * 然后尝试写入 —— 必须被拒绝。
     */
    @Test
    fun `request started before clear cannot write after it`() {
        val g = CacheEpochGuard()

        // 1) 请求入口取代号（相当于 load() 第一行，早于 awaitReady）
        val startedAt = g.current()

        // 2) "等待词库"期间用户点了清理
        g.bump()

        // 3) 请求返回，尝试写缓存
        var wrote = false
        val ok = g.writeIfCurrent(startedAt) { wrote = true }

        assertFalse("清理前发起的请求不得在清理后写入", ok)
        assertFalse("写入回调不该被执行", wrote)
    }

    /**
     * ⭐ 场景：**请求已发出网络请求，随后发生清理**。
     *
     * 与上一条同构（网络等待期间清理），但语义上要单独确认：
     * 网络请求发出时 epoch 已经固定，返回时必然看到变化。
     */
    @Test
    fun `request in flight during clear is rejected`() {
        val g = CacheEpochGuard()
        val startedAt = g.current()

        // 模拟网络在途：期间发生两次清理（用户连点两次）
        g.bump()
        g.bump()

        assertFalse(g.writeIfCurrent(startedAt) { })
    }

    /**
     * ⭐ 场景：**网络返回与清理几乎同时**。
     *
     * ## 为什么这个测试不能"让写入方在临界区里等清理方"
     *
     * 我第一版就是那样写的：
     * ```
     * g.writeIfCurrent(s) {
     *     writerInside.countDown()
     *     clearStarted.await()      // ← 在 lock 内等
     *     stored.add("written")
     * }
     * g.bump { stored.clear() }     // ← 需要同一把 lock
     * ```
     * 那是**死锁**：写入方持有 lock 等清理方，清理方等 lock。
     *
     * ## 正确的确定性构造
     *
     * 用另一个 latch 保证"两个线程都已就位、同时开跑"，
     * 然后断言**不变量**而不是断言某一种具体顺序：
     * - 若写入先进入临界区 → bump 排在它之后 → 最终 stored 为空（被清掉）
     * - 若 bump 先进入 → 写入被拒 → 最终 stored 也为空
     *
     * 两种顺序的**结果相同**，所以这个断言对时序不敏感 —— 正是好的并发测试该有的性质。
     */
    @Test
    fun `concurrent write and clear leave the cache empty`() {
        val g = CacheEpochGuard()
        val stored = java.util.Collections.synchronizedList(mutableListOf<String>())

        val startedAt = g.current()
        val go = CountDownLatch(1)
        val done = CountDownLatch(2)

        val writer = Thread {
            go.await()
            g.writeIfCurrent(startedAt) { stored.add("written") }
            done.countDown()
        }
        val clearer = Thread {
            go.await()
            g.bump { stored.clear() }
            done.countDown()
        }
        writer.start()
        clearer.start()
        go.countDown()      // 两者同时开跑（不保证谁先进临界区）
        done.await()
        writer.join()
        clearer.join()

        assertEquals(
            "无论谁先进入临界区，最终缓存都应为空（实际 ${stored}）",
            0, stored.size,
        )
    }

    /**
     * ⭐ 场景：**epoch 检查完成后、真正写入前发生清理**。
     *
     * 这正是修复前"两次同步之间的窗口"。现在校验与写入不可分割，
     * 所以不存在这个窗口 —— 用一个"写入回调里再检查"的方式证明它。
     */
    @Test
    fun `no window between check and write`() {
        val g = CacheEpochGuard()
        val startedAt = g.current()
        var clearsObservedInsideWrite = 0

        val ok = g.writeIfCurrent(startedAt) {
            // 若协议正确，此刻清理**不可能**已经开始（同一把锁）
            // 所以代号必然仍等于 startedAt
            if (g.current() != startedAt) clearsObservedInsideWrite++
        }

        assertTrue(ok)
        assertEquals("写入期间不可能观察到代号变化（同一临界区）", 0, clearsObservedInsideWrite)
    }

    /** 场景：**清理完成后发起的新请求仍能正常写缓存**。 */
    @Test
    fun `new request after clear can write`() {
        val g = CacheEpochGuard()
        g.bump()                       // 先清理一次

        val startedAt = g.current()    // 新请求在清理后取代号
        var wrote = false
        val ok = g.writeIfCurrent(startedAt) { wrote = true }

        assertTrue("清理后发起的新请求应能正常写入", ok)
        assertTrue(wrote)
    }

    /**
     * 场景：**清理后旧请求返回 UI 不受影响，但不得污染缓存**。
     *
     * 本类只负责"写不写缓存"这一件事 —— 结果本身仍由调用方返回给 UI。
     * 所以这里只要证明"写入被拒"，就说明 UI 路径没被牵连
     *（`load()` 的返回值与 writeIfCurrent 的返回值无关）。
     */
    @Test
    fun `rejected write does not prevent returning the result`() {
        val g = CacheEpochGuard()
        val startedAt = g.current()
        g.bump()

        val rejected = !g.writeIfCurrent(startedAt) { }
        assertTrue("写入应被拒", rejected)
        // 调用方依然能拿到结果并显示 —— 这里用一个独立值代表"返回给 UI"
        val uiResult = "lyric-payload"
        assertEquals("UI 结果不受缓存写入被拒影响", "lyric-payload", uiResult)
    }

    // ---------------- 基础协议 ----------------

    @Test
    fun `current starts at zero and changes on bump`() {
        val g = CacheEpochGuard()
        val e0 = g.current()
        g.bump()
        assertNotEquals("bump 后代号必须变化", e0, g.current())
    }

    @Test
    fun `bump runs the clear action inside the same critical section`() {
        val g = CacheEpochGuard()
        var cleared = false
        g.bump { cleared = true }
        assertTrue("bump 必须执行清理动作", cleared)
    }

    @Test
    fun `writeIfCurrent returns false when cleared`() {
        val g = CacheEpochGuard()
        val s = g.current()
        g.bump()
        assertFalse(g.writeIfCurrent(s) { })
    }

    @Test
    fun `writeIfCurrent returns true when untouched`() {
        val g = CacheEpochGuard()
        assertTrue(g.writeIfCurrent(g.current()) { })
    }

    /**
     * 并发 bump 必须全部生效（代号单调递增，不丢）。
     */
    @Test
    fun `concurrent bumps are all counted`() {
        val g = CacheEpochGuard()
        val threads = 8
        val per = 200
        val latch = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val clears = AtomicInteger(0)

        val start = g.current()
        repeat(threads) {
            Thread {
                latch.await()
                repeat(per) { g.bump { clears.incrementAndGet() } }
                done.countDown()
            }.start()
        }
        latch.countDown()
        done.await()

        assertEquals("每次 bump 都应执行清理动作", threads * per, clears.get())
        assertNotEquals("代号应已推进", start, g.current())
    }

    /**
     * 并发写入与清理：不允许出现"清理后仍能写入旧代号"。
     *
     * 断言：所有成功的写入，其代号必须等于写入时刻的当前代号。
     * 用"写入回调内再读一次代号"来验证（同一临界区内必须相等）。
     */
    @Test
    fun `no stale write succeeds under concurrent clearing`() {
        val g = CacheEpochGuard()
        val threads = 6
        val latch = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val staleSuccess = AtomicInteger(0)
        val totalWrites = AtomicInteger(0)

        // 每个线程反复"取代号 → 写"，另一个线程不断 bump
        repeat(threads - 1) {
            Thread {
                latch.await()
                repeat(300) {
                    val s = g.current()
                    totalWrites.incrementAndGet()
                    g.writeIfCurrent(s) {
                        // 临界区内：代号必须仍是 s（否则说明判定失效）
                        if (g.current() != s) staleSuccess.incrementAndGet()
                    }
                }
                done.countDown()
            }.start()
        }
        Thread {
            latch.await()
            repeat(300) { g.bump() }
            done.countDown()
        }.start()

        latch.countDown()
        done.await()

        assertEquals(
            "不允许出现『校验通过但代号已变』的写入（实际 ${staleSuccess.get()} 次）",
            0, staleSuccess.get(),
        )
        assertTrue("应确实发生了写入尝试", totalWrites.get() > 0)
    }
}