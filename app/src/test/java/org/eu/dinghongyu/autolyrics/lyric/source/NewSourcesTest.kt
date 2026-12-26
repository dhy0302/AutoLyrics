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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * 新增两个内置源的端到端验证。
 *
 * 这一轮吃过亏：所有单测都只验证过「JSON 能解析」，
 * 结果真机一首歌词都取不到。所以这里**直接打真实公开接口**，
 * 走完 search → fetch → 时间轴校验。CI 有网络，这是唯一能
 * 在发版前发现「接口已失效」的办法。
 *
 * 用一首覆盖率极高的歌（周杰伦《夜曲》），降低接口波动导致的误报。
 */
class NewSourcesTest {

    private val track = TrackInfo(title = "夜曲", artist = "周杰伦", durationMs = 210_000)

    @Test
    fun kuwoSearchAndFetch() = runBlocking {
        // 外部接口测试：CI 出口 IP 常被第三方限流，默认跳过。
        // 需要真机/本机验证时设 RUN_NETWORK_TESTS=1。
        Assume.assumeTrue(
            "外部接口测试默认跳过（RUN_NETWORK_TESTS=1 开启）",
            System.getenv("RUN_NETWORK_TESTS") == "1",
        )
        val search = KuwoSource.search(track)
        assertFalse("酷我搜索不应报失败", search.failed)
        assertTrue("酷我应有候选", search.candidates.isNotEmpty())

        // 酷我移动端接口是「一个 musicId 对应一次具体录音」，多数 id 没有歌词。
        // 回退链本来就会逐个试候选，这里照同样的方式找第一个有词的。
        // 酷我移动端接口是「一个 musicId 对应一次具体录音」，多数 id 没有歌词。
        // 回退链本来就会逐个试候选，这里照同样的方式找第一个**逐字**结果。
        var wordLevel: org.eu.dinghongyu.autolyrics.lyric.RawLyric? = null
        for (c in search.candidates) {
            val f = KuwoSource.fetch(c)
            assertFalse("酷我取词不应报失败（${c.id}）", f.failed)
            val raw = f.lyric ?: continue
            if (raw.main.isNotBlank()) {
                wordLevel = raw
                break
            }
        }
        val raw = wordLevel ?: throw AssertionError("酷我所有候选都没有歌词")
        assertEquals(
            "酷我应走加密通道产出逐字",
            org.eu.dinghongyu.autolyrics.lyric.RawFormat.KRC,
            raw.format,
        )
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.KrcParser
            .parse(raw.main, raw.translation, "kuwo")
        assertTrue("酷我应解析出歌词行", lyric.lines.isNotEmpty())
        assertTrue("酷我应产出逐字", lyric.wordLevel)
    }

    @Test
    fun qqSearchAndFetch() = runBlocking {
        Assume.assumeTrue(
            "外部接口测试默认跳过（RUN_NETWORK_TESTS=1 开启）",
            System.getenv("RUN_NETWORK_TESTS") == "1",
        )
        val search = QQSource.search(track)
        assertFalse("QQ 搜索不应报失败", search.failed)
        assertTrue("QQ 应有候选", search.candidates.isNotEmpty())

        val candidate = search.candidates.firstOrNull {
            it.title.contains("夜曲")
        } ?: search.candidates.first()

        val fetched = QQSource.fetch(candidate)
        assertFalse("QQ 取词不应报失败", fetched.failed)
        val raw = fetched.lyric ?: throw AssertionError("QQ 取词返回空")
        assertTrue("QQ 歌词应非空", raw.main.isNotBlank())
        // 走通 3DES 时应是 QRC；解密没成功才算回退，回退时至少是明文 LRC
        if (raw.format == org.eu.dinghongyu.autolyrics.lyric.RawFormat.QRC) {
            // 不看 XML 转义的写法，直接交给解析器 —— 这才是端到端的真验证
            val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser
                .parse(raw.main, raw.translation, "qq")
            assertTrue("QRC 应解析出歌词行", lyric.lines.isNotEmpty())
            assertTrue("QRC 应产出逐字", lyric.wordLevel)
            // v1.19.3：QQ 的 QRC 是「文字在前、标签在后」。
            // 解析方向搞反时，每行会丢第一个字，典型现象就是
            // 「作词: 方文山」显示成「: 方文山」。
            assertTrue(
                "行首字符不应丢失（出现以冒号开头的行说明解析方向错）",
                lyric.lines.none {
                    val t = it.text.trimStart()
                    t.startsWith(":") || t.startsWith("：")
                },
            )
        } else {
            assertTrue("回退时应是明文 LRC", raw.main.contains("[00:"))
        }
    }

