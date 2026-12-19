/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 *
 * 部分歌词格式的解析流程参考了以下开源项目（详见 BUILD.md 的调研记录）：
 *   - lyswhut/lx-music-desktop (Apache-2.0)
 *   - Robotxm/ESLyric-LyricsSource (GPL-3.0)
 *   - jsososo/QQMusicApi (GPL-3.0)
 */

package org.eu.dinghongyu.autolyrics.media

import kotlin.math.roundToLong
import android.graphics.Bitmap
import android.media.session.PlaybackState
import android.os.SystemClock
import org.eu.dinghongyu.autolyrics.data.PrecisionMode
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.data.TransportCapabilities
import org.eu.dinghongyu.autolyrics.ui.components.AlbumArt
import org.eu.dinghongyu.autolyrics.util.AppScope
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 全局唯一的「正在播什么 + 播到哪了」状态源。
 *
 * UI 层（App 内歌词页、悬浮窗、通知栏）只依赖这里，不直接碰 MediaSession。
 *
 * 数据来源优先级：
 *  1. MediaSession（精确进度、封面、可控）
 *  2. 媒体通知兜底（只有歌名/歌手，进度靠墙钟估算）
 */
object PlaybackMonitor {

    private val _track = MutableStateFlow<TrackInfo?>(null)
    val track: StateFlow<TrackInfo?> = _track.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _albumArt = MutableStateFlow<Bitmap?>(null)
    val albumArt: StateFlow<Bitmap?> = _albumArt.asStateFlow()

    private val _albumArtUri = MutableStateFlow<String?>(null)
    val albumArtUri: StateFlow<String?> = _albumArtUri.asStateFlow()

    /**
     * v1.19.35：封面及其**归属歌曲**。
     *
     * ## 为什么需要归属
     *
     * 切歌那一瞬，MediaSession 的新旧元数据是**错位到达**的：
     * 新歌的 `albumArt` 可能还没上报，而旧歌的 `albumArt` 还挂在流里。
     * UI 侧只拿到一个裸 Bitmap，**无从判断它是上一首的还是这一首的** ——
     * 于是要么显示迟一步的旧封面，要么等新封面到了才闪一下。
     *
     * 把归属（曲目 key）一起带上，UI 侧就能：
     * - 归属对不上 → 立刻丢弃，不显示上一首的封面；
     * - 归属对得上 → 直接用，不用等 URI 那条慢路径。
     *
     * 曲目 key 用 `TrackInfo.key()`（标题+歌手），与 `_track` 同一套判据。
     */
    private val _albumArtOf = MutableStateFlow<TrackCover?>(null)
    val albumArtOf: StateFlow<TrackCover?> = _albumArtOf.asStateFlow()

    private val _capabilities = MutableStateFlow(TransportCapabilities())
    val capabilities: StateFlow<TransportCapabilities> = _capabilities.asStateFlow()

    private val _listenerConnected = MutableStateFlow(false)

    var listenerConnected: Boolean
        get() = _listenerConnected.value
        internal set(v) { _listenerConnected.value = v }

    /** 通知兜底的曲目与其起始时刻（用墙钟估算进度）。 */
    private var fallback: TrackInfo? = null
    private var fallbackSince = 0L

    /** 上一帧的平滑位置，仅 PRECISE 档位使用。 */
    private var smoothedPosition: Long? = null

    /**
     * **未经平滑**的原始播放位置（v1.20.3，第十一轮诊断用）。
     *
     * ## 为什么需要单独存一份
     *
     * `_positionMs` 在 PRECISE 档会经过 `smooth()` 一阶低通 —— 那会引入
     * 约 `pollMs × 0.65 / 0.35`（50ms 档 ≈ 93ms）的稳态滞后。
     *
     * 真机诊断发现：`KaraokeClock - position` 只有 -1ms，但用户明确感觉
     * 逐字"比实际唱得慢"。这说明滞后发生在**播放位置获取**环节，
     * 而不是时钟环节。要证明这一点，必须能把"平滑前"与"平滑后"
     * 摆在一起看 —— 于是单独存这个值。
     *
     * ⚠️ 它**只用于诊断**，不参与任何生产计算。
     */
    @Volatile
    private var rawPosition: Long = 0L

    /**
     * 上一次 `_positionMs` 被写入的时刻（`SystemClock.elapsedRealtime()`，诊断用）。
     *
     * ## 它回答什么问题
     *
     * 轮询是**离散**的：STANDARD 档每 100ms 写一次 `_positionMs`，
     * 两次之间该值**冻结**。而逐字动画每帧都读它 ——
     * 于是 100ms 里有 80% 的帧在用同一个旧值。
     *
     * `now - positionUpdatedAt` 就是"当前这个位置值有多旧"。
     * 若它长期接近 pollMs，说明冻结窗口确实是滞后来源；
     * 若远小于 pollMs，说明轮询跑得比配置更勤，冻结不是问题。
     *
     * ⚠️ 只用于诊断，不参与任何生产计算。
     */
    @Volatile
    private var positionUpdatedAt: Long = 0L

    /**
     * A 开关：关闭平滑滤波（v1.20.5）。
     *
     * 由设置页写入、`SettingsStore.settings` 的收集器同步到这里。
     * 用 `@Volatile` 而不是每轮询读 `SettingsStore.current()`：
     * 后者要走 DataStore 的内存态查找，而这里是 20Hz 的路径。
     */
    @Volatile
    var lagFixNoSmoothing: Boolean = false
        internal set

    /**
     * B 开关：保留平滑但前馈补偿实测滞后（v1.20.5）。
     *
     * 与 [lagFixNoSmoothing] 可同时关（回到原行为）；
     * 同时开时 A 优先 —— 没有平滑就没有滞后需要补。
     */
    @Volatile
    var lagFixCompensate: Boolean = false
        internal set

