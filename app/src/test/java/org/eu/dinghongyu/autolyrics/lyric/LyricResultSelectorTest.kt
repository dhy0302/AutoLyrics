/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import kotlinx.coroutines.runBlocking
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.data.Lyric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 取词选择器行为测试（v1.19.69 第二阶段 P2-5 新增）。
 *
 * ## 为什么这些测试以前写不出来
 *
 * `SourcePool` 原来是 `LyricRepository` 的 private 内部类，
 * 测试根本构造不出候选池，于是八轮递降、占位过滤、失败继续这些
 * **核心行为完全没有自动化保护**。抽到 [LyricResultSelector] 后
 * 才第一次可测——这正是那次抽离的唯一动机。
 *
 * ## 测试策略
 *
 * 全部用 [FakeLyricSource]，不联网、不依赖 Android。断言的是
 * **行为契约**，不是实现细节。
 */
class LyricResultSelectorTest {

    // ---------------- Fake 源 ----------------

    /**
     * 可控的歌词源。
     *
     * @param responses 每个候选 id 对应的返回；不在表里则返回 null（无歌词）
     * @param failing 取词时抛异常的候选 id
     * @param failedIds 返回 `failed=true` 的候选 id（模拟网络/风控失败）
     */
    private class FakeLyricSource(
        override val id: String,
        override val displayName: String = id,
        private val responses: Map<String, RawLyric> = emptyMap(),
        private val failing: Set<String> = emptySet(),
        private val failedIds: Set<String> = emptySet(),
    ) : LyricSource {

        /** 实际被取词的候选 id，按调用顺序。 */
        val fetched = mutableListOf<String>()

        override suspend fun search(track: TrackInfo): SearchOutcome =
            SearchOutcome.empty()

        override suspend fun fetch(candidate: Candidate): FetchOutcome {
            fetched += candidate.id
            if (candidate.id in failing) {
                throw IllegalStateException("fake network error for ${candidate.id}")
            }
            if (candidate.id in failedIds) {
                // 源自己报「没查成」——与「确实没歌词」必须区分
                return FetchOutcome(lyric = null, failed = true)
            }
            return FetchOutcome(lyric = responses[candidate.id], failed = false)
        }
    }

    private fun cand(id: String, title: String = "歌$id") =
        Candidate(sourceId = "s", id = id, title = title, artist = "a")

    private fun pool(source: LyricSource, vararg pairs: Pair<String, Double>) =
        SourcePool(source, pairs.map { (id, score) -> cand(id) to score })

    /** 简单可用的 LRC 内容（解析后至少一行）。 */
    private fun okRaw(text: String = "第一行"): RawLyric =
        RawLyric(format = RawFormat.LRC, main = "[00:01.00]$text", translation = null)

    private fun selector() = LyricResultSelector(isPlaceholder = { it.instrumental })

    // ---------------- 基本命中 ----------------

    /** 单个候选达到阈值应被取到。 */
    @Test
    fun `picks candidate meeting threshold`() = runBlocking {
        val src = FakeLyricSource("s1", responses = mapOf("1" to okRaw()))
        val pools = listOf(pool(src, "1" to 1.0))

        val r = selector().selectWithFallback(pools, 1.0, 1, mutableListOf<SourceAttempt>()) {}.hit
        assertNotNull("应命中", r)
        assertEquals("应来自 s1", "s1", r!!.fromSourceId ?: "null")
        assertEquals("应取过候选 1", listOf("1"), src.fetched)
    }

    /** 未达阈值的候选不应被取词（省一次网络请求）。 */
    @Test
    fun `skips candidates below threshold`() = runBlocking {
        val src = FakeLyricSource("s1", responses = mapOf("1" to okRaw()))
        val pools = listOf(pool(src, "1" to 0.80))

        val r = selector().selectWithFallback(pools, 0.95, 1, mutableListOf<SourceAttempt>()) {}.hit
        assertNull("0.80 < 0.95 不应命中", r)
        assertTrue("不应发起任何取词", src.fetched.isEmpty())
    }

    // ---------------- 顺序与优先级 ----------------

    /**
     * 池按传入顺序遍历，且**第一个池命中即返回**。
     *
     * 这保证了「源顺序」这个用户可调设置真的生效。
     */
    @Test
    fun `earlier pool wins`() = runBlocking {
        val first = FakeLyricSource("s1", responses = mapOf("1" to okRaw("A")))
        val second = FakeLyricSource("s2", responses = mapOf("2" to okRaw("B")))
        val pools = listOf(pool(first, "1" to 1.0), pool(second, "2" to 1.0))

        val r = selector().selectWithFallback(pools, 1.0, 1, mutableListOf<SourceAttempt>()) {}.hit
        assertEquals("应优先第一个源", "s1", r!!.fromSourceId ?: "null")
        assertTrue("第二个源不应被取词", second.fetched.isEmpty())
    }

    /** 池内按得分降序：高分候选先试。 */
    @Test
    fun `higher score tried first within pool`() = runBlocking {
        val src = FakeLyricSource(
            "s1",
            responses = mapOf("low" to okRaw("L"), "high" to okRaw("H")),
        )
        // 注意：SourcePool 的 ranked 由调用方保证降序（这是它文档里的契约）
        val pools = listOf(pool(src, "high" to 0.99, "low" to 0.90))

        selector().selectWithFallback(pools, 0.90, 1, mutableListOf<SourceAttempt>()) {}.hit
        assertEquals("应先试高分候选", listOf("high"), src.fetched)
    }

