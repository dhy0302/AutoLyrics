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
 *    归一化相等时给 1.0（满分）；仅包含关系仍由 0.95 兜底（总分 0.9875）。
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
    fun `guard allows both unknown durations and one-sided unknown only for exact alias`() {
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 0L),
                c = cand(durationMs = 0L),
                alias = "Jay Chou",
            ),
        )
        // v1.20.5：单边未知 + 候选歌手归一化后就是别名 → 放行
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 0L),
                c = cand(durationMs = 269_000L),
                alias = "Jay Chou",
            ),
        )
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 269_000L),
                c = cand(durationMs = 0L),
                alias = "Jay Chou",
            ),
        )
        // 单边未知 + 只是包含关系（别名 Jay vs 候选 Jay Chou）→ 仍拒
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 0L),
                c = cand(durationMs = 269_000L),
                alias = "Jay",
            ),
        )
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(durationMs = 269_000L),
                c = cand(durationMs = 0L),
                alias = "Jay",
            ),
        )
    }

    @Test
    fun `guard one-sided unknown accepts exact segment of multi-artist candidate`() {
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(title = "你，好不好", artist = "周兴哲/张三", durationMs = 300_000L),
                c = cand(title = "你，好不好", artist = "张三 / Eric周兴哲", durationMs = 0L),
                alias = "Eric周兴哲",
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
    fun `stage name alias matching the candidate artist exactly reaches full score`() {
        val t = track(artist = "周杰伦")
        val c = cand(artist = "Jay Chou")

        val withoutAlias = CandidateMatcher.score(t, c)
        val withAlias = CandidateMatcher.score(t, c, viaAlias = "Jay Chou")

        assertEquals(0.75, withoutAlias, 1e-9)
        // v1.20.5：候选歌手归一化后与别名相等 → 歌手项 1.0（不再封顶 0.95）。
        assertEquals(1.0, withAlias, 1e-9)
    }

    /**
     * v1.20.5：候选歌手原样就是别名（`F.I.R.飞儿乐团`）→ 1.000，
     * 与普通精确匹配同分；同分后由源顺序决定，不再被 0.9875 压到第二轮。
     */
    @Test
    fun `alias spelling candidate scores full marks like exact artist`() {
        val t = track(title = "我们的爱", artist = "飞儿乐团", durationMs = 287_000L)
        val c = cand(
            title = "我们的爱",
            artist = "F.I.R.飞儿乐团",
            durationMs = 287_000L,
        )
        // 不经护栏时歌手项只有包含关系 0.91 → 0.9775
        assertEquals(0.55 + 0.25 * 0.91 + 0.20, CandidateMatcher.score(t, c), 1e-9)
        // 过护栏且候选歌手==别名 → 1.000
        assertEquals(
            1.0,
            CandidateMatcher.score(t, c, viaAlias = "F.I.R.飞儿乐团"),
            1e-9,
        )
    }

    /**
     * v1.20.5：只是包含关系的别名（别名相似度 < 0.95）仍由 0.95 兜底，
     * 不能因为过了护栏就一律给满分。
     */
    @Test
    fun `containment-only alias keeps the 095 floor`() {
        val t = track(artist = "周杰伦")
        val c = cand(artist = "Jay Chou Fan Club", durationMs = 269_000L)
        // guard：别名 "Jay" 是候选歌手子串；别名相似度 0.85+0.15*(3/17) ≈ 0.876 < 0.95
        assertEquals(0.55 + 0.25 * 0.95 + 0.20, CandidateMatcher.score(t, c, viaAlias = "Jay"), 1e-9)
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
        // v1.20.5：候选歌手 == 别名 → 歌手项 1.0 → 0.6875 + 0.3125 = 1.0。
        assertEquals(0.6875 + 0.3125 * 1.0, withAlias, 1e-9)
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
    // ---------------- 多艺人：护栏允许任一段匹配别名 ----------------

    @Test
    fun `guard accepts multi artist candidate whose segment matches alias`() {
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(title = "你，好不好", artist = "周兴哲/张三", durationMs = 300_000L),
                c = cand(title = "你，好不好", artist = "Eric周兴哲 / 张三", durationMs = 300_000L),
                alias = "Eric周兴哲",
            ),
        )
        assertTrue(
            CandidateMatcher.aliasGuardMatches(
                track = track(title = "你，好不好", artist = "周兴哲/张三", durationMs = 300_000L),
                c = cand(title = "你，好不好", artist = "张三 / Eric周兴哲", durationMs = 300_000L),
                alias = "Eric周兴哲",
            ),
        )
        assertFalse(
            CandidateMatcher.aliasGuardMatches(
                track = track(title = "你，好不好", artist = "周兴哲/张三", durationMs = 300_000L),
                c = cand(title = "你，好不好", artist = "张三 / 李四", durationMs = 300_000L),
                alias = "Eric周兴哲",
            ),
        )
    }

    // ---------------- v1.20.5：同分 tie-break 用 |Δ时长| ----------------

    @Test
    fun `rank prefers closer duration when scores tie`() {
        val t = track(durationMs = 287_000L)
        val exact = cand(id = "exact", durationMs = 287_000L)
        val plusTwo = cand(id = "plus2", durationMs = 289_000L)
        val ranked = CandidateMatcher.rankByScoreAndDuration(
            t,
            listOf(plusTwo to 0.9875, exact to 0.9875),
        )
        assertEquals(listOf("exact", "plus2"), ranked.map { it.first.id })
    }

    @Test
    fun `rank keeps score priority over duration closeness`() {
        val t = track(durationMs = 287_000L)
        val worseScoreExact = cand(id = "exact", durationMs = 287_000L)
        val betterScoreFar = cand(id = "far", durationMs = 289_000L)
        val ranked = CandidateMatcher.rankByScoreAndDuration(
            t,
            listOf(worseScoreExact to 0.990, betterScoreFar to 1.000),
        )
        assertEquals(listOf("far", "exact"), ranked.map { it.first.id })
    }

    @Test
    fun `rank puts unknown duration after known on equal score`() {
        val t = track(durationMs = 287_000L)
        val unknown = cand(id = "unknown", durationMs = 0L)
        val offTwo = cand(id = "off2", durationMs = 289_000L)
        val ranked = CandidateMatcher.rankByScoreAndDuration(
            t,
            listOf(unknown to 0.9, offTwo to 0.9),
        )
        assertEquals(listOf("off2", "unknown"), ranked.map { it.first.id })
    }

    @Test
    fun `rank is stable when score and duration both tie`() {
        val t = track(durationMs = 287_000L)
        val first = cand(id = "first", durationMs = 289_000L)
        val second = cand(id = "second", durationMs = 285_000L)
        val ranked = CandidateMatcher.rankByScoreAndDuration(
            t,
            listOf(first to 0.9, second to 0.9),
        )
        // 两者 |Δ|=2s 相同 → 保持传入顺序
        assertEquals(listOf("first", "second"), ranked.map { it.first.id })
    }

    // ---------------- v1.20.5：scoreParts（调试页拆解） ----------------

    @Test
    fun `scoreParts total matches score and exposes components`() {
        val t = track(title = "我们的爱", artist = "飞儿乐团", durationMs = 287_000L)
        val c = cand(title = "我们的爱", artist = "F.I.R.飞儿乐团", durationMs = 287_000L)
        val parts = CandidateMatcher.scoreParts(t, c, viaAlias = "F.I.R.飞儿乐团")
        assertEquals(CandidateMatcher.score(t, c, viaAlias = "F.I.R.飞儿乐团"), parts.total, 1e-12)
        assertEquals(1.0, parts.titleSim, 1e-9)
        assertEquals(1.0, parts.artistSim, 1e-9)
        assertEquals(1.0, parts.durationSim, 1e-9)
        assertTrue(parts.durationKnown)
        assertTrue(parts.aliasAccepted)
    }

    @Test
    fun `scoreParts renormalized weights when duration unknown`() {
        val t = track(artist = "周杰伦", durationMs = 0L)
        val c = cand(artist = "Jay Chou", durationMs = 0L)
        val parts = CandidateMatcher.scoreParts(t, c, viaAlias = "Jay Chou")
        assertEquals(CandidateMatcher.score(t, c, viaAlias = "Jay Chou"), parts.total, 1e-12)
        assertFalse(parts.durationKnown)
        assertEquals(0.5, parts.durationSim, 1e-9)
        // 0.6875×1 + 0.3125×1 = 1.0
        assertEquals(1.0, parts.total, 1e-9)
    }

}