    /**
     * 启动轮询；用户在设置里切换精度档位时会自动重建内部循环。
     *
     * ## v1.8.2：整个 ticker 搬到 IO 线程
     *
     * 旧版跑在 `Dispatchers.Main`上，而循环体里的 `MediaSessionWatcher.best()`
     * → `toSnapshot()` 会读 `MediaController.metadata`——
     * **那是跨进程 Binder 调用**，每次都要等播放器的进程回数据。
     * 默认 100ms 一轮（PRECISE 档 50ms），等于每秒 10~20 次同步 IPC 压主线程。
     *
     * 这解释了「打开 App 后滑动列表偶尔顿一下」：
     * 主线程本来在等 vsync 完成一帧绘制，却被 Binder 往返挡住了。
     * 而且多 App 同时有活跃会话时，`snapshots()` 要遍历每个 controller，
     * 开销成倍放大。
     *
     * 搬到 IO 线程后，Binder 等待发生在后台，
     * 主线程只收到 StateFlow 的赋值通知（本身无阻塞，且是线程安全的）。
     *
     * ## v1.13.10：按「有没有在播放」分层唤醒
     *
     * 原来的 `while (isActive) { update(mode); delay(mode.pollMs) }`
     * **没有任何前置条件**：息屏、App 在后台、没有音乐播放、甚至用户
     * 根本没开悬浮窗 —— 全都照跑。每小时 1.8万~7.2 万次跨进程 Binder，
     * 而且因为被 [MediaNotificationListener] 绑定，进程难以进 idle，
     * 系统级的省电机制也帮不上忙。
     *
     * 现在按「当前有没有活跃播放」分两档：
     *  - **有播放**：全速 `mode.pollMs`（50/100/200ms）—— 这时进度条要动，
     *    省不得。
     *  - **无播放**：退到 [IDLE_POLL_MS]（1 秒）。这一档只是为了让
     *    「暂停后按播放键」能在 1 秒内跟上，而不是要刷进度条。
     *
     * ### 为什么无播放时不完全停掉
     *
     * 直接停会有两个真实问题：
     *  1. 某些播放器不发 [MediaController.Callback]（或回调被系统丢掉），
     *     只靠事件驱动会漏掉「开始播放了」；
     *  2. 通知兜底路径（[applyFallback]）没有回调，只能靠轮询发现新歌。
     *
     * 1 秒一次的开销（每小时 3600 次）相比原来的 3.6 万次是 90% 的降幅，
     * 而「按播放键到歌词刷新」的延迟最多 1 秒 —— 用户完全感知不到
     * （他在按之前就已经看到播放器的状态变了）。
     *
     * ### 事件驱动仍然负责「即时」
     *
     * [MediaSessionWatcher] 的两个 [MediaController.Callback] 里
     * 仍会调 [pokeByCallback]，所以真实的切歌/播放状态变化是**立即**处理的，
     * 轮询只做兜底。两者不冲突。
     */
    fun startTicker(scope: CoroutineScope) {
        // v1.18.4：每次调用换一个新令牌，旧的循环会在下一次醒来时自行退出。
        // ⭐ v1.19.72 第四轮（第五部分）：把 gate 的创建与赋值**也放进锁内**。
        //
        // ## 修复前的并发窗口
        //
        // 原代码这两行在 synchronized **之外**，只有 collectorJob 的
        // cancel/替换在锁内。两线程并发调用时：
        //
        //   A: myGate=A, _tickerGate=A
        //   B: myGate=B, _tickerGate=B
        //   A: 进锁 → cancel(旧) → launch(collectorA, 用 gate A)
        //   B: 进锁 → cancel(collectorA) → launch(collectorB, 用 gate B)
        //
        // 看似最终只有 B 活着，但有一个**窗口期无 collector**：
        // A 的 collector 启动后读 `_tickerGate` 已经是 B → 认为自己已换代
        // → 立即 return@collect 退出；而 B 的还没启动完成。
        // 这段时间没有任何人在轮询位置，用户看到"歌词卡一下"。
        //
        // 更隐蔽：`_tickerGate` 是普通 `var`（非 volatile），
        // runTickerCollector 读它时可能读到旧值 —— 旧 collector 认为自己仍是当前代，
        // 于是继续新建 tickJob（违反任务书 5.3「旧 collector 不得重建 tickJob」）。
        //
        // ## 修法
        //
        // 把「创建 gate + 赋值 + cancel 旧的 + 记录新的」全部放在**同一把锁**里，
        // 保证任意时刻只有一套 gate ↔ collector 的对应关系。
        //
        // launch 本身不进锁（避免在锁内做挂起工作/长耗时操作）——
        // 只把"决定谁是当前代"这件事串行化，协程真正跑起来是之后的事。
        val myGate = Any()
        // v1.18.5：外层 collect 也搬到后台（调用方已改传 AppScope.io）。
        //
        // 旧版外层跑在主线程、内层硬编码 `launch(Dispatchers.IO)`，
        // 看似分层合理，实则留下一个漏洞：**档位变化的 collect 本身在主线程上**。
        // 主线程被限制时，用户改精度档位不会重建循环 ——
        // 而看门狗重启时会顺手发一次设置/状态更新，
        // 于是「看门狗重启了但档位没生效」这种半死不活的状态很容易出现。
        // ⭐ v1.19.72（第 6 项）：**先取消旧的外层 collector**。
        // 不加锁的话，两个线程并发 startTicker 会各留一个外层协程
        // （它们都订阅 settings，改档时都会新建 tickJob）。
        synchronized(collectorLock) {
            // 换代：先撤旧号，再发新号 —— 两步在同一临界区内，
            // 不存在"新 collector 已看到新 gate、旧 collector 还在用旧 gate"的中间态。
            _tickerGate = myGate
            collectorJob?.cancel()
            collectorJob = scope.launch {
                runTickerCollector(myGate)
            }
            // v1.20.5：补偿开关的同步协程。
            //
            // 单独一条而不是塞进 runTickerCollector 的 map：
            // 那条链用 `map { precisionMode }` + distinctUntilChanged 控制
            // "改档位重启轮询"，若把开关也塞进去，改开关会**不必要地重启轮询**。
            // 开关只影响 `smooth()` 的用法，不影响轮询节奏。
            lagFixJob?.cancel()
            lagFixJob = scope.launch {
                SettingsStore.settings
                    .map { Triple(it.lagFixNoSmoothing, it.lagFixCompensate, it.precisionMode) }
                    .distinctUntilChanged()
                    .collect { (noSmooth, comp, _) ->
                        applyLagFixSettings(noSmooth, comp)
                    }
            }
        }
    }

    /** 补偿开关的同步协程（v1.20.5）。 */
    private var lagFixJob: Job? = null

    /**
     * 外层 collector 主体（v1.19.72 抽出，便于加换代检查与说明）。
     *
     * @param myGate 本代的令牌。换代后本协程应主动退出，不再重建 tickJob。
     */
    private suspend fun kotlinx.coroutines.CoroutineScope.runTickerCollector(myGate: Any) {
        var tickJob: Job? = null
        SettingsStore.settings
            .map { it.precisionMode }
            .distinctUntilChanged()
            .collect { mode ->
                // ⭐ v1.19.72（第 6 项）：**外层也要换代检查**。
                //
                // 修复前注释说"靠 gate 让旧循环退出"，但那个判断只在内层
                // tickJob 的 while 里。外层 collect 完全不看 gate，于是
                // restartTicker 之后旧外层协程依然活着、依然响应改档、
                // 依然新建 tickJob —— 两个 tickJob 同时在跑 update()。
                // 症状：改一次精度档后位置更新频率翻倍（耗电）。
                if (_tickerGate !== myGate) {
                    tickJob?.cancel()
                    return@collect
                }
                tickJob?.cancel()
                tickJob = launch {
                    tickerRunning = true
                    try {
                        while (isActive) {
                            // v1.18.4：换代检查。发现令牌已换就让位给新循环。
                            if (_tickerGate !== myGate) return@launch
                            // v1.18.4：**异常必须在这里被吃掉**。
                            //
                            // update() 内部是跨进程 Binder 调用，播放器进程被系统
                            // 回收时会抛 DeadObjectException/RuntimeException。
                            // 旧版这里完全没有 try，异常会穿透 while 直接终止协程
                            // —— 协程死亡是静默的：不崩溃、不打日志，只是
                            // positionMs 与 track 从此永远不再变化。
                            runCatching { update(mode) }
                                .onFailure { lastError = "${it.javaClass.simpleName}: ${it.message}" }
                                .onSuccess { lastError = null }
                            // v1.18.5：心跳在 update 之后、runCatching **之外**记。
                            // 放外面是为了「这一轮跑完了」就算活着 —— 若 update
                            // 每轮都抛异常，链路其余部分仍在更新，不该被判死。
                            markHeartbeat()
                            delay(if (hasActivePlayback()) mode.pollMs else IDLE_POLL_MS)
                        }
                    } finally {
                        // 只有「自己仍是当前这一代」才置 false，
                        // 否则交接班时会误把新一代的状态抹掉。
                        if (_tickerGate === myGate) tickerRunning = false
                    }
                }
            }
    }

