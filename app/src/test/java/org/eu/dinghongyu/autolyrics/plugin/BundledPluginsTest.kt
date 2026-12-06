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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 内置插件包的可安装性。
 *
 * assets 里的 ZIP 是从上游仓库搬进来的，打包时漏文件、路径写错、
 * manifest 不合法这类问题，debug 编译完全看不出来 —— 要真的走一遍
 * 安装器才会暴露。这里在 JVM 上直接跑安装链路，不需要设备。
 */
class BundledPluginsTest {

    private fun zips(): List<File> {
        val dir = File("src/main/assets/bundled")
        assertTrue("assets/bundled 目录不存在", dir.isDirectory)
        return (dir.listFiles { f -> f.name.endsWith(".zip") } ?: emptyArray())
            .sortedBy { it.name }
    }

    @Test
    fun allBundledZipsAreInstallable() {
        val root = File.createTempFile("bundled-plugins-root", "").apply {
            delete()
            mkdirs()
        }
        try {
            val files = zips()
            assertEquals("内置插件数量", 7, files.size)

            files.forEach { zip ->
                // 文件名必须是插件 id —— BundledPlugins 靠它判断「已移除」，
                // 文件名和 manifest.id 对不上的话，卸载标记会写到错误的 id 上。
                assertEquals("ZIP 文件名应等于插件 id", zip.name.removeSuffix(".zip"),
                    PluginManifests.parse(
                        java.util.zip.ZipFile(zip).use { z ->
                            val entry = z.getEntry("manifest.json")
                                ?: throw AssertionError("${zip.name} 缺 manifest.json")
                            z.getInputStream(entry).readBytes().toString(Charsets.UTF_8)
                        }
                    ).id
                )

                val outcome = PluginInstaller.install(zip, root)
                assertEquals("${zip.name} 应装出一个插件", 1, outcome.installed.size)
                assertTrue("${zip.name} 不该被跳过", outcome.skipped.isEmpty())
            }

            assertEquals(7, PluginRegistry.scan(root).size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun bundledNamesAreLocalizedNotPlaceholders() {
        val root = File.createTempFile("bundled-names-root", "").apply {
            delete()
            mkdirs()
        }
        try {
            zips().forEach { PluginInstaller.install(it, root) }
            PluginRegistry.scan(root).forEach { plugin ->
                assertFalse(
                    "${plugin.id} 的名字还是占位符，locales 没打进包或没被解析",
                    plugin.displayName.startsWith("@"),
                )
                assertTrue("${plugin.id} 名字为空", plugin.displayName.isNotBlank())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun bundledPackagesAreSmallEnough() {
        // 每个包都要过安装器的单包上限；这里再单独卡一下，防止上游新版本
        // 把大体积资源塞进 ZIP，让 APK 悄悄胖一截。
        zips().forEach { zip ->
            assertTrue(
                "${zip.name} 超过 ${PluginInstaller.MAX_PLUGIN_BYTES / 1024 / 1024} MB",
                zip.length() <= PluginInstaller.MAX_PLUGIN_BYTES,
            )
        }
    }
}
