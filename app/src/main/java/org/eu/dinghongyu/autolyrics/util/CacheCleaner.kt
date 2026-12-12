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
import org.eu.dinghongyu.autolyrics.lyric.LyricRepository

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
    /**
     * 「清理全部缓存」统一入口（v1.19.74 第五轮重写，任务书 7.1/7.2/7.3）。
     *
     * ## 修复前漏掉的一半
     *
     * 原来只清 Coil（内存 + 磁盘）与 `cacheDir` 下的文件，
     * **完全没有调 `LyricRepository.trimMemoryCache()`**。
     * 后果：用户点完"清理全部缓存"，当前歌曲会被
     * `LyricEngine.refresh(force = true)` 重新联网；
     * 但**其它歌曲仍命中旧的 64 槽内存 LRU** —— 切回去还是清理前的结果。
     * 这与"清理全部缓存"的用户预期直接矛盾。
     *
     * ## 清理顺序（有意为之）
     *
     * 1. **先清内存**，再删磁盘。
     *    顺序反过来会留一个窗口：磁盘已空、内存还有 →
     *    期间切歌会命中内存里那份"已经不存在于磁盘"的结果，
     *    看起来像清理没生效。
     * 2. 让 Coil 自己关掉磁盘缓存（它有 journal，直接删目录可能留坏状态）。
     * 3. 最后删 `cacheDir` 残留。
     *
     * ## 不删什么（任务书 7.2 明确要求）
     *
     * 只动 `context.cacheDir`。**不碰** `filesDir`（用户设置、自定义字体、
     * 手动锁定的来源等持久化数据都在那里）。
     *
     * ## 与并发取词的关系（任务书 7.3）
     *
     * 清理期间可能有歌词请求正在联网。它稍后返回时会尝试 `writeCache()` ——
     * 那会把"清理前发起的结果"重新写进缓存，等于清理被绕过。
     *
     * 处理方式：`LyricRepository` 内部有 `cacheEpoch`（清理代号）。
     * 清理时递增；写入方在写之前比对，代号变过就丢弃。
     * 见 `LyricRepository.writeCache` 与 `trimMemoryCache`。
     * **不使用"先清内存再删文件"来假设竞态不存在** —— 那只是把窗口缩小。
     */
    fun clear(context: Context): Long {
        val before = sizeBytes(context)
        // 1) 歌词内存 LRU —— 修复前漏掉的就是这一步
        runCatching { LyricRepository.trimMemoryCache() }
        // 2) Coil 内存 + 磁盘
        runCatching { context.imageLoader.memoryCache?.clear() }
        runCatching { context.imageLoader.diskCache?.clear() }
        // 3) cacheDir 残留（不含 filesDir）
        context.cacheDir.listFiles()?.forEach { file ->
            runCatching { file.deleteRecursively() }
        }
        return (before - sizeBytes(context)).coerceAtLeast(0L)
    }

    /**
     * 歌词缓存的真实占用（v1.19.74 新增，任务书 6.2 / C13）。
     *
     * 与 [LyricDiskCache.stats] 同口径：只算 `cacheDir/lyrics` 下的
     * 正式缓存文件。**不要**用 [sizeBytes]（那是整个 cacheDir，
     * 大头是 Coil 封面）去对照歌词容量上限。
     */
    fun lyricCacheStats(context: Context): org.eu.dinghongyu.autolyrics.lyric.LyricCacheStats =
        org.eu.dinghongyu.autolyrics.lyric.LyricDiskCache(context.cacheDir).stats()

    fun format(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
