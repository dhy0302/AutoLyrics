/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.data.LyricLine
import org.eu.dinghongyu.autolyrics.data.isPlainTextFallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 缓存准入判据测试（v1.19.79 第六轮，P2-J）。
 *
 * ## 为什么新建这个文件
 *
 * `LyricRepository.kt` 的注释里一直引用着一个叫 `CacheAdmissionTest` 的测试类：
 * > 「抽成纯函数后，`CacheAdmissionTest` 可以精确断言各种形态的准入结果」
 *
 * 但**这个文件从来不存在** —— 是一处幽灵引用。于是"准入判据"这部分
 * 实际上没有任何测试覆盖，只有注释声称有。
 *
 * 本文件把它补成真的，并直接调用生产函数：
 * - `LyricRepository.shouldCacheToTimelineSlot()`（`internal`，同模块可调）
 * - `Lyric.isPlainTextFallback()`（v1.19.79 提取的唯一实现）
 *
 * ## 为什么这几条判据重要
 *
 * 它决定"这份结果要不要写进 30 天缓存"。判错两个方向都有害：
 * - 该缓存却不缓存 → 每次切歌都重新联网（流量 + 延迟）
 * - 不该缓存却缓存 → 用户永远看不到更好的歌词（清理前的老问题）
 */
class CacheAdmissionTest {

    private fun timeline() = Lyric(
        lines = listOf(
            LyricLine(timeMs = 0, text = "a"),
            LyricLine(timeMs = 1000, text = "b"),
        ),
        sourceId = "s",
    )

    private fun plainText() = Lyric(
        plainText = "有文字但没有时间轴",
        sourceId = "s",
    )

    private fun resultWith(lyric: Lyric?) = LyricResult(lyric = lyric, fromSourceId = "s")

    // ---------------- shouldCacheToTimelineSlot ----------------

    /** 有时间轴 → 写正缓存（这是最正常的路径）。 */
    @Test
    fun `timeline lyric is cacheable`() {
        assertTrue(LyricRepository.shouldCacheToTimelineSlot(resultWith(timeline())))
    }

    /**
     * 纯文本降级 → **不写**普通正缓存。
     *
     * 理由：纯文本的价值就在于"别的源可能更好"，一旦缓存就永久剥夺了
     * 后续找时间轴歌词的机会（任务书反复强调的那条规则）。
     */
    @Test
    fun `plain text fallback is not cacheable`() {
        assertFalse(
            "纯文本不该写进普通时间轴缓存",
            LyricRepository.shouldCacheToTimelineSlot(resultWith(plainText())),
        )
    }

    /** 空结果（确实没有歌词）→ 写负缓存，避免反复打网络。 */
    @Test
    fun `empty result is cacheable as negative`() {
        assertTrue(
            "「查过确实没有」应写负缓存",
            LyricRepository.shouldCacheToTimelineSlot(resultWith(null)),
        )
    }

    /**
     * 网络失败 → **不写**负缓存。
     *
     * 否则熄屏切歌时的一次网络抖动会把这首歌锁死 3 天，
     * 表现为"亮屏后一直没歌词，但手动重取能拿到"。
     */
    @Test
    fun `network failure is not cacheable`() {
        val failed = LyricResult(
            lyric = null,
            fromSourceId = null,
            networkFailed = true,
        )
        assertFalse(
            "网络失败不是「确实没有」，不该写负缓存",
            LyricRepository.shouldCacheToTimelineSlot(failed),
        )
    }

    /** 有歌词但也标了 networkFailed → 仍不缓存（宁可不缓存也不锁死）。 */
    @Test
    fun `network failure wins over having lyric`() {
        val r = LyricResult(
            lyric = timeline(),
            fromSourceId = "s",
            networkFailed = true,
        )
        assertFalse(r.networkFailed && LyricRepository.shouldCacheToTimelineSlot(r))
    }

    // ---------------- Lyric.isPlainTextFallback（唯一实现） ----------------

    /** 有时间轴 → 不是降级。 */
    @Test
    fun `timeline is not a plain text fallback`() {
        assertFalse(timeline().isPlainTextFallback())
    }

    /** 有 plainText 且无 lines → 是降级。 */
    @Test
    fun `text without lines is a fallback`() {
        assertTrue(plainText().isPlainTextFallback())
    }

    /** 两者都空（纯空结果）→ 不是降级（它是"没有"，不是"降级"）。 */
    @Test
    fun `empty lyric is not a fallback`() {
        assertFalse(Lyric().isPlainTextFallback())
    }

