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
import org.eu.dinghongyu.autolyrics.data.LyricLine
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0-1 回归测试：无时间轴纯文本不得冒充有效命中。
 *
 * ## 缺陷复现条件（修复前）
 *
 * 1. 某个源返回一份**没有任何时间戳**的歌词（纯文本）
 * 2. `LyricParser.parse` 在没有时间戳时把内容塞进 `Lyric.plainText`
 * 3. `LyricRepository.isPlaceholder` 原本第一行是
 *    `if (!lyric.plainText.isNullOrBlank()) return false`
 *    ——「有纯文本 ⇒ 不是占位 ⇒ 算命中」
 * 4. 于是这个纯文本结果被**立刻返回**，不再尝试后面的源
 * 5. 并被写进**普通正缓存（30 天）**，用户重取也命中缓存
 *
 * 用户可见症状：歌词不滚动、永远停在同一屏，且换不到别的源。
 *
 * ## 修复后的预期
 *
 * - 纯文本**不阻断**后续源，selector 继续找有时间轴的结果
 * - 只有全部候选都无时间轴时，才把纯文本作为**降级**返回
 * - 纯文本结果不被当作"正常命中"
 *
 * ## 这些测试保护什么
 *
 * 它们直接调用 [LyricResultSelector]，用可脚本化的假源构造各种组合，
 * 断言"是否继续找"与"最终返回什么"。不依赖网络、不依赖 Android。
 */
class PlainTextFallbackTest {

    // ---------------- 测试替身 ----------------

    /**
     * 假源：按候选 id 返回预设的 [RawLyric]。
     *
     * `raws` 里的值可以是：
     *  - 有时间的 LRC → 解析出 lines
     *  - 无时间的纯文本 → 解析出 plainText
     */
    private class FakeSource(
        override val id: String,
        override val displayName: String = id,
        private val raws: Map<String, RawLyric> = emptyMap(),
    ) : LyricSource {
        val fetched = mutableListOf<String>()

        override suspend fun search(track: TrackInfo): SearchOutcome = SearchOutcome.empty()

        override suspend fun fetch(candidate: Candidate): FetchOutcome {
            fetched += candidate.id
            return FetchOutcome(lyric = raws[candidate.id], failed = false)
        }
    }

    private fun cand(id: String) = Candidate(
        sourceId = "s", id = id, title = "歌$id", artist = "a", durationMs = 240_000,
    )

    private fun pool(source: LyricSource, vararg ids: String) =
        SourcePool(source, ids.map { cand(it) to 1.0 })

    /** 有时间轴、行数足够的正常歌词（逐字：1.00 档即可命中，见 v1.20.10 逐行扣分）。 */
    private fun timelineRaw(): RawLyric = RawLyric(
        format = RawFormat.KRC,
        main = buildString {
            appendLine("[1000,3000]<0,1000,0>第一行歌词")
            appendLine("[5000,3000]<0,1000,0>第二行歌词")
            appendLine("[9000,3000]<0,1000,0>第三行歌词")
        },
        translation = null,
    )

    /** 完全无时间戳的纯文本。 */
    private fun plainRaw(): RawLyric = RawLyric(
        format = RawFormat.LRC,
        main = "这是没有时间轴的纯文本第一行\n这是第二行\n这是第三行",
        translation = null,
    )

    private fun selector() = LyricResultSelector(isPlaceholder = { lyric ->
        // 与生产代码一致的占位判定（不依赖 LyricRepository 的私有实现）
        if (!lyric.plainText.isNullOrBlank()) return@LyricResultSelector true
        if (lyric.lines.isEmpty()) return@LyricResultSelector true
        if (lyric.lines.size < 2) {
            val t = lyric.lines.first().text
            return@LyricResultSelector t.contains("暂无歌词") || t.contains("纯音乐")
        }
        false
    })

    // ---------------- 核心：纯文本不得阻断后续源 ----------------

    /**
     * ⭐ 这是 P0-1 的核心回归测试。
     *
     * 场景：源 A 只给纯文本，源 B 有正常时间轴歌词。
     * 期望：**必须**拿到源 B 的时间轴歌词，而不是源 A 的纯文本。
     *
     * 修复前这里会返回源 A 的纯文本（因为 plainText 非空 ⇒ 判为命中）。
     */
    @Test
    fun `plain text from earlier source does not block later timeline source`() = runBlocking {
        val plainSource = FakeSource("plain", raws = mapOf("p1" to plainRaw()))
        val goodSource = FakeSource("good", raws = mapOf("g1" to timelineRaw()))

        val pools = listOf(
            pool(plainSource, "p1"),
            pool(goodSource, "g1"),
        )

        val result = selector().selectWithFallback(pools, 1.0, 1, mutableListOf<SourceAttempt>()) {}.hit

        assertNotNull("应拿到结果", result)
        assertEquals("应来自有间轴的源", "good", result!!.fromSourceId)
        assertNull(
            "返回的不能是纯文本",
            result.lyric?.plainText,
        )
        assertTrue(
            "应是有行的时间轴歌词",
            (result.lyric?.lines?.size ?: 0) >= 2,
        )
    }

