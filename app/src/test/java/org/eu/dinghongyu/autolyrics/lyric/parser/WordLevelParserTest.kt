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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 逐字歌词格式（KRC / YRC / QRC）解析测试（v1.19.55 建立）。
 *
 * ## 重点保护的两类回归
 *
 * 1. **空格段丢失**：KRC 把英文单词间的空格也当作一个逐字字段
 *    （`<176,176,0> `），若用 `isNotBlank()` 过滤会拼成 `BeautifulInWhite`。
 *    这是真实发生过的用户 bug（见 KrcParser.parseLine 的注释），必须锁死。
 * 2. **绝对/相对时间**：KRC 的词时间是**相对行首**，QRC 可能是绝对。
 *    搞反了会让逐字高亮整体偏移一整行的时间。
 */
class WordLevelParserTest {

    // ---------------- KRC ----------------

    @Test
    fun `krc parses line and word timings`() {
        // [行起,行长]<词相对起,词长,0>词 ...
        val raw = "[1000,2000]<0,500,0>你<500,500,0>好<1000,1000,0>世界"
        val lyric = KrcParser.parse(raw, sourceId = "kugou")

        assertEquals(1, lyric.lines.size)
        val line = lyric.lines[0]
        assertEquals(1000L, line.timeMs)
        assertEquals("你好世界", line.text)
        assertEquals(2000L, line.durationMs)
        assertTrue(line.isWordLevel)
        assertTrue(lyric.wordLevel)

        // 词时间必须是「行首 + 相对」，且间隔与 duration 正确
        assertEquals(3, line.words.size)
        assertEquals(1000L, line.words[0].startMs)
        assertEquals(500L, line.words[0].durationMs)
        assertEquals("你", line.words[0].text)
        assertEquals(1500L, line.words[1].startMs)
        assertEquals(2000L, line.words[2].startMs)
        assertEquals(1000L, line.words[2].durationMs)
        // endMs 是派生值，顺便验证语义
        assertEquals(3000L, line.words[2].endMs)
    }

    @Test
    fun `krc preserves space segments between english words`() {
        // 这是用户报告过的真实 bug：空格段被当空串丢掉 → BeautifulInWhite
        val raw = "[0,800]<0,176,0>Beautiful<176,176,0> <352,176,0>In<528,176,0> <704,176,0>White"
        val lyric = KrcParser.parse(raw)
        assertEquals("Beautiful In White", lyric.lines[0].text)
        // 单词间隔必须靠空格段承载，去掉就粘连
        assertFalse(lyric.lines[0].text.contains("BeautifulIn"))
    }

    @Test
    fun `krc handles offset tag`() {
        val raw = """
            [offset:-200]
            [1000,500]<0,500,0>词
        """.trimIndent()
        val lyric = KrcParser.parse(raw)
        assertEquals(-200L, lyric.offsetMs)
        assertEquals(1, lyric.lines.size)
    }

    @Test
    fun `krc sorts lines and skips malformed`() {
        val raw = """
            [3000,500]<0,500,0>第三
            这行没有标签
            [1000,500]<0,500,0>第一
            [2000,500]<0,500,0>第二
        """.trimIndent()
        val lyric = KrcParser.parse(raw)
        assertEquals(listOf(1000L, 2000L, 3000L), lyric.lines.map { it.timeMs })
    }

    @Test
    fun `krc null and blank return empty`() {
        assertTrue(KrcParser.parse(null).lines.isEmpty())
        assertTrue(KrcParser.parse("").lines.isEmpty())
        assertTrue(KrcParser.parse("完全不是 KRC").lines.isEmpty())
    }

    @Test
    fun `krc trims line text but keeps inner spaces`() {
        // 行首/行尾的纯空格段要 trim 掉，中间的不能动
        val raw = "[0,400]<0,100,0> <100,100,0>你<200,100,0>好<300,100,0> "
        val lyric = KrcParser.parse(raw)
        assertEquals("你好", lyric.lines[0].text)
    }

    // ---------------- YRC ----------------

