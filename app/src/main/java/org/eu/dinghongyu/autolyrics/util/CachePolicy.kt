/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

/**
 * 缓存规则的统一翻译层（v1.19.58）。
 *
 * ## 为什么需要这一层
 *
 * 用户在「高级」页可以自己调四组规则，UI 里「0 = 无限」是最好表达的
 * （滑条最左端就是无限，符合直觉）。但业务代码不能到处写
 * `if (days == 0) Long.MAX_VALUE else days * DAY`：
 *  - 四处配置 × 多个使用点，重复的判断必然有一天写错一边；
 *  - 单位换算（天 → 毫秒、MB → 字节）散落各处，改单位时会漏。
 *
 * 所以全部收敛到这里：[Settings] 存用户输入的原值（含 0），
 * 本对象负责把它翻译成可直接比较的数值。
 *
 * ## 「无限」的表示
 *
 * 时间类用 [Long.MAX_VALUE] 而不是 0：上层做的是
 * `now - ts > ttl` 这种减法比较，0 会被判成「立刻就过期」，
 * 刚好是相反的意思。用 MAX_VALUE 则永远不成立，语义正确且无需特判。
 * 容量类用 [Int.MAX_VALUE] 同理（0 表示「一个都不许留」）。
 */
object CachePolicy {

    private const val MS_PER_DAY = 24L * 60 * 60 * 1000
    private const val BYTES_PER_MB = 1024L * 1024L

    /** 正缓存有效期（毫秒）。0 天（或负数）→ 永不过期。 */
    fun positiveTtlMs(s: Settings): Long =
        if (s.cacheTtlDays <= 0) Long.MAX_VALUE else s.cacheTtlDays * MS_PER_DAY

    /** 负缓存有效期（毫秒）。0 天（或负数）→ 永不过期。 */
    fun negativeTtlMs(s: Settings): Long =
        if (s.cacheNegativeTtlDays <= 0) Long.MAX_VALUE else s.cacheNegativeTtlDays * MS_PER_DAY

    /** 磁盘缓存文件数上限。0（或负数）→ 不限。 */
    fun maxFiles(s: Settings): Int =
        if (s.cacheMaxFiles <= 0) Int.MAX_VALUE else s.cacheMaxFiles

    /** 磁盘缓存体积上限（字节）。0 MB（或负数）→ 不限。 */
    fun maxBytes(s: Settings): Long =
        if (s.cacheMaxMegabytes <= 0) Long.MAX_VALUE else s.cacheMaxMegabytes * BYTES_PER_MB

    /** 是否启用任何容量淘汰（两项都不限时可以直接跳过目录扫描）。 */
    fun hasCapacityLimit(s: Settings): Boolean =
        s.cacheMaxFiles > 0 || s.cacheMaxMegabytes > 0

    /** 把字节数格式化成人看得懂的单位（高级页显示当前占用用）。 */
    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(
            java.util.Locale.US, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0,
        )
        bytes >= 1024L * 1024L -> String.format(
            java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0,
        )
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}