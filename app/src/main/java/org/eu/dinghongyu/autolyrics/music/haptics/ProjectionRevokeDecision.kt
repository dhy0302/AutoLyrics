/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

/**
 * MediaProjection 撤销回调的**状态决策**（v1.19.195 抽出，任务书 5.4）。
 *
 * ## 它解决什么问题
 *
 * 用户从系统投屏指示器撤销、和我们自己调 `projection.stop()`，
 * **走的是同一个回调** `MediaProjection.Callback.onStop()`。
 *
 * 不加区分的话，用户点「关闭音乐触感」会看到：
 *
 * ```
 * 投影授权已失效，需重新授权
 * ```
 *
 * —— 而那正是他自己关的。这条错误提示会让人以为权限坏了、去系统设置里
 * 反复重授权，却怎么都好不了。
 *
 * ## 修复前后的测试状态
 *
 * `MusicHapticsServiceTest` 里原来有三条**纯反射**测试：
 *
 * ```kotlin
 * getDeclaredField("stoppingByUser")   // 字段存在吗？
 * getDeclaredField("stopped")          // 字段存在吗？
 * getDeclaredField("lyricFallbackJob") // 字段存在吗？
 * ```
 *
 * 它们只能证明"字段还在"，**证明不了"判断对不对"**。而这条判断的
 * 后果是用户看到一句错误的提示 —— 字段名对不对完全不影响它。
 *
 * 现在判据抽到这里，测试可以直接问：**这个组合应该写什么状态？**
 *
 * ## 为什么不抽成"服务的行为"而是"决策"
 *
 * 真行为需要 `MediaProjection` 与 `Service` 实例，纯 JVM 构造不出来。
 * 但决策本身依赖的输入只有两个布尔值 —— 把它抽出来之后，
 * 剩下的部分（真的去写状态、真的 stopSelf）是机械的执行，不需要测试
 * 去重复验证"赋值语句有没有执行"。
 *
 * 这是任务书 9.1 说的"抽取应有明确收益"：不是把所有代码都抽成小函数，
 * 而是把**判断**与**执行**分开，让判断可测。
 */
internal object ProjectionRevokeDecision {

    /** 撤销回调应该产生的后果。 */
    enum class Outcome {
        /** 我们自己发起的停止：什么都不做，调用方负责后续清理与状态。 */
        IGNORE,

        /**
         * 外部撤销（用户从系统指示器关掉 / 系统终止）：
         * 释放资源、写 `PROJECTION_REVOKED` + 提示重新授权、`stopSelf`。
         */
        REPORT_REVOKED,
    }

    /**
     * 给定状态，决定撤销回调该做什么。
     *
     * @param stoppingByUser 这次停止是否由我们自己发起
     *   （`releaseCapture()` 在调 `projection.stop()` **之前**置 true）
     *
     * ## 为什么只有一个输入
     *
     * 想加第二个判据时先想清楚：**是否"我们发起的"已经足以决定一切？**
     * 目前是。多加一个布尔会让状态空间变成 4 种组合，而其中两种
     * 是互相矛盾的（"我们发起"却又"要报告撤销"）。
     *
     * 这个函数故意保持单输入，就是为了让"不可能存在矛盾组合"
     * 这件事在类型层面成立。
     */
    fun decide(stoppingByUser: Boolean): Outcome =
        if (stoppingByUser) Outcome.IGNORE else Outcome.REPORT_REVOKED
}

/**
 * 清理流程的**幂等闸门**（v1.19.195 抽出，任务书 5.4）。
 *
 * ## 它守的是什么
 *
 * `stopEverything()` 有三条路径会到达：
 *
 * ```
 * ACTION_STOP（用户点关闭）
 *   └→ stopForeground + stopSelf → onDestroy → stopEverything
 * 直接 onDestroy（系统回收服务）
 * onStop 里 stopSelf → onDestroy
 * ```
 *
 * 没有闸门时清理会执行 2~3 次。目前每步都包了 `runCatching`，重复执行
 * 侥幸不出错 —— 但这意味着**任何新增清理步骤都必须自己保证幂等**，
 * 而"自己保证"这件事没有任何机制强制。
 *
 * ## 为什么不做成 setOnce 之类的高级结构
 *
 * 闸门的语义只是"第一次进来时返回 true，之后 false"。抽出来的价值不在
 * 复杂度，而在**它能被测试**：原来的 `stopped` 字段只有一条反射测试
 * 确认"字段存在且是 Boolean"，完全没验证"第二次会不会真的跳过"。
 *
 * 用法：
 * ```kotlin
 * if (!gate.tryEnter()) return
 * // 清理……
 * ```
 */
internal class CleanupGate {

    private var entered = false

    /**
     * 尝试进入清理流程。
     *
     * @return true = 本次是**第一次**进入，调用方应执行清理；
     *   false = 已经清理过，调用方应立即返回
     *
     * ## 为什么是"进入即标记"而不是"做完才标记"
     *
     * 若等清理做完再标记，清理中途抛异常（或服务被系统杀掉）时标记
     * 永远不会置位 —— 下一次进来会重新跑一遍，其中可能包含
     * 已经部分完成的副作用。进入即标记保证**最多执行一次**，
     * 这是幂等闸门应有的语义。
     */
    fun tryEnter(): Boolean {
        if (entered) return false
        entered = true
        return true
    }

    /**
     * 重置闸门，允许下一次清理再次执行。
     *
     * ## 为什么必须有它
     *
     * 服务实例**会被复用**：`ACTION_START` 可以在同一次 `onCreate` 之后
     * 再来（用户关掉再打开）。若闸门一直是"已进入"，那第二次开启后的
     * 关闭就会**完全没反应** —— 用户点了关闭，什么都没发生。
     *
     * 这正是 v1.20.4 在 `onStartCommand` 里做 `stopped = false` 的原因。
     * 抽出来之后语义更清楚：那是"重新开始一轮生命周期"，不是随便清个标记。
     */
    fun reset() {
        entered = false
    }

    /** 供测试与诊断读取。 */
    val hasEntered: Boolean get() = entered
}