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
}