    /**
     * 同一源内，纯文本候选之后还有时间轴候选时，应继续找后者。
     */
    @Test
    fun `plain text candidate does not block later timeline candidate in same source`() = runBlocking {
        val src = FakeSource(
            "s1",
            raws = mapOf(
                "c1" to plainRaw(),
                "c2" to timelineRaw(),
            ),
        )
        val pools = listOf(pool(src, "c1", "c2"))

        val result = selector().selectWithFallback(pools, 1.0, 1, mutableListOf<SourceAttempt>()) {}.hit

        assertNotNull("应拿到结果", result)
        assertNull("不能是纯文本", result!!.lyric?.plainText)
        assertEquals("应按顺序试两个候选", listOf("c1", "c2"), src.fetched)
    }

    // ---------------- 纯文本降级：全部无时间轴时才返回 ----------------

    /**
     * 所有源都只有纯文本时，仍应返回纯文本作为降级（不能什么都给用户看）。
     */
    @Test
    fun `plain text is returned as fallback when nothing else available`() = runBlocking {
        val src = FakeSource("s1", raws = mapOf("c1" to plainRaw()))
        val pools = listOf(pool(src, "c1"))

        // ⚠️ 这条测的是**降级语义**：没有时间轴时纯文本要作为 fallback 返回。
        // v1.19.79 起 `selectWithFallback` 把 hit 与 fallback **分开**返回
        // （旧 `select()` 混在一起，正是八轮短路的成因）。
        // 所以这里必须 `hit ?: fallback` —— 只取 hit 会永远是 null。
        val outcome = selector().selectWithFallback(pools, 1.0, 1, mutableListOf<SourceAttempt>()) {}
        val result = outcome.hit ?: outcome.fallback

        assertNotNull("无时间轴歌词时也应给出纯文本，而不是 null", result)
        assertNotNull("应带纯文本内容", result!!.lyric?.plainText)
        assertTrue("纯文本不应为空", result.lyric!!.plainText!!.isNotBlank())
    }

    /** 多个源都有纯文本时，取**第一个**（源顺序代表用户优先级）。 */
    @Test
    fun `first plain text fallback wins by source order`() = runBlocking {
        val first = FakeSource("first", raws = mapOf("a" to RawLyric(
            format = RawFormat.LRC, main = "第一个源的纯文本", translation = null,
        )))
        val second = FakeSource("second", raws = mapOf("b" to RawLyric(
            format = RawFormat.LRC, main = "第二个源的纯文本", translation = null,
        )))
        val pools = listOf(pool(first, "a"), pool(second, "b"))

        // 同样测降级语义 → 取 hit ?: fallback
        val outcome = selector().selectWithFallback(pools, 1.0, 1, mutableListOf<SourceAttempt>()) {}
        val result = outcome.hit ?: outcome.fallback

        assertEquals("应取第一个源的纯文本", "first", result?.fromSourceId)
    }

    // ---------------- 占位歌词（与纯文本不同） ----------------

    /**
     * 「暂无歌词」这类占位**不应**被当作纯文本降级返回。
     *
     * 区别：占位是"这首歌没有歌词"的标记，返回它毫无意义；
     * 纯文本是"有歌词但没时间轴"，返回它至少能看。
     */
    @Test
    fun `placeholder is not returned as fallback`() = runBlocking {
        val src = FakeSource("s1", raws = mapOf(
            "c1" to RawLyric(
                format = RawFormat.LRC,
                main = "[00:01.00]暂无歌词",
                translation = null,
            ),
        ))
        val pools = listOf(pool(src, "c1"))

        // 必须同时看 hit 与 fallback —— 只断言 hit 为 null 证明不了"没被当降级"
        //（hit 本来就该是 null，任何候选都不会进 hit 除非真的命中时间轴）
        val outcome = selector().selectWithFallback(pools, 1.0, 1, mutableListOf<SourceAttempt>()) {}

        assertNull("占位歌词不应作为命中返回", outcome.hit)
        assertNull("占位歌词也不应作为降级返回（返回它没有意义）", outcome.fallback)
    }

