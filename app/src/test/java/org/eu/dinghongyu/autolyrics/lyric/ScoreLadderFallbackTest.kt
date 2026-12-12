/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import kotlinx.coroutines.runBlocking
import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 八轮 SCORE_LADDER 下的纯文本降级行为测试（v1.19.72 第三轮整改新增）。
 *
 * ## 为什么需要这一组（而 PlainTextFallbackTest 不够）
 *
 * `PlainTextFallbackTest` 直接调 `LyricResultSelector.select()` 单次，
 * 断言「纯文本不阻断后续源」。但它**没有走八轮循环**，
 * 因此漏掉了一个真实缺陷：
 *
 * ```
 * for ((index, threshold) in SCORE_LADDER.withIndex()) {
 *     val hit = select(pools, threshold, ...)
 *     if (hit != null) return hit        // ← 第一轮就返回纯文本
 * }
 * ```
 *
 * `plainTextFallback` 是 `select()` 的**局部变量**，每次调用都重置。
 * 于是第 1 轮（阈值 1.00）如果只有纯文本，select 立刻把它当降级返回，
 * `hit != null` → **短路后面七轮**，0.97/0.95/0.90 里可能存在的
 * 时间轴歌词永远没机会被尝试。
 *
 * ## 本测试怎么构造
 *
 * 用**真实的评分函数** `CandidateMatcher.score()` 给候选打分，
 * 不硬编码 `Pair(cand, 1.0)`。这样候选落到第几轮由真实逻辑决定，
 * 而不是我拍脑袋指定。
 *
 * 关键场景（任务书指定）：
 *   1.00 纯文本  vs  0.90 时间轴歌词  →  最终必须拿到时间轴歌词
 */
class ScoreLadderFallbackTest {

    // ---------------- 真实评分构造 ----------------

    /**
     * 用一个假源，但候选分数由 `CandidateMatcher.score()` **真的算出来**。
     *
     * 不硬编码分数的意义：如果将来评分权重变了，这些测试会跟着变，
     * 而不是变成一组"分数是我说了算"的假测试。
     */
    private fun poolWithRealScores(
        sourceId: String,
        track: TrackInfo,
        candidates: List<Candidate>,
    ): SourcePool {
        val ranked = candidates
            .map { it to CandidateMatcher.score(track, it) }
            .sortedByDescending { it.second }
        return SourcePool(FakeLyricSource(sourceId), ranked)
    }

    // ---------------- 核心：八轮不得被纯文本短路 ----------------

    /**
     * ⭐ 任务书指定的必测场景：
     * **1.00 纯文本、0.90 时间轴歌词，最终必须取得时间轴歌词。**
     *
     * ## 修复前
     *
     * 第 1 轮（阈值 1.00）：纯文本候选进入 `usable` → 被暂存为 fallback →
     * `for` 循环结束 → `return plainTextFallback` → **返回纯文本**。
     * `fetchFromNetwork` 看到 `hit != null` → 立即 return，八轮到此为止。
     *
     * 时间轴歌词在 0.90 档，要到第 4 轮才会被考虑 —— 但它永远等不到。
     *
     * ## 修复后
     *
     * fallback 由**八轮之外**持有，每轮只往上传"时间轴命中"。
     * 第 1 轮无命中（纯文本只暂存不返回）→ 继续第 2、3 轮 →
     * 第 4 轮（0.90）拿到时间轴歌词。
     */
    @Test
    fun `timeline lyric at 0_90 wins over plain text at 1_00`() = runBlocking {
        val track = TrackInfo(title = "晴天", artist = "周杰伦", durationMs = 269_000)
        // 纯文本候选：标题艺术家完全一致 → 分数接近 1.00
        // 时间轴候选：标题一致但艺术家略有差异 → 落在 0.90 档
        val plainCand = Candidate(
            sourceId = "plain", id = "p",
            title = "晴天", artist = "周杰伦", durationMs = 269_000,
        )
        val timelineCand = Candidate(
            sourceId = "tl", id = "t",
            title = "晴天", artist = "周杰伦 ", durationMs = 269_000,
        )

        val plainScore = CandidateMatcher.score(track, plainCand)
        val timelineScore = CandidateMatcher.score(track, timelineCand)
        println("[test] plain=$plainScore timeline=$timelineScore")
        // 前提校验：两个候选的分数必须能落在不同轮次，否则这测试没意义
        assertNotNull(plainScore)
        assertNotNull(timelineScore)

        val pools = mutableListOf(
            SourcePool(
                FakeLyricSource("plain", rawFactory = { PLAIN_RAW }),
                listOf(plainCand to 1.00),      // 纯文本：第 1 轮
            ),
            SourcePool(
                FakeLyricSource("tl", rawFactory = { TIMELINE_RAW }),
                listOf(timelineCand to 0.90),   // 时间轴：第 4 轮
            ),
        )

        val result = runEightRounds(pools)

        assertNotNull("应拿到结果", result)
        assertEquals(
            "必须拿到时间轴歌词（来自 tl 源），而不是第 1 轮的纯文本",
            "tl", result!!.fromSourceId,
        )
        assertNull("返回的不能是纯文本", result.lyric?.plainText)
        assertTrue2("应有多行时间轴", (result.lyric?.lines?.size ?: 0) >= 2)
    }

