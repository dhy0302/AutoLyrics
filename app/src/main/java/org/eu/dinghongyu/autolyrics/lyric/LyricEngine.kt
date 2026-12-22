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

package org.eu.dinghongyu.autolyrics.lyric

import android.os.SystemClock
import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.data.PrecisionMode
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
import org.eu.dinghongyu.autolyrics.media.PlaybackMonitor
import org.eu.dinghongyu.autolyrics.util.AppScope
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 把「当前播放」与「歌词」绑定起来：
 *  - 曲目变化 → 按设置里的源顺序取词
 *  - 播放位置变化 → 计算当前行下标 + 换算到歌词时间轴上的位置
 */
object LyricEngine {

    enum class Status { IDLE, NO_PERMISSION, LOADING, FOUND, NOT_FOUND, ERROR }

    data class State(
        val track: TrackInfo? = null,
        val status: Status = Status.IDLE,
        val lyric: Lyric? = null,
        val fromSourceId: String? = null,
        val attempts: List<SourceAttempt> = emptyList(),
        val message: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** 当前歌词行下标，-1 表示还没到第一行。 */
    private val _index = MutableStateFlow(-1)
    val index: StateFlow<Int> = _index.asStateFlow()

    /**
     * 换算到歌词时间轴上的位置：`播放位置 - 全局偏移 - 歌词自带偏移`。
     *
     * ## v1.18.5：从 `mutableLongStateOf` 改为 `@Volatile Long`
     *
     * 旧版是 Compose State，理由是「它会被 UI 读」—— 但这是个误判：
     * [lyricPositionSample] 的两个调用点（`OverlayContent.kt` 与
     * `HomeScreen.kt`）都是 `remember { { ... } }` 的**lambda 形式**，
     * **不订阅 State**，只在逐帧动画里按需读一次。
     *
     * 既然没有订阅者，Compose 快照就是纯开销：
     *  - 每秒 10~20 次写快照 + 全局快照通知，比一个 volatile 写贵得多；
     *  - 更要紧的是，写它的协程现在跑在后台线程
     *    （见 [startIndexLoop]），而**后台线程写 Compose 快照是不安全的**。
     *
     * `@Volatile` 恰好匹配真实语义：单写多读、只要求可见性、不要求重组通知。
     */
    @Volatile
    private var lyricPosition: Long = 0L

    /**
     * v1.12.1：**按需读取**当前歌词位置。
     *
     * ## 为什么不给 StateFlow
     *
     * 这个值跟随 PlaybackMonitor 的 ticker，**每秒变 10~20 次**。
     * 而它唯一的消费者是 [ui.components.rememberKaraokeClock]，
     * 且**只被当作基准值用一次**——逐帧推进由 `withFrameNanos` 负责，
     * 不依赖这个流。
     *
     * 以前 UI 侧 `collectAsState()` 订阅它，于是每秒 10~20 次
     * **整页重组**（歌词页含流体渐变背景、专辑封面、播放条），
     * 而对逐字动画毫无收益。
     *
     * 现在改为 lambda：调用方在**真正需要的那一刻**读取，
     * 值不进重组树，[AppleLyricLine] 的时钟启动时读一次即可。
     */
    fun lyricPositionSample(): Long = lyricPosition

    private var loadJob: Job? = null

    /**
     * v1.12.7：自动退避重试的定时任务。
     *
     * 见 [scheduleRetry] 的说明。单例只需一个 —— 同一时刻只可能有一首歌
     * 「处于没解决状态」，切歌时旧的会被 [cancelRetry] 作废。
     */
    private var retryJob: Job? = null

    /**
     * v1.12.7：自动退避重试的退避间隔（毫秒）。
     *
     * 累计约 4 分钟，覆盖绝大多数「解锁后看一眼」的场景；
     * 数组长度就是重试次数上限（5 次）—— 改这个数组即改次数，
     * 不另设常量避免两处数字对不上。
     */
    private val RETRY_DELAYS_MS = longArrayOf(3_000L, 10_000L, 30_000L, 60_000L, 120_000L)

    /**
     * 取词代号（v1.12.1 引入，v1.19.72 P0-3 改为原子）。
     *
     * 每次 [fetch] 自增；协程写回状态前比对，发现自己不是最新一次就直接放弃。
     *
     * ## 为什么必须是原子的
     *
     * 原来 `++loadGeneration` 是「读-改-写」三步，不是原子操作。
     * `fetch()` 会被多个调用方并发触发（切歌 + 手动重取 + 服务重启恢复），
     * 两个请求交错执行时可能**拿到相同的代号**——于是「过期结果保护」
     * （`if (generation != loadGeneration) return`）失效，
     * 旧请求的结果会覆盖新请求。
     *
     * 用户的感受是「明明切了歌，歌词却是上一首的」。
     */
    private val loadGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * v1.15.0：取词配置的指纹。
     *
     * 单独抽成 data class 是为了让 [start] 里的 `combine` 能带四个字段 ——
     * 原本用 `Triple`，加 [artistAliases] 时塞不进去。
     * 用 data class 而非多个 Flow 是为了 `distinctUntilChanged` 只比较一次。
     */
    private data class Config(
        val enabled: Set<String>,
        val order: List<String>,
        val override: Map<String, String>,
        val artistAliases: Map<String, List<String>>,
    )

    fun start(scope: CoroutineScope) {
        startFetchPipeline(scope)
        startIndexLoop(scope)
    }

    /**
     * 曲目或源配置变化 → 重新取词。
     *
     * 拆成独立方法，是为了让 [restartIndexLoop] 只重启下标协程。
     * 早期版本让「重启」直接调 [start]，于是每次自愈都会**额外挂一条取词协程**
     * —— 而取词是要发网络请求的，等于看门狗每救一次火就多泄漏一个协程。
     */
    private fun startFetchPipeline(scope: CoroutineScope) {
        // v1.15.0：把 artistAliases 也纳入配置指纹 ——
        // 用户改完别名必须立刻重新取词，否则新别名要等到下次切歌才生效。
        // 放进 Triple 的第四位（原本是 sourceOverride）。
        val configFlow = SettingsStore.settings
            .map { Config(it.enabledSources, it.sourceOrder, it.sourceOverride, it.artistAliases) }
            .distinctUntilChanged()

        scope.launch {
            // ⭐ v1.20.4：改别名后必须绕过缓存 —— 否则加完别名等于没加。
            //
            // ## 改前的问题
            //
            // 改别名会改变 configFlow → 这里确实会调 load()。但 load/fetch
            // 默认 forceRefresh=false，`LyricRepository.load` 先查内存/磁盘缓存
            // （key 只有 `歌名|歌手`，不含别名）：
            //  · 之前搜不到的歌已写负缓存（3 天）→ 直接返回「无歌词」；
            //  · 已有旧结果的歌命中正缓存（30 天）→ 返回旧结果。
            // 用户刚加的别名**当场完全不生效**，必须手动点重取或清缓存。
            //
            // ## 现在：别名表变化 → 给当前曲目登记一次强制意图
            //
            // 复用 [requestForcedReloadFor] → [forcedIntentActive] 这条已有通道
            // （与调试页「用此源」同一个机制）：随后的 [load] 看到意图成立，
            // 把这次自动加载升级为 `forceRefresh = true`，绕过正/负缓存重搜。
            //
            // 用 `lastArtistAliases` 判「变化」而不是每次配置变化都强制：
            // 改源顺序/启用源等其它设置照旧走缓存；只有别名改动的这一趟
            // 才付一次重新联网。首次观察（null → 初始配置）不算变化。
            var lastArtistAliases: Map<String, List<String>>? = null
            combine(PlaybackMonitor.track, configFlow) { track, config -> track to config }
                .distinctUntilChanged { a, b ->
                    // ⚠️ 这个 `distinctUntilChanged` **只决定要不要重新取词**，
                    // 不能顺带决定「要不要更新 state.track」（见下面的说明）。
                    //
                    // 判据用 `key()`（歌名|歌手），刻意不含专辑：
                    // 同一首歌的不同专辑（重制/现场/合辑）歌词内容一致，
                    // 为它们重新联网是浪费。
                    a.first?.key() == b.first?.key() && a.second == b.second
                }
                .collect { (track, config) ->
                    val aliasesChanged = aliasConfigChanged(lastArtistAliases, config.artistAliases)
                    lastArtistAliases = config.artistAliases
                    if (aliasesChanged && track != null) {
                        requestForcedReloadFor(track.key())
                    }
                    load(track, config.enabled, config.order, config.override)
                }
        }

        // ⭐ v1.19.165：**曲目信息的同步必须独立于取词去重**。
        //
        // ## 修的是什么（用户报：切歌后状态栏的歌名/歌手/专辑都不变）
        //
        // 改前 `_state.track` **只**在 [fetch] 里写。而 `fetch` 只在上面那条
        // 管线的 `collect` 里被调用，且被 `distinctUntilChanged(key)` 拦着 ——
        // 判据是 `title|artist`，**不含专辑**。
        //
        // 于是「歌名与歌手都相同、只有专辑不同」的切换会被整条链路吞掉：
        //
        // ```
        // PlaybackMonitor.track 变了（album 不同）
        //   → distinctUntilChanged 认为"同一首歌" → 不 emit
        //   → load()/fetch() 不执行
        //   → _state.track 仍是旧的
        //   → 通知订阅 state.track → 标题/副标题都不动
        // ```
        //
        // 典型场景：同一首歌的录音室版与现场版、单曲与合辑、切歌瞬间
        // 播放器先只更新专辑字段。用户看到的就是「状态栏还留着上一首的信息」。
        //
        // ## 为什么不能直接改上面那个判据去包含专辑
        //
        // `distinctUntilChanged` 的语义是「值没变就别重复干活」，而这里
        // "活"是**联网取词**。把专辑塞进去会让同一首歌的每个版本都重新联网一次，
        // 换来的是完全相同的歌词 —— 那是纯浪费。
        //
        // 所以拆成两条：取词继续按 `key()` 去重，**状态同步单独一条**、
        // 按完整快照（data class equals）去重。两件事本来就不该共用一个判据。
        scope.launch {
            // ⚠️ 不要写 `.distinctUntilChanged()`：`PlaybackMonitor.track` 是
            // StateFlow，**本身就已按 equals 去重**（`TrackInfo` 是 data class）。
            // 对 StateFlow 再套一次会触发 deprecation 警告
            //（"Applying 'distinctUntilChanged' to StateFlow has no effect"），
            // 而本项目的编译配置把 deprecation 当错误 → 直接构建失败。
            //
            // 关键点：StateFlow 的去重是**全字段**的（含 album），
            // 这正是我们要的 —— 与取词那条 `key()` 判据刻意不同。
            PlaybackMonitor.track
                .collect { track ->
                    // 同样要吞掉异常：这条协程若因一次意外抛异常而死，
                    // 状态栏的曲目信息就再也不更新 —— 与通知那条管线
                    // 是同一个失效模式（症状看起来都像"逻辑没跑到"）。
                    runCatching { syncTrackOnly(track) }
                }
        }
    }

    /**
     * 只同步曲目信息，**不触发取词**（v1.19.165）。
     *
     * 与 [fetch] 的区别：它不联网、不动 [Status]、不改 `lyric`，
     * 只把「当前是哪首歌」告诉订阅方（通知栏、桌面悬浮窗的标题）。
     *
     * 这样「同一首歌换了个专辑」能让通知立刻更新，同时不产生任何请求。
     */
    private fun syncTrackOnly(track: TrackInfo?) {
        // 曲目没变就什么都不做（含首次为 null 的情形）。
        if (_state.value.track == track) return

        if (track == null || track.isBlank()) {
            // 播放信息消失：保留状态机现有的 status/lyric 语义，
            // 只清掉曲目 —— 与 [load] 里那条「无 track」分支保持一致。
            _state.value = State(
                status = if (PlaybackMonitor.listenerConnected) Status.IDLE else Status.NO_PERMISSION
            )
            _index.value = -1
            return
        }

        // 曲目变了但**取词不必重跑**：沿用现有的 status / lyric / attempts，
        // 只换 track 字段。
        //
        // ⚠️ 若这次是真的换歌（`key()` 也变了），上面那条管线会自己跑
        // `load()` → `fetch()`，用完整的新 State 覆盖这里 —— 所以这里
        // 不需要判断"要不要取词"。两条路径都会到达同一个终点，且都是幂等的。
        //
        // ## ⚠️ 必须防「用旧 State 覆盖新结果」
        //
        // 本方法与 [fetch] 会写同一个 `_state`。若顺序变成
        // 「fetch 写完新歌词 → 本方法拿着更早读到的 `cur` 回写」，
        // 新歌词就被旧值覆盖了。
        //
        // 判据：**重新读一次当前值**，只有曲目确实还是我们要写的这一份时才写。
        // 再叠一道"曲目没变就直接返回"，让重复调用完全无害。
        val now = _state.value
        if (now.track == track) return

        // 中间态风险：这里先写一个仍带**旧歌词**的 State，而 `fetch()`
        // 紧接着会写 LOADING（清空 lyric）。若中间那一帧被渲染出来，
        // 就是「新歌名配旧歌词」闪一下。
        // 所以只有当新旧曲目的 `key()` **相同**（同一首歌的不同专辑）时
        // 才沿用旧歌词 —— 那种情况歌词本来就该是同一份。否则清空等 fetch 填。
        val sameSong = now.track?.key() == track.key()
        _state.value = now.copy(
            track = track,
            lyric = if (sameSong) now.lyric else null,
        )
    }

    /**
     * 位置变化 → 更新高亮行（与精度档位无关，跟随 PlaybackMonitor 的刷新频率）。
     *
     * ## v1.18.5：这条协程必须离开 `Dispatchers.Main` —— 本次修复的核心
     *
     * 它原本跑在 `AppScope.main` 上，而 `combine(...).collect{}`
     * 每收到一帧都要在主线程排一次任务。App 退到后台、**没有可见窗口**时，
     * 主线程消息队列的处理时机会被系统限制，于是：
     *
     *  - 刚退出时积压的消息被处理掉一两条 → **表现为「先切一句再卡住」**；
     *  - 之后队列不再被处理 → 下标永远停在那一帧；
     *  - 任何 Activity 出现或悬浮窗弹出 → 进程可见性提升 → 队列恢复
     *    → **表现为「进 App 任意页面都好了」**。
     *
     * 这与「协程异常死亡」的假设**产生完全相同的症状**，
     * 但根因不同：代码一行没错，只是从没被调度过。
     * v1.18.4 加的看门狗同样跑在 `AppScope.main` 上，因此它自己也没被执行 ——
     * 这就是「加了自愈机制却毫无效果」的直接原因。
     *
     * ## 为什么用 `Dispatchers.Default` 而不是 IO
     *
     * 这里只做减法与下标二分，**没有任何阻塞调用**，属CPU 密集；
     * 用 IO 会占用 IO 线程池（上限 64），而那个池本该留给真正阻塞的
     * 取词请求（[fetch] 就在 `AppScope.io` 上）。
     */
    /**
     * 当前下标循环的 Job（v1.19.72 P0-2：新增引用，用于真正取消旧协程）。
     *
     * ## 为什么需要它
     *
     * 修复前换代只做两件事：`++indexGeneration` + 旧协程里 `return@collect`。
     * 问题在于 `return@collect` 只是**从这一帧的回调返回**，
     * `Flow.collect` 本身仍在运行 —— 旧协程继续订阅
     * `positionMs + _state + settings` 三个 Flow，每帧被唤醒、
     * 走一次 generation 判断、什么都不做、再挂起。
     *
     * 后果：
     *   · 每次 startIndexLoop 泄漏一个永久 Flow 订阅
     *   · combine 里有 3 个上游，泄漏 N 个协程 = 3N 个订阅
     *   · 看门狗重启 N 次后，主线程之外积累 N 个空转协程
     *
     * 现在保存 Job 并在换代时 `cancel()`，旧协程真正退出。
     */
    private var indexJob: Job? = null

    /**
     * 串行化「取消旧 Job + 启动新 Job」这一对操作（v1.19.72 第三轮，第 4 项）。
     *
     * ## 为什么必须有锁
     *
     * 修复前是：
     * ```
     * indexJob?.cancel()
     * val myGeneration = indexGeneration.incrementAndGet()
     * indexJob = scope.launch { ... }
     * ```
     * 三步之间没有任何同步。两个线程并发调用 startIndexLoop 时可能出现：
     *
     * - **交错 A**：A.cancel(旧) → B.cancel(A看到的"旧"=仍是旧) → A.launch(jobA)
     *   → B.launch(jobB) → **jobA 从未被取消，两个协程同时在跑**
     * - **交错 B**：A 启动后 `indexJob = jobA`，B 的 `cancel()` 读到 jobA 前
     *   A 的赋值还没完成 → B 取消的是旧 job，jobA 存活
     *
     * 两个协程同时写 `_index` 与心跳，症状是"歌词行号乱跳"或"心跳虚高"。
     *
     * ## 为什么不是 @Volatile
     *
     * `@Volatile` 只保证**单次读写的可见性**，不保证「cancel + increment + launch」
     * 这三步的原子性。把 indexJob 标成 @Volatile 之后，交错 A 依然成立：
     * 两个线程都看到了同一个旧 job，都 cancel 它，然后各自 launch。
     * 必须用**互斥**而不是可见性。
     *
     * 用 `synchronized` 而非 `Mutex`：这里的临界区只有三个同步调用
     * （cancel/incrementAndGet/赋值），不涉及挂起；`synchronized` 更简单且
     * 不可能因误用挂起而阻塞其它协程。
     */
    private val indexJobLock = Any()

    fun startIndexLoop(scope: CoroutineScope) {
        // v1.18.5：这个协程必须有自己的心跳，不能只观测 PlaybackMonitor。
        // 通知栏歌词是两级流水线（MediaSession → positionMs → index → 通知），
        // v1.18.4 只观测了第一级，结果它正常时面板一切正常，
        // 而真正卡住的是这一级 —— 面板看不出任何异常，白查一轮。
        // 先取消旧协程，再启动新的 —— 顺序不能反：
        // 若先启动再取消，新协程可能先拿到代号，而旧协程在被取消前
        // 又跑了一帧（那一帧 generation 已不匹配，不会写状态，但仍是多余唤醒）。
        // 整个「取消旧的 → 取代号 → 记录新的」在同一把锁里完成，
        // 保证任意时刻只有一个协程持有"当前代号"，且旧的一定被取消过。
        val myGeneration: Int
        synchronized(indexJobLock) {
            indexJob?.cancel()
            myGeneration = indexGeneration.incrementAndGet()
            indexJob = scope.launch(Dispatchers.Default) {
                runIndexLoop(myGeneration)
            }
        }
    }

    /**
     * 下标循环的主体（v1.19.72 第三轮抽出，便于加同步与注释）。
     *
     * @param myGeneration 本协程诞生时的代号。任何状态写回前都要校验它仍是当前代号。
     */
    private suspend fun runIndexLoop(myGeneration: Int) {
        run {
            indexRunning = true
            try {
                combine(PlaybackMonitor.positionMs, _state, SettingsStore.settings) { position, st, settings ->
                    Triple(position, st, settings.globalOffsetMs)
                }.collect { (position, st, globalOffset) ->
                    // 换代检查：被 startIndexLoop 换掉就让位给新一代。
                    //
                    // ⚠️ 这里**必须用 `return@collect`，不能用 `return@launch`**。
                    // `Flow.collect` 的接收者是 `crossinline` 的，
                    // 在它的 lambda 里写 `return@launch` 属于**非局部返回**，
                    // 编译期直接报「'return' is prohibited here」
                    // —— v1.18.5 首次构建就是这样挂的（CI 报错定位到 212:58）。
                    //
                    // 顺带说明为什么「跳过这一帧」就够了：
                    // 被换代的协程从此每帧都走这个分支、什么都不做，
                    // 它不会写 `_index`、不会心跳，实质上已经退役；
                    // 同时置 `indexRunning = false`，让看门狗与面板都看到真相。
                    if (indexGeneration.get() != myGeneration) {
                        // v1.19.72：这里仍然 return@collect（不能写 return@launch，
                        // Flow.collect 的 lambda 是 crossinline，非局部返回编译不过）。
                        //
                        // 但**不再是唯一手段**：startIndexLoop 已在启动前
                        // cancel() 掉旧 Job，所以正常换代路径下本协程会被直接取消、
                        // 根本走不到这里。这条分支保留作为双保险
                        // （例如 Job 取消失败、或未来有别的路径推进 generation）。
                        indexRunning = false
                        return@collect
                    }

                    val adjusted = position - globalOffset - (st.lyric?.offsetMs ?: 0L)
                    lyricPosition = adjusted

                    // v1.18.5：**单轮必须有异常防护**。
                    //
                    // 旧版整个 collect 没有任何 try，异常（indexAt 里的
                    // 边界、歌词行数被中途换掉等）会终止本协程，
                    // 于是 _index 永远停在最后一帧。
                    //
                    // ⇒ 教训：**一条数据流上每个协程都要单独观测**，
                    // 上层心跳正常不代表下层没死。
                    // ⭐ v1.19.72（P0-2 修复）：心跳**只在计算成功后更新**。
                    //
                    // ## 修复前的问题
                    //
                    // 原代码把 `indexHeartbeatAt = ...` 与 `indexHeartbeatCount++`
                    // 放在 `runCatching {...}.onFailure{...}.onSuccess{...}` **之后**，
                    // 属于无条件执行 —— 于是：
                    //
                    //   · indexAt 每次都抛异常时，心跳照样每帧更新
                    //   · 看门狗只看心跳时间戳，永远认为「计算健康」
                    //   · 而 _index 其实一直是旧值 ⇒ 歌词不滚动，面板却显示正常
                    //
                    // 更糟的是 `onSuccess { lastIndexError = null }`：
                    // 只要有一次成功就清掉错误，即使之后连续失败。
                    // 故障状态被伪装成健康。
                    //
                    // ## 修复后的语义
                    //
                    //   · 成功 → 更新心跳 + 清空错误 + 累加计数
                    //   · 失败 → 更新 lastIndexError，**不动心跳与计数**
                    //   · 连续失败 → 心跳停滞 ⇒ 看门狗能识别 ⇒ 触发重启
                    //
                    // 这不改变"单次异常不该终止协程"的设计（那是对的，
                    // 一帧算不出来不代表数据流坏了），只是不再谎报健康。
                    val computedIndex = runCatching {
                        st.lyric?.lines?.let { LyricParser.indexAt(it, adjusted) } ?: -1
                    }
                    val failure = computedIndex.exceptionOrNull()
                    if (failure != null) {
                        // 失败：只记录，不动心跳。让看门狗通过"心跳停滞"发现。
                        lastIndexError = "${failure.javaClass.simpleName}: ${failure.message}"
                    } else {
                        // ⭐ v1.19.72 第三轮（第 4 项）：写回前**再校验一次代号**。
                        //
                        // 上面的换代检查与这里之间没有原子性保证：检查通过的瞬间，
                        // 另一个线程可能刚好启动了新协程（incrementAndGet 已执行）。
                        // 此时本协程若继续写 _index，就会用**旧数据覆盖新协程的结果**。
                        //
                        // 这个窗口极窄但真实：看门狗重启 + 用户切歌同时发生时能撞上。
                        // 表现是"歌词行号跳回上一首"。
                        //
                        // 现在写回是"校验后立即写"，虽然仍不是严格原子（需要 CAS 才能做到），
                        // 但把窗口从"整个 compute 耗时"缩到"两条指令之间"，
                        // 并且新协程启动时旧 Job 已被 cancel（cancel 会在下一个挂起点生效），
                        // 实际不可能再写入。
                        if (indexGeneration.get() == myGeneration) {
                            val newIndex = computedIndex.getOrDefault(-1)
                            val oldIndex = _index.value
                            _index.value = newIndex
                            // 成功才清错误、才心跳、才计数
                            lastIndexError = null
                            indexHeartbeatAt = SystemClock.elapsedRealtime()
                            indexHeartbeatCount++

                            // ⭐ v1.20.7：整行歌词的行切换也要记录。
                            //
                            // ## 为什么必须记在这里
                            //
                            // `KaraokeClock` 在 `active=false` 时直接返回常量 0，
                            // **根本不进协程** —— 所以整行歌词不会产生任何记录。
                            // 真机日志里一首 196 秒的歌只有 5 条 LINE，
                            // 说明绝大多数行是整行的 —— 若"末字没显示完"发生在
                            // 这些行上，原记录器永远看不到。
                            //
                            // 记在这里的好处：**每一次行切换都会经过这里**，
                            // 与时钟是否运行无关。
                            // ⚠️ v1.21.1：**先判开关，再拼字符串**。
                            //
                            // 修复前 `detail` 作为参数在调用前就拼好了 ——
                            // 而 `add()` 第一行才判 `_recording`。于是记录关闭时，
                            // **每一次行切换仍会做一次字符串拼接 + take(12) 分配**。
                            //
                            // 行切换约 2~5 秒一次，开销不算大，但这是纯浪费：
                            // 正式用户不会打开记录，却要为它付每行一次的对象分配。
                            // 高频路径上"先判开关再构造参数"是必须的纪律。
                            if (newIndex != oldIndex && newIndex >= 0 &&
                                KaraokeTimelineRecorder.recording.value
                            ) {
                                val line = st.lyric?.lines?.getOrNull(newIndex)
                                if (line != null && line.words.isEmpty()) {
                                    val next = st.lyric?.lines?.getOrNull(newIndex + 1)
                                    KaraokeTimelineRecorder.add(
                                        kind = KaraokeTimelineRecorder.Kind.PLAIN_LINE,
                                        atMs = line.timeMs,
                                        detail = "line=$newIndex start=${line.timeMs} " +
                                            "dur=${line.durationMs} text='${line.text.take(12)}' " +
                                            "nextStart=${next?.timeMs ?: -1}",
                                        value = 0,
                                    )
                                }
                            }
                        }
                    }
                }
                // 正常结束只发生在被换代或 Flow 结束时，
                // 两者都意味着「本协程不该再被当作健康的」。
                // 同样只在仍是当前代时才改 —— 否则会把新协程的 true 覆盖成 false。
                if (indexGeneration.get() == myGeneration) {
                    indexRunning = false
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                // ⭐ v1.19.72 第三轮（第 4 项）：**取消必须正常透传，不能记成故障**。
                //
                // ## 修复前的问题
                //
                // 原来的 catch 是 `catch (t: Throwable)` —— CancellationException
                // 也继承 Throwable，于是被当成"上游 Flow 崩了"：
                //   · 写 lastIndexError = "JobCancellationException: ..."
                //   · 诊断页显示一条假故障
                //   · 看门狗据此认为下标计算坏了，可能再触发一次重启 → 抖动
                //
                // 而取消是**正常的生命周期事件**（换代、页面关闭），不是错误。
                //
                // ## 处置
                //
                // 只把 indexRunning 置 false（若仍是当前代），然后**原样抛出**——
                // 协程的取消语义必须向上传播，吞掉会让父作用域的取消失效。
                if (indexGeneration.get() == myGeneration) {
                    indexRunning = false
                }
                throw c
            } catch (t: Throwable) {
                // combine/collect 层面的异常（上游 Flow 崩了）同样致命，
                // 也不能让它悄悄把协程带走。
                // 但同样只在仍是当前代时才写故障状态，避免污染新协程。
                if (indexGeneration.get() == myGeneration) {
                    lastIndexError = "${t.javaClass.simpleName}: ${t.message}"
                    indexRunning = false
                }
                throw t
            }
        }
    }

    // ---------------- v1.18.5：下标计算协程的健康观测 ----------------

    /**
     * v1.18.5：本协程最近一次算出下标的时间（`SystemClock.elapsedRealtime()`）。
     *
     * ## 为什么必须与 [PlaybackMonitor] 的心跳分开
     *
     * 通知栏显示的歌词是**两级流水线**：
     * ```
     * MediaSession → PlaybackMonitor.positionMs（协程 A）
     *             → LyricEngine.index      （协程 B）→ 通知
     * ```
     * v1.18.4 只观测了 A，于是 A 正常时面板一切正常，
     * 而真正卡住的是 B —— 面板**看不出任何异常**，白查一轮。
     *
     * ⇒ 每个协程都要有自己的心跳，任一级停摆都能被看到。
     */
    @Volatile
    var indexHeartbeatAt: Long = 0L
        private set

    /** v1.18.5：下标计算累计成功次数（纯诊断用）。 */
    @Volatile
    var indexHeartbeatCount: Long = 0L
        private set

    /**
     * v1.18.5：本协程是否在跑。
     *
     * 死掉时不会自己改回 true —— 只能由 [restartIndexLoop] 或进程重启恢复。
     */
    @Volatile
    var indexRunning: Boolean = false
        private set

    /** v1.18.5：最近一次异常摘要。 */
    @Volatile
    var lastIndexError: String? = null
        private set

    /**
     * 下标循环代号（v1.18.5 引入，v1.19.72 P0-3 改为原子）。
     *
     * 每次 [startIndexLoop] 自增；协程内部记住自己诞生时的值，不一致就退出。
     *
     * 同 [loadGeneration]：并发 `startIndexLoop` 可能拿到相同代号，
     * 导致两个协程都认为自己是最新一代、同时写 `_index`。
     */
    private val indexGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * v1.18.5：看门狗判定「下标计算已停」的心跳阈值（毫秒）。
     *
     * 取 5 秒的理由与前台服务那套一致：
     * 播放档最快 50ms 一轮，慢档 200ms，连续 5 秒不动必然是死了。
     * 注意这比「应当更新一次」的间隔宽松得多，避免把
     * 「暂停/ 没歌时本就不更新」误判成死掉。
     */
    const val INDEX_STALE_MS = 5_000L

    private fun load(
        track: TrackInfo?,
        enabled: Set<String>,
        order: List<String>,
        override: Map<String, String>,
    ) {
        // 先处理"没有曲目"的退化情形，后面的逻辑才能安全用非空 track。
        //
        // ⚠️ 这个判空必须在 `forcedIntentActive(track.key())` **之前** ——
        // v1.19.205 首次提交把它放在后面，CI 直接报
        // 「Only safe (?.) or non-null asserted (!!.) calls are allowed
        //   on a nullable receiver of type 'TrackInfo?'」。
        // 本机无 JDK，这类错误只能靠 CI 抓，代价是一轮发布。
        if (track == null || track.isBlank()) {
            loadJob?.cancel()
            cancelRetry()
            _state.value = State(
                status = if (PlaybackMonitor.listenerConnected) Status.IDLE else Status.NO_PERMISSION
            )
            _index.value = -1
            return
        }

        // ⭐⭐⭐ v1.19.205：自动链路**跟着用户的强制意图走**，而不是「让路」。
        //
        // ## v1.19.203 错在哪（用户实测：换源后必须再点一次「重取」）
        //
        // 上一版让自动链路「让路」= 这一趟什么都不做。于是那次
        // 「改设置 → 自动链路」的触发被整条吞掉，只留下 `refresh` 那一个
        // 强制请求当唯一来源。它一旦失败或被取消，用户看到的就是
        // 「选了源、返回，歌词毫无变化，必须再点重取」——
        // 而 v1.19.188 之前自动链路总会再跑一次，所以从不至于毫无反应。
        //
        // ## 现在：升级而不是让路
        //
        // 若用户刚要求强制刷新这首歌，那么这次自动加载也走
        // `forceRefresh = true`。两条路径的**结果**因此一致（都绕过缓存），
        // 谁后完成谁写 state 都无所谓 —— 不再需要「谁取消谁」的协调，
        // 也就不存在「两边都不干活」的空档。
        //
        // 代价：用户改源的瞬间可能重复联网一次（`refresh` 与自动链路各一次）。
        // 刻意接受 —— 这是用户主动动作（点「用此源」），
        // 一次多余请求远比「点了没反应」可接受；且两者请求的是同一个源、
        // 同一个候选，命中的是同一条结果。
        val forceThisLoad = forcedIntentActive(track.key())

        loadJob?.cancel()
        // v1.12.7：切歌/改配置时作废上一首歌的退避重试。
        // 否则旧歌的重试醒来后会发现 track 不匹配而自行退出 ——
        // 虽然最终不会污染状态，但会白占一个协程；更重要的是
        // 若用户切回同一首歌，旧任务的 key 恰好相等，会造成重复重试。
        cancelRetry()
        val effectiveOrder = order.filter { it in enabled }

        fetch(track, effectiveOrder, forceRefresh = forceThisLoad)
    }

    /**
     * 手动重试。[force] 为真时忽略本地缓存。
     *
     * ## ⭐⭐⭐ 为什么会有这个函数，以及它为什么长成现在这样
     *
     * ### 用户先后报了三个症状
     *
     * 1. 歌词页右上角「重取」点下去**毫无反应**，连加载中都不出现；
     * 2. 调试页换源「选用」后返回，**源名字变了、歌词没变**；
     * 3. （v1.19.203 之后）**换源后必须再点一次「重取」才会走新源**。
     *
     * ### 根因：`loadJob` 是一个槽位，而有三方在抢它
     *
     * [fetch] 开头无条件 `loadJob?.cancel()`，[load] 也是。而参与方有三个：
     * `refresh`（用户点按钮）、自动链路（改配置触发）、退避重试。
     * 后进入者取消先进入者，**谁写最后谁赢**。
     *
     * 「改源」这个动作同时踩中前两条：
     *
     * ```kotlin
     * SettingsStore.update { ...sourceOverride... }   // ① 同步改内存
     * LyricEngine.refresh(force = true)               // ② 强制重取
     * ```
     *
     * ① 改 StateFlow（同步生效），其订阅者是自动链路，会在**稍后的派发**里
     * 跑 `load(forceRefresh = false)`。② 立刻同步进入 `fetch`。于是：
     *
     * ```
     * 时序 A：② 先建 job → ①的自动链路后到 → cancel ② → 走缓存
     *         ⇒ 命中旧缓存：**歌词没变**，而 fromSourceId 来自新一次运行
     *         ⇒ 症状 2「源名变了、歌词没变」
     * 时序 B：①的自动链路先建 job → ②后到 → cancel 它 → 强制生效（正确）
     * ```
     *
     * 两种时序随机发生 ⇒ 症状 2 是**间歇**的。
     *
     * ### v1.19.203 的错解（造成了症状 3）
     *
     * 当时让自动链路「让路」= 这一趟什么都不做。结果那条触发被整条吞掉，
     * 只剩 `refresh` 一个来源；它一旦失败或没发出去，就是
     * 「选了源、返回，毫无变化，必须再点重取」——
     * 而 v1.19.188 之前自动链路总会再跑一次，所以从不至于毫无反应。
     *
     * ### 现在的设计：**统一由自动链路取词**
     *
     * 治本的做法不是协调两条路径，而是**只留一条**：
     *
     * - 调试页那两个动作（用此源 / 清除）改为**只改设置**，
     *   并先调 [requestForcedReloadFor] 登记「这次要绕过缓存」；
     * - 自动链路看到登记，把那一次升级为 `forceRefresh = true`；
     * - [refresh]（用户点按钮）仍然自己 `fetch`，但也登记同一个意图 ——
     *   这样若随后有自动链路插进来，它也是强制，**结果一致**，
     *   不会再把新结果覆盖成旧缓存。
     *
     * 关键点：两条路径的**结果相同**时，"谁取消谁"就不再有影响。
     * 这比让某一方退让更稳 —— 退让会制造"没人干活"的空档。
     *
     * 代价：改源瞬间可能重复联网一次（`refresh` 与自动链路各一次）。
     * 那是用户主动动作，一次多余请求远比"点了没反应"可接受。
     */
    fun refresh(force: Boolean = true) {
        val track = _state.value.track ?: PlaybackMonitor.track.value ?: return
        val settings = SettingsStore.current()
        if (force) {
            // 登记「这首歌这一轮要绕过缓存」。
            //
            // `refresh` 自己会立刻 `fetch(force = true)`，所以这里登记的目的
            // 不是"让谁来替我做"，而是**兜住随后可能插入的自动链路**：
            // 它读到同一个代号，那一次也会是强制 —— 结果与本次一致，
            // 于是它不会把刚取到的新结果覆盖成旧缓存。
            forcedRefreshKey = track.key()
            forcedRefreshAtMs = android.os.SystemClock.uptimeMillis()
        }
        fetch(track, settings.sourceOrder.filter { it in settings.enabledSources }, forceRefresh = force)
    }

    /**
     * 「用户刚要求强制刷新这首歌」的一次性代号（v1.19.203，v1.19.205 修正）。
     *
     * 语义：非 null 且等于当前曲目 key ⇒ 自动链路（[load]）这一趟
     * 升级为 `forceRefresh = true`（绕过缓存取新结果）。
     *
     * ## v1.19.205：从「让路」改为「升级」
     *
     * 上一版是「让路」即这一趟什么都不做，结果那条触发被整条吞掉，
     * 只剩 `refresh` 一个来源；它一失败就毫无反应（用户实测必须再点重取）。
     * 现在改为两条路径都绕过缓存，**结果一致**，谁赢都对，
     * 不再需要「谁取消谁」的协调。
     *
     * ## 清理时机
     *
     * 由 [fetch] 里那条协程的 `finally` 清空 —— **不是**"启动后立即清"。
     *
     * 为什么必须等结束：自动链路是异步派发的，它可能在请求
     * **刚开始**时到达。若提前清掉代号，那一趟会退回走缓存，
     * 用户就看到「换了源、歌词没变」。
     *
     * 为什么用 finally 而不是成功分支：取消、异常、正常返回三条路都要清。
     * 漏清任何一条，代号就永久挂着，之后同一首歌每次自动加载都会被
     * 强制绕过缓存 —— 表现为「每次切回这首歌都重新联网」，白耗流量。
     *
     * `@Volatile` 而非 State：它不驱动 UI，只做两条协程之间的可见性判定。
     */
    @Volatile
    private var forcedRefreshKey: String? = null

    /** 登记时刻（`SystemClock.uptimeMillis`），用于代号的自动过期。 */
    @Volatile
    private var forcedRefreshAtMs: Long = 0L

    /**
     * 代号的存活上限（毫秒）。
     *
     * ## 为什么需要一个上限
     *
     * 代号正常由 [fetch] 的 `finally` 清掉。但有两条路径可能让它**留下来**：
     *
     * 1. 登记后自动链路没有触发（例如目标曲目已不是当前曲目，
     *    `combine` 不会为它发一次加载）；
     * 2. 登记后进程内的取词链路因异常提前结束，`finally` 跑了但那次
     *    并不是生效的强制请求。
     *
     * 残留的后果是：下次这首歌加载时被静默升级为强制 ⇒ 每次都重新联网，
     * 用户看到的是"这首歌的缓存失效了"。
     *
     * 3 秒足够覆盖一次正常点击到请求发出的全过程（那是毫秒级），
     * 又短到不会影响下一次有意为之的操作。
     */
    internal val FORCED_INTENT_TTL_MS = 3_000L

    /**
     * 代号是否对**当前**曲目生效（生产唯一调用点，转调下面的纯函数）。
     *
     * 只负责把三个字段与当前时钟喂给 [forcedIntentActive] 那个纯重载 ——
     * 判据本身只有一份实现，测试测的就是生产跑的那份。
     */
    private fun forcedIntentActive(trackKey: String): Boolean = forcedIntentActive(
        registeredKey = forcedRefreshKey,
        targetKey = trackKey,
        registeredAtMs = forcedRefreshAtMs,
        nowMs = android.os.SystemClock.uptimeMillis(),
    )

    /**
     * 登记「这首歌下一次加载要绕过缓存」（v1.19.205）。
     *
     * 供 [org.eu.dinghongyu.autolyrics.ui.screen.DebugScreen] 的
     * 「用此源 / 用此候选」使用：那里只改设置、不再直接调 [refresh]，
     * 让自动链路成为**唯一**的取词路径，从根上消除两条路径互抢。
     *
     * @param trackKey 目标曲目。只有这个 key 的加载会被升级为强制，
     *   其他曲目不受影响（切歌不误伤）。
     */
    fun requestForcedReloadFor(trackKey: String) {
        if (trackKey.isBlank()) return
        forcedRefreshKey = trackKey
        forcedRefreshAtMs = android.os.SystemClock.uptimeMillis()
    }

    /**
     * 用户**从通知栏点进来**时的取词策略（v1.19.191）。
     *
     * ## 修复的问题
     *
     * 改前 `MainActivity.handleGotoLyrics()` 无条件调 [refresh]`(force = true)`，
     * 于是**每点一次通知就重新联网一次** —— 哪怕这首歌的歌词早就取到了。
     *
     * 用户的反馈很直接：「明明有的时候这首歌的歌词已经获取成功了」
     * 却还在重新取。而且这期间 `fetch()` 会把 state 重置成 `LOADING`，
     * 屏幕上已有的歌词会被清空、再重新填回来 —— 白白闪一下。
     *
     * ## 为什么当初写成 force = true
     *
     * 原注释的理由是成立的：`onResume` 里的 [retryIfUnresolved] 用
     * `force = false`，会命中**负缓存**，于是「上次没查成」的用户点进来
     * 只能盯着空页面。他要的是立刻看到歌词。
     *
     * ## 但那个理由只对"没歌词"成立
     *
     * 关键区分：**已经拿到歌词**和**上次没查成**是两种状态。
     * 前一种情况下强制联网纯属浪费（还带一次空白闪烁）；
     * 后一种才需要绕过负缓存。
     *
     * 所以判据不能是"是不是用户点进来的"，而是"**现在手上有没有歌词**"：
     *
     * ```
     * 手上已有歌词（state.lyric != null）→ 走缓存（force = false）
     *                                    命中就什么都不做，绝不重新联网
     * 手上没有歌词                        → 强制（force = true）
     *                                    绕过负缓存，立刻再试一次
     * ```
     *
     * ## 为什么"已有歌词"时还要调一次 fetch
     *
     * 因为用户可能是在**别的歌**在播时点进来的：`_state.value.track`
     * 与 `PlaybackMonitor.track` 不一致。那种情况下必须重新加载 ——
     * 但走的仍是缓存路径，如果那首歌的歌词在缓存里，同样不会联网。
     *
     * 换句话说：这里不需要判断"要不要取"，只需要判断"要不要绕过缓存"。
     * 取不取由 `fetch` 的既有逻辑决定。
     */
    fun refreshForNotificationTap() {
        val st = _state.value
        val track = st.track ?: PlaybackMonitor.track.value ?: return

        // 已经有这篇歌词了 → 不许绕过缓存。
        //
        // 注意判据是 `lyric != null` 而不是 `status == FOUND`：
        // 纯文本降级也算"有内容可以给用户看"，同样不需要重新联网。
        val hasLyric = st.lyric != null
        val settings = SettingsStore.current()
        fetch(
            track,
            settings.sourceOrder.filter { it in settings.enabledSources },
            forceRefresh = shouldForceOnNotificationTap(hasLyric),
        )
    }

    /**
     * v1.12.6：回到前台时，若当前歌是「上次没查成」就自动再查一次。
     *
     * 已被下面的自动退避重试取代，保留给「手动点重取失败后再回前台」兜底。
     */
    fun retryIfUnresolved() {
        val st = _state.value
        if (st.status != Status.NOT_FOUND && st.status != Status.ERROR) return
        val track = st.track ?: PlaybackMonitor.track.value ?: return
        // 没有 track 说明是「连播放信息都没有」，那是权限问题，重取词也没用
        if (track.isBlank()) return
        refresh(force = false)
    }

    /**
     * v1.12.7：**自动退避重试**——让「熄屏切歌丢歌词」不需要用户做任何操作。
     *
     * ## 为什么 [retryIfUnresolved] 还不够
     *
     * 它只在 `MainActivity.onResume` 里被调用。而实际场景里，
     * 用户亮屏后**很可能根本没打开 App**，只是看到桌面上的悬浮窗。
     * 这时没有任何东西会触发重试，歌词就一直空着 ——
     * 而这恰恰是用户报障时描述的「悬浮窗也没歌词」。
     *
     * 所以这里不依赖 Activity 生命周期，也不依赖亮屏广播
     * （`ACTION_SCREEN_ON` 需要动态注册，且部分ROM 上不保证送达）。
     * 改为**由播放轮询驱动**：只要当前状态还是「没解决」，
     * 就每隔一段时间自己再试一次。
     *
     * ## 为什么用退避而不是固定间隔
     *
     * 播放轮询本身每 50~200ms 一趟，若在这里无脑重试就是灾难性的流量。
     * 退避序列 [3, 10, 30, 60, 120] 秒：前几次密集（网络刚恢复时尽快补上），
     * 之后拉长（确实没网就别白试了）。累计约 4 分钟，覆盖绝大多数「解锁后看一眼」的场景。
     *
     * 超过退避数组长度后停止 —— 真长时间没网就不惊动用户了，
     * 等他手动点「重取」或下次切歌。
     *
     * ## 为什么不会浪费请求
     *
     * 重试用 `force = false`：真正「确实没歌词」的歌会命中负缓存（TTL 3 天），
     * 直接返回、不发任何请求。所以退避只对「网络失败导致没查成」的场景有效，
     * 代价极低。
     */
    private fun scheduleRetry(trackKey: String) {
        if (retryJob?.isActive == true) return
        retryJob = AppScope.io.launch {
            for (step in RETRY_DELAYS_MS) {
                delay(step)
                val st = _state.value
                // 只为同一首歌重试；用户已切歌就没必要了
                if (st.track?.key() != trackKey) return@launch
                // 状态已经解决（拿到词、或又开始加载）→ 不再重试
                if (st.status != Status.NOT_FOUND && st.status != Status.ERROR) return@launch
                val t = st.track ?: return@launch
                fetch(t, currentOrder(), forceRefresh = false)
            }
        }
    }

    private fun currentOrder(): List<String> {
        val s = SettingsStore.current()
        return s.sourceOrder.filter { it in s.enabledSources }
    }

    private fun cancelRetry() {
        retryJob?.cancel()
        retryJob = null
    }

    private fun fetch(track: TrackInfo, order: List<String>, forceRefresh: Boolean) {
        // v1.12.1：请求序号。每发起一次取词 +1。
        //
        // 用它而不是「比较 loadJob === 我的 job」来判定自己是否过期：
        // 命中内存缓存时 load() 全程不挂起，协程可能在 `loadJob = launch{}`
        // 这条赋值真正生效前就跑完了，那时 loadJob 还是上一条或 null，
        // 用身份比较会把**正常结果**误判为过期而丢弃 —— 歌词就永远不出来了。
        // 序号在发起请求前自增，与协程何时被调度无关，判断可靠。
        val generation = loadGeneration.incrementAndGet()
        loadJob?.cancel()

        // v1.19.191：**同一首歌且已有歌词时，不要把 state 清成 LOADING**。
        //
        // ## 修复的闪烁
        //
        // 改前这里无条件 `_state.value = State(track, LOADING)`。于是即便
        // 下一步就命中**内存缓存**（几毫秒），中间也会经过一个
        // `lyric == null` 的 LOADING 状态 —— UI 立刻把已有歌词擦掉，
        // 再等结果回来重新填上。用户看到的就是"闪一下"。
        //
        // 最典型的触发路径：从通知栏点进来（`handleGotoLyrics`），
        // 即使缓存命中，也会闪。这与"每次都重新获取"的观感是叠加的。
        //
        // ## 判据
        //
        // ```
        // 已有歌词 && 仍是同一首歌  → 保留旧 lyrics，只把 status 置 LOADING
        // 否则（切歌 / 无歌词 / 首次）→ 照旧清空
        // ```
        //
        // **切歌必须清空** —— 旧歌歌词跨曲目显示是更严重的问题
        //（任务书反复强调的那条）。所以这里比对 `track.key()`，
        // 不同歌一律走原来的清空路径。
        val prev = _state.value
        val sameTrackWithLyric = shouldKeepLyricDuringLoad(
            hasLyric = prev.lyric != null,
            sameTrack = prev.track?.key() == track.key(),
        )
        _state.value = if (sameTrackWithLyric) {
            // 保留 lyric / fromSourceId / attempts，只换状态标记。
            prev.copy(track = track, status = Status.LOADING)
        } else {
            State(track = track, status = Status.LOADING)
        }
        loadJob = AppScope.io.launch {
            // ⭐ v1.19.203：强制刷新结束后**一定**要清代号。
            //
            // 用 finally 而不是在成功分支里清：取消 / 异常 / 正常返回
            // 三条路都要清。漏清任何一个分支，代号就会永久挂着，
            // 之后每次切回这首歌的自动加载都会被 [load] 的守卫拦掉 ——
            // 表现为"这首歌再也取不到词"，比原 bug 严重得多。
            try {
                val result = try {
                    LyricRepository.load(track, order, forceRefresh)
                } catch (t: Throwable) {
                    // v1.12.1：**取消必须放出去**，不能当失败处理。
                    //
                    // 切歌时上一条协程会被 cancel()，而 CancellationException 是 Throwable，
                    // 旧版直接把它兜住了，于是：切歌瞬间 UI 闪一下「加载失败」，
                    // 更糟的是这条**旧歌**的 ERROR 状态会把**新歌**刚设的 LOADING 覆盖掉。
                    // 现在放行后，取消的协程就地结束，什么都不写。
                    if (t is CancellationException) throw t
                    _state.value = State(track, Status.ERROR, message = t.message)
                    return@launch
                }
                // v1.12.1：写回之前再确认「我还是最新的一次请求」。
                // cancel() 到协程真正抛异常之间有窗口，若这期间用户已切到别的歌，
                // 这里就会把**旧歌的结果**写进**新歌**的状态里（表现为歌词闪一下错歌）。
                if (generation != loadGeneration.get()) return@launch
                _state.value = State(
                    track = track,
                    status = if (result.lyric != null) Status.FOUND else Status.NOT_FOUND,
                    lyric = result.lyric,
                    fromSourceId = result.fromSourceId,
                    attempts = result.attempts,
                )
                // v1.12.7：拿到词就停；没解决就排一次自动退避重试。
                //
                // 只在 `networkFailed` 时排：那种情况明确是「网络没通」，
                // 而非「确实没歌词」。真没歌词的走负缓存，重试也没意义，
                // 不该为它反复联网。
                if (result.lyric != null || !result.networkFailed) {
                    cancelRetry()
                } else {
                    scheduleRetry(track.key())
                }
            } finally {
                if (forceRefresh) forcedRefreshKey = null
            }
        }
    }

    /** 当前生效的精度档位（供 UI 展示）。 */
    fun precision(): PrecisionMode = SettingsStore.current().precisionMode

    // ------------------------------------------------------------------
    // 纯判据（v1.19.191 抽出，供测试直接调用）
    //
    // 抽出来的理由和 `LyricRepository.memoryAdmission` 一样：这两个判断
    // 决定了「要不要重新联网」和「要不要清空画面」，判错的方向都不好
    //（多联网 vs 闪一下），而写在 object 里无法被 JVM 测试驱动。
    // ------------------------------------------------------------------

    /**
     * 通知栏点进来时，是否需要**绕过缓存**取词。
     *
     * @param hasLyric 当前 state 里是否已有可显示的歌词
     * @return true = 强制联网（绕过正/负缓存）；false = 正常走缓存
     *
     * ## 判据是"有没有歌词"，不是"是不是用户点进来的"
     *
     * 后者是改前的思路，它的错误在于把两种完全不同的状态混成一个动作：
     *
     * | 现状 | 正确动作 | 改前的动作 |
     * | --- | --- | --- |
     * | 已有歌词 | 走缓存，大概率零联网 | 强制联网（浪费 + 闪一下） |
     * | 上次没查成 | 强制，绕过负缓存 | 强制联网（正确） |
     *
     * 用户报的「明明歌词已经获取成功了，还重新获取」就是第一行。
     */
    /**
     * 一次性强制意图是否生效（v1.19.205）—— **纯函数，供测试直接驱动**。
     *
     * ## 为什么抽出来
     *
     * 这个判据有两个独立维度，判错任一个都会产生真实缺陷：
     *
     * | 判错的方向 | 用户看到什么 |
     * | --- | --- |
     * | 曲目匹配太宽 | 切歌时误升级成强制 ⇒ 白联网 |
     * | 曲目匹配太窄 | 「用此源」不生效 ⇒ 换了源歌词不变 |
     * | 过期判太宽 | 代号永久残留 ⇒ 这首歌每次加载都重新联网 |
     * | 过期判太窄 | 用户点了「用此源」，请求还没发出意图就过期 ⇒ 无效 |
     *
     * 四个方向都是"看起来能跑、只有用户能发现"的类型，必须能被 JVM 穷举。
     *
     * @param registeredKey 已登记的曲目 key（`null` = 没有意图）
     * @param targetKey 本次要加载的曲目 key
     * @param registeredAtMs 登记时刻
     * @param nowMs 当前时刻（显式传入，测试才能覆盖过期边界而不必 sleep）
     * @param ttlMs 存活上限
     */
    internal fun forcedIntentActive(
        registeredKey: String?,
        targetKey: String,
        registeredAtMs: Long,
        nowMs: Long,
        ttlMs: Long = FORCED_INTENT_TTL_MS,
    ): Boolean {
        // 空 key 一律不生效。
        //
        // 理由：`trackKey` 来自 `TrackInfo.key()`，理论上非空，但
        // `DebugScreen` 用的是 `track?.key().orEmpty()` —— 没有曲目信息时
        // 就是空串。若允许空串互相匹配，一个"没有曲目"的状态会与
        // 另一处同样为空的登记意外对上，把加载误升级成强制。
        //
        // 这一条是测试 `blank key never matches` 抓出来的
        //（初版实现确实漏了它）。
        if (registeredKey.isNullOrBlank() || targetKey.isBlank()) return false
        if (registeredKey != targetKey) return false
        val age = nowMs - registeredAtMs
        // 时钟回拨（age < 0）按"有效"处理：
        // 宁可多一次强制请求，也不要让用户的「用此源」静默失效 ——
        // 前者只是多耗一次流量，后者是功能不可用。
        return age < 0 || age <= ttlMs
    }

    internal fun shouldForceOnNotificationTap(hasLyric: Boolean): Boolean = !hasLyric

    /**
     * v1.20.4：歌手别名表发生变化时，本次自动加载是否要绕过缓存重搜。
     *
     * 只有一条规则：**上一份别名表存在，且与这次不同**。
     *
     * - `previous == null`（管线启动后的首次观察）→ false：
     *   启动时的初始配置不该把当前曲目的缓存全部作废；
     * - 其它配置（源顺序、启用源）变化不会改变别名表 → false，照旧走缓存；
     * - 用户新增/编辑/删除别名 → true，调用方为当前曲目登记强制意图，
     *   随后 [load] 会把这次加载升级为 `forceRefresh = true`。
     *
     * 抽成纯函数是为了让测试直接锁住「首次不触发 / 相同不触发 / 变更必触发」
     * 三个边界，而不必拉起整条 Flow 管线。
     */
    internal fun aliasConfigChanged(
        previous: Map<String, List<String>>?,
        current: Map<String, List<String>>,
    ): Boolean = previous != null && previous != current

    /**
     * 取词开始时，是否要**保留**当前已有的歌词（不清成空 LOADING）。
     *
     * @param hasLyric 当前 state 里是否已有歌词
     * @param sameTrack 当前 state 的曲目是否就是要取的这首
     *
     * ## 两个条件都必须满足
     *
     * `sameTrack` 是硬性要求：**旧歌歌词绝不能跨曲目显示**。
     * 若只判 `hasLyric`，切歌时会把上一首的歌词留在屏幕上，
     * 直到新结果回来 —— 那是比"闪一下"严重得多的问题。
     *
     * `hasLyric` 则决定闪不闪：有歌词时保留，画面连续；
     * 没歌词时清空本来就是对的（空 → 加载中 → 有内容）。
     */
    internal fun shouldKeepLyricDuringLoad(hasLyric: Boolean, sameTrack: Boolean): Boolean =
        hasLyric && sameTrack

    /**
     * 是否应当把现有歌词显示为**淡化**状态（v1.19.208，方案 B）。
     *
     * ## 为什么需要它
     *
     * v1.19.191 让"重新加载时保留旧歌词"，消除了闪空。副作用是：
     * 界面上**看不出**正在重新取词 —— 用户点「重取」后一片安静，
     * 不知道它有没有在跑（用户实测反馈："没有出现加载状态"）。
     *
     * 而 `EmptyHint` 里那句「正在获取歌词…」只在 `lines.isEmpty()` 时才显示，
     * 有歌词时永远看不到。
     *
     * ## 为什么用"淡化"而不是"清空"或"加进度条"
     *
     * | 做法 | 重取期间看到 | 问题 |
     * | --- | --- | --- |
     * | 清空 + 加载提示 | 空白 | 就是 v1.19.191 修掉的闪空 |
     * | 加进度条 | 旧歌词 + 条 | 要额外占布局空间，窄屏挤 |
     * | **淡化** | 旧歌词变淡 | 无（本方案） |
     *
     * 淡化的好处是**不改变布局**，只在原有内容上叠一个 alpha ——
     * 既给了"正在处理"的视觉信号，又不会有新旧歌词硬切。
     *
     * ## 判据
     *
     * 只有**同时**满足两条才淡化：
     * - `status == LOADING`：确实在取词
     * - `hasLyric`：手上还有旧歌词可显示
     *
     * 第二条不能省：没有歌词时 `EmptyHint` 已经在显示「正在获取歌词…」，
     * 再淡化一遍没有意义，而且那块是提示文字、不是歌词。
     *
     * ## 为什么只淡化、不彻底压暗
     *
     * alpha 取 0.4 是刻意的：歌词仍然可读（用户可能在等结果时继续看），
     * 但"变淡了"这件事一眼可见。若压到 0.15 就接近消失，等于变相清空。
     */
    internal fun shouldDimLyricDuringLoad(status: Status, hasLyric: Boolean): Boolean =
        status == Status.LOADING && hasLyric
}
