/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.isPlainTextFallback
import org.eu.dinghongyu.autolyrics.util.CachePolicy
import org.eu.dinghongyu.autolyrics.util.Settings

/**
 * 进程内歌词缓存（64 槽 LRU），**带有效期**（v1.19.73 第五轮重写）。
 *
 * ## 修复前的问题：内存缓存完全绕过 TTL
 *
 * 原来是一个裸 `LinkedHashMap<String, LyricResult>`：
 * ```
 * private val memory = object : LinkedHashMap<String, LyricResult>(64, 0.75f, true) { ... }
 * private fun memoryGet(key: String): LyricResult? = memory[key]
 * ```
 *
 * `memoryGet` 命中就直接返回，**从不看设置里的有效期**。后果：
 *
 * - 用户把歌词有效期设为 1 天
 * - 某首歌进了内存缓存
 * - 进程连续运行超过 1 天（前台服务让它很容易做到）
 * - 再播这首歌 → 内存直接命中，返回**已经过期一天的结果**
 *
 * 负缓存同理：`LyricEngine.retryIfUnresolved()` 用 `forceRefresh = false`，
 * 会反复命中内存里的过期负缓存 —— 用户看到"这首歌永远是没歌词"。
 *
 * ## 现在
 *
 * 每条记录带创建时刻（[SystemClock.elapsedRealtime] 口径），
 * 命中时按结果形态选 TTL 判定：
 * - `lyric != null`（有时间轴）→ 正缓存 TTL
 * - `lyric == null`（确实没有）→ 负缓存 TTL
 * - 纯文本降级 → **不进内存**（与磁盘策略一致，见 [LyricRepository]）
 *
 * ## 为什么用 elapsedRealtime 而不是 currentTimeMillis
 *
 * 内存缓存只需在**当前进程生命周期内**算年龄，不需要跨重启。
 * `elapsedRealtime()` 不受用户改系统时间影响 —— 而 `currentTimeMillis()`
 * 会被改（往前调 → 全部瞬间过期；往后调 → 年龄变负数 → 永不过期）。
 * 磁盘缓存不同，它要跨重启，必须用可持久化时间（见 `LyricDiskCache`）。
 *
 * ## 为什么 TTL 从 [Settings] 实时读
 *
 * 任务书 3.2 第 9 条：「设置滑块发生变化后，下一次读取必须立即使用新策略」。
 * 若在构造时快照 TTL，用户改完设置要等进程重启才生效 —— 那就是缺陷。
 * 所以 [get] 每都把当前 `Settings` 传进来（调用方读 `SettingsStore.current()`）。
 *
 * ## 为什么保留 64 槽
 *
 * 64 槽是**进程内性能缓存**，量级与磁盘的 500 个文件上限完全不同层：
 * 前者省的是"切回上一首时的解析开销"，后者管的是磁盘空间。
 * 两者不该混为一个概念。
 */