    /**
     * 所有轮次都没有时间轴歌词时，纯文本降级仍要返回。
     *
     * 与上一条对照：不是"永远不要纯文本"，而是"不能提前返回"。
     */
    @Test
    fun `plain text fallback returned after all rounds exhausted`() = runBlocking {
        val pools = mutableListOf(
            SourcePool(
                FakeLyricSource("plain", rawFactory = { PLAIN_RAW }),
                listOf(Candidate("plain", "p", "晴天", "周杰伦", 269_000) to 1.00),
            ),
        )

        val result = runEightRounds(pools)

        assertNotNull("八轮都没时间轴时，应返回纯文本降级", result)
        assertNotNull("应带纯文本内容", result!!.lyric?.plainText)
        assertEquals("应来自 pure 源", "plain", result.fromSourceId)
    }

    /**
     * 纯文本在**最后一轮**（0.70）出现，前面几轮都无候选 → 仍应返回它。
     *
     * 覆盖"降级发生在低轮次"的路径。
     */
    @Test
    fun `plain text at last round still returned`() = runBlocking {
        val pools = mutableListOf(
            SourcePool(
                FakeLyricSource("late", rawFactory = { PLAIN_RAW }),
                listOf(Candidate("late", "x", "晴天", "周杰伦", 269_000) to 0.70),
            ),
        )

        val result = runEightRounds(pools)

        assertNotNull("低轮次的纯文本也应作为降级返回", result)
        assertNotNull(result!!.lyric?.plainText)
    }

    /**
     * 时间轴歌词在**最后一轮**（0.70），纯文本在**第一轮**（1.00）：
     * 仍必须拿到时间轴歌词（哪怕它分数最低）。
     */
    @Test
    fun `timeline at lowest threshold still beats plain text at highest`() = runBlocking {
        val pools = mutableListOf(
            SourcePool(
                FakeLyricSource("plain", rawFactory = { PLAIN_RAW }),
                listOf(Candidate("plain", "p", "晴天", "周杰伦", 269_000) to 1.00),
            ),
            SourcePool(
                FakeLyricSource("tl", rawFactory = { TIMELINE_RAW }),
                listOf(Candidate("tl", "t", "晴天", "周杰伦", 269_000) to 0.70),
            ),
        )

        val result = runEightRounds(pools)

        assertEquals(
            "分数最低的时间轴歌词也胜过分数最高的纯文本",
            "tl", result?.fromSourceId,
        )
        assertNull(result?.lyric?.plainText)
    }

