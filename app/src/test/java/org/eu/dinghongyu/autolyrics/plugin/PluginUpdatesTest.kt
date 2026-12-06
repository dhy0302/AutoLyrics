/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 「目录 + 已装」合成候选表，以及从候选里挑一条给用户看。
 *
 * 这两步全是纯函数，所以能脱离网络与设备验证 —— 而这正是最容易
 * 出错的地方：装过 13 装 12 该显示「降级」，同版本该显示「已安装」，
 * 算错任何一处，用户点下去就是白下一遍包。
 */
class PluginUpdatesTest {

    private val urlA = "https://a.test/dir/catalog.json"
    private val urlB = "https://b.test/dir/catalog.json"

    private fun subscription(url: String, json: String, enabled: Boolean = true) = PluginSubscription(
        url = url,
        effectiveUrl = "",
        name = "源 $url",
        enabled = enabled,
        fetchedAt = 1L,
        cachedJson = json,
    )

    private fun catalogJson(
        id: String,
        versionCode: Int,
        versionName: String = "1.0.$versionCode",
        sha256: String? = null,
        minHostApiVersion: Int = 4,
    ): String {
        // 拼进 JSON 的片段，不能用原始字符串（引号数会数不清）
        val sha = if (sha256 == null) "" else ",\"sha256\":\"$sha256\""
        return """
            {"plugins":[{
              "id":"$id","name":"插件 $id","versionCode":$versionCode,"versionName":"$versionName",
              "apiVersion":5,"minHostApiVersion":$minHostApiVersion,
              "downloadUrl":"https://cdn.test/$id-$versionCode.zip"$sha
            }]}
        """.trimIndent()
    }

    private fun installed(id: String, versionCode: Int): InstalledPlugin {
        val json = """{"id":"$id","name":"$id","versionCode":$versionCode,"entry":"source.js"}"""
        return InstalledPlugin(PluginManifests.parse(json), File("/tmp/$id"))
    }

    /* ------------------------------------------------------------------ */
    /*  与已装版本的比对                                                  */
    /* ------------------------------------------------------------------ */

    @Test
    fun notInstalledIsNew() {
        val offers = PluginUpdates.offers(emptyList(), listOf(subscription(urlA, catalogJson("com.a.source", 3))))

        assertEquals(1, offers.size)
        assertEquals(OfferState.NEW, offers[0].state)
        assertNull(offers[0].installedVersionCode)
        assertTrue(offers[0].actionable)
        assertEquals("https://cdn.test/com.a.source-3.zip", offers[0].downloadUrl)
    }

    @Test
    fun olderInstallIsUpgrade() {
        val offers = PluginUpdates.offers(
            listOf(installed("com.a.source", 2)),
            listOf(subscription(urlA, catalogJson("com.a.source", 3))),
        )
        assertEquals(OfferState.UPGRADE, offers[0].state)
        assertEquals(2, offers[0].installedVersionCode)
    }

    @Test
    fun sameVersionIsNotActionable() {
        val offers = PluginUpdates.offers(
            listOf(installed("com.a.source", 3)),
            listOf(subscription(urlA, catalogJson("com.a.source", 3))),
        )
        assertEquals(OfferState.SAME, offers[0].state)
        assertTrue("同版本不该再下一遍", !offers[0].actionable)
    }

    @Test
    fun newerInstallIsDowngrade() {
        val offers = PluginUpdates.offers(
            listOf(installed("com.a.source", 5)),
            listOf(subscription(urlA, catalogJson("com.a.source", 3))),
        )
        assertEquals(OfferState.DOWNGRADE, offers[0].state)
    }

    @Test
    fun installedVersionIsMatchedById() {
        val offers = PluginUpdates.offers(
            listOf(installed("com.a.source", 2), installed("com.b.source", 9)),
            listOf(
                subscription(urlA, catalogJson("com.a.source", 3)),
                subscription(urlB, catalogJson("com.b.source", 3)),
            ),
        )
        val a = offers.first { it.id == "com.a.source" }
        val b = offers.first { it.id == "com.b.source" }
        assertEquals(OfferState.UPGRADE, a.state)
        assertEquals(OfferState.DOWNGRADE, b.state)
    }