internal class MemoryLyricCache(
    /** 容量。任务书 3.2 第 10 条：保留 64，除非有证据证明需要调整。 */
    private val capacity: Int = DEFAULT_CAPACITY,
    /**
     * 当前单调时钟（毫秒）。默认取 [android.os.SystemClock.elapsedRealtime]。
     *
     * 抽成函数是为了**可测**：测试可以注入一个可控时钟，
     * 不必 `Thread.sleep(几天的毫秒数)`。
     * 这是任务书十一「建议给时钟提供可注入接口」的直接落地。
     */
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {

    /**
     * 一条内存缓存记录。
     *
     * @param result 缓存的歌词结果
     * @param createdAtMs 写入时刻（[clock] 口径，单调）
     */
    private data class Entry(val result: LyricResult, val createdAtMs: Long)

    /**
     * 访问顺序 LRU（`accessOrder = true`）。
     *
     * 所有访问都必须在 [lock] 内 —— `LinkedHashMap` 非线程安全，
     * 而 `accessOrder = true` 的 `get` 会**修改内部链表**，
     * 并发读同样有风险（不是只读操作）。
     */
    private val lru = object : LinkedHashMap<String, Entry>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > capacity
    }

    private val lock = Any()

    /**
     * 读缓存。**命中且未过期**才返回；过期条目被移除并返回 null。
     *
     * @param settings 当前设置（实时读，不缓存快照）
     */
    fun get(key: String, settings: Settings): LyricResult? {
        val entry: Entry
        synchronized(lock) {
            entry = lru[key] ?: return null
        }
        // 过期判定放在锁外：它只读 entry 与 settings，不改共享状态。
        // 放锁内会拉长临界区，而这是热路径（每次 load 都会走）。
        val ttlMs = ttlFor(entry.result, settings)
        // CachePolicy 的约定是 **Long.MAX_VALUE = 不限**（不是 0）。
        // 显式判一下而不是靠"MAX_VALUE 减 age 也不会溢出"，因为后者
        // 依赖巧合成立，读代码的人看不出意图。
        if (ttlMs != Long.MAX_VALUE && ttlMs > 0) {
            val age = clock() - entry.createdAtMs
            // age < 0 理论上不会发生（单调时钟），但防御性处理：
            // 若真出现，按"已过期"处理而不是"永久有效"。
            // 静默地把它当有效，正是"时间异常导致缓存永不失效"那类 bug 的成因。
            if (age < 0 || age > ttlMs) {
                removeIfSame(key, entry)
                return null
            }
        }
        return entry.result
    }

    /**
     * 写缓存。
     *
     * ⚠️ **纯文本降级不进内存**（任务书 3.2 最后一条、10.1）。
     * 理由与磁盘一致：纯文本的价值在于"别的源可能更好"，
     * 一旦缓存就永久剥夺了后续找时间轴歌词的机会。
     */
    fun put(key: String, result: LyricResult, settings: Settings) {
        if (isPlainTextResult(result)) return
        synchronized(lock) {
            lru[key] = Entry(result, clock())
        }
    }

    /**
     * ⭐ **条件删除**：只有 map 里当前仍是这一个（同一对象引用）时才删。
     *
     * ## 修复的误删竞态（v1.19.79 第六轮，P2-F）
     *
     * 修复前：
     * ```
     * synchronized(lock) { entry = lru[key] }      // ① 拿到旧 Entry
     * // 锁外判过期…
     * synchronized(lock) { lru.remove(key) }        // ② 无条件按 key 删
     * ```
     *
     * 交错：
     * ```
     * A: ① 拿到旧 Entry（已过期）
     * B: put(key, 新 Entry)          ← 有效的新值写入
     * A: ② lru.remove(key)            ← 把 B 刚写的新值删掉
     * ```
     * 结果是"刚缓存好的结果被一个正在过期的旧读取顺手删掉" ——
     * 用户视角是"偶发地刚取到的歌词立刻又没了"。
     *
     * ## 为什么用身份比较而不是 equals
     *
     * [Entry] 是 private data class，`equals` 比较字段值。
     * 若新旧两条恰好字段相同（同一首歌同一来源重取），equals 为 true →
     * 仍会误删。**引用相等**才是"还是不是同一条记录"的正确判据。
     *
     * ## 为什么不算破坏 LRU 顺序
     *
     * 只做一次 `remove`，`accessOrder` 链表按标准语义更新，无特殊处理。
     */
    private fun removeIfSame(key: String, expected: Entry) {
        synchronized(lock) {
            if (lru[key] === expected) lru.remove(key)
        }
    }

    /** 移除单条（pin 失败、清理、强制刷新时用）。 */
    fun remove(key: String) {
        synchronized(lock) { lru.remove(key) }
    }

    /** 清空（「清理全部缓存」时用，任务书 7.2）。 */
    fun clear() {
        synchronized(lock) { lru.clear() }
    }

    /** 当前条目数（诊断/测试用）。 */
    fun size(): Int = synchronized(lock) { lru.size }

    /** key 是否仍在表里（测试用，不做 TTL 判定）。 */
    fun containsKey(key: String): Boolean = synchronized(lock) { lru.containsKey(key) }

    private fun ttlFor(result: LyricResult, settings: Settings): Long =
        if (result.lyric != null) {
            CachePolicy.positiveTtlMs(settings)
        } else {
            CachePolicy.negativeTtlMs(settings)
        }

    /**
     * 结果是否为纯文本降级。
     *
     * v1.19.79 第六轮（P2-M）：判据本身已提取到 `Lyric.isPlainTextFallback()`
     * 这个**唯一实现**，这里只负责"解出 lyric 并处理 null"。
     *
     * 特意改名为 `isPlainTextResult` 而不是继续叫 `isPlainTextFallback`：
     * 后者与扩展函数同名（接收者类型不同、能编译通过），
     * 但读代码时容易混——尤其 `result.lyric?.isPlainTextFallback()`
     * 这一行里会同时出现两个名字极为相似的函数。
     */
    private fun isPlainTextResult(result: LyricResult): Boolean =
        result.lyric?.isPlainTextFallback() ?: false

    companion object {
        const val DEFAULT_CAPACITY = 64
    }
}