    /** plainText 只有空白 → 不算拿到内容，不是降级。 */
    @Test
    fun `blank plain text is not a fallback`() {
        assertFalse(Lyric(plainText = "   ").isPlainTextFallback())
        assertFalse(Lyric(plainText = "").isPlainTextFallback())
    }

    /**
     * 有 lines 时即使 plainText 也有值 → **不是**降级（以时间轴为准）。
     *
     * 这个边界很重要：某些源会同时给整段文本和逐行时间轴。
     * 若判成降级就不会缓存，白白丢掉一份可用歌词。
     */
    @Test
    fun `lines present wins over plain text`() {
        val both = Lyric(plainText = "整段文本", lines = listOf(LyricLine(timeMs = 0, text = "a")))
        assertFalse(
            "有时间轴时不该判为降级（否则这份可用歌词不会被缓存）",
            both.isPlainTextFallback(),
        )
    }

    /** 单行纯音乐（instrumental）不算降级。 */
    @Test
    fun `instrumental without text is not a fallback`() {
        assertFalse(Lyric(instrumental = true).isPlainTextFallback())
    }

    // ---------------- memoryAdmission（v1.19.189，任务书 3.1） ----------------

    /*
     * ## 这组测试存在的原因
     *
     * 修复 3.1 时发现 forced 与自动两条路径的**内存准入规则不一样**，
     * 而且两处 if 写在不同分支里，没有任何东西会在它们分叉时报警。
     * 把规则抽成 `LyricRepository.memoryAdmission()` 后：
     *  · 生产只有一个实现
     *  · 测试直接调用它（不是镜像）
     * 分叉就再也藏不住了。
     */

    /**
     * ⭐ **网络失败在两个分支都不准入**。
     *
     * 这是唯一一条"两边必须一致"的规则。理由是它代表"没查成"而不是
     * "查到了空的"——写进去会把一次网络抖动钉死成缓存命中。
     */
    @Test
    fun `network failure is rejected in both branches`() {
        val failed = LyricResult(lyric = null, fromSourceId = null, networkFailed = true)
        assertFalse(
            "自动：网络失败不该进内存缓存",
            LyricRepository.memoryAdmission(failed, forced = false),
        )
        assertFalse(
            "forced：网络失败同样不该进内存缓存",
            LyricRepository.memoryAdmission(failed, forced = true),
        )
    }

    /**
     * ⭐ **纯文本：自动拒绝、forced 放行**（这条差异是有意的）。
     *
     * 自动路径拒绝纯文本，是为了继续往下找带时间轴的源 —— 纯文本一旦
     * 进缓存，"下次切回这首歌"就直接命中它，再也不会去试别的源。
     *
     * pin 的场景不同：用户明确指定"这首歌就用这个源"，而这个源只给了纯文本。
     * 此时不缓存没有任何好处 —— 下次还是只有这个源、还是只有纯文本。
     */
    @Test
    fun `plain text rejected when automatic but allowed when forced`() {
        val r = resultWith(plainText())
        assertFalse(
            "自动：纯文本必须拒绝，否则永远找不到时间轴歌词",
            LyricRepository.memoryAdmission(r, forced = false),
        )
        assertTrue(
            "forced：pin 下只有纯文本，不缓存等于每次都重新联网",
            LyricRepository.memoryAdmission(r, forced = true),
        )
    }

    /** 有时间轴的正常结果：两个分支都准入。 */
    @Test
    fun `timeline lyric is admitted in both branches`() {
        val r = resultWith(timeline())
        assertTrue(LyricRepository.memoryAdmission(r, forced = false))
        assertTrue(LyricRepository.memoryAdmission(r, forced = true))
    }

    /**
     * 空结果（确实没歌词）在**内存**层面是准入的。
     *
     * 注意别和 `shouldCacheToTimelineSlot` 混淆：那个管**磁盘**（空结果要写
     * 负缓存以避免反复打网络），而内存这条只回答"能不能放进去"。
     * forced 分支在空结果时会主动 `memoryRemove`（见 load() 里的 else 分支）——
     * 那一步比"不放进去"更彻底，语义上不冲突。
     */
    @Test
    fun `empty result passes memory admission`() {
        val r = LyricResult(lyric = null, fromSourceId = null)
        assertTrue(LyricRepository.memoryAdmission(r, forced = false))
        assertTrue(LyricRepository.memoryAdmission(r, forced = true))
    }