    @Test
    fun `yrc parses json lines`() {
        // 网易 YRC 每行一个 JSON：t=行起始，d=行长，c 里每项 t 是**时长**（不是起始），
        // 起始由游标累加得出（见 YrcParser.parseLine 的 cursor）。
        val raw = """{"t":1000,"d":1500,"c":[{"tx":"你","t":500},{"tx":"好","t":500},{"tx":"世界","t":500}]}"""
        val lyric = YrcParser.parse(raw, sourceId = "netease")

        assertEquals(1, lyric.lines.size)
        val line = lyric.lines[0]
        assertEquals(1000L, line.timeMs)
        assertEquals("你好世界", line.text)
        assertTrue(line.isWordLevel)

        // 词起始靠游标累加：1000 / 1500 / 2000
        assertEquals(3, line.words.size)
        assertEquals(1000L, line.words[0].startMs)
        assertEquals(1500L, line.words[1].startMs)
        assertEquals(2000L, line.words[2].startMs)
        assertEquals(500L, line.words[2].durationMs)
    }

    @Test
    fun `yrc accepts c key as text fallback`() {
        // 两种历史版本都出现过：tx 存文本，或 c 存文本
        val raw = """{"t":0,"d":500,"c":[{"c":"字","t":500}]}"""
        val lyric = YrcParser.parse(raw)
        assertEquals("字", lyric.lines[0].text)
    }

    @Test
    fun `yrc ignores non json lines`() {
        val raw = """
            这是文件头，不是 JSON
            {"t":500,"d":1000,"c":[{"tx":"词"}]}
            尾部说明
        """.trimIndent()
        val lyric = YrcParser.parse(raw)
        assertEquals(1, lyric.lines.size)
        assertEquals(500L, lyric.lines[0].timeMs)
    }

    @Test
    fun `yrc null and garbage return empty`() {
        assertTrue(YrcParser.parse(null).lines.isEmpty())
        assertTrue(YrcParser.parse("{}").lines.isEmpty())
        assertTrue(YrcParser.parse("{坏的 json").lines.isEmpty())
    }

    // ---------------- QRC ----------------

    @Test
    fun `qrc parses text-before-tag format`() {
        // QQ QRC 的真实写法是「文字在前、时间标签在后」：红(0,300)豆(300,280)
        // 词时间是相对行首的（parseLine 里有相对/绝对口径自动判定）。
        val raw = "[1000,2000]你(0,500)好(500,500)世界(1000,1000)"
        val lyric = QrcParser.parse(raw, sourceId = "qq")

        assertEquals(1, lyric.lines.size)
        val line = lyric.lines[0]
        assertEquals(1000L, line.timeMs)
        assertEquals("你好世界", line.text)
        assertTrue(line.isWordLevel)
        assertEquals(3, line.words.size)
        // 相对口径：行首 1000 + 词相对 0 = 1000
        assertEquals(1000L, line.words[0].startMs)
        assertEquals(500L, line.words[0].durationMs)
        assertEquals(1500L, line.words[1].startMs)
    }

    @Test
    fun `qrc unwraps xml lyric content payload`() {
        // QQ 有时返回整段 XML：LyricContent="..."，里面 &lt; &gt; 是转义过的
        val raw = """<QrcInfos><LyricInfo LyricContent="[0,1000]你(0,500)好(500,500)"/></QrcInfos>"""
        val lyric = QrcParser.parse(raw)
        assertEquals(1, lyric.lines.size)
        assertEquals("你好", lyric.lines[0].text)
    }

    @Test
    fun `qrc null and garbage return empty`() {
        assertTrue(QrcParser.parse(null).lines.isEmpty())
        assertTrue(QrcParser.parse("").lines.isEmpty())
        assertTrue(QrcParser.parse("没有任何标签").lines.isEmpty())
    }

    @Test
    fun `qrc line without word tags falls back to plain line`() {
        // 只有行标签、没有词标签：应作为整行歌词保留，不能整行丢掉
        val raw = "[3000,1000]只有整行文字"
        val lyric = QrcParser.parse(raw)
        assertEquals(1, lyric.lines.size)
        assertEquals("只有整行文字", lyric.lines[0].text)
        assertFalse(lyric.lines[0].isWordLevel)
    }