    /** 纯音乐占位同样不返回。 */
    @Test
    fun `instrumental placeholder is not returned`() = runBlocking {
        val src = FakeSource("s1", raws = mapOf(
            "c1" to RawLyric(
                format = RawFormat.LRC,
                main = "[00:01.00]纯音乐，请欣赏",
                translation = null,
            ),
        ))
        val pools = listOf(pool(src, "c1"))

        assertNull(
            "纯音乐占位不应返回",
            selector().selectWithFallback(pools, 1.0, 1, mutableListOf<SourceAttempt>()) {}.hit,
        )
    }

    // ---------------- 时间轴歌词的各种形态 ----------------

    /** 两行以上时间轴歌词必须被判为有效命中。 */
    @Test
    fun `two or more timeline lines counts as hit`() = runBlocking {
        val src = FakeSource("s1", raws = mapOf(
            "c1" to RawLyric(
                format = RawFormat.LRC,
                main = "[00:01.00]第一行\n[00:05.00]第二行",
                translation = null,
            ),
        ))
        // 逐行原分 1.00 扣 0.01 后为 0.99，在 0.97 档命中（v1.20.10）。
        val result = selector().selectWithFallback(listOf(pool(src, "c1")), 0.97, 1, mutableListOf<SourceAttempt>()) {}.hit

        assertNotNull("两行时间轴歌词应命中", result)
        assertEquals(2, result!!.lyric?.lines?.size)
        assertNull("不应是纯文本", result.lyric?.plainText)
    }

    /**
     * 单行**非占位标记**的时间轴歌词 → 视为有效命中。
     *
     * ## 这条测试最初写错了（记录下来）
     *
     * 我一开始断言它「行数不足应被拒」。实际跑下来是错的：
     * `isPlaceholder` 的 `lines.size < MIN_VALID_LINES` 分支里，
     * 只有文本含「暂无歌词 / 纯音乐 / instrumental」才判占位；
     * 普通一行文字（如只有副歌的短歌词）**是有效内容**，不该被丢。
     *
     * 这是**测试假设错**，不是产品缺陷 —— 产品行为合理：
     * 一行真实歌词总比什么都没有好。
     */
    @Test
    fun `single non-placeholder line counts as hit`() = runBlocking {
        val src = FakeSource("s1", raws = mapOf(
            "c1" to RawLyric(
                format = RawFormat.LRC,
                main = "[00:01.00]就一行普通文字",
                translation = null,
            ),
        ))
        // 逐行原分 1.00 扣 0.01 后为 0.99，在 0.97 档命中（v1.20.10）。
        val result = selector().selectWithFallback(listOf(pool(src, "c1")), 0.97, 1, mutableListOf<SourceAttempt>()) {}.hit

        assertNotNull("单行非占位文字是有效内容，应命中", result)
        assertEquals("应有一行", 1, result!!.lyric?.lines?.size)
    }

    /** 单行**是**占位标记时，仍应被拒（与上条对照）。 */
    @Test
    fun `single placeholder line is rejected`() = runBlocking {
        val src = FakeSource("s1", raws = mapOf(
            "c1" to RawLyric(
                format = RawFormat.LRC,
                main = "[00:01.00]暂无歌词",
                translation = null,
            ),
        ))
        assertNull(
            "单行但内容是占位标记，应被拒",
            selector().selectWithFallback(listOf(pool(src, "c1")), 1.0, 1, mutableListOf<SourceAttempt>()) {}.hit,
        )
    }

    /** 空歌词（null RawLyric）不应命中。 */
    @Test
    fun `null raw lyric does not hit`() = runBlocking {
        val src = FakeSource("s1", raws = emptyMap())
        assertNull(
            "源没给歌词时不应命中",
            selector().selectWithFallback(listOf(pool(src, "c1")), 1.0, 1, mutableListOf<SourceAttempt>()) {}.hit,
        )
    }

    /** 完全空的 LRC 内容（有格式但没内容）不应命中。 */
    @Test
    fun `empty lrc content does not hit`() = runBlocking {
        val src = FakeSource("s1", raws = mapOf(
            "c1" to RawLyric(format = RawFormat.LRC, main = "   \n\n  ", translation = null),
        ))
        assertNull(
            "空内容不应命中",
            selector().selectWithFallback(listOf(pool(src, "c1")), 1.0, 1, mutableListOf<SourceAttempt>()) {}.hit,
        )
    }
}