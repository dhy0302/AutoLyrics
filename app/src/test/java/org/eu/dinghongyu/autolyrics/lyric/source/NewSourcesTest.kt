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
}
