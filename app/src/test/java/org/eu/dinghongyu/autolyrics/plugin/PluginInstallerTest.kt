/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 插件格式与安装的单元测试。
 *
 * 这些用例跑在**纯 JVM** 上（不依赖 Android），所以 CI 里没有设备也能验证。
 * 覆盖的都是「错了会出事」的地方：路径穿越、非法 id、协议版本、嵌套插件。
 */
class PluginManifestTest {

    private fun json(
        id: String = "com.demo.source",
        versionCode: Int = 1,
        entry: String = "source.js",
        api: Int = 5,
        caps: String = """["searchSongs","getLyrics"]""",
    ) = """
        {
          "id": "$id",
          "name": "Demo",
          "versionCode": $versionCode,
          "versionName": "1.0.0",
          "apiVersion": $api,
          "minHostApiVersion": 4,
          "entry": "$entry",
          "includeDirs": ["lib"],
          "capabilities": $caps
        }
    """.trimIndent()

    @Test
    fun parsesValidManifest() {
        val m = PluginManifests.parse(json())
        assertEquals("com.demo.source", m.id)
        assertEquals(5, m.apiVersion)
        assertTrue(m.canSearch)
        assertTrue(m.canLyrics)
        assertEquals(listOf("lib"), m.includeDirs)
    }

    @Test
    fun defaultsToSearchOnlyWhenCapsMissing() {
        val m = PluginManifests.parse(json(caps = "[]"))
        assertTrue(m.canSearch)
        assertFalse(m.canLyrics)
    }

    @Test
    fun ignoresUnknownCapability() {
        val m = PluginManifests.parse(json(caps = """["searchSongs","somethingNew"]"""))
        assertEquals(setOf("searchSongs"), m.capabilities)
    }

    @Test
    fun rejectsInvalidId() {
        assertThrows(PluginFormatException::class.java) { PluginManifests.parse(json(id = "demo")) }
        assertThrows(PluginFormatException::class.java) { PluginManifests.parse(json(id = "com..demo")) }
    }

    @Test
    fun rejectsUnsupportedApiVersion() {
        assertThrows(PluginFormatException::class.java) { PluginManifests.parse(json(api = 6)) }
        assertThrows(PluginFormatException::class.java) { PluginManifests.parse(json(api = 0)) }
    }

    @Test
    fun rejectsEntryTraversal() {
        assertThrows(PluginFormatException::class.java) {
            PluginManifests.parse(json(entry = "../../evil.js"))
        }
    }

    @Test
    fun rejectsBrokenJson() {
        assertThrows(PluginFormatException::class.java) { PluginManifests.parse("{ not json") }
    }
}

class PluginInstallerTest {

    private val root: File = Files.createTempDirectory("plugins").toFile()
    private val zipDir: File = Files.createTempDirectory("zip").toFile()

    private fun manifest(
        id: String = "com.demo.source",
        versionCode: Int = 1,
    ) = """
        {
          "id": "$id",
          "name": "Demo",
          "versionCode": $versionCode,
          "versionName": "1.0.$versionCode",
          "apiVersion": 5,
          "minHostApiVersion": 4,
          "entry": "source.js",
          "includeDirs": ["lib"],
          "capabilities": ["searchSongs","getLyrics"]
        }
    """.trimIndent()

    private fun zip(vararg entries: Pair<String, String>): File {
        val f = File(zipDir, "p-${System.nanoTime()}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            entries.forEach { (name, content) ->
                z.putNextEntry(ZipEntry(name))
                z.write(content.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return f
    }

    @Test
    fun installsIntoIdAndVersionDir() {
        val f = zip(
            "demo/manifest.json" to manifest(),
            "demo/source.js" to "function searchSongs(r){return []}",
        )
        val out = PluginInstaller.install(f, root)
        assertEquals(1, out.installed.size)

        val dir = File(root, "com.demo.source/1")
        assertTrue(File(dir, "manifest.json").isFile)
        assertTrue(File(dir, "source.js").isFile)
    }

    @Test
    fun rejectsZipEntryTraversal() {
        val f = zip(
            "demo/manifest.json" to manifest(),
            "demo/source.js" to "function searchSongs(r){return []}",
            "../evil.txt" to "pwned",
        )
        assertThrows(PluginFormatException::class.java) { PluginInstaller.install(f, root) }
    }

    @Test
    fun rejectsArchiveWithoutManifest() {
        val f = zip("demo/source.js" to "function searchSongs(r){return []}")
        assertThrows(PluginFormatException::class.java) { PluginInstaller.install(f, root) }
    }

    @Test
    fun skipsPluginWithoutEntryFile() {
        val f = zip("demo/manifest.json" to manifest())
        assertThrows(PluginFormatException::class.java) { PluginInstaller.install(f, root) }
    }

    @Test
    fun upgradeRemovesOldVersion() {
        val v1 = zip(
            "demo/manifest.json" to manifest(versionCode = 1),
            "demo/source.js" to "function searchSongs(r){return []}",
        )
        PluginInstaller.install(v1, root)

        val v2 = zip(
            "demo/manifest.json" to manifest(versionCode = 2),
            "demo/source.js" to "function searchSongs(r){return []}",
        )
        PluginInstaller.install(v2, root)

        val versions = File(root, "com.demo.source").listFiles()?.map { it.name }?.toSet()
        assertEquals(setOf("2"), versions)
    }

    @Test
    fun scanFindsInstalledPlugin() {
        val f = zip(
            "demo/manifest.json" to manifest(),
            "demo/source.js" to "function searchSongs(r){return []}",
        )
        PluginInstaller.install(f, root)

        val found = PluginRegistry.scan(root)
        assertEquals(1, found.size)
        assertEquals("com.demo.source", found[0].id)
        assertNotNull(PluginRegistry.find(root, "com.demo.source"))
    }

    @Test
    fun installsTwoPluginsFromOneZip() {
        val f = zip(
            "a/manifest.json" to manifest(id = "com.a.source"),
            "a/source.js" to "function searchSongs(r){return []}",
            "b/manifest.json" to manifest(id = "com.b.source"),
            "b/source.js" to "function searchSongs(r){return []}",
        )
        val out = PluginInstaller.install(f, root)
        assertEquals(2, out.installed.size)
        assertTrue(File(root, "com.a.source/1/source.js").isFile)
        assertTrue(File(root, "com.b.source/1/source.js").isFile)
    }
}
