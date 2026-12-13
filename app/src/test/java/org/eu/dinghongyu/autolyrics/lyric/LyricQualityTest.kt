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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 歌词质量判定（第十二轮任务六）。
 *
 * ## 为什么这组判据必须测
 *
 * 它们决定"结果要不要写进 30 天磁盘缓存"。判错的后果**不是一次性**的：
 *
 * - 把占位写进正缓存 → 这首歌连续 30 天显示「暂无歌词」
 * - 把网络失败当成"确实没有" → 写 3 天负缓存，期间不再重试
 * - 把纯文本降级写进正缓存 → 30 天内都无法逐字滚动
 *
 * 而这三种错误在界面上都表现为"歌词不对"，用户无法自行恢复
 *（不会想到去清缓存）。所以边界必须逐条钉死。
 */
class LyricQualityTest {

    private fun lyric(
        lines: List<String> = emptyList(),
        plainText: String? = null,
    ) = Lyric(
        lines = lines.mapIndexed { i, t -> LyricLine(timeMs = i * 1000L, text = t) },
        plainText = plainText,
    )

    // ---------------- isPlaceholder ----------------

    /** 空歌词（无行、无纯文本）= 占位。 */
    @Test
    fun emptyIsPlaceholder() {
        assertTrue("完全空 → 占位", LyricQuality.isPlaceholder(lyric()))
    }

    /**
     * ⭐ **有 plainText 就不是占位**，哪怕 `lines` 为空。
     *
     * 某些源把整首歌词塞进 plainText 而不给时间轴。
     * 若先判 `lines.isEmpty()` 就会把**有内容**的歌词当占位丢掉。
     */
    @Test
    fun plainTextIsNotEmptyPlaceholder() {
        val l = lyric(lines = emptyList(), plainText = "整首歌词的文字内容……")
        assertFalse(
            "有纯文本 = 有内容，不能判成占位（否则整首会被丢弃）",
            LyricQuality.isPlaceholder(l),
        )
    }

    /** 只有一行且是「暂无歌词」→ 占位。 */
    @Test
    fun singleLineNoLyricsMarkerIsPlaceholder() {
        assertTrue(
            LyricQuality.isPlaceholder(lyric(lines = listOf("暂无歌词"))),
        )
    }

    /** 「纯音乐，请欣赏」是占位。 */
    @Test
    fun instrumentalMarkerIsPlaceholder() {
        assertTrue(
            LyricQuality.isPlaceholder(lyric(lines = listOf("纯音乐，请欣赏"))),
        )
    }

    /**
     * ⭐ 英文 instrumental 必须**忽略大小写**识别。
     *
     * 这条是本次重构抓到的真实缺陷：
     * 原实现是 `txt.contains("instrumental")`（小写），
     * 而各源实际写法是 `Instrumental` / `INSTRUMENTAL` —— 一个都不命中，
     * 于是「纯音乐」类占位被当成真歌词缓存 30 天。
     *
     * 中文标记没有大小写概念，所以这个问题一直只影响英文。
     */
    @Test
    fun englishInstrumentalMarkerIsCaseInsensitive() {
        listOf(
            "Instrumental",
            "INSTRUMENTAL",
            "instrumental",
            "Instrumental Music",
            "  Instrumental  ",
        ).forEach { text ->
            assertTrue(
                "「$text」应判为占位（大小写不敏感）",
                LyricQuality.isPlaceholder(lyric(lines = listOf(text))),
            )
        }
    }

    /** 不含标记的英文单行不该被误判。 */
    @Test
    fun plainEnglishLineIsNotPlaceholder() {
        assertFalse(
            "「No Lyrics」不含 instrumental，不该判占位",
            LyricQuality.isPlaceholder(lyric(lines = listOf("No Lyrics"))),
        )
    }

    /** 单行但不是占位文案 → **不是**占位（可能真是一句歌词）。 */
    @Test
    fun singleRealLineIsNotPlaceholder() {
        assertFalse(
            "单行真歌词不该被判占位",
            LyricQuality.isPlaceholder(lyric(lines = listOf("雨下整夜"))),
        )
    }

    /** 多行 → 直接不是占位（不看内容，避免无谓字符串匹配）。 */
    @Test
    fun multipleLinesAreNotPlaceholder() {
        assertFalse(
            LyricQuality.isPlaceholder(lyric(lines = listOf("第一行", "第二行"))),
        )
    }

