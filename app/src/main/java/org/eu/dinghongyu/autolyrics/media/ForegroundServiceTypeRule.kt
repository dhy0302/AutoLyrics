/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

/**
 * 前台服务类型的**版本分流规则**（v1.19.194 抽出）。
 *
 * ## 为什么单独抽成对象
 *
 * 这段规则原先内联在 `LyricsForegroundService.startForegroundCompat()` 里，
 * 而测试 `ForegroundServiceTypeTest` 自己又抄了一份 `typeFor(sdk)`。
 * 两份代码一旦分叉，测试照样全绿 —— 而后果是**设备崩溃**：
 *
 * ```
 * IllegalArgumentException: foregroundServiceType 0x00000001
 *   is not a subset of foregroundServiceType attribute 0x40000000
 * ```
 *
 * 这个回归真实发生过（build249 → build255），且六版没被发现，
 * 因为当时的模拟器测试在"跑 0 条"。一个不能失败的重叠测试比没有测试更糟：
 * 它让人相信这块被守住了。
 *
 * 抽出来之后：**生产与测试调用同一个函数**，分叉不可能再隐藏。
 *
 * ## 为什么用 `Int` 而不是 `ServiceInfo` 常量
 *
 * `ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE` 是编译期常量
 * （`const val`），JVM 测试里可以直接引用，不需要 Android 运行时。
 * 但 `ServiceInfo` 类本身在单元测试的 classpath 里是可用的
 *（`android.jar` 的 stub 提供静态常量），所以这里直接用真实常量值，
 * 不自己定义"1"和"0x40000000"这类魔数 —— 那等于换了个地方镜像。
 *
 * ## 不变量
 *
 * 1. **单调**：SDK 越高，档位不会回退。
 * 2. **边界精确在 34**：33 是 dataSync、34 是 specialUse。
 *    `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` 是 API 34 才加入的常量，
 *    差一档就在 33 上崩溃。
 * 3. **API 28 及以下传 0**：那几档 `startForeground` 没有 type 参数。
 *
 * ## 与 Manifest 的强耦合
 *
 * Android 要求传进去的类型是 Manifest 声明类型的**子集**。
 * 所以 `AndroidManifest.xml` 里那个 `service` 必须同时声明
 * `specialUse|dataSync` —— 只写一个，另一档的设备启动就崩。
 * `ForegroundServiceTypeTest.manifestMustDeclareEveryDispatchedType`
 * 守这条，且它是从 Manifest 文件里读实际声明，不是抄一份字符串。
 */
internal object ForegroundServiceTypeRule {

    /** API 34：引入 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` 的那一版。 */
    const val API_SPECIAL_USE = 34

    /** API 29（Q）：引入 `FOREGROUND_SERVICE_TYPE_DATA_SYNC` 的那一版。 */
    const val API_DATA_SYNC = 29

    /**
     * 给定 SDK 版本，返回 `startForeground` 应传的 type 位掩码。
     *
     * @param sdk `Build.VERSION.SDK_INT`
     * @return 0 表示不传 type（API 28 及以下）
     */
    fun typeFor(sdk: Int): Int = when {
        sdk >= API_SPECIAL_USE -> android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        sdk >= API_DATA_SYNC -> android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        else -> 0
    }

    /**
     * 该 SDK 上 type 的**可读名称**（供测试断言与诊断日志）。
     *
     * 单独一个函数而不是在测试里写 `when`：一旦 [typeFor] 增加了新档位，
     * 这里会因为 `else` 落到 "unknown" 而在测试里立刻暴露。
     */
    fun nameFor(sdk: Int): String = when (typeFor(sdk)) {
        0 -> "none"
        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC -> "dataSync"
        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE -> "specialUse"
        else -> "unknown"
    }

    /**
     * 代码在 `[26, MAX_SDK]` 上会 dispatch 的**全部**非零 type（供 Manifest 校验）。
     *
     * 上界取 40 是刻意的余量：Android 版本号会继续涨，而这段规则在
     * 新版本上同样走 `>= 34` 分支。真正的意图是"覆盖所有可能的档"，
     * 不是"精确到当前最新版"。
     */
    fun dispatchedTypes(maxSdk: Int = 40): Set<Int> =
        (26..maxSdk).map { typeFor(it) }.filter { it != 0 }.toSet()
}