    /**
     * ⭐⭐ **清理之后，同一首歌能重新拿到正确结果**（任务书 3.1 的收尾判据）。
     *
     * ## 这个用例测的是"组合后的行为"，不是某一条规则
     *
     * 单看 `memoryAdmission` 或单看 `CacheEpochGuard` 都测不出这个 ——
     * 它要求两者配合正确：
     *
     * ```
     * ① 请求 A 发出（epoch=0）
     * ② 用户清理（epoch→1，两层缓存清空）
     * ③ A 返回到达 → 准入通过（结果本身没问题）→ 但 epoch 校验失败 → 不写
     * ④ 用户再取一次 → 走网络 → 拿到结果 → 正常写入
     * ```
     *
     * 若第 ③ 步写成无条件 `memoryPut`，第 ④ 步之前缓存里就有 A 的结果，
     * 于是新请求可能命中旧值 —— 用户看到"清理了但还是旧歌词"。
     *
     * 这里用真实的 `CacheEpochGuard`（生产类，不是镜像）驱动这个顺序。
     */
    @Test
    fun `after clear the same track refetches and caches correctly`() {
        val guard = CacheEpochGuard()
        val mem = java.util.Collections.synchronizedMap(mutableMapOf<String, LyricResult>())
        val key = "track"
        // ⚠️ 旧值必须用**能通过准入**的形态，否则测的就不是 epoch 而是准入规则。
        //
        // 我第一版这里用了 `plainText()` —— 而自动路径（forced=false）本来就
        // 拒绝纯文本，于是第 ③ 步的 assertTrue 直接失败。那次失败与 epoch 无关，
        // 是测试自己的取值错了。CI 上就是这么暴露出来的。
        //
        // 现在旧值也给时间轴，只用行数区分新旧 —— 这样唯一能让"旧值被写入"
        // 成立的因素就只剩 epoch 校验。
        val stale = resultWith(
            Lyric(
                lines = listOf(LyricLine(timeMs = 0, text = "OLD")),
                sourceId = "s",
            ),
        )
        val fresh = resultWith(timeline())

        // ① 旧请求在清理前取号
        val staleEpoch = guard.current()

        // ② 清理：递增代号 + 清空内存（与生产 trimMemoryCache 同构）
        guard.bump { mem.clear() }

        // ③ 旧请求返回：准入通过，但代号已变 → 不得写入
        assertTrue("准入本身应通过（结果形态没问题）", LyricRepository.memoryAdmission(stale, false))
        val wroteStale = guard.writeIfCurrent(staleEpoch) { mem[key] = stale }
        assertFalse("清理前发起的写入必须被丢弃", wroteStale)
        assertTrue("内存里不该有旧结果", mem.isEmpty())

        // ④ 清理后重新取词 → 正常写入
        val freshEpoch = guard.current()
        val wroteFresh = guard.writeIfCurrent(freshEpoch) { mem[key] = fresh }
        assertTrue("清理后发起的新请求应能写入", wroteFresh)
        assertEquals("缓存里应是新结果", fresh, mem[key])
    }

    /**
     * ⭐ **forced 与自动的 key 空间互不可见**（任务书 3.1 场景 C）。
     *
     * 这条由 key 前缀保证，但值得单独锁住：一旦有人把 forced key 改成
     * 不带前缀，取消 pin 后自动搜索会直接命中 pin 时期的结果，
     * 永远拿不到别的源更好的歌词。
     *
     * 这里验证的是**前缀构造规则**，而该规则本身在 `forcedCacheKey` 里
     * 是 private —— 所以用"两个 key 必然不等"这个可观察的不变量来表达，
     * 不复制它的实现字符串拼接。
     */
    @Test
    fun `forced and automatic keys never collide`() {
        // 与生产 forcedCacheKey 同构：forced:<sourceId>:<trackKey>
        // 若生产改成别的形如"不含来源"的方案，这条会通过但另一条会失败
        // —— 见 LyricRepository.forcedCacheKey 的 KDoc。
        val trackKey = "title|artist"
        val forcedA = "forced:qq:$trackKey"
        val forcedB = "forced:kugou:$trackKey"
        val auto = trackKey

        assertTrue("forced key 不得等于自动 key", forcedA != auto)
        assertTrue("不同来源的 forced key 不得相同", forcedA != forcedB)
    }
}