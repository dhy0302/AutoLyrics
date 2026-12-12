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
}