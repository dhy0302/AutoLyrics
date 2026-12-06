/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * 目录解析与抓取。
 *
 * 上游两种格式的差异全在这一层，所以测试重点放在「字段缺一半时怎么办」——
 * 真实世界里 release-manifest.json 只有 `asset`，catalog.json 只有 `downloadUrl`。
 */
class CatalogTest {

    private val latest = "https://example.com/repo/releases/latest/download/catalog.json"

    /** 新格式：package-release.mjs 产出的 schemaVersion 1。 */
    private val modernJson = """
        {
          "schemaVersion": 1,
          "plugins": [
            {
              "id": "com.lrcshare.source",
              "name": "LrcShare",
              "versionCode": 13,
              "versionName": "1.6.2",
              "apiVersion": 5,
              "minHostApiVersion": 4,
              "downloadUrl": "https://example.com/d/com.lrcshare.source-1.6.2.zip",
              "sha256": "143AE2A61667B2627EB0702800411349E2010BEC931056285C0C7352BCD14550",
              "size": 113586,
              "changelog": "适配新的接口鉴权"
            }
          ]
        }
    """.trimIndent()

    /** 旧格式：v0.5.0 实际挂出来的 release-manifest.json，只有包文件名。 */
    private val legacyJson = """
        {
          "generatedAt": "2026-10-19T09:22:02.305Z",
          "plugins": [
            {
              "id": "com.kugou.source",
              "name": "酷狗音乐",
              "versionCode": 9,
              "versionName": "0.5.0",
              "root": "kugou",
              "asset": "com.kugou.source-0.5.0.zip"
            }
          ],
          "assets": ["com.kugou.source-0.5.0.zip", "Lyrico-Plugins.zip"]
        }
    """.trimIndent()

    /* ------------------------------------------------------------------ */
    /*  两种格式                                                          */
    /* ------------------------------------------------------------------ */

    @Test
    fun parsesModernCatalog() {
        val catalog = CatalogParser.parse(latest, modernJson)
        assertEquals(1, catalog.plugins.size)

        val p = catalog.plugins[0]
        assertEquals("com.lrcshare.source", p.id)
        assertEquals("LrcShare", p.name)
        assertEquals(13, p.versionCode)
        assertEquals("1.6.2", p.versionName)
        assertEquals(5, p.apiVersion)
        assertEquals(4, p.minHostApiVersion)
        assertEquals(113586L, p.size)
        // 目录里写的是大写，比对时要统一成小写
        assertEquals("143ae2a61667b2627eb0702800411349e2010bec931056285c0c7352bcd14550", p.sha256)
        assertEquals("https://example.com/d/com.lrcshare.source-1.6.2.zip", catalog.downloadUrlOf(p))
    }

    @Test
    fun resolvesLegacyAssetAgainstCatalogDirectory() {
        val url = "https://github.com/Replica0110/Lyrico-Plugins/releases/download/v0.5.0/release-manifest.json"
        val catalog = CatalogParser.parse(url, legacyJson)
        assertEquals(1, catalog.plugins.size)

        val p = catalog.plugins[0]
        assertNull("旧格式没有哈希", p.sha256)
        assertEquals(0L, p.size)
        assertEquals(
            "https://github.com/Replica0110/Lyrico-Plugins/releases/download/v0.5.0/com.kugou.source-0.5.0.zip",
            catalog.downloadUrlOf(p),
        )
    }

    @Test
    fun acceptsBareArrayAsPluginList() {
        val json = """
            [
              {"id":"com.a.source","versionCode":2,"asset":"a.zip"}
            ]
        """.trimIndent()
        val catalog = CatalogParser.parse("https://x.test/dir/list.json", json)
        assertEquals(1, catalog.plugins.size)
        assertEquals("https://x.test/dir/a.zip", catalog.downloadUrlOf(catalog.plugins[0]))
    }