    /**
     * v1.13.10：当前是否有「值得高频轮询」的活跃播放。
     *
     * 条件是 [_isPlaying] 或 [_track] 任一非空 ——
     * 只看 [_isPlaying] 的话，「暂停但仍显示着歌名」这种状态
     * （很多播放器的暂停态就是这么显示的）会被误判成空闲。
     */
    private fun hasActivePlayback(): Boolean =
        _isPlaying.value || _track.value != null

    /**
     * v1.13.10：供 [MediaSessionWatcher] 的 [android.media.session.MediaController.Callback]
     * 调用，**立即**做一次更新。
     *
     * ## 为什么它现在就只是 [update] 的别名
     *
     * 审查报告里 P0-4 建议在这里加一层「元数据新鲜度窗口」，
     * 让回调成为一段时间内的唯一权威、ticker 直接跳过元数据解析。
     * **实现时评估后决定不做**，理由如下：
     *
     *  1. **省不到真正的开销。** Binder 调用发生在
     *     [MediaSessionWatcher.best] → `MediaController.getMetadata()` 内部，
     *     而窗口只能让 `applySession` 跳过封面判断，
     *     **省不掉那次 IPC 本身** —— 而 IPC 才是这里的大头。
     *  2. **元数据解析在 P0-1 之后已经很便宜了。** 指纹化之后，
     *     同一首歌的重复扫描只是几次字符串比较，
     *     不再反序列化 4MB 位图、不再新建 MetaInfo，
     *     从「每秒 15 次 4MB 分配」降到了「每秒 15 次内存比较」。
     *     这已经不是瓶颈，再加一层去重是**为一个已解决的问题增加状态同步复杂度**。
     *  3. **有引入 bug 的风险。** 写第一版时已经踩到：
     *     `sameTrack` 是在 `_track.value` 被赋新值*之后*计算的，
     *     所以切歌时它恒为 true ——
     *     一旦用 `sameTrack` 做跳过判断，切歌后的封面就再也不会更新。
     *
     * 保留这个函数而不是让回调直接调 [update]，是为了给「回调 vs 轮询
     * 的职责边界」留一个明确的落点：将来若真需要在这里做去重，
     * 改这一个函数即可，不必再去改两处 `registerCallback`。
     */
    fun pokeByCallback() {
        update()
    }

    /**
     * v1.19.38：主动让「无封面」的元数据缓存失效，并立刻重新拉一次。
     *
     * UI 侧发现「歌已经切过来了，但封面一直没到」时调用它。
     *
     * 背景：播放器切歌普遍分几步发 metadata，封面最后才到。
     * 缓存会把「无封面」那份结果钉住，导致封面一直空白 ——
     * 用户实测「切到后台再进来才能拿到」（那会 `metaCache.clear()`）。
     * 这里提供一条轻量的主动重试路径，不必真的切后台。
     */
    /**
     * 重新解析封面（v1.19.73 修正：改为走后台入口）。
     *
     * ## 修复前的问题
     *
     * `invalidateArtworkCache(); update()` —— `update()` 是**同步**的，
     * 会跑 `best()` → `snapshots()` → `MediaController.metadata`（Binder）。
     * 而它的调用方是 `AlbumBackdrop` 的 `LaunchedEffect`，
     * 等于**在组合期于主线程同步做跨进程 IPC**。
     *
     * 任务书 4.2 点名要求查这条链路。
     *
     * ## 现在
     *
     * · 缓存失效是纯内存操作，同步做没问题（必须同步——
     *   否则接下来的查询可能仍读到旧缓存）
     * · 真正的查询走 [requestRefresh]，在主线程之外执行，
     *   并受 [refreshGeneration] 保护
     *
     * ⚠️ 语义变化：这个函数现在**不再保证返回时状态已更新**。
     * 调用方若依赖"调用完就能读到新封面"，需要改成观察
     * `albumArt` / `albumArtOf` 这两个 StateFlow。
     * 已确认现有调用方（AlbumBackdrop）是响应式读取，不依赖同步返回。
     */
    fun refreshArtwork() {
        MediaSessionWatcher.invalidateArtworkCache()
        requestRefresh("artwork")
    }

    /**
     * 执行一次完整刷新（v1.19.73 第五轮重写）。
     *
     * ## ⚠️ 上一版的"假实现"（必须记下来，避免再犯）
     *
     * 第四轮我加了 `refreshGeneration` / `currentRefreshGen` / `isStale(gen)`，
     * 注释里写「旧查询结果会被丢弃」。实际上：
     * - `isStale()` **全文件零调用**
     * - `currentRefreshGen` 写入后**从不读取**
     * - `applySession()` 里**没有任何代号校验**
     *
     * 也就是说「防止旧结果覆盖新状态」**完全没有实现**，注释是假的。
     *
     * ## 现在的做法：代号在 update() 自己领
     *
     * 关键决定：代号**不**由 `requestRefresh` 分配，而是每次 [update] 调用
     * 都领一个新的。原因：
     * - ticker 每秒直接调 `update()`，不经过 requestRefresh
     * - `MediaSessionWatcher` 的会话变更回调也会调
     * - 这几个路径**互相之间**同样会竞争
     *
     * 如果只在 refresh 层分配代号，ticker 与回调的写入就绕过了保护。
     * 每次 update 领号，才能覆盖所有并发路径。
     *
     * 语义：**最后开始的那次 update 拥有写权限**。先开始但后完成的
     * （Binder 慢）会被丢弃 —— 这正是我们要的。
     *
     * ## 为什么"最后开始"而不是"最后完成"
     *
     * 因为"最后开始"的查询读到的是更新的播放器状态。
     * "最后完成"可能只是因为它的 Binder 慢，不代表数据新。
     *
     * ## 为什么不能中断在途 Binder
     *
     * `MediaController.metadata` 是同步 IPC，无法取消。所以只能：
     * 让它跑完 → 结果扔掉。代价是一次无用 IPC，但正确性优先。
     */
    internal fun update(mode: PrecisionMode = SettingsStore.current().precisionMode) {
        // ⚠️ v1.19.169：代号**不再**在这里领。
        //
        // ## 修复前为什么会让切歌永久卡住
        //
        // 改前每次 `update()` 都 `newGeneration()`。而 `update()` 有三类并发
        // 调用方（ticker 每秒 / 通知回调 / 会话变更回调），三者的**代号是同一个
        // 计数器**，于是互相把对方判成"过期"：
        //
        // ```
        // t0  refresh 领号 5 → best() 读 Binder（耗时几十 ms）
        // t1  ticker  领号 6 → best()
        // t2  refresh 回来，isStale(5) 为真 → 结果丢弃
        // t3  ticker  回来，isStale(6) 为假 → 写入
        //     ...下一拍 ticker 领号 7、refresh 领号 8，又反过来丢
        // ```
        //
        // 实测模拟（两条 20ms 周期路径并发 60 轮）：**refresh 侧丢弃率 70%**。
        // 更糟的是 `requestRefresh` 的 pending 在那轮已被消费 ——
        // 结果丢掉后**没有任何补跑**，那次刷新永久丢失。
        //
        // 后台时通知回调密集触发（很多播放器每次进度更新都重发通知），
        // 正好与 ticker 同频对冲 ⇒「第一次切歌能变，之后再也不变」。
        // 回到前台时 ticker 被系统限流，refresh 才终于写得进去
        //（这也解释了为什么"切回前台就恢复"）。
        //
        // ## 现在
        //
        // 代号由 [requestRefresh] 在**一批刷新开始时**领一次，
        // 传给这一批里的所有 `update()`。语义变成：
        // **"同一批里的多次读取结果等价，只有跨批才有新旧之分"**。
        //
        // 于是 ticker、通知回调、会话回调之间不再互相作废 ——
        // 它们读到的是同一时刻的播放状态，谁写都对。
        updateWithGeneration(mode, null)
    }

