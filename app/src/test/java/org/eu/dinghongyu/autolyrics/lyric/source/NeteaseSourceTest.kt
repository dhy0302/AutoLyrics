/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric.source

import kotlinx.coroutines.runBlocking
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.lyric.Candidate
import org.eu.dinghongyu.autolyrics.lyric.RawFormat
import org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser
import org.eu.dinghongyu.autolyrics.lyric.parser.YrcParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * 网易云取词链路的回归测试。
 *
 * 之前「网易云取不到歌词」的根因：`yrc` 字段是**混排**——
 * 元信息行是 `{"t":..,"c":[{"tx":"作词"}]}`，正文行却是 QRC 风格
 * `[行起,时长](字起,字长,0)字`。旧实现把整份 `yrc` 交给 `YrcParser`，
 * 而它只认 `{` 开头的行，正文被整段丢掉，连带字文本也只读 `c` 不读 `tx`。
 */
class NeteaseSourceTest {

    /** 纯逻辑：YRC 的字文本在 `tx`，不是 `c`。 */
    @Test
    fun yrcReadsTxField() {
        val text = """{"t":0,"c":[{"t":100,"tx":"你"},{"t":200,"tx":"好"}]}"""
        val lyric = YrcParser.parse(text, null, "netease")
        assertEquals("应解析出一行", 1, lyric.lines.size)
        assertEquals("字文本要拼起来", "你好", lyric.lines[0].text)
        assertEquals("应有两个字", 2, lyric.lines[0].words.size)
        assertTrue("应为逐字", lyric.wordLevel)
    }

    /** 纯逻辑：QRC 风格正文行能被 QrcParser 解析（含圆括号标签）。 */
    @Test
    fun qrcParenTagsParse() {
        val text = "[43940,4170](43940,270,0)而(44210,280,0)你"
        val lyric = QrcParser.parse(text, null, "netease")
        assertEquals("应解析出一行", 1, lyric.lines.size)
        assertEquals("文本应为「而你」", "而你", lyric.lines[0].text)
        assertEquals("应为逐字", 2, lyric.lines[0].words.size)
    }

    /**
     * 端到端：取一首已知有逐字的歌（网易云 id 185811《夜曲》）。
     *
     * 固定 id 而不是走搜索 —— 搜索首条常是同名翻唱，断言会不稳。
     */
    @Test
    fun neteaseKnownSongReturnsWordLevel() = runBlocking {
        Assume.assumeTrue(
            "外部接口测试默认跳过（RUN_NETWORK_TESTS=1 开启）",
            System.getenv("RUN_NETWORK_TESTS") == "1",
        )
        val candidate = Candidate(
            sourceId = "netease",
            id = "185811",
            title = "夜曲",
            artist = "周杰伦",
            durationMs = 237_000,
        )
        val fetched = NeteaseSource.fetch(candidate)
        assertFalse("取词不应报失败", fetched.failed)
        val raw = fetched.lyric ?: throw AssertionError("取词返回空（接口或解析有问题）")
        assertTrue("歌词应非空", raw.main.isNotBlank())
        assertTrue(
            "应走 QRC 或 YRC 通道，实际格式 ${raw.format}",
            raw.format == RawFormat.QRC || raw.format == RawFormat.YRC,
        )

        val lyric = when (raw.format) {
            RawFormat.QRC -> QrcParser.parse(raw.main, raw.translation, "netease")
            RawFormat.YRC -> YrcParser.parse(raw.main, raw.translation, "netease")
            else -> org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
                .parse(raw.main, raw.translation, "netease")
        }
        assertTrue("应解析出歌词行", lyric.lines.isNotEmpty())
        assertTrue("应产出逐字", lyric.wordLevel)
    }

    /** 搜索链路仍可用：关键字能拿到候选。 */
    @Test
    fun neteaseSearchStillWorks() = runBlocking {
        Assume.assumeTrue(
            "外部接口测试默认跳过（RUN_NETWORK_TESTS=1 开启）",
            System.getenv("RUN_NETWORK_TESTS") == "1",
        )
        val result = NeteaseSource.search(TrackInfo(title = "夜曲", artist = "周杰伦"))
        assertFalse("搜索不应报失败", result.failed)
        assertTrue("应有候选", result.candidates.isNotEmpty())
    }
}
