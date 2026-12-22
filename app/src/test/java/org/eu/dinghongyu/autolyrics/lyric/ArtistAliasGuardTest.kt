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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.20.4：歌手别名的受限打分通道（方案 B）与「改别名强制重搜」判据。
 *
 * ## 这个测试在保护什么
 *
 * 1. **护栏三条必须同时满足**：[CandidateMatcher.aliasGuardMatches] 任一不满足
 *    都必须拒；只用总分断言会漏掉「歌名不对但时长补回来」这种互相抵消。
 * 2. **viaAlias 不能变成后门**：候选歌手与别名不吻合时，传了 `viaAlias`
 *    也不能抬高分数（与不传完全相同）。
 * 3. **别名确实救得回无字面重合的艺名**：`周杰伦 → Jay Chou` 从 0.75
 *    抬到 0.9875，能过第二轮阈值 0.97。
 * 4. **改别名必须绕过缓存**：[LyricEngine.aliasConfigChanged] 首次观察不触发，
 *    相同配置不触发，内容变化必触发。
 *
 * 所有断言都调用生产函数本身（`CandidateMatcher.score` /
 * `aliasGuardMatches` / `LyricEngine.aliasConfigChanged`），不复制逻辑。
 */
class ArtistAliasGuardTest {

    private fun track(
        title: String = "晴天",
        artist: String = "周杰伦",
        durationMs: Long = 269_000L,
    ) = TrackInfo(title = title, artist = artist, durationMs = durationMs)

    private fun cand(
        title: String = "晴天",
        artist: String = "Jay Chou",
        durationMs: Long = 269_000L,
        id: String = "1",
    ) = Candidate(
        sourceId = "test",
        id = id,
        title = title,
        artist = artist,
        durationMs = durationMs,
    )

    // ---------------- aliasGuardMatches：三条护栏 ----------------

