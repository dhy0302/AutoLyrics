/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

/**
 * 容量设置的**变化检测**（v1.19.79 第六轮新增，P0-A）。
 *
 * ## 为什么单独抽出来
 *
 * 修复前的防抖逻辑是 Compose 里的三段串联：
 * ```
 * LaunchedEffect(s.cacheMaxFiles, s.cacheMaxMegabytes) {
 *     snapshotFlow { ... }.drop(1).debounce(400).collect { prune() }
 * }
 * ```
 * 它**从未执行过**（原因见 [CapacityChangeTracker] 的说明），
 * 而这种"三段 flow 组合"在测试里很难直接验证 —— 必须起 Compose 运行时。
 *
 * 把"哪些变化该触发清理"的判定抽成这个纯类，
 * 生产代码（`AdvancedPage`）与测试**跑同一份逻辑**。
 *
 * ## 职责边界
 *
 * - **本类**：判断"这次变化是否需要触发清理"
 * - **Compose 层**：`snapshotFlow` + `debounce`（时序节流，不是业务判断）
 *
 * 两者分开后，"防抖有没有生效"这件事可以在纯 JVM 上验证规则，
 * 而 Compose 的 debounce 属于框架行为（由 Compose 自己保证）。
 */
class CapacityChangeTracker(initialFiles: Int, initialMegabytes: Int) {

    private var lastFiles = initialFiles
    private var lastMegabytes = initialMegabytes

    /**
     * 登记一次观测到的容量值，返回**是否需要触发清理**。
     *
     * 判据：与上次已处理的值不同（两项**分别**比较 ——
     * 任务书 P0-A 第 6 条要求"两项设置必须分别生效"）。
     *
     * 什么时候返回 false：
     * - 与上次相同（`distinctUntilChanged` 之后的重组残留、或同一值重复到达）
     * - 首次调用（构造时的初始值就是"已处理"，
     *   进入页面不该立刻清一次 —— 这是原来 `drop(1)` 想表达的意思）
     *
     * ⚠️ 只判断"变了没"，**不做时间节流**。节流交给 `debounce`。
     * 把两件事混在一起（像修复前那样）正是那个 bug 的一部分。
     */
    fun onObserved(files: Int, megabytes: Int): Boolean {
        if (files == lastFiles && megabytes == lastMegabytes) return false
        lastFiles = files
        lastMegabytes = megabytes
        return true
    }

    /** 当前已处理的基线（诊断/测试用）。 */
    fun baseline(): Pair<Int, Int> = lastFiles to lastMegabytes
}