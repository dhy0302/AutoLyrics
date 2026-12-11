/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 标题/艺人归一化与相似度测试（v1.19.55 建立）。
 *
 * ## 为什么这块最容易出隐性 bug
 *
 * 归一化错了不会崩、不会报错，只会表现为「这首歌搜不到歌词」——
 * 用户以为是源没收录，我们以为是网络问题，实际是 `(Live版)` 没被剥掉。
 * 这类问题只能靠「给定输入必须归一到同一个键」的断言锁住。
 *
 * 注意：ChineseConverter 在未初始化时退化为「不转换」（见其 toSimplified），
 * 所以这里只测不依赖繁体词表的部分；繁简折叠由集成测试覆盖。
 */
class TextMatchTest {

    // ---------------- normalize ----------------

    @Test
    fun `normalize lowercases and strips punctuation`() {
        assertEquals("hello world", TextMatch.normalize("Hello, World!"))
    }

    @Test
    fun `normalize strips bracketed supplements`() {
        // 括号补充说明是最常见的跨源差异：(Live版) 【现场】 [feat. xxx]
        val a = TextMatch.normalize("夜曲(Live版)")
        val b = TextMatch.normalize("夜曲")
        assertEquals(b, a)
    }

    @Test
    fun `normalize strips feat suffix`() {
        assertEquals(
            TextMatch.normalize("Shape of You"),
            TextMatch.normalize("Shape of You feat. Somebody"),
        )
    }

    @Test
    fun `normalize strips remaster and live suffixes`() {
        val base = TextMatch.normalize("Bohemian Rhapsody")
        assertEquals(base, TextMatch.normalize("Bohemian Rhapsody - Remastered 2011"))
        assertEquals(base, TextMatch.normalize("Bohemian Rhapsody (Live at Wembley)"))
        assertEquals(base, TextMatch.normalize("Bohemian Rhapsody - 2011 Remaster"))
    }

    @Test
    fun `normalize strips official audio and mv markers`() {
        val base = TextMatch.normalize("Yesterday")
        assertEquals(base, TextMatch.normalize("Yesterday (Official Audio)"))
        assertEquals(base, TextMatch.normalize("Yesterday (Official Music Video)"))
    }

    @Test
    fun `normalize keeps version suffix for artist names`() {
        // 歌手名不做后缀剥离：有个乐队真的叫 "Live"，剥了就错人
        val withFlag = TextMatch.normalize("Live", isArtist = true)
        assertEquals("live", withFlag)
    }

    @Test
    fun `normalize folds fullwidth chars`() {
        // 全角空格与全角标点必须折成半角，否则「歌　名」和「歌 名」会被判为不同
        assertEquals(
            TextMatch.normalize("Hello World"),
            TextMatch.normalize("Ｈｅｌｌｏ　Ｗｏｒｌｄ"),
        )
    }

    @Test
    fun `normalize is idempotent`() {
        val once = TextMatch.normalize("Some Song (Remastered 2011) [Live]")
        assertEquals(once, TextMatch.normalize(once))
    }

    // ---------------- similarity ----------------

    @Test
    fun `identical strings score one`() {
        assertEquals(1.0, TextMatch.similarity("夜曲", "夜曲"), 0.0001)
    }

    @Test
    fun `completely different strings score low`() {
        val s = TextMatch.similarity("完全不同的歌名", "Another Totally Different Title")
        assertTrue("期望低相似度，实际 $s", s < 0.35)
    }

    @Test
    fun `empty vs non empty is zero`() {
        assertEquals(0.0, TextMatch.similarity("", "something"), 0.0001)
        assertEquals(0.0, TextMatch.similarity("something", ""), 0.0001)
    }

    @Test
    fun `both empty is one`() {
        // 两个都空视为相同：避免上层对空标题反复重试
        assertEquals(1.0, TextMatch.similarity("", ""), 0.0001)
    }

    @Test
    fun `containment scores high`() {
        // 一个标题包含另一个（常见于「歌名 - 副标题」）。
        // 实现是 `0.85 + 0.15 * 短/长`，所以下限恒为 0.85 ——
        // 这里按实际契约收紧到 0.85 以上，别写成 >=0.5 那种过松的断言
        // （过松的断言等于没断言：真出问题时它也不会失败）。
        val s = TextMatch.similarity("夜曲", "夜曲 live")
        assertTrue("期望 >= 0.85，实际 $s", s >= 0.85)
    }

    @Test
    fun `cover version still matches original`() {
        // 用户报过「听的是翻唱，取到原唱歌词」——这正是期望行为：
        // 归一化后两者相同，匹配阶段会认，最终选哪个由源的优先级决定。
        val original = TextMatch.normalize("平凡之路")
        val cover = TextMatch.normalize("平凡之路 (Cover)")
        assertEquals(original, cover)
    }

    @Test
    fun `similarity is symmetric`() {
        val ab = TextMatch.similarity("some song title", "some song")
        val ba = TextMatch.similarity("some song", "some song title")
        assertEquals(ab, ba, 0.0001)
    }

    @Test
    fun `similarity bounded within zero and one`() {
        val cases = listOf(
            "" to "x",
            "abc" to "abcd",
            "夜曲" to "夜曲 (Live)",
            "完全无关" to "totally unrelated",
            "a" to "a",
        )
        for ((a, b) in cases) {
            val s = TextMatch.similarity(a, b)
            assertTrue("similarity($a, $b) = $s 越界", s in 0.0..1.0)
        }
    }
}