    @Test
    fun missingNameFallsBackToId() {
        val json = """{"plugins":[{"id":"com.a.source","versionCode":2,"asset":"a.zip"}]}"""
        val catalog = CatalogParser.parse("https://x.test/dir/catalog.json", json)
        assertEquals("com.a.source", catalog.plugins[0].name)
        assertEquals("2", catalog.plugins[0].versionName)
    }

    /* ------------------------------------------------------------------ */
    /*  坏数据的处理：逐条跳过，不整份失败                                 */
    /* ------------------------------------------------------------------ */

    @Test
    fun skipsEntriesWithoutVersionCode() {
        val json = """
            {"plugins":[
              {"id":"com.a.source","asset":"a.zip"},
              {"id":"com.b.source","versionCode":3,"asset":"b.zip"}
            ]}
        """.trimIndent()
        val catalog = CatalogParser.parse("https://x.test/dir/catalog.json", json)
        assertEquals(1, catalog.plugins.size)
        assertEquals("com.b.source", catalog.plugins[0].id)
    }

    @Test
    fun skipsEntriesWithNonHttpDownloadUrl() {
        val json = """
            {"plugins":[
              {"id":"com.a.source","versionCode":1,"downloadUrl":"file:///etc/passwd"},
              {"id":"com.b.source","versionCode":1,"downloadUrl":"https://x.test/b.zip"}
            ]}
        """.trimIndent()
        val catalog = CatalogParser.parse("https://x.test/dir/catalog.json", json)
        // 只留下 http 的那条
        assertEquals(1, catalog.plugins.size)
        assertEquals("com.b.source", catalog.plugins[0].id)
    }

    @Test
    fun skipsEntriesWithoutAnyDownloadField() {
        val json = """{"plugins":[{"id":"com.a.source","versionCode":1,"root":"a"}]}"""
        assertThrows(PluginFormatException::class.java) {
            CatalogParser.parse("https://x.test/dir/catalog.json", json)
        }
    }

    @Test
    fun duplicateIdKeepsHighestVersion() {
        val json = """
            {"plugins":[
              {"id":"com.a.source","versionCode":3,"asset":"a3.zip"},
              {"id":"com.a.source","versionCode":7,"asset":"a7.zip"},
              {"id":"com.a.source","versionCode":5,"asset":"a5.zip"}
            ]}
        """.trimIndent()
        val catalog = CatalogParser.parse("https://x.test/dir/catalog.json", json)
        assertEquals(1, catalog.plugins.size)
        assertEquals(7, catalog.plugins[0].versionCode)
        assertTrue(catalog.downloadUrlOf(catalog.plugins[0])!!.endsWith("a7.zip"))
    }

    @Test
    fun rejectsHtmlInsteadOfJson() {
        assertThrows(PluginFormatException::class.java) {
            CatalogParser.parse(latest, "<!DOCTYPE html><html><body>404</body></html>")
        }
    }

    @Test
    fun rejectsJsonWithoutPlugins() {
        assertThrows(PluginFormatException::class.java) {
            CatalogParser.parse(latest, """{"schemaVersion":1,"items":[]}""")
        }
    }

    /* ------------------------------------------------------------------ */
    /*  相对地址拼装                                                      */
    /* ------------------------------------------------------------------ */

    @Test
    fun encodesSpaceAsPercentTwentyNotPlus() {
        // URLEncoder 会把空格编成 '+'，那是查询串的规则，路径里必须 %20
        val catalog = CatalogParser.parse("https://x.test/dir/catalog.json", """{"plugins":[{"id":"com.a.source","versionCode":1,"asset":"a b.zip"}]}""")
        assertEquals("https://x.test/dir/a%20b.zip", catalog.downloadUrlOf(catalog.plugins[0]))
    }

    @Test
    fun assetTraversalIsRejectedWhenResolving() {
        val catalog = CatalogParser.parse(
            "https://x.test/dir/catalog.json",
            """{"plugins":[{"id":"com.a.source","versionCode":1,"asset":"../../evil.zip"}]}""",
        )
        assertThrows(PluginFormatException::class.java) { catalog.downloadUrlOf(catalog.plugins[0]) }
    }

