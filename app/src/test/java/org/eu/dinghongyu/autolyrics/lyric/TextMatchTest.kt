/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.util.TextMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 歌词核心文本匹配测试（v1.19.68 工程整改新增）。
 *
 * ## 为什么这个模块最需要测试
 *
 * `TextMatch` 是「拿对歌词 vs 拿错歌词」的第一道闸门：归一化错了，
 * 后续评分再准也没用；相似度算错了，错误候选会被判为匹配。
 * 而它此前**零测试覆盖**——任何调参都无回归保护。
 *
 * ## ⚠️ 繁简转换在这里测不到（如实声明）
 *
 * `normalize()` 内部调用 `ChineseConverter.toSimplified()`，而该转换器
 * 需要 `Context` 加载 `R.raw.t2s` 词表。JVM 单元测试没有 Android 运行时，
 * 词表为 null 时转换器**退化为原样返回**（这是它设计好的降级行为）。
 *
 * 因此本测试**不覆盖**繁简归一化——那是这份测试的已知盲区，
 * 需要 Instrumentation 测试或真机验证才能覆盖。这里不做假。
 */
class TextMatchTest {

    // ---------------- 归一化 ----------------

    /**
     * feat. 及其后的合作歌手名必须被整段去掉。
     *
     * 这是 v1.19.56 修过的真实 bug：当时先 replace("feat.") 再跑 SUFFIX，
     * 导致 "Shape of You feat. Somebody" 归一化成
     * "shape of you somebody"，与 "Shape of You" 不相等，跨源直接漏歌。
     */
    @Test
    fun `feat and collaborators are stripped`() {
        val a = TextMatch.normalize("Shape of You feat. Somebody")
        val b = TextMatch.normalize("Shape of You")
        assertEquals("feat 段应被整段去除", b, a)
    }

    /** 括号内的补充说明（Live/现场/From "xxx"）应被去掉。 */
    @Test
    fun `bracketed qualifiers are stripped`() {
        assertEquals(
            TextMatch.normalize("晴天"),
            TextMatch.normalize("晴天 (Live版)"),
        )
        assertEquals(
            TextMatch.normalize("起风了"),
            TextMatch.normalize("起风了【现场】"),
        )
        assertEquals(
            TextMatch.normalize("Perfect"),
            TextMatch.normalize("Perfect (From \"Eclipse\")"),
        )
    }

    /** 常见版本后缀应被去掉，但歌手名不该被误伤。 */
    @Test
    fun `version suffixes are stripped from titles only`() {
        assertEquals(
            TextMatch.normalize("Yesterday"),
            TextMatch.normalize("Yesterday - Remastered 2009"),
        )
        // isArtist = true 时不去后缀：歌手名里出现 "Cover" 是名字的一部分
        val artist = TextMatch.normalize("The Cover Band", isArtist = true)
        assertTrue(
            "歌手名不应被版本后缀规则误伤：$artist",
            artist.contains("cover"),
        )
    }

    /** 全角字符应折成半角，且大小写不敏感。 */
    @Test
    fun `fullwidth and case are folded`() {
        assertEquals(
            TextMatch.normalize("Hello World"),
            TextMatch.normalize("ＨＥＬＬＯ　ＷＯＲＬＤ"),
        )
        assertEquals(
            TextMatch.normalize("hello"),
            TextMatch.normalize("HELLO"),
        )
    }

    /** 标点与多余空格应被规整成单空格。 */
    @Test
    fun `punctuation collapses to single spaces`() {
        assertEquals("a b c", TextMatch.normalize("a...b!!!c"))
        assertEquals("x y", TextMatch.normalize("  x   y  "))
    }

