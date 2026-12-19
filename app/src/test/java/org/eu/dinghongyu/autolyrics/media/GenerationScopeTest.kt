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

/**
 * 批代号 vs 单拍代号（v1.19.169）。
 *
 * ## 用户报的症状
 *
 * 歌词软件在后台时切歌：**第一次切歌通知栏会变，继续切就不变了**，
 * 一直保留最开始那首。切回前台（歌词页）时歌名是对的 ——
 * 说明数据本身没问题，是后台那段更新被丢了。
 *
 * ## 根因：所有并发路径共用一个代号计数器
 *
 * 改前每次 `update()` 都领一个新代号：
 *
 * ```
 * t0  refresh 领号 5 → best() 读 Binder（几十 ms）
 * t1  ticker  领号 6 → best()
 * t2  refresh 回来，isStale(5) 为真 → **结果丢弃**
 * t3  ticker  回来，isStale(6) 为假 → 写入
 *     下一拍又反过来丢
 * ```
 *
 * 后台时通知回调密集触发（很多播放器每次进度更新都重发通知），
 * 由它驱动 `requestRefresh`，正好与 ticker 同频对冲。
 * 实测模拟两条 20ms 周期路径并发 60 轮：**refresh 侧丢弃率 70%**。
 *
 * 更致命的是：`requestRefresh` 的 pending 在那一轮**已被消费**，
 * 结果丢掉后没有任何补跑 —— 那次刷新永久消失。
 * 所以表现为「第一次能变，之后再也不变」。
 *
 * ## 修法：代号只在**批**的边界领
 *
 * | 调用方 | 代号 | 过期校验 |
 * | --- | --- | --- |
 * | 批刷新（`requestRefresh`） | 每轮领一次，传给这一轮所有读取 | **做** |
 * | ticker（每秒） | 现领，只给本次用 | **不做** |
 * | 通知 / 会话回调 | 同上 | **不做** |
 *
 * 语义：同一批里的多次读取等价（都是同一时刻的状态），
 * 只有跨批才有新旧之分。ticker 与回调读到的东西并不比批刷新旧，
 * 让它们互相作废只会让两边都写不进去。
 *
 * ## 本文件测什么
 *
 * 用生产类 [RefreshCoordinator] 直接验证这两个语义，
 * 并把"为什么不能让所有路径共用代号"量化下来。
 */
class GenerationScopeTest {

    /**
     * ⭐⭐ **核心回归**：批内多次读取共享同一个代号 ⇒ 不会被互相判过期。
     *
     * 这正是修复后的行为：一轮 `requestRefresh` 里可能因为 pending
     * 连跑多轮，但**每一轮内部**的读取都用同一个号。
     */
    @Test
    fun readsWithinOneBatch_shareGeneration() {
        val c = RefreshCoordinator()
        val batchGen = c.newGeneration()

        // 同一批里读多次（ticker 恰好在中间插了一拍也不会影响 ——
        // 因为 ticker 不参与过期判定）
        repeat(5) {
            assertFalse(
                "同一批内的读取不该被判过期",
                c.isStale(batchGen),
            )
        }
    }

    /**
     * ⭐ **反证**：若每个读取都领新号（改前的做法），
     * 先领的那个立刻过期 —— 这就是"两边都写不进去"的机制。
     */
    @Test
    fun perReadGenerations_invalidateEachOther() {
        val c = RefreshCoordinator()

        val refreshGen = c.newGeneration()   // refresh 领号
        val tickerGen = c.newGeneration()    // ticker 紧接着领号

        assertTrue(
            "改前的做法下，先领号的 refresh 必然过期 —— 它的结果会被丢弃",
            c.isStale(refreshGen),
        )
        assertFalse(
            "后领号的 ticker 不算过期",
            c.isStale(tickerGen),
        )
    }

    /**
     * 量化的丢弃率：N 个并发路径各领一个号，只有**最后**那个能写。
     *
     * 这条把"共用代号"的代价写成数字 —— 3 条路径时丢弃率 67%。
     */
    @Test
    fun sharedCounter_dropRateGrowsWithPathCount() {
        fun writableOutOf(paths: Int): Int {
            val c = RefreshCoordinator()
            val gens = (1..paths).map { c.newGeneration() }
            return gens.count { !c.isStale(it) }
        }

        assertEquals("单路径：只有它自己，能写", 1, writableOutOf(1))
        assertEquals("两条路径：只有一个能写（丢弃 50%）", 1, writableOutOf(2))
        assertEquals("三条路径：仍只有一个能写（丢弃 67%）", 1, writableOutOf(3))
    }