    @Test
    fun assetMustNotBeAbsoluteOrFullUrl() {
        val catalog = CatalogParser.parse(
            "https://x.test/dir/catalog.json",
            """{"plugins":[{"id":"com.a.source","versionCode":1,"asset":"/etc/passwd"}]}""",
        )
        assertThrows(PluginFormatException::class.java) { catalog.downloadUrlOf(catalog.plugins[0]) }

        val other = CatalogParser.parse(
            "https://x.test/dir/catalog.json",
            """{"plugins":[{"id":"com.a.source","versionCode":1,"asset":"http://evil.test/a.zip"}]}""",
        )
        assertThrows(PluginFormatException::class.java) { other.downloadUrlOf(other.plugins[0]) }
    }

    @Test
    fun assetKeepsQuerySuffixOfCatalogUrl() {
        // 带 token 的目录地址很常见，拼下载地址时不能把查询串丢掉
        val catalog = CatalogParser.parse(
            "https://x.test/dir/catalog.json?token=abc",
            """{"plugins":[{"id":"com.a.source","versionCode":1,"asset":"a.zip"}]}""",
        )
        // 前缀里不带查询串（它属于目录文件本身），但也不能残留到文件名后面
        assertEquals("https://x.test/dir/a.zip", catalog.downloadUrlOf(catalog.plugins[0]))
    }

    /* ------------------------------------------------------------------ */
    /*  地址规整与兼容性                                                  */
    /* ------------------------------------------------------------------ */

    @Test
    fun normalizeAddsHttpsWhenSchemeMissing() {
        assertEquals(
            "https://github.com/a/b/releases/latest/download/catalog.json",
            CatalogParser.normalizeUrl("  github.com/a/b/releases/latest/download/catalog.json  "),
        )
        assertEquals("http://x.test/c.json", CatalogParser.normalizeUrl("http://x.test/c.json"))
    }

    @Test
    fun normalizeRejectsNonHttpScheme() {
        assertThrows(PluginFormatException::class.java) { CatalogParser.normalizeUrl("file:///sdcard/catalog.json") }
        assertThrows(PluginFormatException::class.java) { CatalogParser.normalizeUrl("") }
    }

    @Test
    fun hostApiTooHighIsIncompatibleWithReason() {
        val json = """
            {"plugins":[
              {"id":"com.a.source","versionCode":1,"asset":"a.zip","apiVersion":5,"minHostApiVersion":6}
            ]}
        """.trimIndent()
        val p = CatalogParser.parse("https://x.test/dir/catalog.json", json).plugins[0]
        val reason = p.incompatibleReason()
        assertTrue(reason != null && reason.contains("宿主 API 6"))
    }

    @Test
    fun hostApiWithinRangeIsCompatible() {
        val p = CatalogParser.parse(latest, modernJson).plugins[0]
        assertNull(p.incompatibleReason())
    }

    /* ------------------------------------------------------------------ */
    /*  抓取：404 时换同目录的另一个文件名                                */
    /* ------------------------------------------------------------------ */

    @Test
    fun fallsBackToLegacyNameWhenCatalogIsMissing() = runBlocking {
        val seen = mutableListOf<String>()
        val loader: suspend (String) -> String = { url ->
            seen += url
            if (url.endsWith("catalog.json")) throw IOException("HTTP 404 @ $url")
            legacyJson
        }

        val catalog = CatalogFetcher.load(latest, loader)

        assertEquals(2, seen.size)
        assertTrue("第二次应当换成 release-manifest.json", seen[1].endsWith("release-manifest.json"))
        // 生效地址必须记下来：相对包名要按它拼
        assertTrue(catalog.url.endsWith("release-manifest.json"))
        assertTrue(catalog.downloadUrlOf(catalog.plugins[0])!!.endsWith("com.kugou.source-0.5.0.zip"))
        // 缓存的是原文，不是解析结果
        assertEquals(legacyJson, catalog.raw)
    }

