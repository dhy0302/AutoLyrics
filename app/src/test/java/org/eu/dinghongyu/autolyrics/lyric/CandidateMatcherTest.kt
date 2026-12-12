/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 候选匹配评分测试（v1.19.68 工程整改新增）。
 *
 * ## 这个测试在保护什么
 *
 * `CandidateMatcher` 的权重（标题 0.55 / 歌手 0.25 / 时长 0.20）是
 * 「拿错歌词」的唯一量化闸门。任务书明确禁止「未经验证就修改歌曲匹配权重」，
 * 所以需要一组测试把**当前行为**钉死：将来有人调权重，必须同时改测试，
 * 从而被迫解释为什么改。
 *
 * ## 断言策略
 *
 * 不追求"绝对正确"，而是**记录当前契约**：
 *  - 完全一致的曲目必须拿满分（1.0）
 *  - 只有标题对、歌手完全不同 → 分数应显著低于完全一致
 *  - 时长差异大 → 分数应下降
 *  - 低于 MIN_ACCEPT_SCORE 的候选应被上层过滤（这里验证常量值）
 *
 * 若将来业务上要改判据，改测试是**正确的**——那是一次有意识的决策，
 * 而不是悄悄漂移。
 */
class CandidateMatcherTest {

    private fun track(
        title: String = "晴天",
        artist: String = "周杰伦",
        durationMs: Long = 269_000L,
    ) = TrackInfo(title = title, artist = artist, durationMs = durationMs)

    private fun cand(
        title: String = "晴天",
        artist: String = "周杰伦",
        durationMs: Long = 269_000L,
        sourceId: String = "test",
        id: String = "1",
    ) = Candidate(
        sourceId = sourceId,
        id = id,
        title = title,
        artist = artist,
        durationMs = durationMs,
    )

    /** 完全一致的曲目必须得满分。 */
    @Test
    fun `identical candidate scores one`() {
        val s = CandidateMatcher.score(track(), cand())
        assertEquals("完全一致应得 1.0", 1.0, s, 0.001)
    }

    /** 权重必须加起来等于 1，否则满分不可能到 1.0（防止有人改了权重忘了配平）。 */
    @Test
    fun `weights sum to one implicitly via identical score`() {
        // 用三个维度全满分的场景反推：若权重和不为 1，这里会偏离 1.0
        val s = CandidateMatcher.score(
            track("a", "b", 100_000),
            cand("a", "b", 100_000),
        )
        assertEquals(1.0, s, 0.001)
    }

    /**
     * 标题正确、歌手完全不同的候选，分数必须明显低于完全一致。
     *
     * 这是"同名不同歌手"的典型场景（翻唱/同名片），
     * 若分数不够低，就会拿错歌词。
     */
    @Test
    fun `wrong artist lowers score meaningfully`() {
        val same = CandidateMatcher.score(track(), cand())
        val wrongArtist = CandidateMatcher.score(
            track(),
            cand(artist = "完全不同的歌手名"),
        )
        assertTrue(
            "歌手不符应明显降分：$same → $wrongArtist",
            wrongArtist < same - 0.15,
        )
    }

    /** 标题完全不同时，即使歌手时长都对，总分也必须低于准入门槛。 */
    @Test
    fun `wrong title falls below acceptance threshold`() {
        val s = CandidateMatcher.score(
            track(title = "晴天", artist = "周杰伦"),
            cand(title = "完全无关的另一首歌名", artist = "周杰伦"),
        )
        assertTrue(
            "标题全错应低于准入门槛 ${CandidateMatcher.MIN_ACCEPT_SCORE}，实际 $s",
            s < CandidateMatcher.MIN_ACCEPT_SCORE,
        )
    }

    /** 时长差异很大应显著降分（同名不同版本的强排除信号）。 */
    @Test
    fun `large duration gap reduces score`() {
        val close = CandidateMatcher.score(track(), cand(durationMs = 270_000))
        val far = CandidateMatcher.score(track(), cand(durationMs = 400_000))
        assertTrue("时长差 131 秒应降分：$close → $far", far < close - 0.05)
    }

    /** 时长未知（0）应给中性分，不把"不知道"当成"错误"。 */
    @Test
    fun `unknown duration is not penalised harshly`() {
        val withDuration = CandidateMatcher.score(track(), cand())
        val noDuration = CandidateMatcher.score(
            track(durationMs = 0L),
            cand(durationMs = 0L),
        )
        // 两边都未知 → durationScore=0.5 → 总分约为 0.55+0.25+0.10 = 0.90
        assertTrue(
            "时长未知应仍得较高分，实际 $noDuration（完全已知为 $withDuration）",
            noDuration > 0.85,
        )
    }

    // ---------------- 时长缺失时的权重归一化（v1.19.72） ----------------