    /* ------------------------------------------------------------------ */
    /*  订阅层的过滤                                                      */
    /* ------------------------------------------------------------------ */

    @Test
    fun disabledSubscriptionContributesNothing() {
        val offers = PluginUpdates.offers(
            emptyList(),
            listOf(subscription(urlA, catalogJson("com.a.source", 3), enabled = false)),
        )
        assertEquals(0, offers.size)
    }

    @Test
    fun brokenCacheIsSkippedInsteadOfCrashing() {
        val offers = PluginUpdates.offers(
            emptyList(),
            listOf(subscription(urlA, "{not json"), subscription(urlB, catalogJson("com.b.source", 1))),
        )
        assertEquals(1, offers.size)
        assertEquals("com.b.source", offers[0].id)
    }

    @Test
    fun offerRemembersWhichSubscriptionItCameFrom() {
        val offers = PluginUpdates.offers(emptyList(), listOf(subscription(urlA, catalogJson("com.a.source", 1))))
        assertEquals(urlA, offers[0].sourceUrl)
    }

    /* ------------------------------------------------------------------ */
    /*  不兼容                                                            */
    /* ------------------------------------------------------------------ */

    @Test
    fun hostApiTooHighBecomesIncompatible() {
        val offers = PluginUpdates.offers(
            emptyList(),
            listOf(subscription(urlA, catalogJson("com.a.source", 3, minHostApiVersion = 6))),
        )
        assertEquals(OfferState.INCOMPATIBLE, offers[0].state)
        assertTrue(offers[0].incompatibleReason!!.contains("宿主 API 6"))
        assertTrue("装不了就不该给下载按钮", !offers[0].actionable)
    }

    /* ------------------------------------------------------------------ */
    /*  挑一条给界面                                                      */
    /* ------------------------------------------------------------------ */

    @Test
    fun bestPicksHighestVersion() {
        val offers = PluginUpdates.offers(
            emptyList(),
            listOf(
                subscription(urlA, catalogJson("com.a.source", 3)),
                subscription(urlB, catalogJson("com.a.source", 7)),
            ),
        )
        assertEquals(2, offers.size)

        val best = PluginUpdates.best(offers)
        assertEquals(1, best.size)
        assertEquals(7, best[0].versionCode)
        assertEquals(urlB, best[0].sourceUrl)
    }

    @Test
    fun bestPrefersCompatibleOverHigherIncompatible() {
        val offers = PluginUpdates.offers(
            emptyList(),
            listOf(
                subscription(urlA, catalogJson("com.a.source", 3)),
                subscription(urlB, catalogJson("com.a.source", 9, minHostApiVersion = 6)),
            ),
        )
        val best = PluginUpdates.best(offers)
        assertEquals(1, best.size)
        assertEquals(3, best[0].versionCode)
    }

    @Test
    fun bestStillShowsIncompatibleWhenItIsTheOnlyOption() {
        val offers = PluginUpdates.offers(
            emptyList(),
            listOf(subscription(urlA, catalogJson("com.a.source", 3, minHostApiVersion = 6))),
        )
        val best = PluginUpdates.best(offers)
        assertEquals("凭空消失不如写明原因", 1, best.size)
        assertEquals(OfferState.INCOMPATIBLE, best[0].state)
    }

    @Test
    fun bestOnTiePrefersOfferWithChecksum() {
        val noSha = catalogJson("com.a.source", 4)
        val withSha = catalogJson("com.a.source", 4, sha256 = "a".repeat(64))
        val offers = PluginUpdates.offers(
            emptyList(),
            listOf(subscription(urlA, noSha), subscription(urlB, withSha)),
        )
        val best = PluginUpdates.best(offers)
        assertEquals(1, best.size)
        assertEquals(urlB, best[0].sourceUrl)
        assertEquals("a".repeat(64), best[0].sha256)
    }

    @Test
    fun bestSortsByNameForStableListOrder() {
        val offers = PluginUpdates.offers(
            emptyList(),
            listOf(
                subscription(urlA, catalogJson("com.z.source", 1)),
                subscription(urlA, catalogJson("com.a.source", 1)),
            ),
        )
        val best = PluginUpdates.best(offers)
        assertEquals(2, best.size)
        assertEquals("com.a.source", best[0].id)
        assertEquals("com.z.source", best[1].id)
    }
}