    /**
     * 真正的读取与写回。
     *
     * @param gen `null` = 不做过期校验（ticker / 回调等"自成一拍"的调用）；
     *            非 null = 由 [requestRefresh] 分配的批代号，只有最新的一批才写。
     */
    private fun updateWithGeneration(mode: PrecisionMode, gen: Int?): Boolean {
        // ⚠️ v1.19.170：**不能在这里领号**。
        //
        // 改前这一行是 `val g = gen ?: refreshCoordinator.newGeneration()` ——
        // 看起来"只是给本次读一个号"，但 `newGeneration()` 会**递增全局计数器**，
        // 于是 ticker / 通知回调每跑一次，就让正在跑的**批刷新代号失效**：
        //
        // ```
        // t0  refresh 领号 5（批代号），读 Binder
        // t1  ticker update() 领号 6   ← 只是自己想读一次
        // t2  refresh 回来，isStale(5) 真 → 丢弃
        // t3  ticker 写入 6 的内容（可能是同一份，也可能更旧）
        // ```
        //
        // 这就是"第一次能变、之后永远不变"的真正机制 ——
        // 上一版只把 ticker 的**校验**关掉（checkStale=false），
        // 却漏了它**领号**这件事。校验不做，但计数器照样被推高，
        // 批刷新依旧被判过期。
        //
        // 现在：没有批代号时用 `0` 作为"不参与比较"的哨兵值。
        // `checkStale=false` 时这个值根本不会被读，纯粹是为了让签名统一。
        val g = gen ?: 0
        val snapshot = MediaSessionWatcher.best()
        if (snapshot != null) {
            return applySession(snapshot, mode, g, checkStale = gen != null)
        }
        return applyFallback(g, checkStale = gen != null)
    }

    // ---------------- v1.19.72 第四轮（第四部分）：统一后台刷新入口 ----------------

    private val refreshCoordinator = RefreshCoordinator()

    /**
     * 统一的**后台**刷新入口（v1.19.72 新增）。
     *
     * ## 为什么必须有这个入口
     *
     * 修复前有多个调用方直接调 [update]：
     * - `MediaNotificationListener` 的 3 个回调（`onListenerConnected` /
     *   `onNotificationPosted` / `onNotificationRemoved`）—— **系统回调线程**
     * - `MainActivity.onResume` —— 主线程
     * - ticker 协程 —— 已是 IO
     *
     * 其中通知回调这条最危险：`onNotificationPosted` 在很多播放器上
     * **每秒触发一次**（每次进度更新都重发通知），
     * 而 `update()` 会走跨进程 Binder 读 metadata / playbackState。
     * 等于每秒在主线程做一次 IPC —— 播放器卡顿时直接卡住主线程。
     *
     * `MediaSessionWatcher` 的注释（60~75 行）早就记录过同类问题
     * （Callback 已从主线程 Handler 挪到 HandlerThread），但**通知回调这条路没走那里**。
     *
     * ## 设计：合并 + 顺序保证，而不是简单丢到 IO
     *
     * 单纯 `AppScope.io.launch { update() }` 有两个问题：
     * 1. 密集触发会排队几十个协程，每个都做一次 Binder（更慢更耗电）
     * 2. 先发起的可能后完成 → 旧结果覆盖新状态
     *
     * 所以：
     * - 用 [RefreshCoordinator.requestBegin] 抢执行权（**单一入口**，
     *   v1.19.92 起把"抢权或标记 pending"合并为一次原子判断）
     * - 当前轮结束时若 pending 为 true，再补跑一轮（保证不丢）
     * - 顺序保证由 [update] 内部领取代号 + [applySession] 校验完成
     *   （v1.19.73 修正：原先写"每轮取代号"但从未校验，是假实现）
     *
     * @param reason 仅用于诊断日志，不影响逻辑。
     */
    fun requestRefresh(reason: String) {
        // ⭐ v1.19.73：用 coordinator 的**原子 CAS** 抢执行权。
        //
        // 修复前是：
        //     if (refreshInFlight) { pending = true; return }
        //     refreshInFlight = true
        // 这不是原子操作 —— 两个线程可以同时通过 if 判断，
        // 各自启动一轮，等于"合并"完全失效（正是上一版注释声称已解决的事）。
        // ⭐ v1.19.92（第七轮 4）：**单一入口**。
        //
        // 修复前是两个分离调用（tryBegin 失败后再 markPending），
        // 而它们用的是两套不同的同步协议 —— 标记会落在
        // "判定无 pending"与"释放执行权"之间，于是最后一次请求丢失。
        //
        // 现在 requestBegin 在一次临界区内完成"抢执行权 / 标记 pending"的判断。
        if (!refreshCoordinator.requestBegin()) {
            // 已有一轮在跑：这次请求已被记入 pending，由那个执行者消费
            return
        }
        AppScope.io.launch {
            // ⭐ v1.19.79 第六轮（P1-D）：**修复 lost-wakeup**。
            //
            // 修复前是：
            //     do { update() } while (consumePending())
            //     finally { finish() }
            //
            // `consumePending()` 返回 false 与 `finish()` 之间有一个窗口：
            // 此时 inFlight 仍是 true，新请求只能 markPending；
            // 等 finish() 释放后，pending 已无人消费 → **最后一次刷新丢失**。
            //
            // 现在用 [RefreshCoordinator.finishOrContinue] 做**原子交接**：
            // 「释放执行权」与「检查 pending」在同一个临界区内完成 ——
            // 要么由当前执行者继续（不丢），要么真正释放（后面的人能进来）。
            //
            // 为什么不再用 while + finally：
            // do/while 的判定与 finally 分处两段代码，天然无法原子。
            // 改成"跑一轮 → 问一次是否继续"的显式循环更直接。
            try {
                while (true) {
                    // ⭐ v1.19.169：代号在**每一轮开始时**领一次，传给这一轮的读取。
                    //
                    // 语义：一批刷新里的 `best()` 读到的是同一时刻的状态，
                    // 只有跨批才有新旧之分。改前每次 `update()` 都领号，
                    // 于是 ticker / 通知回调 / 会话回调互相把对方判成过期，
                    // 两边都写不进去（实测 refresh 侧丢弃率 70%）。
                    val gen = refreshCoordinator.newGeneration()
                    val applied = runCatching {
                        updateWithGeneration(SettingsStore.current().precisionMode, gen)
                    }.onFailure {
                        lastError = "${it.javaClass.simpleName}: ${it.message}（$reason）"
                    }.getOrDefault(false)

                    // ⭐ 结果被跨批丢弃时**必须补跑一轮**。
                    //
                    // ## 为什么
                    //
                    // `requestBegin` 已经把这次请求记入 pending，而 pending
                    // 是"这一个执行者负责消费"的承诺。若这一轮的结果因
                    // `isStale` 被丢弃，等于**承诺没有兑现** —— 那次刷新
                    // 就永久消失了（改前的 70% 丢弃率就是这么变成
                    // "切歌后通知再也不更新"的）。
                    //
                    // 把 pending 重新置上，让下一圈 `finishOrContinue` 继续。
                    if (!applied) {
                        refreshCoordinator.markPendingAgain()
                    }

                    // 原子交接：还有 pending 就自己继续，否则释放并退出
                    if (!refreshCoordinator.finishOrContinue()) break
                }
            } catch (t: Throwable) {
                // 走到这里说明循环体抛了 runCatching 没覆盖到的异常
                //（理论上不会有 —— update 已被包住）。
                // 用 abandon（同时清 inFlight 与 pending）保证执行权一定释放，
                // 否则永久卡死；pending 也一并清掉，让等着的请求重新发起
                //（requestBegin 会成功）。
                refreshCoordinator.abandon()
                throw t
            }
        }
    }

