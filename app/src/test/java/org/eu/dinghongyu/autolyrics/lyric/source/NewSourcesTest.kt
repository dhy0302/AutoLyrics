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
        var found: String? = null
        for (c in search.candidates) {
            val f = KuwoSource.fetch(c)
            assertFalse("酷我取词不应报失败（${c.id}）", f.failed)
            if (f.lyric?.main?.isNotBlank() == true) {
                found = f.lyric!!.main
                break
            }
        }
        val lyric = found ?: throw AssertionError("酷我所有候选都没有歌词")
        assertTrue("酷我歌词应有时间轴", lyric.contains("[00:") || lyric.contains("[01:"))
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
        val lyric = fetched.lyric ?: throw AssertionError("QQ 取词返回空")
        assertTrue("QQ 歌词应非空", lyric.main.isNotBlank())
        // 明文 LRC 的时间标签形如 [00:12.34]，注意不是 "]:" 结尾
        assertTrue("QQ 歌词应有时间轴", lyric.main.contains("[00:"))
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
}