    /**
     * ⭐ 时长未知时，标题+歌手全对应得 **1.00**，而不是 0.90。
     *
     * ## 修复前的错误
     *
     * `durationScore` 在时长未知时返回 0.5（中性），但权重仍占 0.20：
     *     0.55 + 0.25 + 0.20×0.5 = 0.90
     * 而 SCORE_LADDER 首轮阈值是 1.00 —— 正确的歌在首轮被直接淘汰。
     *
     * 修复后：时长未知则不参与，其余权重等比放大（0.55/0.80、0.25/0.80），
     * 标题+歌手全对 = 1.00。
     */
    @Test
    fun `unknown duration still allows perfect score`() {
        val s = CandidateMatcher.score(
            track(durationMs = 0L),
            cand(durationMs = 0L),
        )
        assertEquals(
            "双方时长未知、标题歌手全对时，应得满分 1.0（时长不该被当成负面证据）",
            1.0, s, 0.001,
        )
    }

    /** 单方时长未知时同样应得满分。 */
    @Test
    fun `one side unknown duration still allows perfect score`() {
        val trackKnown = CandidateMatcher.score(
            track(durationMs = 269_000L),
            cand(durationMs = 0L),
        )
        assertEquals("歌曲有时长、候选没有，应得满分", 1.0, trackKnown, 0.001)

        val candKnown = CandidateMatcher.score(
            track(durationMs = 0L),
            cand(durationMs = 269_000L),
        )
        assertEquals("歌曲没时长、候选有，应得满分", 1.0, candKnown, 0.001)
    }

    /**
     * 时长**已知但不匹配**时，必须扣分（这是有信息的负面证据）。
     *
     * 与上面两条对照：修复的是"未知不该扣分"，不是"不匹配也不扣分"。
     */
    @Test
    fun `known but mismatched duration still penalised`() {
        val perfect = CandidateMatcher.score(
            track(durationMs = 269_000L),
            cand(durationMs = 269_000L),
        )
        val mismatched = CandidateMatcher.score(
            track(durationMs = 269_000L),
            cand(durationMs = 400_000L),
        )
        assertEquals("时长吻合应满分", 1.0, perfect, 0.001)
        assertTrue(
            "时长差 131 秒必须扣分（实际 $mismatched）",
            mismatched < perfect - 0.05,
        )
    }

    /** 归一化后权重和仍为 1（否则满分不可能等于 1.0）。 */
    @Test
    fun `renormalised weights sum to one`() {
        val wTitle = 0.55 / (0.55 + 0.25)
        val wArtist = 0.25 / (0.55 + 0.25)
        assertEquals("重归一化后的权重和应为 1", 1.0, wTitle + wArtist, 1e-9)
    }

    // ---------------- 常量契约 ----------------

    /**
     * 八轮递降阈值必须严格递减且落在 (0, 1]。
     *
     * 若有人误加了一个反序或越界的值，多轮比对逻辑会静默失效。
     */
    @Test
    fun `score ladder is strictly descending and valid`() {
        val ladder = CandidateMatcher.SCORE_LADDER
        assertTrue("阈值表不应为空", ladder.isNotEmpty())
        assertEquals("首项应为 1.0", 1.0, ladder.first(), 1e-9)
        for (i in 1 until ladder.size) {
            assertTrue(
                "第 $i 项 ${ladder[i]} 应小于前一项 ${ladder[i - 1]}",
                ladder[i] < ladder[i - 1],
            )
            assertTrue("阈值必须 > 0：${ladder[i]}", ladder[i] > 0.0)
        }
    }

    /** 准入门槛必须等于阈值表最后一项，否则会出现「池子准入线」与「末轮」不一致。 */
    @Test
    fun `min accept score equals last ladder step`() {
        assertEquals(
            "MIN_ACCEPT_SCORE 应等于 SCORE_LADDER 末项",
            CandidateMatcher.SCORE_LADDER.last(),
            CandidateMatcher.MIN_ACCEPT_SCORE,
            1e-9,
        )
    }

    /** 每源候选上限必须是正数（0 会让所有源都取不到词）。 */
    @Test
    fun `max candidates per source is positive`() {
        assertTrue(
            "MAX_CANDIDATES_PER_SOURCE 必须 > 0",
            CandidateMatcher.MAX_CANDIDATES_PER_SOURCE > 0,
        )
    }

    // ---------------- 繁简双路 ----------------

    /**
     * [CandidateMatcher.scoreMerged] 在词表未加载时应等价于 [score]。
     *
     * ⚠️ 这是**降级行为**的契约，不是繁简能力的测试：
     * JVM 环境没有 Context，`ChineseConverter` 词表为 null，
     * `simplify()` 原样返回。真正的繁简匹配需要 Instrumentation 测试。
     */
    @Test
    fun `scoreMerged falls back to score without lexicon`() {
        val t = track()
        val c = cand()
        assertEquals(
            "词表缺失时应退化为单路评分",
            CandidateMatcher.score(t, c),
            CandidateMatcher.scoreMerged(t, c),
            1e-9,
        )
    }
}