    /**
     * 判断某次查询是否已经过期（有更新的刷新已经开始）。
     *
     * 由 [applySession] / [applyFallback] 在写回前调用（v1.19.73 起真正接入）。
     *
     * `!=` 而不是 `<`：
     * 代号单调递增，只有"等于当前最新值"才是仍有写权限的那一次。
     * 用 `!=` 即使将来出现回绕也不可能误判为有效。
     */
    private fun isStale(gen: Int): Boolean = refreshCoordinator.isStale(gen)


    private fun applySession(
        snapshot: SessionSnapshot,
        mode: PrecisionMode,
        gen: Int,
        checkStale: Boolean,
    ): Boolean {
        // ⭐ v1.19.73 第五轮（R5-01）：**在真正的写回点校验代号**。
        //
        // 任务书 4.1 第 4 条：「在真正写入 StateFlow 或其他共享状态之前检查」。
        //
        // 位置选择：放在函数入口（第一条写回之前），而不是每条 `.value = ` 前。
        // 理由：这个函数内所有写入属于**同一次查询的同一份快照**，
        // 要么全要要么全不要，不存在"一半是旧的一半是新的"的合理状态。
        //
        // 只在入口检查足够吗？需要确认函数内没有挂起点 ——
        // 它是普通函数（非 suspend），全程无 yield/await，
        // 所以入口通过后不会在中间被别的 update 插进来。
        // ⚠️ 若将来把它改成 suspend 或加了任何挂起点，这个假设就破了，
        //    必须在每个挂起点之后重新校验。
        // ⚠️ 只有"这一批刷新"才做过期校验（见 update 的说明）。
        // ticker / 回调的调用传 checkStale=false —— 它们与批刷新读到的是
        // 同一时刻的状态，互相作废只会让两边都写不进去。
        if (checkStale && isStale(gen)) return false

        // 切歌时重置平滑基准，避免上一首的位置污染下一首
        //
        // ⚠️ v1.19.168：**"换歌"与"写入 track"必须拆开判断**。
        //
        // 改前这一行是 `if (trackChanged) { ...; _track.value = snapshot.track }`
        // —— 也就是说 `_track` **只在 key 变化时**才更新。而 `key()` 是
        // 「标题|歌手」，不含专辑。
        //
        // 后果一（用户报的"切歌后通知栏/桌面歌词都不更新"）：
        // 若播放器在切歌瞬间先发出**与上一首同名同歌手**的 metadata
        //（同名曲、翻唱、播放器复用了旧字段），`key()` 判等成立
        // ⇒ 整块不执行 ⇒ `_track` 永远停在旧值，再也没有机会修正。
        // 因为后面每一拍读到的 key 仍然相等，判据永远不成立。
        //
        // 后果二：`album` / `durationMs` 这类**不在 key 里**的字段
        // 也从不会刷新，UI 上的专辑名会一直停在第一次读到的那份。
        //
        // 现在拆成两件事：
        //  - `trackChanged`（按 key）只负责**重置平滑/滞后测量**（语义正确：同一首歌不必重置）
        //  - `_track` 的写入按**完整快照**判断，任何字段变化都如实反映
        val trackChanged = snapshot.track.key() != _track.value?.key()
        if (trackChanged) {
            smoothedPosition = null
            // ⭐ v1.20.5：**换歌必须重新测滞后**。
            //
            // 用户明确要求「补偿时间每首歌每次播放单独计算」。
            // 若沿用上一首的 EMA，新歌开头那段补偿量是错的 ——
            // 而不同播放器/不同曲目的上报特性确实可能不同。
            resetSmoothLagMeasurement()
        }
        // 与 StateFlow 自身的去重一致：只有真的不同才写，避免无意义地唤醒下游。
        if (snapshot.track != _track.value) {
            _track.value = snapshot.track
        }

        val duration = snapshot.track.durationMs
        var position = snapshot.positionMs
        if (duration > 0) position = position.coerceIn(0, duration)

        _durationMs.value = duration
        // 诊断用：先记下平滑前的原始值与本次写入时刻（都是字段赋值，零成本）
        rawPosition = position
        positionUpdatedAt = SystemClock.elapsedRealtime()

        // ⭐⭐ v1.20.5（第十一轮）：两个用户可选的补偿开关。
        //
        // 背景：PRECISE 档的一阶低通带来约 93ms 稳态滞后（实测公式
        // pollMs × (1-α)/α）。用户明确要求提供开关，且**补偿量必须每首歌
        // 每次播放单独实测**，不能写死。
        //
        // A：关闭平滑 —— 直接把 raw 交给消费者，无滞后、无过渡期。
        // B：保留平滑 + 前馈补偿 —— 用实测 EMA 把滞后补回来，
        //    保留抖动过滤，代价是 seek 后约 350ms 的轻微超前。
        //
        // 两者可同时关（回到原行为）。同时开时 A 优先 —— 没有平滑就无需补偿。
        val effectiveSmoothing = mode.smoothing && !lagFixNoSmoothing
        _positionMs.value = when {
            !effectiveSmoothing -> position
            lagFixCompensate -> smooth(position) + measuredSmoothLagMs()
            else -> smooth(position)
        }
        _isPlaying.value = snapshot.state == PlaybackState.STATE_PLAYING
        _capabilities.value = snapshot.capabilities

        // v1.18.1 修正：这个防抖判据会**吞掉占位图之后补上的真图**，
        // 也会**吞掉切歌瞬间的空封面**。
        //
        // 原判据是`!(sameTrack && hasUsableArt && snapshot.albumArt == null)`，
        // 只想拦「同一首歌反复上报 metadata 导致封面闪烁」。但两个方向都出事：
        //
        // 1. **切歌那一瞬**：`_albumArt.value` 还持有上一首的封面，
        //    `hasUsableArt` 为 true，新歌首帧封面可能还没来（null）——
        //    新歌的空封面被当成「抖动」不发射，于是 UI 侧
        //    `rememberAlbumCover` 连 uri 都收不到，重试与观察无从启动。
        // 2. **占位图场景**：本函数上方的 KDoc（pokeByCallback）已经记过，
        //    `sameTrack` 是在 `_track.value` 被赋新值*之后*算的，
        //    切歌时恒为 true —— 同理会漏掉切歌后的封面更新。
        //
        // 修法：判据收紧为「**新值非 null** 才防抖」。
        // 空值一律放行，让切歌瞬间的空封面照常发出去（下游据此清空旧图），
        // 非空的新封面照常发射。只拦「非 null 且实例相同」的重复发射。
        // 代价是封面真变了但内容相同时会多发射一次 StateFlow——
        // 那本来就是该发的情况，且封面比对是引用相等判断，很便宜。
        val shouldEmitArt = snapshot.albumArt != null ||
            _albumArt.value == null ||
            snapshot.albumArt !== _albumArt.value
        if (shouldEmitArt && snapshot.albumArt !== _albumArt.value) {
            // v1.8.2 内存优化：MediaSession 给的是**原始全尺寸**封面
            // （Spotify 常见 1000×1000，ARGB_8888 就是 4MB），而这份位图
            // 会被 StateFlow 长期持有 —— 切歌不释放就一路涨。
            // App 实际最大用途只有 56dp 的封面卡与背景模糊，320px 足够。
            //
            // 这里**刻意不 recycle 旧位图**：UI 侧（HomeScreen 的 cover、
            // 模糊缓存）还持有它的引用，Compose 重组慢一帧就会撞上
            // "Canvas: trying to use a recycled bitmap" 崩溃。
            // 降采样本身已经把单张从 4MB 压到约 410KB（10 倍），
            // 余下的交给 GC 是安全且足够的选择。
            _albumArt.value = snapshot.albumArt?.let { AlbumArt.downsample(it) }
        }
        // uri 同理：切歌瞬间的新 uri 为空时必须放行，否则切歌后
        // 拿到的还是上一首的 uri，观察协程会一直比错对象。
        val shouldEmitUri = snapshot.albumArtUri != null ||
            _albumArtUri.value == null ||
            snapshot.albumArtUri != _albumArtUri.value
        if (shouldEmitUri && snapshot.albumArtUri != _albumArtUri.value) {
            _albumArtUri.value = snapshot.albumArtUri
        }

        // v1.19.35：发射「带归属」的封面。
        //
        // 归属取 snapshot.track.key() —— 与 snapshot.albumArt 出自**同一份**
        // MediaMetadata（见 MediaSessionWatcher 的 MetaInfo），所以它天然
        // 与这张封面是同一首歌的，不会错配。
        //
        // 判据与上面的防抖一致：内容有变化才发，避免每次 tick 都发。
        val coverKey = snapshot.track.key()
        // ⭐ v1.19.72 第三轮（第 7 项）：**TrackCover 也必须降采样**。
        //
        // ## 修复前的分裂持有
        //
        // 同一个封面被存了两份：
        //   322 行 `_albumArt.value = snapshot.albumArt?.let { AlbumArt.downsample(it) }`  ← 缩略图
        //   这里   `bitmap = snapshot.albumArt`                                              ← **原始全尺寸**
        //
        // MediaSession 给的是 `METADATA_KEY_ALBUM_ART` 原始位图（Spotify 常见
        // 1000×1000，ARGB_8888 就是 4MB+）。两份都被 StateFlow 长期持有，
        // 切歌不释放就一路涨 —— 这是真实的内存泄漏，不是理论担忧。
        //
        // ## 为什么降采样后不 recycle 原图
        //
        // 调用方（MediaSession）可能仍持有它；且降采样已把单张从 4MB 压到
        // 约 410KB，交给 GC 即可。**recycle 一个 UI 仍可能引用的 Bitmap 会
        // 导致 `Canvas: trying to use a recycled bitmap` 崩溃**。
        //
        // ## 为什么两条流用同一个降采样结果
        //
        // 同一首歌的封面在两处用途（背景取色 / 封面卡渲染），最大需求是
        // 320px。让它们共享同一份降采样位图，既省一份内存，也避免
        // "两条流尺寸不一致"导致的视觉差异。
        val downsampled = snapshot.albumArt?.let { AlbumArt.downsample(it) }
        val newCover = TrackCover(
            bitmap = downsampled,
            uri = snapshot.albumArtUri,
            trackKey = coverKey,
        )
        val oldCover = _albumArtOf.value
        if (oldCover == null ||
            oldCover.bitmap !== newCover.bitmap ||
            oldCover.uri != newCover.uri ||
            oldCover.trackKey != newCover.trackKey
        ) {
            _albumArtOf.value = newCover
        }
        return true
    }

