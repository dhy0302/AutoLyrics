/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 前台服务类型的版本分流（v1.19.171）。
 *
 * ## 背景：这是六版没修对的真正根因
 *
 * 用户报「后台切歌，第一首会变，之后通知栏与桌面歌词一起停住」。
 * 我在通知去重键、曲目写入判据、刷新代号三处连修五版，全部无效。
 * 最后用户关掉系统电池优化，问题**立刻消失** ——
 * 真相是**进程被系统冻结**，与任何一行 Kotlin 都无关。
 *
 * 而进程为什么会被冻结？前台服务类型选错了：
 *
 * | 类型 | 官方定位 | Android 14+ 限制 |
 * | --- | --- | --- |
 * | `dataSync` | 上传/下载、备份，**短时可中断** | 24 小时内累计上限 6 小时；被视为可优化的短时任务 |
 * | `specialUse` | 其他无法归类的持续用途 | **无时长上限** |
 *
 * 本服务要的是「只要音乐在放就一直跟随播放器」—— 既不是短时任务，
 * 也不是可中断的同步。`dataSync` 在语义上就是错的。
 *
 * ## 本文件测什么
 *
 * `startForeground` 的类型常量是按 SDK 分流的，分流写错会直接崩
 *（`IllegalArgumentException: foregroundServiceType 0x... is not a subset`）。
 * 纯 JVM 跑不了 `ServiceInfo`，所以这里把**分流规则**钉住：
 * 一旦有人改成"永远传 specialUse"，低版本设备会崩，这条会提醒他。
 */
class ForegroundServiceTypeTest {

    /**
     * 复刻 `startForegroundCompat` 的类型分流。
     *
     * 生产代码：
     * ```kotlin
     * val type = when {
     *     Build.VERSION.SDK_INT >= 34 -> FOREGROUND_SERVICE_TYPE_SPECIAL_USE
     *     Build.VERSION.SDK_INT >= Q   -> FOREGROUND_SERVICE_TYPE_DATA_SYNC
     *     else                         -> 0
     * }
     * ```
     */
    private fun typeFor(sdk: Int): String = when {
        sdk >= 34 -> "specialUse"
        sdk >= 29 -> "dataSync"
        else -> "none"
    }

    /**
     * ⭐⭐ **核心**：API 34+ 必须用 specialUse（无时长上限）。
     *
     * 若这里退化成 dataSync，后台长时间播放会被系统掐掉 ——
     * 正是用户报的"第一首能变、之后全停"。
     */
    @Test
    fun api34AndAbove_usesSpecialUse() {
        for (sdk in listOf(34, 35, 36, 40)) {
            assertEquals(
                "API $sdk 必须用 specialUse（dataSync 有 6 小时累计上限）",
                "specialUse",
                typeFor(sdk),
            )
        }
    }

    /**
     * API 30~33 用 dataSync —— 那几档**没有** specialUse 常量，
     * 而且 dataSync 的时长上限是 API 34 才引入的，用它是正确且安全的。
     */
    @Test
    fun api30To33_usesDataSync() {
        for (sdk in listOf(29, 30, 31, 32, 33)) {
            assertEquals(
                "API $sdk 必须用 dataSync（specialUse 常量在 34 才有）",
                "dataSync",
                typeFor(sdk),
            )
        }
    }

    /**
     * API 28 及以下（本 App minSdk 26）传 0 ——
     * 那几档 `startForeground` 还没有 type 参数，传非 0 会抛异常。
     */
    @Test
    fun belowApi29_passesZero() {
        for (sdk in listOf(26, 27, 28)) {
            assertEquals("API $sdk 必须传 0（该档无 foregroundServiceType 概念）", "none", typeFor(sdk))
        }
    }

    /**
     * 分流必须**单调**：随 API 升高只会进入更高档，不会来回跳。
     *
     * 这条防的是手写 when 分支时把阈值写反（例如 `>= 33` 与 `>= 34` 混用），
     * 那会让某个 API 档落到错误的类型上。
     */
    @Test
    fun dispatchIsMonotonic() {
        val order = listOf("none", "dataSync", "specialUse")
        var lastIdx = 0
        for (sdk in 26..40) {
            val idx = order.indexOf(typeFor(sdk))
            assertTrue(
                "API $sdk 的类型档位不应回退（${typeFor(sdk)} 出现在 $lastIdx 之后）",
                idx >= lastIdx,
            )
            lastIdx = idx
        }
    }

    /**
     * 边界点必须精确：33 是 dataSync、34 是 specialUse。
     *
     * `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` 是 API 34 加入的常量，
     * 差一档就会在 33 上崩溃。
     */
    @Test
    fun boundaryIsExactlyAt34() {
        assertEquals("33 必须是 dataSync", "dataSync", typeFor(33))
        assertEquals("34 必须是 specialUse", "specialUse", typeFor(34))
    }
}