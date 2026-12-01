/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import org.eu.dinghongyu.autolyrics.lyric.RawFormat
import org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
import org.eu.dinghongyu.autolyrics.lyric.parser.YrcParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件结构化歌词 → 现有解析器之间的转换测试。
 *
 * ## 为什么值得单独测
 *
 * 这一层是整条插件链路里唯一「纯数据变换」的环节，也最容易错：
 * 时间单位（毫秒还是秒）、YRC 里字的 `t` 是时长不是起点、
 * 字之间的停顿会不会被累加吃掉 —— 任何一个错了，表现都是
 * 「歌词能显示但逐字染色整体偏移」，而这种偏差肉眼很难定位。
 *
 * 所以这里不只比对文本，还**真的过一遍 YrcParser**，
 * 用往返结果验证绝对时间没有被破坏。
 */
class PluginLyricCodecTest {

    @Test
    fun wordLevelSurvivesRoundTripThroughYrcParser() {
        val payload = JSONObject(
            """
            {
              "type": "structured",
              "original": [[1500, 3000, [[1500, 1800, "我"], [1800, 2200, "爱"], [2200, 3000, "你"]]]],
              "translated": [[1500, 3000, "I love you"]]
            }
            """.trimIndent(),
        )

        val raw = PluginLyricCodec.toRawLyric(payload)
        assertEquals(RawFormat.YRC, raw.format)

        val lyric = YrcParser.parse(raw.main, raw.translation, "test")
        assertEquals(1, lyric.lines.size)
        val line = lyric.lines[0]
        assertEquals(1500L, line.timeMs)
        assertEquals("我爱你", line.text)
        assertEquals(listOf(1500L, 1800L, 2200L), line.words.map { it.startMs })
        assertEquals("I love you", line.translation)
        assertTrue(lyric.wordLevel)
    }

    @Test
    fun gapsBetweenWordsDoNotShiftLaterWords() {
        // 两个字之间有 200ms 停顿。若按「结束-起始」写时长，
        // 解析器累加时会把这段停顿丢掉，导致后面的字越来越早。
        val payload = JSONObject(
            """{"original": [[1000, 1600, [[1000, 1200, "前"], [1400, 1600, "后"]]]]}""",
        )

        val raw = PluginLyricCodec.toRawLyric(payload)
        val lyric = YrcParser.parse(raw.main, null, "test")
        val line = lyric.lines[0]

        assertEquals(listOf(1000L, 1400L), line.words.map { it.startMs })
    }

    @Test
    fun wholeLinePayloadBecomesPlainLrc() {
        val payload = JSONObject("""{"original": [[61000, 63000, "第二行"]]}""")

        val raw = PluginLyricCodec.toRawLyric(payload)
        assertEquals(RawFormat.LRC, raw.format)
        assertTrue("时间戳格式应为 [mm:ss.xx]，实际：${raw.main}", raw.main.contains("[01:01.00]第二行"))

        val lyric = LyricParser.parse(raw.main, null, "test")
        assertEquals(61000L, lyric.lines[0].timeMs)
        assertEquals("第二行", lyric.lines[0].text)
    }

    @Test
    fun mixedLinesPromoteToWordLevel() {
        // 一行有逐字、一行没有：整体走 YRC，没有逐字的那行当一个字处理，
        // 内容不能丢。
        val payload = JSONObject(
            """
            {
              "original": [
                [0, 1000, [[0, 400, "甲"], [400, 1000, "乙"]]],
                [2000, 3000, "整行"]
              ]
            }
            """.trimIndent(),
        )

        val raw = PluginLyricCodec.toRawLyric(payload)
        assertEquals(RawFormat.YRC, raw.format)

        val lyric = YrcParser.parse(raw.main, null, "test")
        assertEquals(2, lyric.lines.size)
        assertEquals("甲乙", lyric.lines[0].text)
        assertEquals("整行", lyric.lines[1].text)
        assertEquals(2000L, lyric.lines[1].timeMs)
    }

    @Test
    fun quotesAndBackslashesSurviveYrcEscaping() {
        // 走逐字分支，才会经过 YRC 的 JSON 转义；引号或反斜杠没转义
        // 会让整行 JSON 解析失败，那一行歌词直接消失。
        val payload = JSONObject(
            """{"original": [[0, 1000, [[0, 1000, "他说\"好\" \\ 完"]]]]}""",
        )

        val raw = PluginLyricCodec.toRawLyric(payload)
        assertEquals(RawFormat.YRC, raw.format)

        val lyric = YrcParser.parse(raw.main, null, "test")
        assertEquals("他说\"好\" \\ 完", lyric.lines[0].text)
    }

    @Test
    fun emptyOriginalYieldsBlankText() {
        val raw = PluginLyricCodec.toRawLyric(JSONObject("""{"type":"structured"}"""))
        assertEquals("", raw.main)
    }
}