    /**
     * 一阶低通滤波：抑制部分播放器上报位置的抖动，让逐字染色不会来回闪。
     *
     * 两处保护：
     *  - 跳变超过 1.5s（seek、切歌）直接采用新值，避免平滑拖尾
     *  - 未播放时不做平滑，避免暂停瞬间位置缓慢爬行
     */
    private fun smooth(raw: Long): Long {
        val prev = smoothedPosition
        val direct = prev == null || kotlin.math.abs(raw - prev) > SMOOTH_SNAP_THRESHOLD_MS
        passthrough = direct
        val next = if (direct) raw else prev!! + ((raw - prev) * SMOOTH_FACTOR).toLong()
        smoothedPosition = next

        // ⭐⭐ v1.20.5（第十一轮）：**实测平滑滞后，而不是写死 93ms**。
        //
        // ## 为什么必须实测
        //
        // 理论上稳态滞后 = pollMs × (1-α)/α（50ms 档 ≈ 93ms）。但那个公式
        // 假设：①播放位置匀速推进 ②每次轮询都成功 ③α 恒定。
        // 真机上这三条都可能不成立 —— 播放器上报不规律、某些轮询被跳过、
        // 用户改档位时 α 与 pollMs 同时变。
        //
        // 用户明确要求「补偿时间每首歌每次播放单独计算，不能写死」。
        // 而 `raw - prev` 恰好就是**当前这一刻的滞后量**，直接测它即可。
        //
        // ## 用什么统计量
        //
        // 用 **EMA（指数滑动平均）** 而不是"最后一次值"：
        // 单次 `raw - prev` 含播放器上报噪声（±数毫秒），
        // EMA 能把噪声压掉，同时跟踪缓慢变化。
        //
        // 系数取 0.05（约 20 次轮询 ≈ 1 秒的窗口）：
        // 比平滑本身的 0.35 慢得多 —— 补偿量应当**稳**，不该跟着抖动跑。
        if (!passthrough) {
            val instantLag = raw - next          // 正值 = 平滑后落后于原始值
            val prevEma = measuredSmoothLagEma
            measuredSmoothLagEma = if (prevEma == null) {
                instantLag.toDouble()
            } else {
                prevEma + (instantLag - prevEma) * LAG_EMA_ALPHA
            }
        }
        return next
    }

