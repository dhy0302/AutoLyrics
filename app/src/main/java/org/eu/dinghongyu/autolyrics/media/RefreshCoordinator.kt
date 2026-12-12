/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 播放状态刷新的**调度与顺序保证**（v1.19.73 第五轮新增）。
 *
 * ## 为什么单独抽出来
 *
 * 这个类承载三件事，全部是纯逻辑、无 Android 依赖：
 *
 * 1. **合并密集触发**：通知回调可能每秒来一次，不能每次都排一个任务
 * 2. **补跑不丢**：合并时必须保证"最后一个请求最终会被执行"
 * 3. **代号顺序**：先发起但后完成（Binder 慢）的查询，结果必须被丢弃
 *
 * 抽成独立类是**为了可测**（任务书 9.2「禁止测试复制生产逻辑」）：
 * 之前 `RefreshCoordinatorTest` 里我写的是一份同步版镜像实现，
 * 测的是"我自己写的规则"，生产代码改了它不会失败 —— 那等于没测。
 *
 * 现在 `PlaybackMonitor` 内部持有这个类的实例，测试也直接用它。
 * 两边跑的是**同一份代码**。
 *
 * ## 三个状态量的关系
 *
 * ```
 * inFlight ──请求到来──> 已经在跑？ ──是──> pending = true（只标记，不新建）
 *      │                      │
 *      └──否──────────────────┴──> 开始跑：inFlight = true
 *
 * 每轮结束时：pending 为 true → 再跑一轮；否则 inFlight = false 退出
 * ```
 *
 * ## 线程安全
 *
 * - [inFlight] 的 0→1 转换必须是**原子 CAS**，否则两个线程可能同时认为
 *   "没有人在跑"，各自启动一轮 —— 那就回到修复前"排队几十个协程"的状态
 * - [pending] 用 AtomicBoolean 而非普通 Boolean：写入在任意触发线程，
 *   读取在运行轮次的线程
 * - [generation] 用 AtomicInteger：每次 [newGeneration] 必须拿到唯一递增值
 */
internal class RefreshCoordinator {

    /**
     * 刷新代号。单调递增，**每次 update 都领一个新号**。
     *
     * 为什么是 update 层而不是 refresh 层：ticker（每秒）、会话变更回调、
     * refreshArtwork 都可能直接调 update()，它们互相之间也会竞争。
     * 只在 refresh 层分配代号，那些路径就绕过了保护。
     */
    private val generation = AtomicInteger(0)

    /** 是否有一轮正在执行。 */
    private val inFlight = AtomicBoolean(false)

    /**
     * 保护「释放执行权 + 检查 pending」这一对操作的原子性。
     *
     * 只有 [finishOrContinue] 用它。临界区内只有布尔读写，无挂起无 IO。
     */
    private val stateLock = Any()

    /** 是否有请求在等待补跑（合并后最多保留一个）。 */
    private val pending = AtomicBoolean(false)

    /**
     * 尝试开始一轮。
     *
     * @return `true` = 调用方取得了执行权，应执行 [runLoop]；
     *         `false` = 已有一轮在跑，本次请求已被合并（只留下 pending 标记）
     *
     * ⚠️ 必须是 CAS：两个线程同时请求时，只有一个能拿到执行权。
     * 用 `if (!inFlight) { inFlight = true }` 会让两者都通过。
     */
    fun tryBegin(): Boolean = inFlight.compareAndSet(false, true)

    /** 标记"还有请求在等"，当前轮结束后要补跑。线程安全。 */
    fun markPending() {
        pending.set(true)
    }

    /**
     * 当前轮是否应该再跑一轮（即期间又来了请求）。
     *
     * 调用会**消费** pending 标记：返回 true 的同时把它清掉，
     * 这样连续多轮不会因为一次标记而无限循环。
     *
     * ⚠️ 单独使用它有 lost-wakeup 风险，见 [finishOrContinue]。
     */
    fun consumePending(): Boolean = pending.getAndSet(false)

    /** 结束执行权。必须在 finally 里调，否则一次异常就会永久卡住。 */
    fun finish() {
        inFlight.set(false)
    }

    /**
     * ⭐ **原子交接**：结束本轮执行权，并告知"是否还有请求在等我继续"。
     *
     * ## 修复的 lost-wakeup（v1.19.79 第六轮，P1-D）
     *
     * 修复前 `requestRefresh` 是：
     * ```
     * do { update() } while (consumePending())
     * ...
     * finally { finish() }
     * ```
     *
     * `consumePending()` 与 `finish()` 是两个独立原子操作，中间存在窗口：
     *
     * ```
     * A: consumePending() → false        ← 循环判定退出
     * B: tryBegin() → false              ← 看到 inFlight 仍为 true
     * B: markPending()                   ← pending = true
     * A: finish()                        ← inFlight = false
     *    ↑ pending=true，但已无执行者 → 最后一次请求永久丢失
     * ```
     *
     * ## 现在
     *
     * 把"释放执行权"与"检查 pending"做成**一次** CAS 循环：
     * - 若 `inFlight` 为 true 且 pending 为 true → 由**当前执行者**继续跑
     *   （返回 true，inFlight 保持不动，交接在自己手里，不会丢）
     * - 若 `inFlight` 为 true 且 pending 为 false → 才真正释放（返回 false）
     *
     * ## 为什么不用两把锁或再加一个字段
     *
     * 状态只有两个布尔量，任何"先读后写"的复合判断都必须在一个原子区内完成。
     * 这里用 `synchronized` 而不是多次 CAS：临界区只有几次布尔读写，
     * 无挂起、无 IO，纳秒级。比手写多步 CAS 循环更易读、更不易错。
     *
     * @return `true` = 还有 pending，**调用方应继续跑下一轮**（不要退出）；
     *         `false` = 已释放执行权，可以安全退出。
     */
    fun finishOrContinue(): Boolean = synchronized(stateLock) {
        if (pending.get()) {
            // 有人在我退出前又请求了：先消费掉，继续持有执行权
            pending.set(false)
            true
        } else {
            // 没有 pending：现在释放。注意必须把 inFlight 置 false，
            // 否则后续请求永远只能 markPending。
            inFlight.set(false)
            false
        }
    }

    /**
     * 领取一个新代号。
     *
     * 语义：**调用发生在查询开始之前**。拿到代号后去读 Binder，
     * 写回前用 [isStale] 校验 —— 若期间有更新的 update 开始，自己就过期了。
     */
    fun newGeneration(): Int = generation.incrementAndGet()

    /**
     * 该代号是否已过期（有更新的 update 已经开始）。
     *
     * `!=` 而不是 `<`：代号单调递增，"等于当前值"才是唯一仍有写权限的那次。
     * 用 `!=` 即使将来出现回绕也不会误判为有效。
     */
    fun isStale(gen: Int): Boolean = gen != generation.get()
}