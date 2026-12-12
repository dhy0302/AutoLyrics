/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

/**
 * 缓存清理与写入的**代号协调**（v1.19.79 第六轮新增，P1-E）。
 *
 * ## 解决的两个问题
 *
 * ### 1. 清理期间在途请求写回缓存
 *
 * ```
 * 请求 A 正在联网 → 用户点「清理全部缓存」→ A 返回并写缓存
 * → 清理被绕过，切回那首歌还是旧歌词
 * ```
 *
 * ### 2. 检查与写入之间的窗口
 *
 * 只判一次 epoch 再写是不够的：
 * ```
 * if (epoch != current) return     // ① 检查通过
 * // ← 清理恰好在此刻发生（epoch 递增 + 清空缓存）
 * disk.write(...)                  // ② 写入落在清理之后 → 污染
 * ```
 *
 * 所以 [writeIfCurrent] 把"校验 + 写入"放在**同一把锁**内，
 * 而 [bump] 用同一把锁，两者必然全序。
 *
 * ## 为什么单独抽成类
 *
 * `LyricRepository` 是 `object`，依赖 `Context` / `SettingsStore` / 真实源，
 * 纯 JVM 驱动不了 —— 提取成这样的小类后，并发协议本身就能被确定性测试。
 * 生产与测试跑**同一份代码**（不是镜像）。
 *
 * ## 为什么用 `synchronized` 而不是 CAS 循环
 *
 * 临界区内容是"读一个 int + 执行一段无挂起的写入回调"。
 * 用 CAS 需要把写入回调重试（可能产生重复写），而 `synchronized` 直接保证
 * 一次性完成。临界区不含网络、不含 `await`，纳秒级到毫秒级（小文件写）。
 *
 * ⚠️ **绝不允许在 [writeIfCurrent] 的回调里做网络请求或长时间挂起** ——
 * 那会把清理也一起卡住，违反"不引入跨网络长锁"的约束。
 */
internal class CacheEpochGuard {

    /** 代号。只在 [bump] 内递增，只在锁内读。 */
    private var epoch: Int = 0

    /** 保护 epoch 的读写与写入回调。 */
    private val lock = Any()

    /**
     * 取当前代号（请求入口调用）。
     *
     * **必须尽早取** —— 早于任何可能长期挂起的操作
     *（如 `ChineseConverter.awaitReady()`）。否则等待期间发生的清理
     * 会被误当成"清理之后"。
     */
    fun current(): Int = synchronized(lock) { epoch }

    /**
     * 递增代号并执行清理动作（清理入口调用）。
     *
     * 与 [writeIfCurrent] 互斥，所以"清理"与"写入"不会交错：
     * 要么写入先完成（其结果会被随后的清理清掉，无害），
     * 要么清理先完成、写入方看到新代号而放弃。
     *
     * @param alsoClear 在**同一临界区内**执行的清理动作（清内存缓存等）。
     *   放在锁内是为了让"代号已变"与"缓存已清"对外表现一致。
     */
    fun bump(alsoClear: () -> Unit = {}) {
        synchronized(lock) {
            epoch++
            alsoClear()
        }
    }

    /**
     * 仅当代号未变时执行写入。
     *
     * @param startedAt 请求开始时取的代号（[current]）
     * @return `true` = 已写入；`false` = 期间发生过清理，**已放弃写入**
     */
    fun writeIfCurrent(startedAt: Int, write: () -> Unit): Boolean {
        synchronized(lock) {
            if (startedAt != epoch) return false
            write()
            return true
        }
    }
}