    @Test
    fun `guard passes for non-overlapping stage name with exact title and duration`() {
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(artist = "周杰伦"),
                c = cand(artist = "Jay Chou"),
                alias = "Jay Chou",
            ),
        )
    }

    @Test
    fun `guard fails when candidate singer does not match the alias`() {
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(artist = "周杰伦"),
                c = cand(artist = "Someone Else"),
                alias = "Jay Chou",
            ),
        )
    }

    @Test
    fun `guard passes when singer alias mutually contains the candidate name`() {
        // 酷狗把周兴哲标成 Eric周兴哲；源可能回候选歌手为「周兴哲」或「Eric周兴哲」。
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(title = "你，好不好", artist = "周兴哲", durationMs = 300_000L),
                c = cand(title = "你，好不好", artist = "Eric周兴哲", durationMs = 300_000L),
                alias = "Eric周兴哲",
            ),
        )
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(title = "你，好不好", artist = "周兴哲", durationMs = 300_000L),
                c = cand(title = "你，好不好", artist = "周兴哲", durationMs = 300_000L),
                alias = "Eric周兴哲",
            ),
        )
    }

    @Test
    fun `guard fails when title is not almost identical`() {
        // 「晴天」vs「晴天娃娃」：包含分支给出 0.925 < 0.99 → 必须拒。
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(title = "晴天"),
                c = cand(title = "晴天娃娃"),
                alias = "Jay Chou",
            ),
        )
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(title = "晴天"),
                c = cand(title = "雨天"),
                alias = "Jay Chou",
            ),
        )
    }

    @Test
    fun `guard duration boundary is two seconds inclusive`() {
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 269_000L),
                c = cand(durationMs = 271_000L),
                alias = "Jay Chou",
            ),
        )
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 269_000L),
                c = cand(durationMs = 271_001L),
                alias = "Jay Chou",
            ),
        )
    }

    @Test
    fun `guard allows both unknown durations and rejects one-sided unknown`() {
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 0L),
                c = cand(durationMs = 0L),
                alias = "Jay Chou",
            ),
        )
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 0L),
                c = cand(durationMs = 269_000L),
                alias = "Jay Chou",
            ),
        )
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 269_000L),
                c = cand(durationMs = 0L),
                alias = "Jay Chou",
            ),
        )
    }

    @Test
    fun `guard rejects blank alias`() {
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(),
                c = cand(),
                alias = "   ",
            ),
        )
    }

    // ---------------- score：viaAlias 的真实效果与边界 ----------------

    @Test
    fun `stage name alias raises score from below threshold to passing the 97 round`() {
        val t = track(artist = "周杰伦")
        val c = cand(artist = "Jay Chou")

        val withoutAlias = CandidateMatcher.score(t, c)
        val withAlias = CandidateMatcher.score(t, c, viaAlias = "Jay Chou")

        assertEquals(0.75, withoutAlias, 1e-9)
        assertEquals(0.55 + 0.25 * 0.95 + 0.20, withAlias, 1e-9)
        assertTrue(
            "带别名得分应进入第二轮（0.97）",
            withAlias >= CandidateMatcher.SCORE_LADDER[1],
        )
    }

    @Test
    fun `viaAlias never changes score when guard fails`() {
        val t = track(artist = "周杰伦")
        val c = cand(artist = "Someone Else")

        assertEquals(
            CandidateMatcher.score(t, c),
            CandidateMatcher.score(t, c, viaAlias = "Jay Chou"),
            1e-12,
        )
    }

    @Test
    fun `viaAlias does not override a mismatched title`() {
        val t = track(title = "晴天", artist = "周杰伦")
        val c = cand(title = "晴天娃娃", artist = "Jay Chou")

        assertEquals(
            CandidateMatcher.score(t, c),
            CandidateMatcher.score(t, c, viaAlias = "Jay Chou"),
            1e-12,
        )
    }

    @Test
    fun `viaAlias works with both durations unknown via renormalized weights`() {
        val t = track(artist = "周杰伦", durationMs = 0L)
        val c = cand(artist = "Jay Chou", durationMs = 0L)

        val withoutAlias = CandidateMatcher.score(t, c)
        val withAlias = CandidateMatcher.score(t, c, viaAlias = "Jay Chou")

        // 改前：时长未知时歌手项为 0 → 仅 0.55/0.80 = 0.6875（低于 0.70 入池线）。
        assertEquals(0.55 / 0.80, withoutAlias, 1e-9)
        // 改后：歌手项 0.95 → 0.6875 + 0.3125×0.95 = 0.984375（过 0.97 轮）。
        assertEquals(0.6875 + 0.3125 * 0.95, withAlias, 1e-9)
        assertTrue(withAlias >= CandidateMatcher.SCORE_LADDER[1])
        assertTrue(withoutAlias < CandidateMatcher.MIN_ACCEPT_SCORE)
    }

    @Test
    fun `scoreMerged passes viaAlias through`() {
        val t = track(artist = "周杰伦")
        val c = cand(artist = "Jay Chou")

        assertEquals(
            CandidateMatcher.score(t, c, viaAlias = "Jay Chou"),
            CandidateMatcher.scoreMerged(t, c, viaAlias = "Jay Chou"),
            1e-9,
        )
        assertEquals(
            CandidateMatcher.scoreMerged(t, c),
            CandidateMatcher.scoreMerged(t, c, viaAlias = null),
            1e-12,
        )
    }

    // ---------------- aliasConfigChanged：改别名必须强制绕缓存 ----------------

    @Test
    fun `alias change detection ignores first observation`() {
        val initial = mapOf("周杰伦" to listOf("Jay Chou"))
        assertFalse(LyricEngine.aliasConfigChanged(null, initial))
    }

    @Test
    fun `alias change detection ignores identical or reordered maps`() {
        val prev = linkedMapOf(
            "周杰伦" to listOf("Jay Chou"),
            "周兴哲" to listOf("Eric周兴哲"),
        )
        val same = linkedMapOf(
            "周兴哲" to listOf("Eric周兴哲"),
            "周杰伦" to listOf("Jay Chou"),
        )
        assertFalse(LyricEngine.aliasConfigChanged(prev, same))
        assertFalse(LyricEngine.aliasConfigChanged(prev, prev.toMap()))
    }

    @Test
    fun `alias change detection triggers on add edit or delete`() {
        val prev = mapOf("周杰伦" to listOf("Jay Chou"))
        assertTrue(
            LyricEngine.aliasConfigChanged(
                prev,
                prev + ("邓紫棋" to listOf("G.E.M.")),
            ),
        )
        assertTrue(
            LyricEngine.aliasConfigChanged(
                prev,
                mapOf("周杰伦" to listOf("Jay Chou", "周董")),
            ),
        )
        assertTrue(LyricEngine.aliasConfigChanged(prev, emptyMap()))
    }
}