    @Test
    fun bothSourcesHaveStableIds() {
        assertNotNull(KuwoSource.id)
        assertNotNull(QQSource.id)
        assertTrue(KuwoSource.id == "kuwo")
        assertTrue(QQSource.id == "qq")
        assertTrue(KuwoSource.displayName.isNotBlank())
        assertTrue(QQSource.displayName.isNotBlank())
    }
    


    /**
     * 酷我逐字换算的纯逻辑验证（不需要网络）。
     *
     * `[kuwo:xxx]` 是八进制 `first=xxx/10, second=xxx%10`，
     * 字起点 = 行起点 + |(p1+p2)/(first*2)|，时长 = |(p1-p2)/(second*2)|。
     * 这一段一旦算错，整行字会整体错位，而界面看起来「有逐字」，
     * 极难从现象反推 —— 所以单独立一条。
     */
    @Test
    fun kuwoWordConversionIsWordLevel() {
        val text = "[kuwo:22]\n" +
            "[00:12.34]<0,200>一<200,200>群<400,200>人\n"
        val raw = KuwoLyricCodec.toRawLyric(text)
        assertEquals(
            "应产出逐字 KRC",
            org.eu.dinghongyu.autolyrics.lyric.RawFormat.KRC,
            raw.format,
        )
        assertTrue("应有行头 [12340,时长]", raw.main.startsWith("[12340,"))
        val tags = Regex("<\\d+,\\d+,0>").findAll(raw.main).count()
        assertEquals("应有 3 个字标签", 3, tags)
    }

