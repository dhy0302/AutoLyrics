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
     * 请求开始一轮（**单一入口**，v1.19.92 第七轮重做）。
     *
     * ## 修复前的 lost-wakeup（真实存在）
     *
     * 修复前有三个分离的入口，且**用的是两套不同的同步协议**：
     *
     * ```kotlin
     * fun tryBegin(): Boolean = inFlight.compareAndSet(false, true)   // CAS，不持锁
     * fun markPending() { pending.set(true) }                          // 原子写，不持锁
     * fun finishOrContinue(): Boolean = synchronized(stateLock) { ... } // 持锁
     * ```
     *
     * `tryBegin` 与 `markPending` **不参与 `stateLock`**，于是：
     *
     * ```
     * A: finishOrContinue 进入 lock，读到 pending = false
     * B: tryBegin() → inFlight 仍为 true → 失败
     * B: markPending() → pending = true   ← 落在 A 的判定之后、释放之前
     * A: inFlight = false，返回 false     ← A 退出了
     *    ⇒ pending = true 但**没有任何执行者** → 最后一次刷新永久丢失
     * ```
     *
     * 之前那版注释声称"把两件事做成一次 CAS 循环"就修好了 ——
     * 但 `finishOrContinue` 里根本没有 CAS，只有一把锁；
     * 而另外两个方法压根不碰那把锁。**注释与代码不符**。
     *
     * ## 现在：**所有状态转换都走同一把锁**
     *
     * 状态只有两个布尔量（`inFlight` / `pending`），任何"先读后写"的
     * 复合判断都必须在同一个临界区内完成。所以：
     *
     * | 操作 | 语义 |
     * | --- | --- |
     * | [requestBegin] | 没人跑 → 我来跑（返回 true）；有人在跑 → 标记 pending（返回 false） |
     * | [finishOrContinue] | 有 pending → 继续（返回 true）；没有 → 释放（返回 false） |
     *
     * 两个方法**都持 `stateLock`**，因此不存在"标记落在判定与释放之间"的窗口。
     *
     * ## 状态机不变量
     *
     * 1. `inFlight == true` ⟺ 有且只有一个执行者在跑
     * 2. `pending == true` ⟹ 接下来一定会有人消费它
     *    （要么当前执行者通过 [finishOrContinue] 消费，要么…
     *      不存在其他可能 —— 因为只有执行者退出时才检查 pending，
     *      而标记 pending 的前提是 inFlight 为 true，即必有执行者）
     * 3. `inFlight == false` ⟹ `pending == false`
     *    （[finishOrContinue] 释放前一定先清空 pending）
     *
     * 不变量 2 的证明：`markPending` 只在 `requestBegin` 看到
     * `inFlight == true` 时发生。那一刻存在一个执行者，而它退出时必经
     * `finishOrContinue`，在**同一把锁**内检查 pending。
     * 由于标记与检查互斥，pending 要么在检查前已置位（被消费），
     * 要么在检查后才置位 —— 而后者不可能，因为检查时若 inFlight 被置 false，
     * 后续 `requestBegin` 会**成功取得执行权**而不是标记 pending。
     *
     * @return `true` = 调用方取得了执行权，应开始跑；
     *         `false` = 已有执行者，本次请求已被记入 pending
     */
    fun requestBegin(): Boolean = synchronized(stateLock) {
        if (inFlight.get()) {
            // 有人在跑：只标记，不再启动第二个执行者
            pending.set(true)
            false
        } else {
            inFlight.set(true)
            // 取得执行权时清掉可能残留的 pending（理论上不该有，
            // 但保险 —— 见不变量 3）
            pending.set(false)
            true
        }
    }

    /**
     * 结束一轮：有 pending 就继续，否则释放执行权（**原子交接**）。
     *
     * @return `true` = 还有请求在等，调用方应**继续跑下一轮**（不要退出）；
     *         `false` = 已释放执行权，可以安全退出。
     */
    fun finishOrContinue(): Boolean = synchronized(stateLock) {
        if (pending.get()) {
            // 有人在我退出前请求了：消费掉，继续持有执行权
            pending.set(false)
            true
        } else {
            // 没有 pending：现在释放
            inFlight.set(false)
            false
        }
    }

    /**
     * 强制释放执行权（异常/取消路径用）。
     *
     * 与 [finishOrContinue] 的区别：**不消费 pending**，直接释放。
     * 用于"这一轮彻底失败，但仍有请求在等"的场景 ——
     * 释放后那些请求可以重新发起（[requestBegin] 会成功）。
     *
     * ⚠️ 正常路径请用 [finishOrContinue]，它保证 pending 不被漏掉。
     */
    fun abandon() = synchronized(stateLock) {
        inFlight.set(false)
        pending.set(false)
    }

    /**
     * 把"这一轮没写成"重新记为待办（v1.19.169）。
     *
     * ## 为什么需要
     *
     * `requestBegin` 把请求记入 pending，等价于承诺「由当前执行者消费它」。
     * 但一轮刷新可能因为**跨批代号过期**而丢弃结果（`applySession` 返回 false）——
     * 那次消费就没有兑现，请求实际上消失了。
     *
     * 修复前没有这个方法，代价是：后台时 ticker 与通知回调密集交错，
     * 批刷新的结果被丢弃的比例实测 70%，而 `finishOrContinue` 已经把
     * pending 清成 false 并准备退出 —— **切歌后通知永久停在旧内容**。
     *
     * 现在调用方在结果被丢弃时调本方法，把 pending 重新置上，
     * 由紧接着的 [finishOrContinue] 继续消费。
     *
     * ⚠️ 只在"仍持有执行权"时调用才有意义；释放之后置 pending
     * 会让不变量 3（`inFlight == false` ⟹ `pending == false`）被破坏。
     */
    fun markPendingAgain() = synchronized(stateLock) {
        if (inFlight.get()) pending.set(true)
    }

    /** 当前是否有一轮在跑（诊断/测试用）。 */
    fun isInFlight(): Boolean = synchronized(stateLock) { inFlight.get() }

    /** 当前是否有 pending 未被消费（诊断/测试用，**不消费**）。 */
    fun hasPending(): Boolean = synchronized(stateLock) { pending.get() }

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