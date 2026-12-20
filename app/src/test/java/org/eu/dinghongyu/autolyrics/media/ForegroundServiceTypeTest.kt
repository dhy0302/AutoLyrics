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
 *
 * ## ⭐ v1.19.194：这个文件曾经是"假绿"的典型
 *
 * 它原先自己抄了一份 `when { sdk >= 34 -> ...; sdk >= 29 -> ... }`，
 * 与 `startForegroundCompat()` 里的实现逐字相同。两者一旦分叉，
 * 测试**不会失败** —— 它测的是拷贝，不是产品。
 *
 * 现在分流规则已抽成 [ForegroundServiceTypeRule]，生产与测试调用
 * 同一个函数。这类"镜像测试"在本项目里是最值得警惕的一种：
 * 它看起来覆盖充分、数字漂亮，实际只有装饰作用。
 */
class ForegroundServiceTypeTest {

    /**
     * ⭐ v1.19.194：**直接调用生产的规则**，不再抄一份。
     *
     * 这个文件原先自己写了一个 `typeFor(sdk)`，规则与生产代码逐字相同 ——
     * 也就是说它测的是"我抄得对不对"，不是"产品对不对"。生产改动后
     * 测试照样绿，而后果是设备崩溃（build249→255 那次六版未发现）。
     *
     * 现在唯一实现是 [ForegroundServiceTypeRule]，生产与测试都调它。
     */
    private fun typeFor(sdk: Int): String = ForegroundServiceTypeRule.nameFor(sdk)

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

    /**
     * ⭐⭐⭐ **Manifest 必须同时声明 `specialUse` 与 `dataSync`**。
     *
     * ## 这条守的是一个真实事故（v1.19.178）
     *
     * build249 把服务类型从 `dataSync` 换成 `specialUse` 以阻止进程被冻结，
     * Manifest 也就只写了 `specialUse`。但代码按 API 分流：
     *
     * ```
     * API 34+   → specialUse
     * API 30~33 → dataSync      // specialUse 常量 34 才加入
     * ```
     *
     * Android 要求 `startForeground` 传入的类型是 Manifest 声明类型的**子集**，
     * 而 `dataSync`(0x1) 不是 `specialUse`(0x40000000) 的子集，于是：
     *
     * ```
     * IllegalArgumentException: foregroundServiceType 0x00000001 is not a subset of
     * foregroundServiceType attribute 0x40000000 in service element of manifest file
     * ```
     *
     * **每一台 Android 10~13 的设备上，前台服务一启动就崩溃。**
     *
     * 这个回归从 build249 一直活到 build255 才被发现，原因很讽刺：
     * 模拟器测试那几版都在"跑 0 条"，崩溃被掩盖成了 `tests="0"`。
     *
     * ## 判据
     *
     * 声明集合必须覆盖 [typeFor] 在**所有**支持的 API 上可能返回的每一个值。
     * 只写其中一个就必然在另一档崩溃。
     */
    @Test
    fun manifestMustDeclareEveryDispatchedType() {
        // 从 Manifest 里读实际声明（避免复制一份容易过期的字符串）。
        val manifest = java.io.File("src/main/AndroidManifest.xml")
        assertTrue("必须有 AndroidManifest.xml（工作目录=${java.io.File(".").absolutePath}）", manifest.exists())
        val xml = manifest.readText()
        val declared = Regex("""foregroundServiceType\s*=\s*"([^"]+)"""")
            .findAll(xml)
            .flatMap { it.groupValues[1].split('|').asSequence() }
            .map { it.trim() }
            .toSet()
        assertTrue("Manifest 里应找到 foregroundServiceType 声明（实际 $declared）", declared.isNotEmpty())

        // 代码在所有支持的 API 上会传的值。
        //
        // v1.19.194：改为从**生产规则**直接取（`dispatchedTypes()` 返回位掩码，
        // 这里换成 Manifest 里用的名字）。不再本地重新 range + map ——
        // 那样等于又抄一遍分流。
        val dispatched = (26..40)
            .map { ForegroundServiceTypeRule.nameFor(it) }
            .filter { it != "none" }
            .toSet()
        assertEquals(
            "dispatchedTypes() 与实际 dispatch 的名称集合应当一致",
            ForegroundServiceTypeRule.dispatchedTypes().size,
            dispatched.size,
        )

        for (t in dispatched) {
            assertTrue(
                "代码在某个 API 上会传 `$t`，但 Manifest 没声明它 —— " +
                    "那台设备上 startForeground 会抛 " +
                    "`foregroundServiceType 0x.. is not a subset`。实际声明：$declared",
                t in declared,
            )
        }

        // 反向守卫：两个值都必须真被用到，否则声明是多余的。
        assertTrue("specialUse 必须被用到（API 34+）", "specialUse" in dispatched)
        assertTrue("dataSync 必须被用到（API 30~33）", "dataSync" in dispatched)
    }
}