    /** 两行时哪怕第一行写着「暂无歌词」，也不判占位（行数够了）。 */
    @Test
    fun twoLinesWithMarkerIsNotPlaceholder() {
        assertFalse(
            "行数达到阈值就不再扫文案 —— 可能是真歌词里恰好含这个词",
            LyricQuality.isPlaceholder(lyric(lines = listOf("暂无歌词", "第二行"))),
        )
    }

    // ---------------- isPlainTextFallback ----------------

    /** 有文字但没时间轴 = 纯文本降级。 */
    @Test
    fun plainTextWithoutLinesIsFallback() {
        assertTrue(
            "有 plainText 且 lines 为空 → 纯文本降级",
            LyricQuality.isPlainTextFallback(lyric(plainText = "只有文字")),
        )
    }

    /** 有时间轴 → 不是降级。 */
    @Test
    fun linesAreNotFallback() {
        assertFalse(
            LyricQuality.isPlainTextFallback(lyric(lines = listOf("a", "b"))),
        )
    }

    /** 两者都空 → 不是降级（那是占位，属于另一类）。 */
    @Test
    fun emptyIsNotFallback() {
        assertFalse(
            "占位不是降级 —— 两者判据不能混",
            LyricQuality.isPlainTextFallback(lyric()),
        )
    }

    // ---------------- shouldCacheToTimelineSlot ----------------

    /**
     * ⭐⭐ **网络失败绝不能写缓存**。
     *
     * 失败不是"这首歌没有歌词"的证据。写进去会锁 3 天负缓存，
     * 用户在网络恢复后仍然拿不到歌词，而且不知道为什么。
     */
    @Test
    fun networkFailureMustNotCache() {
        assertFalse(
            "网络失败必须不写缓存（否则锁 3 天负缓存）",
            LyricQuality.shouldCacheToTimelineSlot(
                LyricResult(lyric = null, fromSourceId = null, networkFailed = true),
            ),
        )
    }

    /**
     * 结果为空但**不是**网络失败 → 允许写**负缓存**。
     *
     * "查过了、确实没有"是有效信息，值得记住以免反复请求。
     */
    @Test
    fun genuineNoResultCachesNegative() {
        assertTrue(
            "确实查过没有 → 写负缓存（这是有效信息）",
            LyricQuality.shouldCacheToTimelineSlot(
                LyricResult(lyric = null, fromSourceId = null, networkFailed = false),
            ),
        )
    }

    /**
     * ⭐ **纯文本降级不能进正缓存**。
     *
     * 否则这首歌 30 天内都无法逐字滚动 —— 用户看到的只是"不滚动了"，
     * 不会想到是缓存问题。
     */
    @Test
    fun plainTextFallbackMustNotCache() {
        val r = LyricResult(
            lyric = lyric(plainText = "只有文字没有时间轴"),
            fromSourceId = "qq",
            networkFailed = false,
        )
        assertFalse(
            "纯文本降级必须不进正缓存（会锁 30 天不能滚）",
            LyricQuality.shouldCacheToTimelineSlot(r),
        )
    }

    /** 正常时间轴歌词 → 允许进正缓存。 */
    @Test
    fun normalLyricCaches() {
        val r = LyricResult(
            lyric = lyric(lines = listOf("第一行", "第二行")),
            fromSourceId = "qq",
            networkFailed = false,
        )
        assertTrue(
            "正常歌词应可缓存",
            LyricQuality.shouldCacheToTimelineSlot(r),
        )
    }

    /**
     * 网络失败时，**即使拿到了歌词也不能缓存**。
     *
     * 这条覆盖"部分成功"：某源返回了内容但标记了 networkFailed
     *（例如 QRC 通道失败、明文通道成功但整体标记失败）。
     * 那种结果不该被当成可靠结果记住。
     */
    @Test
    fun networkFailureOverridesContent() {
        val r = LyricResult(
            lyric = lyric(lines = listOf("a", "b")),
            fromSourceId = "qq",
            networkFailed = true,
        )
        assertFalse(
            "networkFailed 优先于内容 —— 不可靠的结果不该记 30 天",
            LyricQuality.shouldCacheToTimelineSlot(r),
        )
    }
}