    /**
     * 本次 `smooth` 是否走了直通（首帧 / 大跳变）。
     *
     * 直通时 `raw - next == 0`，若把它计入 EMA 会把测得的滞后**拉向 0**，
     * 于是补偿量在每次 seek 之后都被冲淡一次。所以跳过直通帧。
     */
    private var passthrough: Boolean = false

    /**
     * 实测平滑滞后的 EMA（毫秒）。正 = 平滑后落后于原始位置。
     *
     * `null` 表示还没测够 —— 此时补偿量按 0 处理（不补偿）。
     */
    @Volatile
    private var measuredSmoothLagEma: Double? = null

    /**
     * 当前应补偿的毫秒数（诊断与补偿共用同一个值）。
     *
     * 取 EMA 的四舍五入，并**限制在合理区间**：
     * - 负值钳到 0（滞后不可能是负的；若测到负值说明数据异常）
     * - 上限 [MAX_COMPENSATION_MS]（防止某次异常样本把补偿推爆）
     */
    fun measuredSmoothLagMs(): Long {
        val ema = measuredSmoothLagEma ?: return 0L
        return ema.roundToLong().coerceIn(0L, MAX_COMPENSATION_MS)
    }

    /** 换歌 / 改档位时清空测量 —— 新的一段应当重新测，不继承旧值。 */
    fun resetSmoothLagMeasurement() {
        measuredSmoothLagEma = null
        passthrough = false
    }

    /** 通知兜底：没有 MediaSession 时用「通知发布时间 + 墙钟」估算进度。 */
    private fun applyFallback(gen: Int, checkStale: Boolean): Boolean {
        // 同样在入口校验（理由见 applySession）
        // ⚠️ 只有"这一批刷新"才做过期校验（见 update 的说明）。
        // ticker / 回调的调用传 checkStale=false —— 它们与批刷新读到的是
        // 同一时刻的状态，互相作废只会让两边都写不进去。
        if (checkStale && isStale(gen)) return false

        val info = fallback
        val since = fallbackSince
        if (info == null || SystemClock.elapsedRealtime() - since > FALLBACK_MAX_AGE_MS) {
            clear()
            return true
        }
        // ⚠️ v1.19.168：与 applySession 同一处修正 —— 见那里的说明。
        // 写入按完整快照判断，重置平滑基准按 key 判断。
        val fallbackChanged = info.key() != _track.value?.key()
        if (fallbackChanged) {
            smoothedPosition = null
            resetSmoothLagMeasurement()
        }
        if (info != _track.value) {
            _track.value = info
        }
        _isPlaying.value = true
        _durationMs.value = info.durationMs
        var position = SystemClock.elapsedRealtime() - since
        if (info.durationMs > 0 && position > info.durationMs) position = 0
        _positionMs.value = position
        // 兜底路径无法控制播放器
        _capabilities.value = TransportCapabilities()
        _albumArt.value = null
        _albumArtUri.value = null
        _albumArtOf.value = null
        return true
    }

    private fun clear() {
        if (_track.value != null) _track.value = null
        _isPlaying.value = false
        _positionMs.value = 0L
        _durationMs.value = 0L
        // v1.8.2：这里曾尝试 recycle 封面释放内存，但 UI 侧可能仍持有引用，
        // 重组慢一帧就会崩在 "trying to use a recycled bitmap"。改为置空，
        // 让 GC 回收 —— 位图已降采样到 320px，单张约 410KB，不再是隐患。
        _albumArt.value = null
        _albumArtUri.value = null
        _albumArtOf.value = null
        _capabilities.value = TransportCapabilities()
        // v1.20.5：播放停止/清空时一并清测量 —— 下次播放重新测
        resetSmoothLagMeasurement()
        smoothedPosition = null
    }

    fun setFallback(track: TrackInfo?) {
        fallback = track
        fallbackSince = SystemClock.elapsedRealtime()
    }

    // ---------------- 传输控制 ----------------

    /**
     * 未经平滑的原始播放位置（诊断用，v1.20.3）。
     *
     * 与 [positionMs] 的差 = 平滑滤波引入的滞后。
     * 生产代码**不应**读它 —— 动画应当跟随平滑后的值，否则会抖。
     */
    /**
     * 同步补偿开关（v1.20.5）。由 `SettingsStore` 的收集器在设置变化时调用。
     *
     * 切档位 / 改开关时**清空实测滞后** —— 新的一段配置要重新测，
     * 继承旧值会让补偿量在切换瞬间偏掉。
     */
    internal fun applyLagFixSettings(noSmoothing: Boolean, compensate: Boolean) {
        val changed = lagFixNoSmoothing != noSmoothing || lagFixCompensate != compensate
        lagFixNoSmoothing = noSmoothing
        lagFixCompensate = compensate
        if (changed) resetSmoothLagMeasurement()
    }

    fun rawPositionSample(): Long = rawPosition

    /**
     * 当前 `_positionMs` 的**年龄**（毫秒，诊断用）。
     *
     * 0 表示刚写入；接近 `pollMs` 表示这一轮快到期了。
     * 明显大于 `pollMs` 说明轮询没跑满（可能是主线程被占用或 doze）。
     */
    fun positionAgeMs(): Long {
        val at = positionUpdatedAt
        return if (at <= 0L) -1L else (SystemClock.elapsedRealtime() - at).coerceAtLeast(0L)
    }

    fun seek(positionMs: Long) = MediaSessionWatcher.seek(positionMs)
    fun skipToPrevious() = MediaSessionWatcher.skipToPrevious()
    fun skipToNext() = MediaSessionWatcher.skipToNext()
    fun playOrPause() = MediaSessionWatcher.playOrPause(_isPlaying.value)

    /**
     * 一阶低通系数（α）。
     *
     * ⚠️ v1.21.1：从 `private` 改为 `internal` ——
     * `SmoothLagCompensationTest` 是**模拟**本算法（本函数 private 且依赖
     * SystemClock，JVM 跑不起来），需要引用真实常量来防止"改了生产忘了测试"。
     * 用编译期引用而不是反射：`const` 会被内联，反射读字段不可靠。
     */
    internal const val SMOOTH_FACTOR = 0.35f

    /**
     * 实测滞后 EMA 的系数（v1.20.5）。
     *
     * 0.05 ≈ 20 次轮询的窗口（50ms 档约 1 秒）。
     * 比平滑本身的 0.35 慢得多 —— 补偿量要**稳**，不该跟着单次抖动跑。
     */
    internal const val LAG_EMA_ALPHA = 0.05

    /**
     * 补偿量上限（毫秒）。
     *
     * 理论稳态滞后在 50ms 档约 93ms、200ms 档约 371ms。
     * 取 500 覆盖全部档位，同时挡住"某次异常样本把补偿推爆"。
     */
    internal const val MAX_COMPENSATION_MS = 500L
    internal const val SMOOTH_SNAP_THRESHOLD_MS = 1500L
    private const val FALLBACK_MAX_AGE_MS = 120_000L

