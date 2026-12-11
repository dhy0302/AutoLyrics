/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LRC 解析器回归测试（v1.19.55 建立）。
 *
 * ## 为什么这些测试必须存在
 *
 * 解析器是整条链路的**第一道关**：它错了，后面匹配、缓存、进度同步
 * 全部建立在错误数据上，而且症状往往表现为「歌词对不上」「某几句丢了」，
 * 极难从现象反推到正则。此前完全依赖人工比对真机输出，
 * 一次 CI 只能证明「编译通过」，证明不了「解析正确」。
 *
 * ## 覆盖范围
 *
 *  - 正常时间轴（含 ms 两位/三位、冒号分隔）
 *  - 一行多时间戳
 *  - `[offset:]` 全局偏移
 *  - 译文按时间就近合并（±300ms）
 *  - 异常输入：空串 / null / 纯垃圾 / 截断标签 / 无时间轴纯文本
 *  - 排序：乱序输入必须按时间升序输出
 */
class LyricParserTest {

    @Test
    fun `parses basic timestamps`() {
        val lyric = LyricParser.parse(
            """
            [00:12.34]第一句
            [00:15.00]第二句
            """.trimIndent(),
            sourceId = "test",
        )
        assertEquals(2, lyric.lines.size)
        assertEquals(12_340L, lyric.lines[0].timeMs)
        assertEquals("第一句", lyric.lines[0].text)
        assertEquals(15_000L, lyric.lines[1].timeMs)
        assertFalse(lyric.wordLevel)
    }

    @Test
    fun `parses three digit milliseconds and colon separator`() {
        // 现实中三种写法都有：.xx / .xxx / :xx
        val lyric = LyricParser.parse(
            """
            [00:01.5]a
            [00:02.123]b
            [00:03:45]c
            """.trimIndent()
        )
        assertEquals(3, lyric.lines.size)
        // .5 按 500ms 还是 5ms？解析器按「小数位数」决定量级，.5 视为 500ms
        assertEquals(1_500L, lyric.lines[0].timeMs)
        assertEquals(2_123L, lyric.lines[1].timeMs)
        assertEquals(3_450L, lyric.lines[2].timeMs)
    }

    @Test
    fun `one line with multiple timestamps produces multiple lines`() {
        val lyric = LyricParser.parse("[00:10.00][01:00.00]重复副歌")
        assertEquals(2, lyric.lines.size)
        assertEquals(10_000L, lyric.lines[0].timeMs)
        assertEquals(60_000L, lyric.lines[1].timeMs)
        assertEquals("重复副歌", lyric.lines[0].text)
        assertEquals("重复副歌", lyric.lines[1].text)
    }

    @Test
    fun `offset meta is captured`() {
        val lyric = LyricParser.parse(
            """
            [offset:-500]
            [00:10.00]测试
            """.trimIndent()
        )
        assertEquals(-500L, lyric.offsetMs)
        assertEquals(1, lyric.lines.size)
    }

    @Test
    fun `out of order input is sorted by time`() {
        val lyric = LyricParser.parse(
            """
            [00:30.00]第三
            [00:10.00]第一
            [00:20.00]第二
            """.trimIndent()
        )
        assertEquals(listOf(10_000L, 20_000L, 30_000L), lyric.lines.map { it.timeMs })
        assertEquals(listOf("第一", "第二", "第三"), lyric.lines.map { it.text })
    }

    @Test
    fun `translation merges by nearest time within tolerance`() {
        val lyric = LyricParser.parse(
            main = """
                [00:10.00]hello
                [00:20.00]world
            """.trimIndent(),
            translation = """
                [00:10.10]你好
                [00:20.20]世界
            """.trimIndent(),
        )
        assertTrue(lyric.hasTranslation)
        assertEquals("你好", lyric.lines[0].translation)
        assertEquals("世界", lyric.lines[1].translation)
    }

    @Test
    fun `translation beyond tolerance is not merged`() {
        val lyric = LyricParser.parse(
            main = "[00:10.00]hello",
            // 差 1000ms，超出 ±300ms 容差
            translation = "[00:11.00]你好",
        )
        assertNull(lyric.lines[0].translation)
        // 没有任何译文被合上时，hasTranslation 应为 false
        assertFalse(lyric.hasTranslation)
    }

    @Test
    fun `null and blank input returns empty lyric`() {
        assertTrue(LyricParser.parse(null).lines.isEmpty())
        assertTrue(LyricParser.parse("").lines.isEmpty())
        assertTrue(LyricParser.parse("   \n\n  ").lines.isEmpty())
    }

    @Test
    fun `garbage input does not crash and yields no timed lines`() {
        val lyric = LyricParser.parse("这不是歌词\n@@@@\n[xx:yy]坏标签")
        assertTrue(lyric.lines.isEmpty())
        // 无时间轴的纯文本应落到 plainText，供 UI 显示「歌词加载中/纯文本」场景
        assertNotNull(lyric.plainText)
    }

    @Test
    fun `truncated timestamp is ignored`() {
        val lyric = LyricParser.parse("[00:1")
        assertTrue(lyric.lines.isEmpty())
    }

    @Test
    fun `plain text without timestamps goes to plainText`() {
        val lyric = LyricParser.parse("第一行\n第二行\n第三行")
        assertTrue(lyric.lines.isEmpty())
        assertEquals("第一行\n第二行\n第三行", lyric.plainText)
    }

    @Test
    fun `enhanced word tags are stripped from text`() {
        // LRC 的增强逐字标签 <00:12.34> 本项目不解析，但必须从显示文本里剥掉，
        // 否则歌词里会露出尖括号标签
        val lyric = LyricParser.parse("[00:10.00]<00:10.00>你<00:10.50>好")
        assertEquals(1, lyric.lines.size)
        assertEquals("你好", lyric.lines[0].text)
    }

    @Test
    fun `empty line text is preserved as empty string`() {
        // 纯音乐段落常见「有时间戳无文字」的空行，它承担「清空上一句」的作用
        val lyric = LyricParser.parse(
            """
            [00:10.00]
            [00:20.00]有内容
            """.trimIndent()
        )
        assertEquals(2, lyric.lines.size)
        assertEquals("", lyric.lines[0].text)
    }

    @Test
    fun `source id is propagated`() {
        val lyric = LyricParser.parse("[00:10.00]x", sourceId = "netease")
        assertEquals("netease", lyric.sourceId)
    }
}