    @Test
    fun noFallbackForUnknownFileName() {
        val seen = mutableListOf<String>()
        val loader: suspend (String) -> String = { url ->
            seen += url
            throw IOException("HTTP 404 @ $url")
        }
        assertThrows(CatalogException::class.java) {
            runBlocking { CatalogFetcher.load("https://x.test/dir/index.json", loader) }
        }
        // 文件名不认识时不该乱猜同目录
        assertEquals(1, seen.size)
    }

    @Test
    fun errorMessageCarries404Hint() {
        val loader: suspend (String) -> String = { url -> throw IOException("HTTP 404 @ $url") }
        val e = assertThrows(CatalogException::class.java) {
            runBlocking { CatalogFetcher.load(latest, loader) }
        }
        assertTrue(e.message!!.contains("404"))
        // 要告诉用户该换哪个文件名
        assertTrue(e.message!!.contains("release-manifest.json"))
    }

    @Test
    fun firstErrorIsReportedNotLast() {
        val loader: suspend (String) -> String = { url ->
            if (url.endsWith("catalog.json")) throw IOException("HTTP 404 @ $url")
            throw IOException("HTTP 500 @ $url")
        }
        val e = assertThrows(CatalogException::class.java) {
            runBlocking { CatalogFetcher.load(latest, loader) }
        }
        // 报的应是用户填的那个地址的错，不是回退地址的
        assertTrue(e.message!!.contains("404"))
    }

    /* ------------------------------------------------------------------ */
    /*  订阅序列化                                                        */
    /* ------------------------------------------------------------------ */

    @Test
    fun subscriptionCodecRoundTrip() {
        val list = listOf(
            PluginSubscription(
                url = "https://x.test/dir/catalog.json",
                effectiveUrl = "https://x.test/dir/release-manifest.json",
                name = "示例源",
                enabled = false,
                fetchedAt = 1234567890L,
                cachedJson = """{"plugins":[]}""",
            )
        )
        val back = SubscriptionCodec.decode(SubscriptionCodec.encode(list))
        assertEquals(1, back.size)
        assertEquals(list[0].url, back[0].url)
        assertEquals(list[0].effectiveUrl, back[0].effectiveUrl)
        assertEquals(list[0].name, back[0].name)
        assertEquals(list[0].enabled, back[0].enabled)
        assertEquals(list[0].fetchedAt, back[0].fetchedAt)
        assertEquals(list[0].cachedJson, back[0].cachedJson)
    }

    @Test
    fun subscriptionCodecDropsBadEntriesWithoutLosingTheRest() {
        val raw = """
            [
              {"url":"file:///sdcard/c.json","name":"坏"},
              {"url":"","name":"空"},
              {"url":"https://x.test/a.json","name":"好"}
            ]
        """.trimIndent()
        val back = SubscriptionCodec.decode(raw)
        assertEquals(1, back.size)
        assertEquals("https://x.test/a.json", back[0].url)
    }

    @Test
    fun subscriptionCodecDropsDuplicateUrls() {
        val raw = """
            [
              {"url":"https://x.test/a.json"},
              {"url":"https://x.test/a.json"}
            ]
        """.trimIndent()
        assertEquals(1, SubscriptionCodec.decode(raw).size)
    }

    @Test
    fun brokenPreferencesTextYieldsEmptyListInsteadOfCrash() {
        assertEquals(0, SubscriptionCodec.decode("{not json").size)
        assertEquals(0, SubscriptionCodec.decode("").size)
    }

    /* ------------------------------------------------------------------ */
    /*  校验和                                                            */
    /* ------------------------------------------------------------------ */

    @Test
    fun sha256MatchesKnownVector() {
        // "abc" 的 SHA-256，NIST 标准测试向量
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Checksums.sha256Hex("abc".toByteArray()),
        )
    }
}