    // ---------------- 跨格式一致约定 ----------------

    @Test
    fun `all parsers sort by time ascending`() {
        // 乱序输入是各源都出现过的情况（多音轨拼接），排序必须统一
        val krc = KrcParser.parse(
            """
            [2000,500]<0,500,0>后
            [1000,500]<0,500,0>前
            """.trimIndent()
        )
        assertEquals(listOf(1000L, 2000L), krc.lines.map { it.timeMs })

        val yrc = YrcParser.parse(
            """
            {"t":2000,"d":500,"c":[{"tx":"后"}]}
            {"t":1000,"d":500,"c":[{"tx":"前"}]}
            """.trimIndent()
        )
        assertEquals(listOf(1000L, 2000L), yrc.lines.map { it.timeMs })
    }

    @Test
    fun `translation is merged into word level lines`() {
        // ⚠️ 译文参数走的是 **LRC 解析**（LyricParser.buildTranslationIndex），
        // 不是 KRC。我第一次写成 KRC 格式的译文，导致索引为空、
        // hasTranslation=false —— 是测试写错了，不是实现错了。
        val trans = "[00:01.00]你好世界"
        val lyric = KrcParser.parse("[1000,2000]<0,1000,0>Hello<1000,1000,0>World", trans)
        assertTrue(lyric.hasTranslation)
        assertEquals("你好世界", lyric.lines[0].translation)
    }

    @Test
    fun `instrumental detection`() {
        // 空列表 = 没有歌词，**不是**纯音乐。isInstrumental 要求
        // 「行数 ≤ 1 且文本含纯音乐」两个条件同时成立，
        // 空列表取不到文本 → false。这个语义是对的：
        // 把「没取到歌词」判成纯音乐会让 UI 显示「请欣赏」而不是「未找到」。
        assertFalse(LyricParser.isInstrumental(emptyList()))
        // 纯音乐标记只在**普通 LRC** 里出现（源给的是一行文本）。
        val single = LyricParser.parse("[0:00.00]纯音乐，请欣赏")
        assertTrue(single.instrumental)
        // 两行以上的正常歌词不应被误判为纯音乐
        val normal = LyricParser.parse("[0:00.00]第一句\n[0:05.00]第二句")
        assertFalse(normal.instrumental)
    }

    @Test
    fun `indexAt binary search boundary conditions`() {
        val lyric = LyricParser.parse(
            """
            [00:01.00]a
            [00:02.00]b
            [00:03.00]c
            """.trimIndent()
        )
        val lines = lyric.lines
        // 早于第一行 → -1（还没开始唱）
        assertEquals(-1, LyricParser.indexAt(lines, 500))
        // 恰好等于行时间 → 命中该行
        assertEquals(0, LyricParser.indexAt(lines, 1000))
        assertEquals(1, LyricParser.indexAt(lines, 2500))
        assertEquals(2, LyricParser.indexAt(lines, 99999))
        // 负数位置（暂停时偶发）不能崩
        assertEquals(-1, LyricParser.indexAt(lines, -1))
        assertEquals(-1, LyricParser.indexAt(emptyList(), 1000))
    }

    @Test
    fun `serialize round trip keeps time and text`() {
        val src = """
            [00:10.00]第一句
            [00:20.00]第二句
        """.trimIndent()
        val lyric = LyricParser.parse(src)
        val out = LyricParser.serialize(lyric.lines)
        val again = LyricParser.parse(out)
        assertEquals(lyric.lines.map { it.timeMs }, again.lines.map { it.timeMs })
        assertEquals(lyric.lines.map { it.text }, again.lines.map { it.text })
    }

    @Test
    fun `formatTime pads correctly`() {
        assertEquals("00:00.00", LyricParser.formatTime(0))
        assertEquals("01:05.50", LyricParser.formatTime(65_500))
    }
}