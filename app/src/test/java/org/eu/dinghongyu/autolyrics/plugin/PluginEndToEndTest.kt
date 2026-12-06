/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

/**
 * 插件链路的端到端验证：真脚本 + 真 Rhino + 假 HTTP。
 *
 * 之前所有单测都只验证到「脚本能求值」「载荷能转文本」为止，
 * 中间那段「我们的宿主 API 与插件的契约是否对得上」完全没测 ——
 * 结果就是 CI 全绿、真机一首歌词都取不到。
 *
 * 这里用 JDK 自带的 HttpServer 冒充上游 API，把脚本里的 BASE_URL
 * 改到本地端口，然后从头跑 search → fetch → 载荷转换。
 */
class PluginEndToEndTest {

    private lateinit var server: HttpServer
    private lateinit var root: File
    private var port = 0

    private val hits = AtomicInteger()

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/") { exchange -> handle(exchange) }
        server.start()
        port = server.address.port

        root = File.createTempFile("plugin-e2e-root", "").apply {
            delete()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        server.stop(0)
        root.deleteRecursively()
    }

    /** 假上游：只返回够走通链路的最小结构。 */
    private fun handle(ex: HttpExchange) {
        hits.incrementAndGet()
        val path = ex.requestURI.path
        val body = when {
            path.endsWith("/catalog") ->
                """{"code":200,"data":{"session_token":"tok","text":"夜曲 周杰伦 十一月的萧邦"}}"""
            path.endsWith("/search") ->
                """{"code":200,"data":{"items":[{"id":"42","title":"夜曲","artists":[{"name":"周杰伦"}],"album":{"name":"十一月的萧邦","artists":[],"year":"2005"}}]}}"""
            path.contains("/song/") ->
                """{"code":200,"data":{"lyric_lines":{"versions":[{"kind":"original","lang":"zh","rows":[{"time_ms":0,"end_ms":3000,"text":"一群嗜血的蚂蚁"},{"time_ms":3000,"end_ms":6000,"text":"被腐肉所吸引"}]},{"kind":"translation","lang":"en","rows":[{"time_ms":0,"end_ms":3000,"text":"A group of bloodthirsty ants"}]}]},"lyric_versions":[]}}"""
            else -> """{"code":404,"data":{}}"""
        }.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(200, body.size.toLong())
        ex.responseBody.use { it.write(body) }
    }

    /** 从 assets 里的真实 ZIP 装一个 LrcShare，但把 BASE_URL 指向本地假服务。 */
    private fun installLrcShare(): InstalledPlugin {
        val zip = File("src/main/assets/bundled/com.lrcshare.source.zip")
        assertTrue("缺少内置 LrcShare 包", zip.isFile)
        val outcome = PluginInstaller.install(zip, root)
        val plugin = outcome.installed.firstOrNull { it.id == "com.lrcshare.source" }
            ?: throw AssertionError("LrcShare 安装失败：${outcome.skipped}")

        // 只替换脚本里的服务地址，其余逻辑全是上游原样代码。
        val entry = File(plugin.dir, plugin.manifest.entry)
        val patched = entry.readText(Charsets.UTF_8)
            .replace("https://api.lrcshare.com/v1", "http://127.0.0.1:$port/v1")
        entry.writeText(patched, Charsets.UTF_8)
        return plugin
    }

    @Test
    fun localizesPluginNameFromFlatLocalesKey() {
        val installed = installLrcShare()
        val name = installed.displayName
        assertFalse("显示名不能是占位符", name.startsWith("@"))
        assertFalse("显示名不能是键名", name == "plugin.name")
        assertTrue("显示名不能为空", name.isNotBlank())
    }

    @Test
    fun searchAndFetchRealLyrics() = runBlocking {
        val plugin = installLrcShare()
        val source = PluginLyricSource(plugin)

        val track = TrackInfo(title = "夜曲", artist = "周杰伦", durationMs = 210_000)

        val search = source.search(track)
        assertFalse("搜索不应报失败：${search.failed}", search.failed)
        assertTrue("应至少拿到一个候选", search.candidates.isNotEmpty())
        assertTrue("HTTP 服务应被调用", hits.get() > 0)

        val candidate = search.candidates.first()
        assertEquals("com.lrcshare.source", candidate.sourceId)
        assertTrue("候选要保留完整 song 对象", candidate.extra.containsKey(PluginLyricSource.EXTRA_SONG))

        val fetched = source.fetch(candidate)
        assertFalse("取词不应报失败", fetched.failed)
        val lyric = fetched.lyric ?: throw AssertionError("取词返回空歌词；HTTP 命中 ${hits.get()} 次")
        assertTrue("应有歌词正文", lyric.main.isNotBlank())
        assertTrue("应解析出至少两行", lyric.lines.size >= 2)
        assertEquals("夜曲", lyric.lines.first().text)
    }
}
