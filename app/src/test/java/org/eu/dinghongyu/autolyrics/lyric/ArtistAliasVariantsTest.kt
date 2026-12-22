/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.20.5：歌手别名的多艺人 / feat. 拆段（P1）。
 *
 * ## 这个测试在保护什么
 *
 * `ArtistAliases.variantsWithAlias` 现在要同时产出：
 *  - `alias`：用于打分护栏核对的别名本身（如「Eric周兴哲」）；
 *  - `artist`：替换后的检索歌手串 —— 整串命中=别名；多艺人只替换命中段，
 *    保留其余歌手与原始分隔符（「周兴哲/张三」→「Eric周兴哲/张三」）。
 *
 * 两者混用会出两类问题：拿 `artist` 去和候选比会因只剩包含关系落到 0.95；
 * 把整段歌手替换成别名则丢掉其他合作歌手。测试直接调生产函数
 * （`variantsWithAlias` / `aliasesFor` / `artistSegments` 的内部重载），
 * 不重写实现。
 */
class ArtistAliasVariantsTest {

    private val userAlias: Map<String, List<String>> =
        mapOf("周兴哲" to listOf("Eric周兴哲"))

    // ---------------- 整串（v1.15.0 行为保持） ----------------

    @Test
    fun `single artist whole-string alias replaces the whole artist`() {
        val hits = ArtistAliases.variantsWithAlias("周兴哲", userAlias)
        assertEquals(
            listOf(ArtistAliases.AliasVariant(alias = "Eric周兴哲", artist = "Eric周兴哲")),
            hits,
        )
    }

    @Test
    fun `no alias yields no variants`() {
        assertTrue(ArtistAliases.variantsWithAlias("张三/李四", emptyMap()).isEmpty())
        assertTrue(ArtistAliases.aliasesFor("张三/李四", emptyMap()).isEmpty())
    }

    @Test
    fun `alias equal to the original artist is skipped`() {
        val self = mapOf("张三" to listOf("张三"))
        assertTrue(ArtistAliases.variantsWithAlias("张三", self).isEmpty())
        // 多艺人的某段别名与该段相同 → 替换结果等于原串，也要跳过
        assertTrue(ArtistAliases.variantsWithAlias("张三/李四", self).isEmpty())
    }

    // ---------------- 多艺人拆段 ----------------

    @Test
    fun `slash multi-artist replaces only the matched segment`() {
        val hits = ArtistAliases.variantsWithAlias("周兴哲/张三", userAlias)
        assertEquals(
            listOf(
                ArtistAliases.AliasVariant(
                    alias = "Eric周兴哲",
                    artist = "Eric周兴哲/张三",
                ),
            ),
            hits,
        )
    }

    @Test
    fun `chinese separators and ampersand work the same as slash`() {
        assertEquals(
            "Eric周兴哲、张三",
            ArtistAliases.variantsWithAlias("周兴哲、张三", userAlias)
                .single().artist,
        )
        assertEquals(
            "A，Eric周兴哲",
            ArtistAliases.variantsWithAlias("A，周兴哲", userAlias)
                .single().artist,
        )
        // 原串没有空格：替换只动命中段，不额外补空格
        assertEquals(
            "Eric周兴哲&张三",
            ArtistAliases.variantsWithAlias("周兴哲&张三", userAlias)
                .single().artist,
        )
    }

    @Test
    fun `feat spelling is split and surrounding formatting is preserved`() {
        assertEquals(
            listOf(ArtistAliases.AliasVariant("Eric周兴哲", "张三 feat. Eric周兴哲")),
            ArtistAliases.variantsWithAlias("张三 feat. 周兴哲", userAlias),
        )
        assertEquals(
            listOf(ArtistAliases.AliasVariant("Eric周兴哲", "Eric周兴哲 featuring 张三")),
            ArtistAliases.variantsWithAlias("周兴哲 featuring 张三", userAlias),
        )
        assertEquals(
            listOf(ArtistAliases.AliasVariant("Eric周兴哲", "Eric周兴哲 feat 周兴哲")),
            // 两段同名：同一段只处理第一次，不生成「只差替换位置」的重复变体
            ArtistAliases.variantsWithAlias("周兴哲 feat 周兴哲", userAlias),
        )
    }

    @Test
    fun `built-in table applies to a segment too`() {
        val hits = ArtistAliases.variantsWithAlias("周兴哲 & 张三", emptyMap())
        assertEquals(
            listOf(ArtistAliases.AliasVariant("Eric周兴哲", "Eric周兴哲 & 张三")),
            hits,
        )
    }

    @Test
    fun `whole-string hit comes first then segment hits`() {
        val user = mapOf(
            // 键是归一化后的形式（normalize("周兴哲/张三") == "周兴哲 张三"）
            "周兴哲 张三" to listOf("组合名"),
            "周兴哲" to listOf("Eric周兴哲"),
        )
        val hits = ArtistAliases.variantsWithAlias("周兴哲/张三", user)
        assertEquals(
            listOf("组合名", "Eric周兴哲"),
            hits.map { it.alias },
        )
        assertEquals(
            listOf("组合名", "Eric周兴哲/张三"),
            hits.map { it.artist },
        )
    }

    @Test
    fun `duplicate segment produces a single variant`() {
        val hits = ArtistAliases.variantsWithAlias("周兴哲/周兴哲", userAlias)
        assertEquals(1, hits.size)
        assertEquals("Eric周兴哲/周兴哲", hits[0].artist)
    }

    @Test
    fun `aliasesFor returns raw aliases including segment hits`() {
        assertEquals(
            listOf("Eric周兴哲"),
            ArtistAliases.aliasesFor("周兴哲/张三", userAlias),
        )
    }

    @Test
    fun `artistSegments splits slash comma ampersand and feat`() {
        assertEquals(
            listOf("周兴哲", "张三", "李四"),
            ArtistAliases.artistSegments("周兴哲 / 张三 feat. 李四"),
        )
        assertEquals(
            listOf("周兴哲"),
            ArtistAliases.artistSegments("  周兴哲  "),
        )
        assertTrue(ArtistAliases.artistSegments("   ").isEmpty())
    }
    @Test
    fun `legacy key saved with old ascii-only punctuation still matches after unicode fold`() {
        // 旧版 PUNCT 只折 ASCII，含「·」的歌手名在键里保留「·」；
        // 新 normalize 把「·」折成空格，查表需回退按现行规则重比旧键。
        val legacy = mapOf("艾尔肯·阿布都拉" to listOf("Aierken"))
        val hits = ArtistAliases.variantsWithAlias("艾尔肯·阿布都拉", legacy)
        assertEquals(
            listOf(ArtistAliases.AliasVariant("Aierken", "Aierken")),
            hits,
        )
    }

}