    /**
     * v1.20.5：Unicode 标点 / 符号（`·`、`—`、《》、`★` 等）也要折叠成空格。
     *
     * 旧实现 `[\p{Punct}\p{Space}]` 只是 ASCII POSIX 类 —— 「F·I·R」不会
     * 与「F.I.R」归一化成同一串，导致别名 key 落空、相似度被无谓拉低。
     */
    @Test
    fun `unicode punctuation and symbols collapse to single spaces`() {
        assertEquals("f i r", TextMatch.normalize("F·I·R"))
        assertEquals(TextMatch.normalize("F.I.R"), TextMatch.normalize("F·I·R"))
        assertEquals("晴天", TextMatch.normalize("《晴天》"))
        assertEquals("a b", TextMatch.normalize("A—B"))
        assertEquals("a b", TextMatch.normalize("A＋B"))
        assertEquals("a b", TextMatch.normalize("A★B"))
    }

    /** 空串归一化后仍是空串，不应抛异常。 */
    @Test
    fun `empty input is safe`() {
        assertEquals("", TextMatch.normalize(""))
        assertEquals("", TextMatch.normalize("   "))
    }

    // ---------------- 相似度 ----------------

    /** 完全相同的串必须得 1.0。 */
    @Test
    fun `identical strings score 1`() {
        assertEquals(1.0, TextMatch.similarity("hello", "hello"), 1e-9)
    }

    /** 空 vs 空 = 1.0（两边都无信息，视为相同）；空 vs 非空 = 0.0。 */
    @Test
    fun `empty handling`() {
        assertEquals(1.0, TextMatch.similarity("", ""), 1e-9)
        assertEquals(0.0, TextMatch.similarity("", "abc"), 1e-9)
        assertEquals(0.0, TextMatch.similarity("abc", ""), 1e-9)
    }

    /**
     * 包含关系应得高分（≥0.85）。
     *
     * 这是「候选标题比播报标题更长」的常见情形，
     * 若给低了会把正确候选筛掉。
     */
    @Test
    fun `containment scores high`() {
        val s = TextMatch.similarity("晴天", "晴天 live")
        assertTrue("包含关系应 ≥0.85，实际 $s", s >= 0.85)
    }

    /** 完全无关的两个串应得低分。 */
    @Test
    fun `unrelated strings score low`() {
        val s = TextMatch.similarity("abcdef", "zyxwvu")
        assertTrue("无关串应 <0.3，实际 $s", s < 0.3)
    }

    /** 相似度必须在 0~1 之间，且对称。 */
    @Test
    fun `similarity is bounded and symmetric`() {
        val pairs = listOf(
            "hello world" to "hello there",
            "晴天" to "晴天娃娃",
            "a" to "b",
            "" to "x",
        )
        for ((a, b) in pairs) {
            val ab = TextMatch.similarity(a, b)
            val ba = TextMatch.similarity(b, a)
            assertTrue("越界: ($a,$b)=$ab", ab in 0.0..1.0)
            assertEquals("应对称: ($a,$b)", ab, ba, 1e-9)
        }
    }

    /** 超长字符串不应卡死（内部有 200 字符上限保护）。 */
    @Test(timeout = 2000)
    fun `very long strings terminate quickly`() {
        val a = "a".repeat(500)
        val b = "b".repeat(500)
        // 只要求不超时、不抛异常，不断言具体分值
        TextMatch.similarity(a, b)
    }

    // ---------------- 时长 ----------------

    /** 任一方时长未知时给中性分 0.5，而不是 0（避免把未知当错误）。 */
    @Test
    fun `unknown duration is neutral`() {
        assertEquals(0.5, TextMatch.durationScore(0, 200_000), 1e-9)
        assertEquals(0.5, TextMatch.durationScore(200_000, 0), 1e-9)
    }

    /** 时长几乎一致应得满分；差很多应得低分。 */
    @Test
    fun `duration proximity scores`() {
        assertEquals(1.0, TextMatch.durationScore(200_000, 201_000), 1e-9)
        val far = TextMatch.durationScore(200_000, 400_000)
        assertTrue("差 200 秒应得低分，实际 $far", far < 0.3)
    }
}