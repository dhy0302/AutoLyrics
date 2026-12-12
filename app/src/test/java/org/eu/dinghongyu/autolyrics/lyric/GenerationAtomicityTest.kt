/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * P0-3 回归测试：generation 的原子性。
 *
 * ## 缺陷复现条件（修复前）
 *
 * `LyricEngine.loadGeneration` 与 `indexGeneration` 原本是普通 `Int`：
 *
 * ```kotlin
 * private var loadGeneration = 0
 * val generation = ++loadGeneration     // 读-改-写，三步非原子
 * ```
 *
 * 两个线程同时执行 `++` 时可能读到同一个旧值，各自 +1 后写回，
 * 结果**两个请求拿到相同的代号**。于是"过期结果保护"
 * (`if (generation != loadGeneration) return`) 失效 ——
 * 旧请求的结果会覆盖新请求。
 *
 * 用户可见症状：切歌后歌词是上一首的（旧请求晚到、覆盖了新结果）。
 *
 * ## 为什么这个测试不直接用 LyricEngine
 *
 * `LyricEngine` 是 `object`，`fetch()` / `startIndexLoop()` 依赖
 * `PlaybackMonitor`、`SettingsStore`、`Android Context`，
 * 在纯 JVM 单测里无法驱动。
 *
 * 所以这里用**与生产代码同构的最小复现**：
 * 同样的 `++` 模式 vs 同样的 `AtomicInteger` 模式，
 * 用多线程并发验证「前者会撞号、后者不会」。
 *
 * ⚠️ 这测的是**模式**，不是 `LyricEngine` 本身。
 * `LyricEngine` 里确实用了 AtomicInteger（见源码），
 * 由代码审查保证；本测试证明「为什么必须用」。
 */
class GenerationAtomicityTest {

    /**
     * ⭐ 核心回归：非原子的 `++` 在并发下会产生重复代号。
     *
     * 这条测试**故意**复现缺陷，用来证明「为什么必须改原子」。
     * 它是"缺陷存在"的证据，不是"修复有效"的证明。
     */
    @Test
    fun `plain increment produces duplicate generations under concurrency`() {
        val threads = 8
        val perThread = 5000
        val total = threads * perThread

        // 与修复前生产代码同构：普通 Int + 前置 ++（读-改-写三步）。
        // 用 AtomicInteger 包装一个"故意不原子"的读改写，避免 JVM 把
        // 局部 var 优化掉（局部变量本身无法被 @Volatile 修饰）。
        val plain = java.util.concurrent.atomic.AtomicInteger(0)
        val seen = java.util.Collections.synchronizedList(ArrayList<Int>())
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)

        repeat(threads) {
            Thread {
                start.await()
                repeat(perThread) {
                    // 读-改-写分三步，中间可被打断（这就是修复前的 ++）
                    val cur = plain.get()
                    val next = cur + 1
                    plain.set(next)
                    seen.add(next)
                }
                done.countDown()
            }.start()
        }
        start.countDown()
        done.await()

        val unique = seen.toSet().size
        println("[generation] 非原子 ++：$total 次自增产出 $unique 个不同值（差值 = 丢失的代号数）")
        // 断言：非原子版本**必然**丢失代号（并发下几乎不可能全部唯一）
        assertTrue(
            "非原子 ++ 在 ${threads} 线程 × ${perThread} 次下应出现重复（unique=$unique, total=$total）",
            unique < total,
        )
    }

    /**
     * ⭐ AtomicInteger.incrementAndGet 在同等并发下**不产生重复**。
     *
     * 这证明生产代码的修复方案是对的。
     */
    @Test
    fun `atomic increment never produces duplicates under concurrency`() {
        val counter = AtomicInteger(0)
        val threads = 8
        val perThread = 2000
        val total = threads * perThread
        val seen = java.util.Collections.synchronizedList(ArrayList<Int>())
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)

        repeat(threads) {
            Thread {
                start.await()
                repeat(perThread) { seen.add(counter.incrementAndGet()) }
                done.countDown()
            }.start()
        }
        start.countDown()
        done.await()

        val unique = seen.toSet().size
        assertEquals("AtomicInteger 必须产出 $total 个唯一代号", total, unique)
        assertEquals("最终值必须等于总次数", total, counter.get())
        // 代号必须连续覆盖 1..total（无跳号、无重号）
        assertEquals("最小值应为 1", 1, seen.min())
        assertEquals("最大值应为 $total", total, seen.max())
    }

    /**
     * 「过期结果保护」的语义：旧代号不等于当前代号时必须被拒绝。
     *
     * 这是 `if (generation != loadGeneration) return` 的核心契约。
     */
    @Test
    fun `stale generation is rejected`() {
        val counter = AtomicInteger(0)

        val first = counter.incrementAndGet()      // 旧请求
        val second = counter.incrementAndGet()     // 新请求

        // 旧请求完成时，当前是 second
        val shouldRejectOld = first != counter.get()
        assertTrue("旧请求（$first）应被判定为过期（当前 ${counter.get()}）", shouldRejectOld)

        // 新请求完成时，当前仍是 second
        val shouldAcceptNew = second == counter.get()
        assertTrue("新请求（$second）应被接受", shouldAcceptNew)
    }

    /**
     * 取消不影响后续请求拿到更新的代号。
     *
     * 场景：请求 A 启动 → 被取消 → 请求 B 启动。
     * B 的代号必须严格大于 A。
     */
    @Test
    fun `cancelled request does not block newer generation`() {
        val counter = AtomicInteger(0)
        val a = counter.incrementAndGet()
        // A 被取消（协作式取消不会回退计数器）
        val b = counter.incrementAndGet()

        assertTrue("被取消的请求不应让后续代号回退", b > a)
        assertTrue("B 应是当前最新", b == counter.get())
    }

    /** 单个线程内的单调性（最基本的契约）。 */
    @Test
    fun `generation is monotonically increasing`() {
        val counter = AtomicInteger(0)
        var prev = counter.incrementAndGet()
        repeat(1000) {
            val now = counter.incrementAndGet()
            assertTrue("代号必须严格递增：$prev → $now", now > prev)
            prev = now
        }
    }
}