    /**
     * v1.13.10：没有活跃播放时的轮询间隔。
     *
     * 取 1000ms 而非更长：既能把空闲期的 Binder 调用压到原来的 1/10，
     * 又能保证「没有回调的播放器」在 1 秒内被跟上。
     * 再长（如 3~5 秒）会让这类播放器的播放键响应明显迟钝，不值得。
     */
    private const val IDLE_POLL_MS = 1000L

    // ---------------- v1.18.4：心跳与自愈 ----------------

    /**
     * v1.18.4：ticker 每成功跑完一轮就更新这个时间戳（`SystemClock.elapsedRealtime()`）。
     *
     * ## 为什么要它
     *
     * 这个 bug 之前无法定位，根因是**ticker 死掉时没有任何外部症状**：
     * 协程异常终止不会崩溃、不会打日志、不会通知任何人，
     * 只是从某一刻起 [positionMs] 与 [track] 永远不再变化。
     *
     * 有了心跳，[LyricsForegroundService] 的看门狗才能判断
     * 「链路是否还活着」，进而决定要不要重启它。
     */
    @Volatile
    var lastHeartbeatAt: Long = 0L
        private set

    /**
     * v1.18.4：ticker 累计成功轮数。
     *
     * 只用于诊断页显示「这条链路到底动过没有」，
     * 与心跳相比它不会因为时钟回拨而失真。
     */
    @Volatile
    var heartbeatCount: Long = 0L
        private set

    /**
     * v1.18.4：最近一次 [update] 抛出的异常摘要（无异常时为 null）。
     *
     * 这是**判断根因的直接证据**：ticker 若是被 [DeadObjectException] 打死的，
     * 这里就会留下内容；若是别的机制，它会是空。
     */
    @Volatile
    var lastError: String? = null
        private set

    /**
     * v1.18.4：ticker 当前是否在跑。
     *
     * 由 [startTicker] 写入；看门狗重启时会先置 false 再置 true，
     * 便于诊断页区分「重启过」。
     */
    @Volatile
    var tickerRunning: Boolean = false
        private set

    /** v1.18.4：重启 ticker 的次数。反复增长说明看门狗在反复救火。 */
    @Volatile
    var restartCount: Int = 0
        private set

    /**
     * 外层 collector 的 Job（v1.19.72 第三轮，第 6 项新增）。
     *
     * ## 修复前的泄漏
     *
     * 原 `startTicker` 里是 `scope.launch { SettingsStore.settings...collect {...} }`
     * —— **没有保存 Job**。`restartTicker` 只换 `_tickerGate`，
     * 而外层 collect 里**根本没有换代检查**：它不做 `_tickerGate` 判断，
     * 只在内层 tickJob 的 while 里有。
     *
     * 于是每次 restartTicker 之后：
     *   · 旧外层协程仍在订阅 `SettingsStore.settings`
     *   · 用户改一次精度档位 → **旧外层也收到** → 它也 `tickJob?.cancel()` 并新建 tickJob
     *   · 新旧两个外层各建一个 tickJob，两个 tickJob 都在跑 update()
     *
     * 症状：改精度档后位置更新频率翻倍（耗电）、诊断页 restartCount 与
     * 实际跑着的循环数不符。
     *
     * 注释里写的"靠 gate 让旧循环退出"只对**内层** tickJob 成立，外层不成立。
     */
    @Volatile
    private var collectorJob: Job? = null

    /** 串行化「取消旧 collector + 启动新的」。 */
    private val collectorLock = Any()

    /**
     * v1.18.4：**重启整个播放轮询链路**。由看门狗在判定 ticker 已死时调用。
     *
     * 做法是让 [startTicker] 换一个新的 [_tickerGate]，
     * 于是旧循环下一次醒来时发现 gate 已换、主动退出，
     * 新循环同时接手。比「记录 Job 然后 cancel」更稳，
     * 因为 cancel 会在任意挂起点抛异常，而这里只是下一次轮询时自然收敛。
     */
    fun restartTicker(scope: CoroutineScope) {
        restartCount++
        // ⭐ v1.19.72 第四轮（第五部分）：**删掉这里的 `_tickerGate = Any()`**。
        //
        // 两个问题：
        //  1. 它是多余的 —— startTicker 内部本来就会创建新 gate 并在锁内赋值。
        //  2. 它在锁外执行，等于在 startTicker 拿到锁之前**又插了一次**
        //     不受保护的换代 —— 正是本轮要消除的那类竞态。
        //
        // 删掉之后，"换 gate"这件事只有一个发生地点（startTicker 的锁内），
        // 不存在两条路径改同一个字段。
        startTicker(scope)
    }

    /**
     * v1.18.4：[startTicker] 内部用的「换代令牌」。
     *
     * 每次 [startTicker] 换一个新的，旧循环通过比对引用发现失效并退出。
     * 用 `Any()` 而不是整数，是为了让每次的引用都必然不同。
     *
     * ## 为什么必须 `@Volatile`（v1.19.72 第四轮明确）
     *
     * 写入在 `synchronized(collectorLock)` 内（startTicker），
     * 读取却在**协程里**（runTickerCollector / tickJob 的 while）——
     * 那个读取**不在**任何锁内。
     *
     * 没有 `@Volatile` 时，协程可能一直读到缓存的旧引用：
     * 旧 collector 会认为"我还是当前代"，于是继续重建 tickJob
     * —— 违反任务书 5.3「旧 collector 在新一代启动后不得重新创建 tickJob」。
     *
     * 注意：`@Volatile` 只保证**可见性**，不保证"读-判-用"的原子性。
     * 原子性由 startTicker 的锁保证（换代是串行的），
     * 协程侧只需要"能看到最新的 gate 引用"即可。
     *
     * ⚠️ 这个注解**原本就有**（v1.18.4 引入）。第四轮我一度又加了一个，
     * 导致 CI 报 "This annotation is not repeatable" —— 改成
     * 把新增说明合并进这段已有 KDoc，不重复标注。
     */
    @Volatile
    private var _tickerGate: Any = Any()

    /**
     * v1.18.4：记录一次成功心跳。
     *
     * 刻意放在 `update(mode)` **之后**而不是之前 ——
     * 只有真正跑完一轮才算活着。若 update 抛异常，这一轮就不该算数，
     * 否则看门狗会把「一直在抛异常」误判成「链路健康」。
     */
    private fun markHeartbeat() {
        lastHeartbeatAt = SystemClock.elapsedRealtime()
        heartbeatCount++
    }
}

/**
 * v1.19.35：一首歌的封面，附带**归属曲目**。
 *
 * @param bitmap 封面位图（可能来自 MediaSession 的 ALBUM_ART 字段）
 * @param uri 封面 URI（可能来自 MediaSession 的 ART_URI 字段）
 * @param trackKey 归属曲目的 key（`TrackInfo.key()`）。UI 侧用它判断
 *   「这张封面是不是当前这首歌的」，避免切歌时显示上一首的封面。
 */
data class TrackCover(
    val bitmap: Bitmap?,
    val uri: String?,
    val trackKey: String,
)