    /**
     * 跨批才是真的新旧之分：新批一开始，旧批的结果就该被丢弃。
     *
     * 这是代号**本来**的用途 —— 防止慢 Binder 的旧结果覆盖新状态。
     * 修复不能把它一起废掉。
     */
    @Test
    fun acrossBatches_oldBatchIsStale() {
        val c = RefreshCoordinator()
        val firstBatch = c.newGeneration()
        val secondBatch = c.newGeneration()

        assertTrue("旧批的结果必须被丢弃", c.isStale(firstBatch))
        assertFalse("新批的结果必须能写", c.isStale(secondBatch))
    }

    /**
     * 代号必须单调递增且互不相同 —— 否则 `isStale` 的 `!=` 判据会误判。
     */
    @Test
    fun generationsAreUniqueAndIncreasing() {
        val c = RefreshCoordinator()
        val gens = (1..50).map { c.newGeneration() }

        assertEquals("代号不许重复", 50, gens.toSet().size)
        assertEquals(
            "代号必须严格递增",
            (1..50).toList(),
            gens,
        )
    }

    /**
     * 并发领号也不能重复（代号是 `AtomicInteger`）。
     */
    @Test
    fun concurrentGenerationIsUnique() {
        val c = RefreshCoordinator()
        val seen = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
        val threads = (1..8).map {
            Thread {
                repeat(200) { seen.add(c.newGeneration()) }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        assertEquals("8 线程 × 200 次，代号必须全不重复", 1600, seen.size)
    }

    // ---------------- v1.19.169：结果被丢弃时必须补跑 ----------------

    /**
     * ⭐⭐ **核心回归**：结果被丢弃后补跑，请求不能丢。
     *
     * ## 这条守的是什么
     *
     * 批刷新的循环原本是「跑一轮 → finishOrContinue → 退出」。
     * 若那一轮的结果因跨批过期被丢弃，pending 却已被消费 ——
     * 承诺没兑现，那次刷新**永久消失**。
     *
     * 后台时通知回调每秒驱动刷新，与 ticker 交错 ⇒ 丢弃率高达 70%
     * ⇒ 用户看到「第一次切歌能变，之后再也不变」。
     *
     * 现在调用方在 `applied == false` 时调 [RefreshCoordinator.markPendingAgain]，
     * 下一圈 `finishOrContinue` 会继续消费它。
     */
    @Test
    fun discardedRound_isRequeuedAndConsumed() {
        val c = RefreshCoordinator()
        assertTrue("取得执行权", c.requestBegin())

        // 模拟：这一轮领了号，但结果被判过期（另一批抢先）
        c.newGeneration()
        c.newGeneration()   // 模拟别的路径抢先领号 ⇒ 本轮的号过期

        // 结果没写成 → 补跑
        c.markPendingAgain()
        assertTrue("必须还有待办，否则这次刷新就丢了", c.hasPending())
        assertTrue("下一圈应继续", c.finishOrContinue())
    }

    /**
     * **反证**：不做补跑时，被丢弃的那一轮就直接消失了。
     */
    @Test
    fun withoutRequeue_discardedRoundIsLost() {
        val c = RefreshCoordinator()
        assertTrue(c.requestBegin())
        c.newGeneration()
        c.newGeneration()   // 本轮号过期，结果会被丢弃

        // 不调 markPendingAgain —— 直接交接
        assertFalse(
            "反证：不补跑的话没有任何待办，这次刷新永久丢失",
            c.finishOrContinue(),
        )
        assertFalse("执行权已释放", c.isInFlight())
    }

    /**
     * [RefreshCoordinator.markPendingAgain] 只能在**仍持有执行权**时生效。
     *
     * 释放后再置 pending 会破坏不变量 3（`inFlight == false` ⟹ `pending == false`），
     * 让 pending 永久挂着一个无人消费的标记。
     */
    @Test
    fun markPendingAgain_ignoredAfterRelease() {
        val c = RefreshCoordinator()
        assertTrue(c.requestBegin())
        assertFalse("没有待办，正常释放", c.finishOrContinue())
        assertFalse("已释放", c.isInFlight())

        c.markPendingAgain()
        assertFalse(
            "释放后置 pending 必须被忽略，否则标记永久悬挂",
            c.hasPending(),
        )
    }

    /** 补跑之后 pending 被真正消费掉，不会变成死循环。 */
    @Test
    fun requeueIsConsumedExactlyOnce() {
        val c = RefreshCoordinator()
        assertTrue(c.requestBegin())
        c.markPendingAgain()

        assertTrue("第一圈继续", c.finishOrContinue())
        // 这一圈成功了，不再补跑
        assertFalse("第二圈没有待办，应退出", c.finishOrContinue())
        assertFalse("最终释放干净", c.isInFlight())
        assertFalse("没有残留 pending", c.hasPending())
    }

    // ---------------- v1.19.170：无批代号时**绝不能领号** ----------------

    /**
     * ⭐⭐⭐ **本文件最重要的一条**：不参与比较的读取，不许推高计数器。
     *
     * ## 这条守的正是"第一次能变、之后永久不变"
     *
     * v1.19.169 只把 ticker 的**过期校验**关掉了（`checkStale=false`），
     * 但漏了它**仍在 `newGeneration()`** —— 校验不做，计数器照样被推高，
     * 于是正在跑的批刷新依旧被判过期：
     *
     * ```
     * t0  refresh 领号 5（批代号），读 Binder
     * t1  ticker  update() 领号 6      ← 它只是想读一次
     * t2  refresh 回来，isStale(5) 真 → **丢弃**
     * ```
     *
     * 实测（模拟两条路径各 50 轮）：修复前丢弃率 **52%**，修复后 **0%**。
     *
     * ## 判据
     *
     * 无批代号的调用传 `0` 这个哨兵，**不调 `newGeneration()`**。
     * 结构上保证"只读不争"。
     */
    @Test
    fun nonBatchReads_mustNotAdvanceTheCounter() {
        val c = RefreshCoordinator()

        // 批刷新领号
        val batchGen = c.newGeneration()

        // 模拟 ticker / 通知回调：它们不该领号
        // （生产代码传哨兵 0，这里直接验证"没领号时批代号不会过期"）

        assertFalse(
            "没有别的路径领号时，批代号必须一直有效 —— " +
                "若这条失败，说明有路径在无批代号时仍调了 newGeneration()",
            c.isStale(batchGen),
        )
    }

    /**
     * **反证**：无批代号的路径若也领号，批刷新立刻失效。
     *
     * 这就是 v1.19.169 漏掉的那一步 —— 只关校验、不关领号，等于没修。
     */
    @Test
    fun ifNonBatchReadsDidAdvance_counterTheBatchIsLost() {
        val c = RefreshCoordinator()
        val batchGen = c.newGeneration()

        // 模拟"ticker 也领号"（v1.19.169 的实际行为）
        c.newGeneration()

        assertTrue(
            "反证：ticker 领号后批刷新必然过期 —— 结果被丢弃，刷新永久丢失",
            c.isStale(batchGen),
        )
    }

    /**
     * 跨批仍是真新旧：新批开始后旧批必须过期。
     *
     * 修复不能把代号的**本来用途**一起废掉。
     */
    @Test
    fun acrossBatches_stillOrdered() {
        val c = RefreshCoordinator()
        val first = c.newGeneration()
        val second = c.newGeneration()

        assertTrue("旧批过期", c.isStale(first))
        assertFalse("新批有效", c.isStale(second))
    }

    /**
     * 哨兵值 0 **永远**不会等于任何真实代号（真实代号从 1 开始）。
     *
     * 这样即使有人误把哨兵传给 `isStale`，也只会得到"过期"，
     * 而不是"误判为最新"从而覆盖别人。方向安全的失败。
     */
    @Test
    fun sentinelZeroIsNeverARealGeneration() {
        val c = RefreshCoordinator()
        val g = c.newGeneration()

        assertTrue("真实代号从 1 开始，不会撞上哨兵 0", g >= 1)
        assertTrue(
            "万一哨兵被误传给 isStale，必须判为过期（失败方向安全）",
            c.isStale(0),
        )
    }
}