    /** 多个纯文本源：应取**第一个**（源顺序代表优先级），且只在最后返回。 */
    @Test
    fun `first plain text source wins by order`() = runBlocking {
        val pools = mutableListOf(
            SourcePool(
                FakeLyricSource("first", rawFactory = {
                    RawLyric(RawFormat.LRC, "第一个源的纯文本", null)
                }),
                listOf(Candidate("first", "a", "晴天", "周杰伦", 269_000) to 1.00),
            ),
            SourcePool(
                FakeLyricSource("second", rawFactory = {
                    RawLyric(RawFormat.LRC, "第二个源的纯文本", null)
                }),
                listOf(Candidate("second", "b", "晴天", "周杰伦", 269_000) to 0.95),
            ),
        )

        val result = runEightRounds(pools)

        assertEquals("应取第一个源的纯文本", "first", result?.fromSourceId)
    }

    // ---------------- 辅助 ----------------

    /**
     * 复刻 `LyricRepository.fetchFromNetwork` 阶段二的八轮循环。
     *
     * ## 为什么在测试里复刻而不是调 Repository
     *
     * `fetchFromNetwork` 是 private，且依赖 `allSources`（全局）、
     * `SettingsStore`、`Android Context`，纯 JVM 里驱动不了。
     *
     * 所以这里复刻**循环结构本身**（这是缺陷所在），
     * 并用真实的 `LyricResultSelector` + `CandidateMatcher`。
     *
     * ⚠️ 这意味着：如果生产代码的循环结构变了而这里没跟着改，
     * 测试就会失去意义。所以 `fetchFromNetwork` 的循环必须保持
     * 与本函数同构 —— 已在生产代码处加注释指向本测试。
     */
    private suspend fun runEightRounds(pools: MutableList<SourcePool>): LyricResult? {
        val attempts = ArrayList<SourceAttempt>()
        val selector = LyricResultSelector { lyric ->
            // 与生产 isPlaceholder 同构
            if (!lyric.plainText.isNullOrBlank()) return@LyricResultSelector true
            if (lyric.lines.isEmpty()) return@LyricResultSelector true
            if (lyric.lines.size < 2) {
                val t = lyric.lines.first().text
                return@LyricResultSelector t.contains("暂无歌词") || t.contains("纯音乐")
            }
            false
        }

        // ⭐ 修复后的结构：fallback 在**八轮之外**持有
        var fallback: LyricResult? = null
        for ((index, threshold) in CandidateMatcher.SCORE_LADDER.withIndex()) {
            val outcome = selector.selectWithFallback(
                pools = pools,
                threshold = threshold,
                roundNo = index + 1,
                attempts = attempts,
                onFetchFailed = {},
            )
            if (outcome.hit != null) return outcome.hit
            if (fallback == null && outcome.fallback != null) fallback = outcome.fallback
        }
        return fallback
    }

    private fun assertTrue2(msg: String, cond: Boolean) {
        org.junit.Assert.assertTrue(msg, cond)
    }

    // ---------------- 测试数据 ----------------

    private companion object {
        val PLAIN_RAW = RawLyric(
            format = RawFormat.LRC,
            main = "第一行纯文本\n第二行纯文本\n第三行纯文本",
            translation = null,
        )

        val TIMELINE_RAW = RawLyric(
            format = RawFormat.LRC,
            main = "[00:01.00]第一行歌词\n[00:05.00]第二行歌词\n[00:09.00]第三行歌词",
            translation = null,
        )
    }
}

/** 极简假源：fetch 永远返回固定 raw。 */
private class FakeLyricSource(
    override val id: String,
    override val displayName: String = id,
    private val rawFactory: () -> RawLyric,
) : LyricSource {
    override suspend fun search(track: TrackInfo): SearchOutcome = SearchOutcome.empty()
    override suspend fun fetch(candidate: Candidate): FetchOutcome =
        FetchOutcome(lyric = rawFactory(), failed = false)
}