    /**
     * v1.19.3：QQ 的 QRC 是「文字在前、时间标签在后」。
     *
     * 真实载荷形如 `[0,3000]红(0,300)豆(300,280)…`，
     * 而网易云 `yrc` 正文是反过来的 `(0,300)红`。
     * 解析方向搞反的症状是**每行少第一个字**，且不易从现象反推，
     * 所以两种写法各锁一条用例。
     */
    @Test
    fun qrcTextBeforeTagKeepsFirstChar() {
        val text = "[0,3000]红(0,300)豆(300,280)生(580,200)南(780,200)国(980,400)"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "qq")
        assertEquals("应解析出一行", 1, lyric.lines.size)
        assertEquals("行首字不能丢", "红豆生南国", lyric.lines[0].text)
        assertEquals("应保留 5 个字", 5, lyric.lines[0].words.size)
        assertEquals("第一个字起点应为 0", 0L, lyric.lines[0].words[0].startMs)
        assertEquals("第二个字起点应为 300", 300L, lyric.lines[0].words[1].startMs)
    }

    /** 对照：标签在前的写法（网易云正文）仍要正确。 */
    @Test
    fun qrcTagBeforeTextStillWorks() {
        val text = "[0,3000](0,300)红(300,280)豆(580,200)生"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "netease")
        assertEquals("应解析出一行", 1, lyric.lines.size)
        assertEquals("标签在前也要正确", "红豆生", lyric.lines[0].text)
        assertEquals("应保留 3 个字", 3, lyric.lines[0].words.size)
    }

    /**
     * ⭐⭐ **英文歌词词间空格必须保留**（v1.19.164 修的「Ican'tdowntosoul」）。
     *
     * ## 载荷的真实形态（2026-12-19 用 `scripts/qq_qrc_probe.py` 实测）
     *
     * ```
     * [21711,4134]I (21711,478)came (22676,600)your (23532,137)soul(24405,801)
     *             ↑ 空格挂在**词的尾部**
     * ```
     *
     * 改前这里是 `m.groupValues[1].trim()`，把所有尾空格吃掉，
     * 拼接结果就成了 `Icameyourdangersoul`。
     *
     * 中文歌词不受影响（本来不加空格），所以只在英文上暴露。
     *
     * ⚠️ 与 KRC 那条**不是同一个 bug**：KRC 把空格做成独立词条，
     * 那里的坑是过滤掉纯空格词条；QRC 把空格挂在词尾，这里的坑是 trim。
     * 共同判据只有一条：不能对词文本做空白裁剪。
     */
    @Test
    fun qrcEnglish_keepsSpacesBetweenWords() {
        val text = "[21711,4134]I (21711,478)came (22676,600)your (23532,137)soul(24405,801)"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "qq")
        assertEquals("应解析出一行", 1, lyric.lines.size)
        assertEquals(
            "英文词间空格必须保留（改前会粘成 Icameyourdangersoul）",
            "I came your soul",
            lyric.lines[0].text,
        )
        assertEquals("应保留 4 个词", 4, lyric.lines[0].words.size)
        assertEquals("第一个词必须带尾空格", "I ", lyric.lines[0].words[0].text)
    }

    /**
     * **带独立时间标签的空格词条**不能被当成"行首空白"删掉。
     *
     * 真实载荷里空格可以是独立词条：
     * ```
     * [0,7230]If(0,1205) (1205,1205)-(2410,1205)
     *             ↑ 这个空格有自己的时间
     * ```
     *
     * 若把"整行文本首尾 trim"当修法，这类行首空格词条会连时间一起丢。
     * 现在的判据只看"第一个标签之前那段是不是纯空白"，不碰词条本身。
     */
    @Test
    fun qrcStandaloneSpaceWord_keepsItsTiming() {
        val text = "[0,7230]If(0,1205) (1205,1205)-(2410,1205)"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "qq")
        assertEquals("应解析出一行", 1, lyric.lines.size)
        assertEquals("独立空格词条要保留", "If -", lyric.lines[0].text)
        assertEquals("应有 3 个词条（If / 空格 / -）", 3, lyric.lines[0].words.size)
        assertEquals("空格词条文本", " ", lyric.lines[0].words[1].text)
        assertEquals("空格词条时间", 1205L, lyric.lines[0].words[1].startMs)
        // 再补一个含中文的完整行，确认空格词条在多词条时也不丢
        val full = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(
            "[0,7230]If(0,1205) (1205,1205)-(2410,1205) (3615,1205)丁(4820,1205)可(6025,1205)",
            null, "qq",
        )
        assertEquals("多词条行的文本", "If - 丁可", full.lines[0].text)
        assertEquals("多词条行应有 6 个词条", 6, full.lines[0].words.size)
    }

    /**
     * 行头标签前的多余空白仍要剥掉 —— 它没有时间归属、也不是词间分隔。
     */
    @Test
    fun qrcLeadingBlankBeforeFirstWord_isDropped() {
        val text = "[0,3000]   I(0,300) am(300,300)"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "qq")
        assertEquals("行头空白不该进入歌词", "I am", lyric.lines[0].text)
    }

    /**
     * 中文歌词不能被这条逻辑影响（回归守卫）。
     */
    @Test
    fun qrcChinese_isUnaffected() {
        val text = "[0,3000]我(0,300)是(300,280)谁(580,300)"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "qq")
        assertEquals("中文不能凭空多出空格", "我是谁", lyric.lines[0].text)
        assertTrue(
            "逐字文本里不该有空格（实际 ${lyric.lines[0].words.map { it.text }}）",
            lyric.lines[0].words.none { it.text.contains(' ') },
        )
    }

    /**
     * ⭐⭐⭐ **歌词里出现半角 `(` 时不能丢字符**（v1.19.179 修的「（ 显示不出来」）。
     *
     * ## 载荷的真实形态（`光年之外`，抓自线上接口）
     *
     * ```
     * [0,5791]光(0,624)年(624,305)之(929,294)外 (1224,275)(《(1499,270)太...
     *                                              ↑ 这个 `(` 是独立词条
     * ```
     *
     * ## 改前的缺陷
     *
     * 用的是复合正则 `([^<(]*)[<(]\s*(\d+)...`，文本部分**不允许**出现
     * `(` 或 `<`。于是只要歌词里含这两个字符之一，正则就从它**之后**
     * 重新开始匹配 —— 那个字符连同它自己的时间标签被整段丢弃。
     *
     * 用户看到的就是电影名少了左边括号：
     * `《太空旅客（Passengers）》电影中国区主题曲` 。
     *
     * ## 现在的判据
     *
     * 切分点只由**时间标签的位置**决定，标签之间的内容原样保留。
     * 所以文本里出现什么字符都不影响解析。
     */
    @Test
    fun qrcHalfWidthParen_isNotSwallowed() {
        // 取自真实载荷（已简化掉无关词条）
        val text = "[0,5791]光(0,624)年(624,305)之(929,294)外 (1224,275)(《(1499,270)太(1770,277)空(2047,225)"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "qq")
        assertEquals("应解析出一行", 1, lyric.lines.size)
        assertEquals(
            "独立成词条的 `(` 必须保留（改前会在 `光年之外 ` 之后直接跳到 `《`）",
            "光年之外 (《太空",
            lyric.lines[0].text,
        )
        // 载荷里 `(` 与紧随其后的 `《` 之间没有标签，所以它们合成**同一个词条**。
        // 断言按这个真实形态写 —— 写成"存在独立 `(` 词条"会假失败。
        assertTrue(
            "那个 `(` 必须在某个词条里（改前它整段消失）。实际 ${lyric.lines[0].words.map { it.text }}",
            lyric.lines[0].words.any { it.text.contains('(') },
        )
    }

    /**
     * 完整标题行（`光年之外`）—— 括号两侧都要在。
     *
     * 这一条直接对应用户截图里的那句标题。
     */
    @Test
    fun qrcMovieTitle_keepsBothParens() {
        val text = "[0,5791]光(0,624)年(624,305)之(929,294)外 (1224,275)(《(1499,270)太(1770,277)空(2047,225)" +
            "旅(2273,253)客(2526,244)（Passengers）(2770,230)》(3001,236)电(3237,234)影(什么"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "qq")
        val got = lyric.lines[0].text
        assertEquals(
            "标题里的半角 `(` 与全角 `（）` 都要保留",
            "光年之外 (《太空旅客（Passengers）》电影(什么",
            got,
        )
        // 反向守卫：左右括号计数必须配平在文本上可见
        assertTrue("左括号不能少（改前就是少了这个）", got.contains("("))
        assertTrue("全角括号不能丢", got.contains("（") && got.contains("）"))
    }

    /**
     * 尖括号同理 —— 它也是改前正则的排除字符。
     */
    @Test
    fun qrcAngleBracket_isNotSwallowed() {
        val text = "[0,3000]a<b(0,300)c(300,300)"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "qq")
        assertEquals("`<` 不能被当成时间标签的起始而吃掉前面的文本", "a<bc", lyric.lines[0].text)
    }

    /**
     * 全角 `（` 绝不能被误当成时间标签的分隔符。
     *
     * QRC 的标签是 ASCII `(`，全角 `（` 是普通字符。
     * 若正则写成「任意括号」，中文歌词（大量使用 `（`）会整体解析错乱。
     */
    @Test
    fun qrcFullWidthParen_isPlainText() {
        // 全角括号内部恰好长得像时间标签，也不能被切开
        val text = "[0,3000]a（0,300）b(300,300)"
        val lyric = org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser.parse(text, null, "qq")
        assertEquals(
            "全角括号里的内容不是时间标签，必须原样保留",
            "a（0,300）b",
            lyric.lines[0].text,
        )
    }

    /**
     * ⭐ 酷我搜索返回的 `DURATION` 是**秒**，必须乘 1000 才符合 Candidate.durationMs 的毫秒口径。
     *
     * 改前直接写 226（毫秒）：调试页候选卡片显示「时长 0s」，
     * `TextMatch.durationScore(226000, 226)` 恒为 0.0（20% 时长权重全丢），
     * 且别名护栏的双边时长判定差值 225.774s ≫ 2s，把酷我候选一律拒掉。
     * 这里直接调生产解析函数，用真实响应形态锁住单位与字段映射。
     */
    @Test
    fun kuwoSearchDurationIsMilliseconds() {
        val body = "{\"abslist\":[" +
            "{\"DC_TARGETID\":\"118980\",\"SONGNAME\":\"夜曲\",\"ARTIST\":\"周杰伦\"," +
            "\"ALBUM\":\"十一月的萧邦\",\"DURATION\":\"226\"}," +
            "{\"MUSICRID\":\"MUSIC_999\",\"NAME\":\"无时长\",\"ARTIST\":\"张三\",\"DURATION\":\"\"}" +
            "]}"
        val list = KuwoSource.parseSearchCandidates(body)
        assertEquals(2, list.size)
        assertEquals("118980", list[0].id)
        assertEquals("夜曲", list[0].title)
        assertEquals("周杰伦", list[0].artist)
        assertEquals("十一月的萧邦", list[0].album)
        assertEquals(226_000L, list[0].durationMs)
        assertEquals(
            1.0,
            org.eu.dinghongyu.autolyrics.util.TextMatch.durationScore(226_000L, list[0].durationMs),
            0.0001,
        )
        assertEquals(0L, list[1].durationMs)
    }
}
