/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

/**
 * 资源释放的**分步执行与诊断**（v1.19.195 抽出）。
 *
 * ## 修复前的写法，以及它掩盖了什么
 *
 * `MusicHapticsService.releaseCapture()` 原来是：
 *
 * ```kotlin
 * runCatching { captureSession?.stop() }
 * captureSession = null
 * runCatching { projection?.stop() }
 * projection = null
 * ```
 *
 * 四个问题叠在一起：
 *
 * 1. **异常被静默吞掉**。`AudioRecord.release()` 在某些 ROM 上会抛
 *    `IllegalStateException`（"release() called on an uninitialized AudioRecord"）。
 *    吞掉之后没有任何痕迹 —— 用户报"关掉后仍在采集"时完全无从下手。
 *
 * 2. **引用先清空再看结果**。`captureSession = null` 在 `stop()` 之后无条件执行，
 *    所以即使 `stop()` 失败，外部也查不到那个还活着的对象。
 *
 * 3. **一步失败不阻止后续清理**。这一点原实现靠"每步各自 runCatching"侥幸成立，
 *    但没有断言守它 —— 新加一步清理的人可能写成"失败就 return"。
 *
 * 4. **"请求停止"与"释放成功"混为一谈**。状态里只有一个 DISABLED，
 *    无法区分"用户点了关闭"和"真的释放干净了"。
 *
 * ## 现在
 *
 * [ReleaseLedger] 按顺序执行一组具名步骤，每步独立捕获异常并记录，
 * 最后给出一个**可读的结论**。它不依赖 Android，纯 JVM 可测。
 *
 * ## 不做什么
 *
 * 它**不**重试、不延迟、不吞掉"关键步骤失败"的严重性 —— 只是把
 * "发生了什么"如实记录下来，交给调用方决定怎么呈现。
 * 资源释放是尽力而为：做不全也不该让 App 崩溃（用户点关闭不该看到崩溃）。
 */
internal class ReleaseLedger {

    /** 单个步骤的执行结果。 */
    data class Step(
        /** 步骤名（诊断用，如 "captureSession.stop"）。 */
        val name: String,
        /** true = 执行成功（含"本来就没东西要释放"）。 */
        val ok: Boolean,
        /** 失败时的异常摘要；成功时 null。 */
        val error: String? = null,
    )

    private val steps = mutableListOf<Step>()

    /**
     * 执行一个释放步骤，捕获异常但不中断后续步骤。
     *
     * @param name 步骤名，会出现在诊断信息里
     * @param block 实际释放动作。**抛异常也算这一步失败**，不会向上冒泡
     * @return 本步是否成功
     *
     * ## 为什么"没有对象可释放"算成功
     *
     * 重复 stop 是正常路径（ACTION_STOP → stopSelf → onDestroy 三条路都会到）。
     * 第二次进来时 `null` 是**预期状态**，报成失败会让诊断信息永远带着噪声，
     * 真正的失败反而被淹没。
     */
    fun step(name: String, block: () -> Unit): Boolean {
        val result = runCatching { block() }
        val failure = result.exceptionOrNull()
        val ok = failure == null
        steps += Step(
            name = name,
            ok = ok,
            // 只记异常类型与消息，不记堆栈 —— 这个字符串会进 UI 状态。
            error = failure?.let { "${it.javaClass.simpleName}: ${it.message ?: ""}" },
        )
        return ok
    }

    /** 全部步骤是否都成功。 */
    val allOk: Boolean get() = steps.all { it.ok }

    /** 失败的步骤（用于诊断展示）。 */
    fun failures(): List<Step> = steps.filter { !it.ok }

    /**
     * 一行诊断摘要；全部成功时返回 null（不污染状态）。
     *
     * 例：`captureSession.stop: IllegalStateException: release() called on uninitialized`
     *
     * ## 为什么全成功时返回 null 而不是 "ok"
     *
     * 这个值最终会写进 `MusicHapticsStatus.captureDetail`。那个字段在
     * 正常状态下必须是 null —— 否则界面上会一直挂着一句无害的技术信息，
     * 用户会以为有问题。只有真出问题时才值得占一行。
     */
    fun summaryOrNull(): String? {
        val bad = failures()
        if (bad.isEmpty()) return null
        return bad.joinToString("; ") { s ->
            if (s.error != null) "${s.name}: ${s.error}" else s.name
        }
    }

    /** 已执行的步骤（测试用）。 */
    fun recorded(): List<Step> = steps.toList()
}