/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import android.content.Context
import coil.imageLoader

/**
 * 应用缓存清理。
 *
 * 只动 `cacheDir`：歌词 JSON、封面图片、Coil 临时文件都在这里。
 * `filesDir` 存的是设置与用户数据，绝不能碰。
 */
object CacheCleaner {

    fun sizeBytes(context: Context): Long =
        runCatching {
            context.cacheDir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
        }.getOrDefault(0L)

    /**
     * 清空缓存并返回释放的字节数。
     *
     * 先让 Coil 自己关掉磁盘缓存（它有 journal，直接删目录可能留下坏状态），
     * 再删剩余文件。所有步骤都 runCatching：某一项失败不应阻止其他项，
     * 也不应该让设置页崩溃。
     */
    fun clear(context: Context): Long {
        val before = sizeBytes(context)
        runCatching { context.imageLoader.memoryCache?.clear() }
        runCatching { context.imageLoader.diskCache?.clear() }
        context.cacheDir.listFiles()?.forEach { file ->
            runCatching { file.deleteRecursively() }
        }
        return (before - sizeBytes(context)).coerceAtLeast(0L)
    }

    fun format(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