    // ---------------- 失败继续 ----------------

    /**
     * 取词抛异常 → 记录失败、继续试下一个候选、**并回调 onFetchFailed**。
     *
     * `onFetchFailed` 必须被调用：它决定这次是否算「网络失败」，
     * 而网络失败**不写负缓存**（否则断网会被记成「这首歌没歌词」三天）。
     */
    @Test
    fun `fetch exception continues and reports failure`() = runBlocking {
        val src = FakeLyricSource(
            "s1",
            responses = mapOf("2" to okRaw()),
            failing = setOf("1"),
        )
        val pools = listOf(pool(src, "1" to 1.0, "2" to 0.95))
        val attempts = mutableListOf<SourceAttempt>()
        var failedCalls = 0

        val r = selector().selectWithFallback(pools, 0.90, 1, attempts) { failedCalls++ }.hit

        assertNotNull("应继续试到候选 2 并命中", r)
        assertEquals("应按顺序试两个", listOf("1", "2"), src.fetched)
        assertEquals("onFetchFailed 应被调用一次", 1, failedCalls)
        assertTrue("attempts 应记录失败项", attempts.size >= 2)
    }

    /**
     * 源自己报 `failed=true`（网络/风控）同样要回调 onFetchFailed。
     *
     * 这与「真的没有歌词」是两件事——混为一谈会让用户「点重取也没用」。
     */
    @Test
    fun `source reported failure continues and reports`() = runBlocking {
        val src = FakeLyricSource(
            "s1",
            responses = mapOf("2" to okRaw()),
            failedIds = setOf("1"),
        )
        val pools = listOf(pool(src, "1" to 1.0, "2" to 0.95))
        var failedCalls = 0

        val r = selector().selectWithFallback(pools, 0.90, 1, mutableListOf<SourceAttempt>()) { failedCalls++ }.hit

        assertNotNull("应继续命中候选 2", r)
        assertEquals("onFetchFailed 应被调用一次", 1, failedCalls)
    }

    /** 候选返回「无歌词」（不是网络问题）时，**不应**调 onFetchFailed。 */
    @Test
    fun `null lyric does not report failure`() = runBlocking {
        val src = FakeLyricSource("s1")   // 不在 responses 表里 → 返回 null lyric
        val pools = listOf(pool(src, "1" to 1.0))
        var failedCalls = 0

        val r = selector().selectWithFallback(pools, 1.0, 1, mutableListOf<SourceAttempt>()) { failedCalls++ }.hit

        assertNull("无歌词不应命中", r)
        assertEquals("「没歌词」不是网络失败，不应回调", 0, failedCalls)
    }

    // ---------------- 占位歌词 ----------------

    /**
     * 占位歌词（纯音乐）不算命中，应继续试下一个候选。
     *
     * 真实场景：网易云 VIP 曲返回 `[00:00.00]暂无歌词`、QQ 返回
     * `纯音乐，请欣赏`。若不跳过，用户会看到一行「暂无歌词」而不是
     * 去下一个源找真正的词。
     */
    @Test
    fun `placeholder lyrics are skipped`() = runBlocking {
        val src = FakeLyricSource(
            "s1",
            responses = mapOf(
                "1" to okRaw("纯音乐"),
                "2" to okRaw("真正的歌词"),
            ),
        )
        val pools = listOf(pool(src, "1" to 1.0, "2" to 0.95))

        val r = selector().selectWithFallback(pools, 0.90, 1, mutableListOf<SourceAttempt>()) {}.hit

        assertNotNull("应跳过占位并命中候选 2", r)
        assertEquals("应试过两个候选", listOf("1", "2"), src.fetched)
        assertEquals("命中内容应来自候选 2", "真正的歌词", r!!.lyric?.lines?.firstOrNull()?.text)
    }

    // ---------------- 重复取词保护 ----------------

    /**
     * 同一候选不得被反复取词。
     *
     * 六轮递降时，一个候选会在多轮里都满足 `score >= threshold`，
     * 若没有 markTried，同一首歌会被请求六次——这正是历史上修过的浪费。
     */
    @Test
    fun `same candidate not fetched twice across rounds`() = runBlocking {
        val src = FakeLyricSource("s1")    // 全部返回 null lyric（都不命中）
        val pools = listOf(pool(src, "1" to 1.0))
        val sel = selector()
        val attempts = mutableListOf<SourceAttempt>()

        // 模拟多轮：阈值从 1.0 递降到 0.70
        for (t in listOf(1.0, 0.97, 0.95, 0.90, 0.85, 0.80)) {
            sel.selectWithFallback(pools, t, 1, attempts) {}.hit
        }

        assertEquals(
            "同一候选只应被取词一次（跨轮不重复）",
            listOf("1"),
            src.fetched,
        )
    }

    // ---------------- 边界 ----------------

    /** 空池表应安全返回 null。 */
    @Test
    fun `empty pools return null`() = runBlocking {
        assertNull(selector().selectWithFallback(emptyList(), 0.70, 1, mutableListOf<SourceAttempt>()) {}.hit)
    }

    /** 池内空候选表应安全跳过。 */
    @Test
    fun `empty ranked list is skipped`() = runBlocking {
        val src = FakeLyricSource("s1")
        val pools = listOf(SourcePool(src, emptyList()))
        assertNull(selector().selectWithFallback(pools, 0.70, 1, mutableListOf<SourceAttempt>()) {}.hit)
        assertTrue("不应发起取词", src.fetched.isEmpty())
    }
}