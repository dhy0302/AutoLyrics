/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import java.io.File

/**
 * 已安装插件的索引。
 *
 * 不做缓存、每次现扫目录：插件目录只有几十个文件，
 * 扫一次是毫秒级；而缓存会引入「装了但列表里没有」这种最难排查的状态。
 */
object PluginRegistry {

    /** 扫描根目录下所有已安装插件。坏掉的插件（manifest 损坏）直接跳过，不抛异常。 */
    fun scan(root: File): List<InstalledPlugin> {
        if (!root.isDirectory) return emptyList()
        val out = mutableListOf<InstalledPlugin>()

        root.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name }
            ?.forEach { idDir ->
                idDir.listFiles()
                    ?.filter { it.isDirectory }
                    ?.sortedByDescending { it.name.toIntOrNull() ?: 0 }
                    ?.forEach { versionDir ->
                        val manifestFile = File(versionDir, "manifest.json")
                        if (!manifestFile.isFile) return@forEach
                        val text = runCatching { manifestFile.readText(Charsets.UTF_8) }.getOrNull()
                            ?: return@forEach
                        val manifest = runCatching { PluginManifests.parse(text) }.getOrNull()
                            ?: return@forEach
                        out += InstalledPlugin(manifest, versionDir)
                    }
            }
        return out
    }

    /** 按 id 找已安装插件；同 id 多版本时取 versionCode 最大的那个。 */
    fun find(root: File, id: String): InstalledPlugin? =
        scan(root).filter { it.id == id }.maxByOrNull { it.manifest.versionCode }

    /** 卸载：删掉该插件的所有版本目录。 */
    fun remove(root: File, id: String): Boolean {
        val dir = File(root, id)
        return dir.isDirectory && dir.deleteRecursively()
    }
}
