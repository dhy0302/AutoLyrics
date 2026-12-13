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

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.media.session.PlaybackState
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.data.TransportCapabilities
import org.eu.dinghongyu.autolyrics.ui.components.AlbumArt
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/** 一个 MediaSession 在某一时刻的完整快照。 */
data class SessionSnapshot(
    /** 会话标识（包名 + token 哈希） */
    val key: String,
    val pkg: String,
    val track: TrackInfo,
    val state: Int,
    /** 已按上报时刻推算过的播放位置 */
    val positionMs: Long,
    val albumArt: Bitmap?,
    val albumArtUri: String?,
    val capabilities: TransportCapabilities,
)

/**
 * 通过 MediaSessionManager 抓取所有活跃 MediaSession。
 *
 * 这是获取 Spotify 曲名/歌手/时长/播放位置/封面，以及控制播放的正确姿势：
 *  - 读会话需要通知监听权限（Android 强制，见 [org.eu.dinghongyu.autolyrics.media.MediaNotificationListener]）
 *  - 播放位置 = `PlaybackState.position + (now - lastPositionUpdateTime)`，
 *    播放器上报是稀疏的，必须自己插值，否则进度条会一跳一跳
 */
object MediaSessionWatcher {

    /** 统一日志标签（v1.20.1）。P0 排查时靠它过滤整条链路。 */
    private const val TAG = "MediaSessionWatcher"


    @Volatile
    private var app: Context? = null

    @Volatile
    private var manager: android.media.session.MediaSessionManager? = null

    /**
     * 注册/注销的适配层（v1.20.5）。
     *
     * 生产用 [SessionRegistrar.Real]，测试可替换为可控实现 ——
     * 这是让"过期任务不得保留监听"这条**能被真正验证**的前提。
     *
     * 用 `@Volatile`：在 initExecutor 线程写、测试线程读。
     */
    @Volatile
    internal var registrar: SessionRegistrar? = null

    /** 扫描适配层（v1.20.5），用途同上。 */
    @Volatile
    internal var scanner: SessionScanner? = null

    /**
     * 仅供测试：替换适配层并返回上一次的实现，便于 finally 里还原。
     *
     * 生产代码不要调用。放在 `internal` 而不是 `private` 是为了让
     * androidTest（同模块）能注入。
     */
    internal fun installTestHooks(
        newRegistrar: SessionRegistrar?,
        newScanner: SessionScanner?,
    ): Pair<SessionRegistrar?, SessionScanner?> {
        val old = registrar to scanner
        registrar = newRegistrar
        scanner = newScanner
        return old
    }

    /**
     * v1.12.1：`MediaController.Callback` 的派发线程。
     *
     * ## 为什么要挪到主线程之外
     *
     * 旧版是 `Handler(Looper.getMainLooper())`，于是**播放器每次改播放态/换歌，
     * 回调都在主线程跑 `PlaybackMonitor.update()`** —— 而它会顺着
     * `best()` → `snapshots()` 走到 `MediaController.metadata`，
     * 那是**跨进程 Binder 调用**，必须等播放器的进程回数据。
     *
     * 主线程本该在等 vsync 画一帧，却被 Binder 往返挡住，
     * 表现出来就是「点暂停图标偶尔顿一下」。而媒体 App 更新进度时
     * 会频繁改 PlaybackState，这条路比 ticker 还密。
     *
     * ## 为什么用 HandlerThread（这里踩过两个坑）
     *
     * 坑一：`MediaController.registerCallback` 在 Android SDK 里
     * **只有接收 `Handler` 的重载，没有接收 `Executor` 的**。所以
     * `registerCallback(callback, Dispatchers.IO.asExecutor())` 编译直接失败：
     *
     *     Argument type mismatch: actual type is 'java.util.concurrent.Executor',
     *     but 'android.os.Handler?' was expected.
     *
     * 坑二：`Dispatchers.IO.asHandler()` 也不存在 ——
     * `kotlinx-coroutines-android` 只暴露 `asCoroutineDispatcher`，
     * 库里的 `asHandler` 是 internal 且接收者是 Looper，跨模块用不了。
     * 而且绕一圈 `Handler(Executor)` 也不行：那个构造器是 **API 28**，
     * 本项目 minSdk = 26，在 Android 8.0/8.1 上会抛 NoSuchMethodError。
     *
     * `HandlerThread` 是正解：自己起一条干净的线程，配一个绑定它的 Handler，
     * 既满足 SDK 要求的 `Handler` 类型，又确保回调不碰主线程。
     *
     * ## 回调体本身为什么可以放心搬到后台
     *
     * 回调体只有 `PlaybackMonitor.update()`，它做的全是 StateFlow 赋值 ——
     * StateFlow 的 `value` setter 是线程安全的，跨线程写没问题。
     * 真正读 UI 状态的一侧（Compose 的 `collectAsState`）本来就在主线程，
     * 不受这里影响。
     */
    private val callbackThread = HandlerThread("autolyrics-media-cb").apply { start() }

    private val callbackHandler = Handler(callbackThread.looper)

    // v1.12.1：**刻意不在 stop() 里 quit 这个 HandlerThread**。
    //
    // 它是 object 的属性，生命周期与进程一致；而 stop() / start() 会被反复调用
    // （权限开关、通知服务重绑），如果 stop() 里 quit，那么之后 start() 再注册
    // 回调时 looper 已经死了，回调**永远不会触发** —— 表现为「重开权限后
    // 歌词再也不更新了」，这种 bug 极难排查。
    //
    // 留着的代价只是一条几乎不占资源的空线程（无消息时 sleeping），
    // 换来的是生命周期绝对安全。这个取舍是划算的。

    /**
     * v1.12.1：保护 [controllers] / [callbacks] / [metaCache] 三个共享容器。
     *
     * ## 为什么需要锁
     *
     * 这三个集合本来是**无保护的普通 HashMap**，而它们至少被两条线程同时碰：
     *  - 主线程：`ensureStarted` → [refresh]（Activity 恢复、通知服务连上）
     *  - IO 线程：ticker → `best()` → [snapshots]（每 50~200ms 一次）
     *
     * v1.12.1 把回调也搬到 IO 线程后，交叉访问的机会变多，
     * 而 `HashMap` 在并发 resize 时可能死循环 / 抛 `ConcurrentModificationException`。
     * 这不是新引入的 bug，但改动会放大它，所以顺手补上。
     *
     * ## 锁的边界（重要）
     *
     * **只锁内存结构的读写，绝不把跨进程 Binder 调用包进锁里**。
     * 否则一次 IPC 的等待时间会把锁占住，
     * 主线程上的 [refresh] 就会跟着一起卡 —— 那正好是本次优化要消除的。
     */
    private val lock = Any()

    /**
     * v1.19.38：缓存里没有封面时，重解析元数据的最小间隔（毫秒）。
     *
     * 播放器切歌普遍分几步发 metadata，封面往往最后才到。
     * 没有这个重试，缓存会一直钉着「无封面」的结果 —— 用户实测
     * 「切到后台再进来才能拿到封面」（那会 `metaCache.clear()`）。
     *
     * 1.5 秒是权衡：足够快（用户察觉不到延迟），
     * 又不会每 tick（10 次/秒）都去反序列化 4MB 位图。
     */
    private const val ARTWORK_RETRY_INTERVAL_MS = 1_500L

    /**
     * v1.19.43：缓存条目**已经带封面**时的限时重观察参数。
     *
     * 为什么需要：v1.19.38 的重试只认 `albumArt == null`，但播放器（Spotify
     * 实测）切歌时往往先发一张**占位图**——那是一次成功的 getBitmap，
     * 非空，把重试条件彻底堵死；之后真图就绪时指纹（纯文本字段）又不变，
     * 缓存照旧命中，占位图就被永久钉住 —— 用户报「除非切后台重进」
     * （那会 `metaCache.clear()` 强制重解析一次，才看到真图）。
     *
     * 带封面的条目在 [ART_RECHECK_WINDOW_MS] 内每
     * [ART_RECHECK_INTERVAL_MS] 重解析一次，用 [MetaInfo.artKey] 比内容：
     * 真的换了就采用新图，没换就复用旧对象（不产生任何下游发射）。
     *
     * v1.19.45（用户拍板）：间隔 3s → 0.5s，且同一首歌**换过一次封面后就此收摊**
     * （[MetaCacheEntry.artChanged]）——
     * 真图到位后基本不会再变，继续反复 getBitmap/downsample 是白烧 CPU。
     * v1.19.46：0.5s → **0.2s**（占位图换真图要更快跟上；换过一次就停的
     * 省电闸不变，所以高频只发生在「还没换过」的观察期内）。
     * 换歌时条目整体重建，标记自然复位，切歌取新封面不受影响。
     */
    private const val ART_RECHECK_INTERVAL_MS = 200L
    private const val ART_RECHECK_WINDOW_MS = 30_000L

    private val controllers = LinkedHashMap<String, MediaController>()
    private val callbacks = HashMap<String, MediaController.Callback>()

    // v1.12.1：下面三个是**裸的跨线程可见性**问题（不在 [lock] 保护范围内，
    // 因为它们不是集合、没有「读改写」复合操作，加锁反而多余）。
    // 主线程写（start/ensureStarted）、IO 线程读（isLinked / callback）时，
    // 没有内存屏障就可能读到旧值。
    @Volatile
    private var sessionsListener: android.media.session.MediaSessionManager.OnActiveSessionsChangedListener? = null

    /** 抓取链路是否就绪（权限已授予且 OnActiveSessionsChangedListener 注册成功）。 */
    @Volatile
    private var linked = false

    /** 上一轮选中的会话 key：多个会话同时活跃时保持选择稳定，避免来回跳。 */
    private var lastKey: String? = null

    /**
     * v1.19.69（第二阶段 P2-2）：最近一次 [getActiveSessions] 失败的原始原因。
     *
     * ## 为什么加这个
     *
     * [refresh] / [refreshSessionsOnly] 都在 `getActiveSessions` 抛异常时静默
     * `return`。这个 early-return 本身是**正确的**（保持现状比清空状态安全），
     * 但它把「为什么突然扫不到会话」永久丢弃了。
     *
     * 用户表现是「歌词突然不动了，切后台再回来又好了」，而开发者手上
     * 什么线索都没有——这类问题历史上花过多次排查（见 `metaCache.clear()` 那几轮）。
     *
     * 现在只记录、不改变控制流：early-return 的语义完全不变。
     */
    @Volatile
    var lastScanError: String? = null
        private set

    // ==================== v1.20.1（P0 回归修复）新增的状态发布 ====================

    /**
     * 抓取链路的**真实状态**（v1.20.1 新增）。
     *
     * ## 为什么必须有一个状态机，而不是一个 `linked` 布尔量
     *
     * v1.19.92 把 [ensureStarted] 改成异步之后，`linked` 这个布尔量
     * 无法表达"任务已提交但还没跑完"。`HomeScreen` 拿到的是
     * "提交完立刻读"的旧值 → 永远 false → 一直显示「播放检测未就绪」。
     *
     * 但仅仅加一个 `Initializing` 还不够。任务书 3.3 指出：以下四件事
     * **不是同一件事**，不能挤进一个布尔量 ——
     *
     * 1. 通知读取权限是否授予（[permissionGranted]）
     * 2. 监听器是否注册成功（[listenerRegistered]）
     * 3. 最近一次扫描是否成功（[lastScanError]）
     * 4. 当前有没有正在播放的歌（`PlaybackMonitor.track`）
     *
     * 所以状态机只描述 **1+2 这一层**（检测链路本身），
     * 扫描结果与曲目由各自字段表达。这样：
     * - 「权限在、监听注册成功、但没有播放器」→ [Ready] + 无 track
     *   ⇒ **不该**显示"未就绪"
     * - 「权限在、监听注册失败」→ [Failed]
     *   ⇒ 该显示真实错误
     */
    enum class State {
        /** 还没请求过初始化。 */
        NotStarted,

        /** 已提交初始化，正在后台执行。 */
        Initializing,

        /** 监听器注册成功，检测链路可用。**不代表有歌在放**。 */
        Ready,

        /** 通知读取权限缺失 —— 链路不可能建立，需要用户去授予。 */
        PermissionDenied,

        /** 初始化失败（注册抛异常或内部错误）。看 [lastInitError]。 */
        Failed,
    }

    /**
     * 初始化代次（v1.20.2，第八轮 C-1 竞态修复）。
     *
     * ## 修复的竞态
     *
     * ```
     * initExecutor: start() 执行中（getActiveSessions / registerCallback 慢）
     * 主线程:       stop() → publishState(NotStarted)，移除监听
     * initExecutor: start() 继续跑完 → publishState(Ready)   ← 覆盖了 stop
     * ```
     *
     * 结果：**监听已被移除，状态却是 Ready**。UI 显示"已就绪"但实际不会更新，
     * 用户点重试也没用（`ensureStartedBlocking` 看到 `linked` 是 true 就只 refresh）。
     *
     * ## 修法：每次"请求搭建"与每次"停止"都递增代次
     *
     * `start()` 在发布结果前校验"我启动时的代次是否仍是最新"——
     * 不是最新说明期间有人 stop 或重启过，**丢弃这次结果**。
     *
     * 这与 `CacheEpochGuard` 是同一个模式：用单调代次表达"我这一轮是否还有效"，
     * 而不是靠时序假设。
     */
    private val initGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * 保护"代次校验 + 资源变更"的**原子性**（v1.20.5，第九轮 P0-1）。
     *
     * ## 为什么光有 AtomicInteger 不够
     *
     * ```kotlin
     * if (initGeneration.get() == myGen) {   // ← 检查
     *     sessionsListener = listener         // ← 变更
     * }
     * ```
     * 检查与变更之间可以插进一次 `stop()` —— 于是变更落在一个已经停止的系统上。
     *
     * 把两者放进同一把锁内，`stop()` 也必须拿这把锁，于是"校验+变更"对
     * `stop()` 是原子的：要么 `stop()` 先完成（我这次校验失败），
     * 要么我完成（`stop()` 之后会清掉我做的一切）。
     *
     * ## 锁顺序（防死锁）
     *
     * 只有两把锁：[initLock] 与 [lock]（后者是 v1.12.1 起就有的容器锁）。
     * 全局顺序固定为 **initLock → lock**，且 [lock] 内从不获取 [initLock]。
     * 两把锁内部都**不做 Binder**。
     */
    private val initLock = Any()

    /** 代次是否仍是最新（不加锁版本，供锁外快速判断）。 */
    private fun isCurrent(myGen: Int): Boolean = initGeneration.get() == myGen

    /**
     * 代次是否仍是最新（**必须在 [initLock] 内调用**）。
     *
     * 命名上区分 `isCurrent` 是为了让"这里在锁内"在调用点就可读 ——
     * 单靠缩进看不出锁的范围，而上一轮的 bug 恰恰是"看起来加了保护其实没有"。
     */
    private fun isCurrentLocked(myGen: Int): Boolean = initGeneration.get() == myGen

    private val _state = MutableStateFlow(State.NotStarted)

    /**
     * 链路状态流。UI 直接订阅它，**不要再读 [isLinked]**。
     *
     * 用 StateFlow 而不是普通字段：状态变化要能主动推给 Compose，
     * 而不是让 UI 在某个时机去"读一下看看"（那正是本轮 bug 的成因）。
     */
    val state: StateFlow<State> = _state.asStateFlow()

    /** 监听器是否注册成功（与 [State.Ready] 等价，但便于按维度查询）。 */
    @Volatile
    var listenerRegistered: Boolean = false
        private set

    /** 最近一次初始化失败的原因（null = 没失败过）。v1.20.1 新增。 */
    @Volatile
    var lastInitError: String? = null
        private set

    /**
     * 最近一次**监听器注册**失败的原因（v1.20.1 新增）。
     *
     * 与 [lastInitError] 的区别：这个只在 `addOnActiveSessionsChangedListener`
     * 这一段失败时设置，用于回答"到底是权限问题还是注册问题"。
     *
     * 修复前 `start()` 的 `catch (_: Throwable)` 连日志都不打 ——
     * 注册失败与"注册成功但没歌"在外部完全无法区分，是本轮排查困难的直接原因。
     */
    @Volatile
    var lastListenerRegistrationError: String? = null
        private set

    /** 最近一次成功扫描的时间（`SystemClock.elapsedRealtime()`，0 = 从未）。 */
    @Volatile
    var lastSuccessfulScanAt: Long = 0L
        private set

    /** 最近一次看到的活跃会话数（0 = 当前没有播放器）。 */
    @Volatile
    var activeSessionCount: Int = 0
        private set

    /**
     * Controller 注册失败次数（v1.20.2，第八轮 C-2）。
     *
     * ## 为什么需要这个字段
     *
     * `registerCallback` 失败时旧代码只做 `continue` —— **静默跳过该会话**。
     * 如果所有会话都注册失败：
     * - `getActiveSessions` 仍返回成功（Binder 没抛）
     * - `activeSessionCount` 仍 > 0
     * - 状态仍是 `Ready`
     *
     * 但**永远不会收到任何播放状态更新** —— 又一个"看起来就绪但实际不工作"的路径，
     * 与刚修的无 Looper 注册同类。
     *
     * 有了计数就能区分：`activeSessionCount > 0` 但
     * `controllerRegistrationFailureCount == activeSessionCount` ⇒ 全军覆没。
     */
    @Volatile
    var controllerRegistrationFailureCount: Int = 0
        private set

    /** 最近一次 Controller 注册失败的原因。null = 没失败过。 */
    @Volatile
    var lastControllerRegistrationError: String? = null
        private set

    /** 最近一次 [best] 的结果，供传输控制复用。 */
    private var current: SessionSnapshot? = null

    /**
     * 会话元数据解析缓存（v1.8.2 建立，v1.13.10 重做判据）。
     *
     * key = 会话 key，value = (内容指纹, 解析结果)。
     *
     * ## v1.13.10：为什么不能再用 `===` 比实例
     *
     * 原实现是 `cached.raw === metadata`，理由是「换歌必然产生新的
     * MediaMetadata 实例，内容比对要走 Bundle 序列化，反而把省下的开销还回去」。
     *
     * **这个前提是错的**：AOSP 的 `MediaController.getMetadata()` 每次跨进程调用
     * 都会**反序列化出一个全新的 MediaMetadata 实例**——不是「换歌才新」，
     * 而是「每次读都新」。于是引用永不相等，**缓存命中率恒等于 0，
     * 是纯粹的只写不读**。
     *
     * 代价是每 tick（标准档 10 次/秒）都要走完整解析：`getBitmap` 反序列化
     * 全尺寸封面（最高 4MB）→ `downsample` 缩到 320px → 新建 MetaInfo/TrackInfo
     * → `PlaybackMonitor.albumArt` 引用变化 → **HomeScreen 整页每秒重组 15 次**
     * → Palette 取色 + 模糊各 15 次/秒。每秒 40~80MB 分配 churn，
     * 把v1.12.1 把 positionMs 改成 lambda 化的收益完全抵消了。
     *
     * ## 现在的判据：内容指纹
     *
     * 用**最终生效的那组字段**（title / artist / album / duration / artUri）
     * 拼指纹。这几个字段都是读已反序列化好的 Bundle，**不会触发位图
     * 反序列化**，代价与一次字符串拼接同量级。
     *
     * 指纹相同 ⇒解析结果必然相同 ⇒ 直接复用，**连 `getBitmap` 都不调**。
     *
     * ## v1.16.0：指纹漏了「封面」这一维，曾导致切歌后封面永久空白
     *
     * 指纹只由 title / artist / album / duration / artUri 拼成，**不含封面**。
     * 而播放器切歌时普遍分两步 `setMetadata`：先发文本（封面键还没有），
     * 隔一拍再补封面。这两次的文本字段**一字不差** ⇒ 指纹相同 ⇒ 命中缓存 ⇒
     * 那份「无封面」的旧结果被永久钉死，表现为**切歌后封面一直空白到下一首**。
     * 首曲正常，因为冷启动时播放器一次性把封面带上了。
     *
     * 修法见 [toSnapshot] 里的 `hasArtKey`：命中判据加一个例外 ——
     * 缓存无封面、而当前 metadata 带封面键时**不许命中**。
     * `containsKey` 是 Bundle 上的 O(1) 查询，不触发位图反序列化。
     *
     * ## 已知边界（有意接受）
     *
     * 同名同专辑同时长、但封面 Bitmap 不同（同一首歌的不同版本）时，
     * 若artUri 也相同会漏检。实践中这类场景极少，
     * 且下次切歌必然换指纹。若真遇到，解法是给artUri 之外的
     * `METADATA_KEY_ALBUM_ART` 加一个尺寸/存在性标记。
     * （注意这个「存在性标记」不能直接拼进指纹，理由同上面的例外。）
     *
     * 容量按活跃会话数量级给足（一般 1~5 个），但仍设上限防止
     * 某些 ROM 疯狂重建 controller 时无限增长。
     */
    private val metaCache = HashMap<String, MetaCacheEntry>()

    private class MetaInfo(
        val track: TrackInfo,
        val albumArt: Bitmap?,
        val albumArtUri: String?,
        /**
         * v1.19.43：封面**内容指纹**（[bitmapKey]，无封面时为 0）。
         *
         * 用途：带封面的缓存条目做「限时重观察」时，判断封面是不是真的换了
         * （播放器先发占位图、真图后到的场景，两次都是非空 Bitmap，
         * 只有内容指纹能区分）。内容没换就复用旧 [MetaInfo]，
         * 让 [PlaybackMonitor.applySession] 的「引用相同不发射」防抖照常生效，
         * 避免观察期内每次重解析都误发一次「封面变了」。
         *
         * v1.19.45：观察间隔 3s → 0.5s（用户拍板）；v1.19.46：0.5s → 0.2s。
         * 同一首歌换过一次封面
         * 后不再重观察（[MetaCacheEntry.artChanged]）。
         */
        val artKey: Long = 0L,
    )

    /**
     * v1.13.10：不再持有 [MediaMetadata] 实例。
     *
     * 旧结构里的 `raw: MediaMetadata` 会把整份元数据（含全尺寸封面，
     * 最高 4MB）**强引用**钉在缓存里。改成指纹后这个字段没有存在必要，
     *顺带把这块常驻内存也一起还掉了。
     */
    private class MetaCacheEntry(
        val fingerprint: String,
        val info: MetaInfo,
        /**
         * v1.19.38：这份元数据是**什么时候**解析出来的（`SystemClock.elapsedRealtime`）。
         *
         * 用途见 [toSnapshot] 里的「无封面重试」逻辑：播放器分两步发
         * metadata（先文本、后封面），第二步如果还没带封面，就需要在
         * 一段时间内**反复重解析**，直到封面真的到。
         *
         * 没有它的话，缓存会一直钉着那份「无封面」的结果 —— 用户实测
         * 「切到后台再进来才能拿到封面」，正是因为 `start()` 里的
         * `metaCache.clear()` 强制重解析了一次。
         */
        val parsedAt: Long = SystemClock.elapsedRealtime(),
        /**
         * v1.19.43：这条曲目**第一次**解析出（或换到）当前这版封面的时刻。
         *
         * 「带封面的限时重观察」以它为锚：观察窗最多 [ART_RECHECK_WINDOW_MS]，
         * 到点就收摊，不会对一首放了半小时的歌永远做封面重解析。
         * 封面内容没变时保持原锚（`info === cached.info` 的复用路径），
         * 封面换了就重新起算。
         */
        val firstParsedAt: Long = parsedAt,
        /**
         * v1.19.45：同一首歌的封面内容**已经换过一次**（典型：占位图 → 真图）。
         *
         * 用户拍板的省电策略：换过一次就不再重观察 —— 真图到位后基本
         * 不会再变，继续 0.2 秒一次的 getBitmap/downsample 是白烧 CPU。
         * 换歌时本条目整体重建（fingerprint 不同 → 新实例），此标记
         * 自然复位，切歌取新封面不受影响。
         */
        val artChanged: Boolean = false,
    )

    /**
     * v1.13.10：清空元数据解析缓存，由 `Application.onTrimMemory` 调用。
     *
     * 这是最容易重建的一块（下次 tick 重新解析一次即可），
     * 而它里面可能钉着一份带全尺寸封面的 MediaMetadata。
     * 所以内存吃紧时**优先清它**，比清歌词 LRU 的性价比高得多。
     */
    fun trimMetaCache() {
        synchronized(lock) { metaCache.clear() }
    }

    /**
     * v1.19.38：让**无封面**的元数据缓存条目失效。
     *
     * 场景：切歌后播放器迟迟不补封面，UI 侧等了很久还没拿到，
     * 就调这个方法主动让它重解析一次（相当于 [trimMetaCache] 的定向版本，
     * 不会误伤其它会话的文本缓存）。
     *
     * 只清「albumArt == null」的条目 —— 有封面的缓存没必要重解析，
     * 那是 4MB 位图反序列化，很贵。
     */
    fun invalidateArtworkCache() {
        synchronized(lock) {
            val it = metaCache.entries.iterator()
            while (it.hasNext()) {
                if (it.next().value.info.albumArt == null) it.remove()
            }
        }
    }

    /**
     * 建链并注册活跃会话监听。
     *
     * ## ⚠️ 必须带 Handler 注册（v1.20.1 P0 修复）
     *
     * 修复前这一行是：
     *
     * ```kotlin
     * msm.addOnActiveSessionsChangedListener(listener, component)   // 没有 Handler
     * ```
     *
     * 两个参数的版本在 Handler 为 null 时会**用调用者线程构造默认 Handler**。
     * v1.19.92 把 [ensureStarted] 改成投到 [initExecutor] 之后，
     * `start()` 就跑在一条**没有 Looper 的普通后台线程**上 ——
     * 于是构造默认 Handler 直接抛异常：
     *
     * ```
     * java.lang.RuntimeException: Can't create handler inside thread
     *   "media-session-watcher-init" that has not called Looper.prepare()
     * ```
     *
     * 而当时这段是 `catch (_: Throwable) { /* 个别 ROM 的实现有 bug，静默忽略 */ }`
     * —— 异常被完全吞掉，`linked` 从未被置 true，UI 永远显示「播放检测未就绪」。
     *
     * v1.19.89 之所以正常：那时 `ensureStarted` 是同步的，`start()` 跑在
     * **主线程**（有 Looper），默认 Handler 能构造出来。
     *
     * ## 现在
     *
     * 显式传 [callbackHandler]（已有的 `callbackThread` 的 Looper）。
     * 这样：
     * - 注册动作仍在 [initExecutor] 后台线程执行（Binder 不占主线程）
     * - **回调**由 `callbackThread` 派发（与 MediaController.Callback 同一条线程）
     * - 不再依赖"调用者线程恰好有 Looper"这个脆弱前提
     *
     * 三条线程职责保持分离：
     *
     * | 线程 | 职责 |
     * | --- | --- |
     * | 主线程 | 仅 UI |
     * | `initExecutor` | 初始化与全量扫描（Binder） |
     * | `callbackThread` | 会话变化与播放状态回调 |
     *
     * @return true = 链路已就绪；false = 失败（原因见 [lastInitError]）
     */
    fun start(context: Context): Boolean {
        // 领一个代次。stop() 与后续 ensureStarted() 都会把它推进，
        // 从而让本次结果作废。
        val myGen = initGeneration.incrementAndGet()
        return startInternal(context, myGen)
    }

    /**
     * 实际搭建逻辑（v1.20.2 拆出，带代次校验）。
     *
     * @param myGen 本次启动领到的代次；发布状态前会校验它是否仍是最新
     */
    private fun startInternal(context: Context, myGen: Int): Boolean {
        val ctx = context.applicationContext

        val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE)
                as? android.media.session.MediaSessionManager

        // ⭐ v1.20.5：**注入了适配层时不需要真实 MediaSessionManager**。
        //
        // 在此之前 `msm == null` 会直接 return —— 于是测试注入的 registrar
        // 永远走不到，竞态修复无法被验证。生产环境 registrar 为 null，
        // 行为与原来完全一致（msm 缺失即 Failed）。
        if (msm == null && registrar == null) {
            lastInitError = "MediaSessionManager unavailable"
            Log.w(TAG, "start: MediaSessionManager unavailable; cannot establish link")
            synchronized(initLock) {
                if (!isCurrentLocked(myGen)) return false
                app = ctx
                manager = null
                listenerRegistered = false
                linked = false
            }
            publishStateIfCurrent(State.Failed, myGen)
            return false
        }

        // ============================================================
        // ⭐⭐ v1.20.5（第九轮 P0-1）：**资源所有权**
        // ============================================================
        //
        // ## 修复前的问题（任务书判断正确）
        //
        // v1.20.2 只保护了 `publishState`，而 `startInternal` 里的
        // **资源操作全部裸奔**：
        //
        // ```
        // sessionsListener?.let { msm.removeOnActiveSessionsChangedListener(old) }  // ← 会移除新一代的
        // sessionsListener = null
        // synchronized(lock) { metaCache.clear(); current = null; ... }             // ← 会清新一代的缓存
        // msm.addOnActiveSessionsChangedListener(listener, component, handler)      // ← 过期任务注册了并保留
        // sessionsListener = listener
        // listenerRegistered = true; linked = true
        // refresh()
        // ```
        //
        // 于是 `stop()` 之后，过期任务仍然：
        // - 移除掉**新一代**刚注册的监听
        // - 清掉新一代刚填好的 metaCache
        // - 自己注册一个新监听并**留在字段里**（泄漏）
        // - 把 `linked/listenerRegistered` 改成 true
        // - 驱动一次扫描
        //
        // 只有最后那个 `publishState` 被拒绝 —— 状态显示正确，**资源是错的**。
        //
        // ## 现在：代次是"所有权凭证"
        //
        // 每一段资源变更都在 [initLock] 内先校验 `myGen` 是否仍是最新。
        // 过期就**立刻放弃自己的全部剩余步骤**，不碰任何共享字段。
        //
        // 锁顺序：只拿 [initLock]，且**绝不**在其中调用 Binder 或 `refresh()`。
        // `synchronized(lock)` 只在最内层短暂使用（它不跨 Binder），
        // 而 `stop()` 也只拿 [initLock] 与 `lock`，两边顺序一致 —— 无死锁。
        //
        // ## 过期任务已经注册的监听怎么办
        //
        // 若注册成功后才发现过期（`stop()` 恰好插在注册与赋值之间），
        // 我们**必须自己移除**自己刚注册的那个 —— 那是我们自己创建的资源。
        // 但不能误删新一代的：判据是 `sessionsListener === 我刚建的那个`。
        // ============================================================

        val component = ComponentName(ctx, MediaNotificationListener::class.java)
        val listener =
            // v1.8.2：用轻量版，只做 controller 增删。
            // 旧版这里调 refresh()，会在每次系统回调（某些 ROM 上很频繁）
            // 都做一次全量 best() 扫描，与 ticker 重复。
            android.media.session.MediaSessionManager.OnActiveSessionsChangedListener { refreshSessionsOnly() }

        // ---- 阶段 1：接替所有权（移除旧监听 + 清共享状态）----
        //
        // 移除旧监听是 Binder，放在锁外先做 —— 但要**在锁内确认该移除谁**。
        // `toRemove` 是**局部变量**，不是共享字段 ——
        // 用共享字段会再多一个竞态点，而且无法表达"这是我的那一份"。
        val toRemove: android.media.session.MediaSessionManager.OnActiveSessionsChangedListener?
        synchronized(initLock) {
            if (!isCurrentLocked(myGen)) {
                Log.i(TAG, "init-aborted (stage 1): myGen=$myGen current=${initGeneration.get()}")
                return false
            }
            // 只有"当前字段里的监听"才是我们要接替的。
            // 若字段已被新一代改过，说明我们过期了 —— 上面的检查会先返回。
            toRemove = sessionsListener
            app = ctx
            // 测试注入时 msm 可能为 null —— 保留旧值即可（refresh 会用 scanner）
            if (msm != null) manager = msm
            sessionsListener = null
            listenerRegistered = false
            linked = false
        }

        // 解析适配层。
        //
        // ⚠️ 不能用 `msm!!`：测试注入了 registrar 时 msm 为 null。
        // 这里优先用已注入的实现，其次才用真实 msm 构造。
        val reg: SessionRegistrar = registrar
            ?: SessionRegistrar.Real(requireNotNull(msm)).also { registrar = it }
        val scan: SessionScanner = scanner
            ?: RealScanner(requireNotNull(msm)).also { scanner = it }

        // 移除旧监听（Binder，锁外 —— 绝不把 Binder 放进 initLock）
        toRemove?.let { old ->
            runCatching { reg.removeListener(old) }
                .onFailure { Log.w(TAG, "start: failed to remove old listener (may never have been registered)", it) }
        }

        // 清理共享容器（与 stop() 用同一把 lock，不跨 Binder）
        synchronized(initLock) {
            if (!isCurrentLocked(myGen)) {
                Log.i(TAG, "init-aborted (stage 2): myGen=$myGen current=${initGeneration.get()}")
                return false
            }
            synchronized(lock) {
                lastKey = null
                current = null
                // v1.8.2：重建链路时旧缓存全部失效（controller 实例都换了）
                metaCache.clear()
            }
        }

        // ---- 阶段 2：注册新监听 ----
        return try {
            Log.i(TAG, "listener-register-started thread=${Thread.currentThread().name} gen=$myGen")
            // ⭐ 三参数版本：显式指定回调线程。见本函数 KDoc 的完整推导。
            reg.addListener(listener, component, callbackHandler)

            // 注册成功 → 在锁内确认是否仍持有所有权。
            // 若已过期，**自己移除自己刚注册的**（不能留给字段，否则泄漏）。
            val owned = synchronized(initLock) {
                if (!isCurrentLocked(myGen)) {
                    false
                } else {
                    sessionsListener = listener
                    listenerRegistered = true
                    lastListenerRegistrationError = null
                    lastInitError = null
                    // 标记为「链路已就绪」：getActiveSessions 能否工作只取决于
                    // 通知读取权限是否授予，不取决于 NotificationListenerService
                    // 是否已回调 onListenerConnected。
                    linked = true
                    true
                }
            }
            if (!owned) {
                Log.i(TAG, "init-aborted (stage 3): removing our own listener, gen=$myGen")
                runCatching { reg.removeListener(listener) }
                return false
            }

            publishStateIfCurrent(State.Ready, myGen)
            Log.i(TAG, "listener-register-success gen=$myGen")

            // ---- 阶段 3：首次扫描 ----
            // refresh 内部有 Binder，锁外执行；但它会写 lastScanError 等诊断字段。
            // 过期任务不该驱动扫描 —— refresh 前再校验一次。
            if (!isCurrent(myGen)) {
                Log.i(TAG, "init-aborted (stage 4): skip refresh, gen=$myGen")
                return false
            }
            refreshWith(scan)
            true
        } catch (e: SecurityException) {
            // 通知监听权限未授予：整个抓取链路不可用，交给 UI 引导用户
            Log.w(TAG, "listener-register-failed: SecurityException (notification access not granted)", e)
            synchronized(initLock) {
                if (!isCurrentLocked(myGen)) return false
                listenerRegistered = false
                linked = false
                lastListenerRegistrationError = "SecurityException: ${e.message ?: "no permission"}"
                lastInitError = lastListenerRegistrationError
            }
            publishStateIfCurrent(State.PermissionDenied, myGen)
            false
        } catch (e: Throwable) {
            // ⭐ v1.20.1：**不再静默**。
            //
            // 修复前这里是 `catch (_: Throwable) { /* 个别 ROM 的实现有 bug */ }`。
            // 那句话把一个**我们自己的线程 bug**（无 Looper 注册）误判成了
            // "厂商 ROM 的问题"，因此谁都没往线程方向查。
            Log.e(TAG, "listener-register-failed: ${e.javaClass.simpleName}", e)
            synchronized(initLock) {
                if (!isCurrentLocked(myGen)) return false
                listenerRegistered = false
                linked = false
                lastListenerRegistrationError =
                    "${e.javaClass.simpleName}: ${e.message ?: "no message"}"
                lastInitError = lastListenerRegistrationError
            }
            publishStateIfCurrent(State.Failed, myGen)
            false
        }
    }

    /** 发布状态（统一出口，避免各分支各写一份 `_state.value = ...`）。 */
    private fun publishState(s: State) {
        _state.value = s
    }

    /**
     * 仅当 [myGen] 仍是最新代次时才发布状态（v1.20.2）。
     *
     * ## 为什么必须校验
     *
     * `start()` 在后台线程跑，可能耗时几百毫秒（Binder）。这期间用户可能
     * 撤销权限触发 `stop()`，或者别的入口又调了一次 `ensureStarted()`。
     * 如果不校验代次，那次**已经过期**的启动会把状态覆盖成 `Ready`，
     * 而监听其实已被移除 —— "显示就绪但实际不工作"。
     *
     * 校验在**发布前**而不是发布后：晚到的一方直接放弃，不产生中间态。
     *
     * @return true = 已发布；false = 本次结果已过期，调用方应丢弃
     */
    private fun publishStateIfCurrent(s: State, myGen: Int): Boolean {
        if (initGeneration.get() != myGen) {
            Log.i(TAG, "discard stale init result: state=$s myGen=$myGen current=${initGeneration.get()}")
            return false
        }
        _state.value = s
        return true
    }

    /**
     * 搭起/刷新媒体会话监听（**不阻塞调用者**）。
     *
     * ## 为什么要异步
     *
     * 这个方法有多个调用点（`App.onCreate`、`LyricsForegroundService`
     * 启动与看门狗、`MediaNotificationListener`、`MainActivity`、`HomeScreen`），
     * 它们全在主线程。而 `start()` / `refresh()` 内部会执行
     * `MediaSessionManager.getActiveSessions()` 与每个会话的
     * `new MediaController` + `registerCallback` —— 都是跨进程 Binder。
     *
     * 在主线程做这些会造成 UI 卡顿；在前台服务启动路径上还会挤压
     * `startForeground()` 的 5 秒预算。
     *
     * 所以在**方法内部**投到 [initExecutor]，一次修好所有入口
     *（而不是逐个调用点改，容易漏且未来新增入口会再犯）。
     *
     * ## ⚠️ v1.20.1：异步化曾经引入的回归（已修）
     *
     * v1.19.92 引入这条异步路径时，`start()` 里的
     * `addOnActiveSessionsChangedListener(listener, component)` 是**两参数**版本 ——
     * 它会用**调用者线程**构造默认 Handler，而 `initExecutor` 是一条没有
     * Looper 的普通线程 → 抛 `Can't create handler inside thread ... that has
     * not called Looper.prepare()` → 被当时的 `catch (_: Throwable)` 静默吞掉
     * → `linked` 永远 false → UI 永远显示「播放检测未就绪」。
     *
     * 现在 `start()` 用三参数版本显式传 [callbackHandler]，这个前提不再成立。
     *
     * ## 状态发布
     *
     * 提交瞬间就置 [State.Initializing]，让 UI 能区分"没开始"与"正在做"。
     * 真正的结果由 `start()` 发布。**调用方不要再读 [isLinked] 判断结果** ——
     * 那正是本次回归的第二个成因（提交后立刻读，必然读到旧值）。
     */
    /**
     * 串行执行初始化与扫描的单线程（v1.19.92 引入，v1.20.1 保留）。
     *
     * ## 为什么是单线程
     *
     * init 与 refresh 都涉及共享状态，串行能保证"先建链、后刷新"的顺序，
     * 也不会因为并发 `start()` 打乱注册/注销的配对。
     *
     * ## ⚠️ 这条线程**没有 Looper**
     *
     * 这正是本轮 P0 的根因所在：不能在这条线程上做任何依赖 Looper 的事
     *（例如不带 handler 注册 `addOnActiveSessionsChangedListener`）。
     * 注册必须显式传 [callbackHandler] —— 见 [start] 的 KDoc。
     *
     * 用 daemon 线程：进程退出时不该被它拖住。
     */
    private val initExecutor: java.util.concurrent.ExecutorService =
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "media-session-watcher-init").apply { isDaemon = true }
        }

    fun ensureStarted(context: Context) {
        val app = context.applicationContext

        // 已经是 Ready 就不必再置 Initializing（避免状态倒退闪烁）。
        if (_state.value != State.Ready) publishState(State.Initializing)

        // ⭐ v1.20.5（任务书 P0-1 第 7 条）：外层兜底也要校验代次。
        //
        // 修复前 `onFailure` 里无条件写 `lastInitError` / `listenerRegistered` /
        // `linked` 并发布 `Failed`。若这次任务已经被 stop 作废，那它会把
        // **新一代**的状态改成 Failed —— 明明是它自己过期了。
        //
        // 注意代次在这里领：`ensureStarted` 是"请求一次初始化"的语义，
        // 每次请求都该让之前未完成的那次作废（后到的请求代表用户最新的意图）。
        val myGen = initGeneration.incrementAndGet()

        initExecutor.execute {
            runCatching { ensureStartedBlocking(app) }
                .onFailure { e ->
                    // ensureStartedBlocking 理论上是安全的（内部已 try），
                    // 但这里仍然兜底记录 —— 不允许任何路径静默丢异常。
                    Log.e(TAG, "init-failed: ${e.javaClass.simpleName}", e)
                    synchronized(initLock) {
                        if (!isCurrentLocked(myGen)) {
                            Log.i(TAG, "init-failed discarded (stale): myGen=$myGen current=${initGeneration.get()}")
                            return@onFailure
                        }
                        lastInitError = "${e.javaClass.simpleName}: ${e.message ?: "no message"}"
                        listenerRegistered = false
                        linked = false
                    }
                    publishStateIfCurrent(State.Failed, myGen)
                }
        }
    }

    /**
     * 同步版本：调用者线程上完成搭建/刷新。
     *
     * ⚠️ **不要在主线程调用**。保留它给测试与诊断用，
     * 让测试能确定性地等到"链路已就绪"而不必轮询状态流。
     */
    /**
     * 同步版本：调用者线程上完成搭建/刷新。
     *
     * ⚠️ **不要在主线程调用**。保留它给测试与诊断用。
     *
     * ## v1.20.5（任务书 P0-1 第 8 条）：refresh 路径也要校验竞态
     *
     * 修复前这里领了代次却**没有在 `refresh()` 之前校验** ——
     * `refresh()` 会写 `lastScanError` / `lastSuccessfulScanAt` /
     * `activeSessionCount`，还会增删 controller。若这次已经被 `stop()` 作废，
     * 它仍会把新一代的诊断字段覆盖成自己那次扫描的结果。
     *
     * 现在：领代次 → 校验 → 才 refresh。过期就什么都不做。
     *
     * ## 为什么这里"领新代次"而不是"沿用调用方的"
     *
     * 这个方法本身就是一次独立的"请确保链路已启动"请求，
     * 与 `ensureStarted` 同义 —— 后到的请求应当让在途的旧请求作废。
     * 调用方（测试/诊断）不持有代次，也无需持有。
     */
    fun ensureStartedBlocking(context: Context) {
        // ⚠️ 这里**不预先领代次**：走 start() 分支时由 start() 自己领。
        // 预领会让代次跳 2（我的那份立刻作废，语义混乱），且让
        // "哪一份代次代表本次请求"变得不可读。
        //
        // 只有 refresh-only 分支需要代次（它自己发布 Ready）。
        val refreshOnly = synchronized(initLock) { linked }
        if (!refreshOnly) {
            start(context)
            return
        }

        val myGen = initGeneration.incrementAndGet()
        // 领完代次再校验一次：领代次与刚才读 linked 之间可能插进 stop()
        if (!synchronized(initLock) { isCurrentLocked(myGen) }) {
            Log.i(TAG, "ensureStartedBlocking: aborted before refresh, gen=$myGen")
            return
        }

        // 已建立，只需重新扫一次（会话可能在这期间才出现）。
        // 不把状态改回 Initializing —— 链路本来就是 Ready。
        refresh()
        publishStateIfCurrent(State.Ready, myGen)
    }

    /** 抓取链路是否就绪（等价于「权限已授予且监听已注册」）。 */
    val isLinked: Boolean get() = linked

    fun stop() {
        // ⭐⭐ v1.20.5（第九轮 P0-1）：**代次推进与资源释放必须在同一把锁内**。
        //
        // 修复前只是"先递增，再释放"，两步之间仍有窗口：
        // 一个正在 `startInternal` 里跑的任务可能已经通过了它的代次校验，
        // 然后在 stop 释放完之后才把 sessionsListener / linked 写回去。
        //
        // 现在 stop 拿 [initLock]：任何"校验+变更"要么完整地发生在 stop 之前
        //（stop 之后会清掉它做的一切），要么发生在 stop 之后（校验会失败）。
        val toRemove: android.media.session.MediaSessionManager.OnActiveSessionsChangedListener?
        val reg: SessionRegistrar?
        synchronized(initLock) {
            // 推进代次：让所有在途的 start() 结果作废
            initGeneration.incrementAndGet()

            toRemove = sessionsListener
            sessionsListener = null
            linked = false
            // v1.20.1：状态一起重置，否则 stop 后 UI 仍以为 Ready。
            listenerRegistered = false
            // 适配层可能是注入的（测试）或由 startInternal 建好的（生产）。
            // 用它移除，而不是 manager —— 后者在测试注入时为 null。
            reg = registrar
        }
        // 移除监听是 Binder —— 放在锁外，与 startInternal 保持同一顺序
        toRemove?.let { old ->
            if (reg != null) {
                runCatching { reg.removeListener(old) }
                    .onFailure { Log.w(TAG, "stop: failed to remove listener", it) }
            } else {
                // 没有适配层（从未 start 过）：退回直连 manager
                runCatching { manager?.removeOnActiveSessionsChangedListener(old) }
                    .onFailure { Log.w(TAG, "stop: failed to remove listener (direct)", it) }
            }
        }
        publishState(State.NotStarted)
        // v1.12.1：**不再 recycle 封面位图**，只清引用，交给 GC。
        //
        // 旧注释说「这是最容易漏的一处」，但recycle 在这里恰恰是错的：
        // `AlbumArt.downsample` 在源图 ≤320px 时**直接返回源对象**
        // （AlbumBackdrop.kt:99），所以 metaCache 里的位图与
        // PlaybackMonitor._albumArt 里的可能是**同一个实例**。
        // 这里是主线程，而 UI 侧（HomeScreen 的封面卡、AlbumBackdrop 的模糊缓存）
        // 可能还持有引用 —— 重组慢一帧就会撞上
        // "Canvas: trying to use a recycled bitmap" 崩溃。
        //
        // 这与 PlaybackMonitor.kt:155-158 / :215-218 的结论一致
        // （那里早就踩过并改掉了），此处属于**同一份教训没有一致落地**。
        // 位图已降采样到 320px（约 410KB），清引用后 GC 回收足够安全。
        //
        // v1.12.1：容器操作收进锁内，但 unregisterCallback 有 IPC，留在锁外。
        val toUnregister: List<Pair<MediaController, MediaController.Callback>>
        synchronized(lock) {
            metaCache.clear()
            toUnregister = controllers.mapNotNull { (key, controller) ->
                callbacks[key]?.let { controller to it }
            }
            controllers.clear()
            callbacks.clear()
            lastKey = null
            current = null
        }
        toUnregister.forEach { (controller, cb) ->
            runCatching { controller.unregisterCallback(cb) }
        }
    }

    /** 重新扫描活跃会话，增新注册/注销回调。 */
    /**
     * 重新扫描活跃会话，增新注册/注销回调。
     *
     * 生产入口。测试请用 [refreshWith] —— 那个接受注入的 scanner。
     */
    fun refresh() = refreshWith(null)

    /**
     * 带注入的扫描（`internal`，因为参数是 internal 类型）。
     *
     * ## 为什么拆成两个函数
     *
     * `fun refresh(scanOverride: SessionScanner?)` 会让 **public 函数暴露
     * internal 类型** —— Kotlin 直接报编译错：
     * `'public' function exposes its 'internal' parameter type`。
     *
     * 两个选择：把 `SessionScanner` 提成 public，或把带参数的重载降为 internal。
     * 选后者：适配层是**测试接缝**，不该进入公开 API 面。
     */
    internal fun refreshWith(scanOverride: SessionScanner?) {
        val ctx = app ?: return
        // 测试注入了 scanner 时不需要真实 manager
        val msm = manager
        if (msm == null && scanOverride == null && scanner == null) return
        val scan: SessionScanner = scanOverride
            ?: scanner
            ?: RealScanner(msm!!).also { scanner = it }
        // getActiveSessions 与下面 new MediaController / registerCallback
        // 都是跨进程 Binder，必须在锁外做。
        val tokens = try {
            scan.activeControllers(ComponentName(ctx, MediaNotificationListener::class.java))
        } catch (t: Throwable) {
            // v1.19.69：保留原因再 early-return。控制流不变（保持现状最安全），
            // 但诊断页能看出是哪个异常导致这次扫描失败。
            lastScanError = t.javaClass.simpleName + ": " + (t.message ?: "")
            // v1.20.1：扫描失败要留下日志（此前只有字段，没有日志）。
            Log.w(TAG, "active-session-scan-failed: ${t.javaClass.simpleName}", t)
            return
        }
        lastScanError = null
        // v1.20.2（C-2）：每轮扫描重置注册失败计数 —— 它是**本轮**的指标，
        // 不是累计值。否则昨天的失败会永远挂在那里，看不出当前是否正常。
        controllerRegistrationFailureCount = 0
        lastControllerRegistrationError = null
        // v1.20.1：记录扫描成功的**时间与数量**。
        //
        // 这两个值回答的是"上一次扫描到底成不成、看到几个会话"——
        // 与"链路是否就绪"、"是否有歌在放"是三件不同的事（任务书 3.3）。
        // 排查时能区分：注册成功了但每次扫描都 0 个会话（没播放器）
        // vs 扫描直接抛异常（Binder/权限问题）。
        lastSuccessfulScanAt = android.os.SystemClock.elapsedRealtime()
        activeSessionCount = tokens.size

        val alive = HashSet<String>()
        // getActiveSessions 返回的是 MediaController（不是 Token），
        // 构造新的 controller 需要从中取 sessionToken
        for (ctrl in tokens) {
            val key = keyOf(ctrl)
            alive += key
            // 已存在则跳过：判断与注册分开两段锁，避免把 IPC 包进临界区
            val already = synchronized(lock) { controllers.containsKey(key) }
            if (already) continue
            val controller = MediaController(ctx, ctrl.sessionToken)
            val callback = object : MediaController.Callback() {
                // 走 pokeByCallback 而不是 update：留一个明确的「事件驱动入口」，
                // 语义上也更清楚 —— 这里处理的是真事件，ticker 才叫轮询。
                override fun onMetadataChanged(metadata: MediaMetadata?) = PlaybackMonitor.pokeByCallback()
                override fun onPlaybackStateChanged(state: PlaybackState?) = PlaybackMonitor.pokeByCallback()
            }
            // v1.12.1：派发线程由主线程改为 IO，理由见 [callbackHandler]。
            // v1.20.2（C-2）：失败不再静默 —— 记录计数与原因，供诊断判断
            // "扫描成功但一个 controller 都没注册上"这种假就绪。
            val regErr = runCatching { controller.registerCallback(callback, callbackHandler) }
                .exceptionOrNull()
            if (regErr != null) {
                controllerRegistrationFailureCount++
                lastControllerRegistrationError =
                    "${regErr.javaClass.simpleName}: ${regErr.message ?: "no message"}"
                Log.w(TAG, "controller-register-failed: key=$key", regErr)
                continue
            }
            val registered = synchronized(lock) {
                // 双重检查：可能已被并发的另一次 refresh 抢先注册
                if (controllers.containsKey(key)) {
                    false
                } else {
                    controllers[key] = controller
                    callbacks[key] = callback
                    true
                }
            }
            // 没抢到就把自己这个注销掉，避免回调泄漏
            if (!registered) runCatching { controller.unregisterCallback(callback) }
        }

        val removed = mutableListOf<Pair<MediaController, MediaController.Callback>>()
        synchronized(lock) {
            controllers.keys.filter { it !in alive }.forEach { key ->
                val controller = controllers.remove(key)
                callbacks.remove(key)?.let { cb -> controller?.let { removed += it to cb } }
                // v1.12.1：清引用但**不 recycle**，理由见 stop() 里的说明。
                //
                // 旧注释说「controller 已注销，可以安全 recycle」——
                // 注销只保证**不会有新的读取**，不保证**UI 侧没有旧引用**。
                // Compose 重组慢一帧就会用已回收的位图去绘制，直接崩。
                metaCache.remove(key)
            }
        }
        removed.forEach { (controller, cb) -> runCatching { controller.unregisterCallback(cb) } }
        // ⭐ v1.19.73 第五轮（R5-05）：改走后台入口，不在这里同步跑 Binder。
        //
        // 这条路径由 `OnActiveSessionsChangedListener` 触发，
        // 而本文件 522 行的注释自己说了："该监听器在某些 ROM 上会被频繁回调
        //（播放器每次广播媒体通知都算一次）"。
        //
        // 原代码在这里直接 `PlaybackMonitor.update()` —— 而 update() 会
        // best() → snapshots() → MediaController.metadata，是跨进程 IPC。
        // 注释里"回调体只有 update()，做的全是 StateFlow 赋值"这个说法是**错的**：
        // update() 内部有 Binder，不是纯赋值。
        PlaybackMonitor.requestRefresh("sessions-changed")
    }

    /**
     * 会话增删时的轻量刷新：**只做注册/注销，不做全量扫描**。
     *
     * ## v1.8.2 的性能修正
     * 旧版 [refresh] 既要diff controller 列表，又在结尾调 `PlaybackMonitor.update()`
     * 做一次完整的 `best()`（遍历所有会话 + 读 metadata）。
     * 但 `OnActiveSessionsChangedListener` 在某些 ROM 上会被频繁回调
     * （播放器每次广播媒体通知都算一次），等于在主线程上反复做全量扫描。
     *
     * 现在拆开：会话增删只做O(n) 的 controller 增删（很轻），
     * 把状态更新交给 [PlaybackMonitor] 自己的 ticker（已在 IO 线程、按精度档节流），
     * 周期是 50~200ms 而不是"每次系统回调"。两者合起来等于去掉了高频重复扫描。
     */
    fun refreshSessionsOnly() {
        val msm = manager ?: return
        val ctx = app ?: return
        val tokens = try {
            msm.getActiveSessions(ComponentName(ctx, MediaNotificationListener::class.java))
        } catch (t: Throwable) {
            // v1.19.69：保留原因再 early-return。控制流不变（保持现状最安全），
            // 但诊断页能看出是哪个异常导致这次扫描失败。
            lastScanError = t.javaClass.simpleName + ": " + (t.message ?: "")
            Log.w(TAG, "active-session-scan-failed (sessionsOnly): ${t.javaClass.simpleName}", t)
            return
        }
        lastScanError = null
        controllerRegistrationFailureCount = 0
        lastControllerRegistrationError = null
        lastSuccessfulScanAt = android.os.SystemClock.elapsedRealtime()
        activeSessionCount = tokens.size

        val alive = HashSet<String>()
        for (ctrl in tokens) {
            val key = keyOf(ctrl)
            alive += key
            val already = synchronized(lock) { controllers.containsKey(key) }
            if (already) continue
            val controller = MediaController(ctx, ctrl.sessionToken)
            val callback = object : MediaController.Callback() {
                // 走 pokeByCallback 而不是 update：留一个明确的「事件驱动入口」，
                // 语义上也更清楚 —— 这里处理的是真事件，ticker 才叫轮询。
                override fun onMetadataChanged(metadata: MediaMetadata?) = PlaybackMonitor.pokeByCallback()
                override fun onPlaybackStateChanged(state: PlaybackState?) = PlaybackMonitor.pokeByCallback()
            }
            // v1.12.1：派发线程改为 IO，理由见 [callbackHandler]。
            // v1.20.2（C-2）：同上，失败要可观测。
            val regErr = runCatching { controller.registerCallback(callback, callbackHandler) }
                .exceptionOrNull()
            if (regErr != null) {
                controllerRegistrationFailureCount++
                lastControllerRegistrationError =
                    "${regErr.javaClass.simpleName}: ${regErr.message ?: "no message"}"
                Log.w(TAG, "controller-register-failed (sessionsOnly): key=$key", regErr)
                continue
            }
            val registered = synchronized(lock) {
                if (controllers.containsKey(key)) {
                    false
                } else {
                    controllers[key] = controller
                    callbacks[key] = callback
                    true
                }
            }
            if (!registered) runCatching { controller.unregisterCallback(callback) }
        }

        val removed = mutableListOf<Pair<MediaController, MediaController.Callback>>()
        synchronized(lock) {
            controllers.keys.filter { it !in alive }.forEach { key ->
                val controller = controllers.remove(key)
                callbacks.remove(key)?.let { cb -> controller?.let { removed += it to cb } }
                // v1.12.1：不 recycle，理由见 stop() 里的说明。
                metaCache.remove(key)
            }
        }
        removed.forEach { (controller, cb) -> runCatching { controller.unregisterCallback(cb) } }
    }

    /**
     * 读全部会话的快照。
     *
     * v1.12.1：先在锁内**复制一份 controller 列表**再出锁解析。
     * 因为 [toSnapshot] 里有跨进程 Binder 调用，若持锁解析，
     * 一次 IPC 的等待时间就会把锁占住，反过来卡住主线程上的 [refresh] ——
     * 那正是本次优化要消除的效果。
     */
    fun snapshots(): List<SessionSnapshot> {
        val list = synchronized(lock) { controllers.values.toList() }
        return list.mapNotNull { it.toSnapshot() }
    }

    /**
     * v1.12.1：该包是否已有活跃的 MediaSession 会话。
     *
     * **零 Binder** —— 只看 [controllers] 的 key。
     * key 的构造见 [keyOf]：`"包名#token的identityHashCode"`，
     * 所以取 `substringBefore('#')` 就是包名。
     *
     * ## 用途
     *
     * 通知兜底判定以前用 `snapshots().any { it.pkg == pkg }`，
     * 而 [snapshots] 会遍历所有 controller 各读 2 次跨进程 metadata/playbackState。
     * 通知回调默认在主线程，而媒体 App 更新进度时通常**每秒重发一次通知** ——
     * 于是每秒主线程一次全量 Binder 读取。
     *
     * 这个判定只需要「这个 App 有没有会话」，读 key 足够，**不需要碰位图和 Bundle**。
     */
fun hasSessionFor(pkg: String): Boolean =
synchronized(lock) { controllers.keys.any { it.substringBefore('#') == pkg } }

    /**
     * 选出「当前正在播的那个」，选择必须粘滞，否则会来回跳导致 UI 闪烁。
     *
     * 优先级：
     *  1. 上次选中的会话仍在播放 → 保持不变（多会话同时播放时防抖）
     *  2. 其他正在播放的会话 → 切过去
     *  3. 上次选中的会话还活着但暂时读不到播放态 → **保持不变**
     *     （部分播放器（Spotify 等）更新 PlaybackState 的瞬间可能读到
     *      null/短暂非 playing，若无此兜底，选中会每拍跳到列表第一个会话再跳回来，
     *      表现为封面/主题色/进度条整页一闪一闪）
     *  4. 列表第一个
     */
    fun best(): SessionSnapshot? {
        val ctx = app ?: return null
        val blocked = SettingsStore.current().blockedPackages
        val list = snapshots().filter { it.pkg != ctx.packageName && it.pkg !in blocked }
        val playing = list.filter { it.state == PlaybackState.STATE_PLAYING }
        // v1.12.1：lastKey / current 也在锁内读写 ——
        // best() 会被 ticker（IO）与通知回调（旧主线程）同时调用。
        val last = synchronized(lock) { list.firstOrNull { it.key == lastKey } }
        val chosen = when {
            playing.isEmpty() -> last ?: list.firstOrNull()
            else -> playing.firstOrNull { it.key == lastKey } ?: playing.first()
        }
        synchronized(lock) {
            lastKey = chosen?.key
            current = chosen
        }
        return chosen
    }

    // ---------------- 传输控制 ----------------
    // 全部走 MediaSession 标准 TransportControls，
    // Spotify 与其他本地播放器行为一致；不支持的动作在 capabilities 里已标记为 false。

    fun seek(positionMs: Long) {
        val (controls, caps) = currentControls() ?: return
        if (!caps.canSeek) return
        runCatching { controls?.seekTo(positionMs.coerceAtLeast(0)) }
    }

    fun skipToPrevious() {
        val (controls, caps) = currentControls() ?: return
        if (!caps.canSkipPrev) return
        runCatching { controls?.skipToPrevious() }
    }

    fun skipToNext() {
        val (controls, caps) = currentControls() ?: return
        if (!caps.canSkipNext) return
        runCatching { controls?.skipToNext() }
    }

    fun playOrPause(playing: Boolean) {
        val (controls, caps) = currentControls() ?: return
        if (!caps.canPlayPause) return
        runCatching {
            val c = controls ?: return
            if (playing) c.pause() else c.play()
        }
    }

    /**
     * v1.12.1：取出「当前会话」的传输控制与能力。
     *
     * 必须在**同一个临界区**里同时读 `current` 与 `controllers`，
     * 否则两次读之间会话可能已被 [refresh] 换掉，
     * 就会出现「快照是 A、控制器是 B」的错配（表现为按暂停没反应）。
     *
     * 这些调用来自主线程的按钮，所以临界区刻意做到最小：
     * 只读内存。`transportControls` 这个 getter 本身也是 Binder，
     * 但它只是取一个代理对象的引用、耗时极短，
     * 真正的 `play()` / `seekTo()` 全部在锁外。
     */
    private fun currentControls(): Pair<android.media.session.MediaController.TransportControls?, TransportCapabilities>? {
        var controls: android.media.session.MediaController.TransportControls? = null
        var caps: TransportCapabilities? = null
        synchronized(lock) {
            val snapshot = current ?: return null
            val controller = controllers[snapshot.key] ?: return null
            caps = snapshot.capabilities
            controls = runCatching { controller.transportControls }.getOrNull()
        }
        return Pair(controls, caps ?: TransportCapabilities())
    }

    /**
     * 读取会话快照。
     *
     * ## v1.8.2 性能修正：把「不变的部分」缓存起来
     *
     * 旧版每一轮（默认 100ms 一次）都做这些事：
     *  - `metadata` —— **跨进程 Binder 调用**，取回整个 MediaMetadata Bundle
     *  - 从 Bundle 里 `getString` 取歌名/歌手/专辑
     *  - `getBitmap` 反序列化封面位图
     *
     * 但这些字段**只在换歌时变**，位置和播放状态才是每 100ms 变的。
     * 也就是说 99% 的轮次都在重复 IPC + 重复解析同一份不变的 Bundle。
     *
     * ### v1.13.10：缓存判据从「实例」改成「内容指纹」
     *
     * v1.8.2 的注释写的是「按 MediaMetadata 实例做 key 缓存（换歌会产生新实例，
     * key 自然失效）」——**这个推断是错的**。AOSP 的 `getMetadata()`
     * 每次调用都反序列化出**全新实例**，不是「换歌才新」而是「每次读都新」，
     * 于是这个缓存命中率恒为 0，只写不读。
     *
     * 现在按**最终生效的那组字段**（title/artist/album/duration/artUri）
     * 拼指纹比对，这几个字段读 Bundle 的代价与一次字符串拼接同量级，
     * 不像 `getBitmap` 那样要反序列化整张封面。指纹相同则直接复用，
     * 封面位图**完全不碰**。
     *
     * 顺带把 `getBitmap` 缩到 320px 再交给上层，
     * 避免 4MB 的位图在每次 metadata 变化时都被反序列化出来。
     */
    private fun MediaController.toSnapshot(): SessionSnapshot? {
        val key = keyOf(this)
        // metadata 是跨进程 Binder 调用，必须在锁外取
        val metadata = metadata ?: return null

        // ---- 先取「轻量字段」：这几个都只是读 Bundle，不触发位图反序列化 ----
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        if (title.isNullOrBlank()) return null
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION)
        val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val artUri = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ART_URI)

        // ---- 缓存命中判定：比内容指纹，不再比实例引用 ----
        // v1.13.10：原判据 `cached.raw === metadata` 命中率恒为 0（原因见
        // metaCache 的 KDoc）。改成指纹后，下面这个 `getBitmap` 只在
        // 「真的换了歌」时才会执行。
        // v1.16.0：修正上面这句——还有一个「没换歌但封面后到」的情形
        // （播放器切歌分两步发 metadata），此时也要执行。判据见下方 hasArtKey。
        //
        // 锁的边界不变：**只锁内存读写，不把 Binder 包进去**。
        // 读缓存 → 比指纹 → 必要时回写，三步都在锁内完成，
        // 避免「读出 cached 之后、比对之前被别的线程 put 掉」。
        // 分隔符用 '\u0000'（Kotlin/Java 字符串里唯一不可能出现在歌名里的字符），
        // 不能用空格：字段本身可能含空格，那时 "a b"+"c" 与 "a"+"b c" 会撞成同一个指纹。
        val SEP = '\u0000'
        val fingerprint = buildString {
            append(title).append(SEP)
            append(artist).append(SEP)
            append(album).append(SEP)
            append(duration).append(SEP)
            append(artUri)
        }
        // ---- 封面键的存在性（v1.16.0 新增）----
        //
        // 指纹只由文本字段拼成，**不含封面**。而播放器切歌时普遍是分两步
        // setMetadata：先发歌名/歌手/专辑（封面键还没有），隔一拍再补上封面。
        // 这两次的五个文本字段**一字不差**，于是指纹相同、缓存命中，
        // 那份「无封面」的旧结果就被永久钉死 —— 表现为切歌后封面一直空白，
        // 直到切下一首。首曲正常是因为冷启动时播放器一次性把封面带上了。
        //
        // `containsKey` 是 Bundle 上的 O(1) 查询，**不触发位图反序列化**，
        // 代价与读一个字符串相当，不需要为了它去调 getBitmap。
        val hasArtKey = metadata.containsKey(MediaMetadata.METADATA_KEY_ALBUM_ART) ||
            metadata.containsKey(MediaMetadata.METADATA_KEY_ART)

        val cached = synchronized(lock) { metaCache[key] }
        val info: MetaInfo
        // 指纹相同 ⇒ 解析结果必然相同，**唯一的例外**：
        // 缓存里是「无封面」而当前 metadata 带着封面键 ⇒ 当前这份更新鲜，
        // 必须重解析，否则上面那个切歌空白就复现了。
        //
        // 例外只收窄到「缓存无封面」这一种情况，命中率基本不受影响；
        // 若改成把 hasArtKey 拼进指纹，播放器补封面那一刻指纹会变，
        // 「同一首歌封面 URI 换了」也会跟着触发重解析，得不偿失。
        //
        // v1.19.38：再加一条 —— **缓存里没有封面，且距上次解析已超过
        // [ARTWORK_RETRY_INTERVAL_MS]** 时也要重解析。
        //
        // 为什么需要：`hasArtKey` 例外只在「当前 metadata 带着封面键」时
        // 生效。但播放器切歌时可能是**三步**：
        //   ① 发歌名/歌手（无封面）
        //   ② 补发一次（仍无封面，或封面键在但 getBitmap 拿不到）
        //   ③ 封面真正就绪
        //
        // 第 ② 步之后缓存就钉死了「无封面」的结果，没有第 ③ 步的机会 ——
        // 于是封面一直空白，直到用户切后台（`start()` 里 `metaCache.clear()`）。
        //
        // 加了时间节流后：缓存无封面时，最多每 1.5 秒重解析一次，
        // 封面一到就自动补上。代价可控（1.5 秒才一次 getBitmap，
        // 不是每 tick 都做 —— 那会每次反序列化 4MB 位图）。
        val now = SystemClock.elapsedRealtime()
        val artworkStale = cached != null &&
            cached.info.albumArt == null &&
            now - cached.parsedAt >= ARTWORK_RETRY_INTERVAL_MS
        // v1.19.43：缓存**已经带封面**也不能高枕无忧 —— 占位图非空，
        // 真图后到时指纹不变。限时重观察：锚点见 MetaCacheEntry.firstParsedAt。
        // v1.19.45：换过一次封面（artChanged）就不再重观察 —— 省电。
        val artworkRecheckDue = cached != null &&
            cached.info.albumArt != null &&
            !cached.artChanged &&
            now - cached.parsedAt >= ART_RECHECK_INTERVAL_MS &&
            now - cached.firstParsedAt <= ART_RECHECK_WINDOW_MS
        val reusable = cached != null &&
            cached.fingerprint == fingerprint &&
            !(cached.info.albumArt == null && hasArtKey) &&
            !artworkStale &&
            !artworkRecheckDue
        if (reusable) {
            info = cached.info
        } else {
            // 封面：优先直接给 Bitmap 的字段，其次退化为 URI（交给 Coil 加载）
            val art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            val down = art?.let { AlbumArt.downsample(it) }
            // v1.19.43：注意 `info` 是延迟赋值的 val（上面 reusable 分支已占一次），
            // 这里只能赋一次 —— 先算到局部 var，复用判定做完再落到 info。
            var parsed = MetaInfo(
                track = TrackInfo(title, artist.orEmpty(), album.orEmpty(), duration, packageName),
                // downsample 在锁外做。它要把 1000×1000 缩到 320px，
                // 是本函数里最耗 CPU 的一段，绝不能占着锁。
                albumArt = down,
                albumArtUri = artUri,
                artKey = down?.let(::bitmapKey) ?: 0L,
            )
            // 重观察触发的重解析里，若封面内容其实没变（还是同一张图，
            // 只是又 getBitmap 了一次），复用旧 MetaInfo —— 下游 applySession
            // 靠「引用相同」防抖，新实例会被误当成「封面变了」多发射一次。
            if (cached != null &&
                cached.info.albumArt != null &&
                parsed.artKey != 0L &&
                parsed.artKey == cached.info.artKey
            ) {
                parsed = cached.info
            }
            info = parsed
            synchronized(lock) {
                // v1.19.45：artChanged 只对**同一首歌**有意义（fingerprint 相同）。
                // 换歌时 fingerprint 必然不同 → 新条目、标记复位，切歌照常取新封面。
                metaCache[key] = MetaCacheEntry(
                    fingerprint,
                    info,
                    firstParsedAt = if (cached != null && cached.fingerprint == fingerprint && info === cached.info) {
                        cached.firstParsedAt
                    } else {
                        // 封面缺席后首次到位 / 封面内容换了 / 换了新歌 → 重新起算
                        now
                    },
                    artChanged = if (cached != null && cached.fingerprint == fingerprint) {
                        if (info === cached.info) {
                            // 内容没变：沿用旧标记（可能已经换过一次、观察已停）
                            cached.artChanged
                        } else {
                            // 内容真换了（两张非空图指纹不同）→ 记下「换过一次」，
                            // 本轮采用新图，之后不再重观察
                            cached.info.albumArt != null &&
                                info.artKey != 0L &&
                                info.artKey != cached.info.artKey
                        }
                    } else {
                        false
                    },
                )
            }
        }

        // playbackState 同样是 Binder，留在锁外
        val state = playbackState
        val stateCode = state?.state ?: PlaybackState.STATE_NONE
        val position = estimatePosition(stateCode, state?.position ?: 0L, state?.lastPositionUpdateTime ?: 0L)

        return SessionSnapshot(
            key = key,
            pkg = packageName,
            track = info.track,
            state = stateCode,
            positionMs = position,
            albumArt = info.albumArt,
            albumArtUri = info.albumArtUri,
            capabilities = TransportCapabilities(
                canSeek = hasAction(state, PlaybackState.ACTION_SEEK_TO),
                canSkipPrev = hasAction(state, PlaybackState.ACTION_SKIP_TO_PREVIOUS),
                canSkipNext = hasAction(state, PlaybackState.ACTION_SKIP_TO_NEXT),
                canPlayPause = hasAction(state, PlaybackState.ACTION_PLAY_PAUSE),
            ),
        )
    }

    /**
     * 播放位置推算：播放器只在状态变化/定期广播时上报 position，
     * 播放中需要用「上报时刻到现在的墙钟时间」补上差值。
     */
    /**
     * 位置外推（v1.21.0 第十二轮任务六：改为委托给 [PositionEstimator]）。
     *
     * ## 为什么抽出去
     *
     * 这段是整条时间轴的起点，却因为依赖 `SystemClock.elapsedRealtime()`
     * 而**无法单元测试**。抽成纯函数后时间源变成参数，
     * 边界（暂停 / 无效值 / 时钟回退）可以被完整覆盖。
     *
     * ## 这里只负责把 Android 的 state 码翻译成布尔
     *
     * `PositionEstimator` 不引用 `PlaybackState.STATE_*` ——
     * 那是 Android 类型，会把纯函数拖回 JVM 不可测的境地。
     */
    private fun estimatePosition(stateCode: Int, reported: Long, updateTime: Long): Long =
        PositionEstimator.estimate(
            playing = stateCode == PlaybackState.STATE_PLAYING,
            reported = reported,
            updateTime = updateTime,
            now = SystemClock.elapsedRealtime(),
        )

    private fun hasAction(state: PlaybackState?, action: Long): Boolean =
        state?.actions?.let { it and action != 0L } ?: false

    /** 会话 key：包名 + token 实例标识（Token 本身没有可比较的公开 id）。 */
    private fun keyOf(controller: MediaController): String =
        "${controller.packageName}#${System.identityHashCode(controller.sessionToken)}"

    /**
     * v1.19.43：封面内容指纹 —— 固定 6×6 网格采样像素 RGB 拼哈希。
     *
     * 同一张图必然算出同值，不同图几乎不可能撞上。只用于「封面换过没有」
     * 的比对，**不用于识别占位图**（v1.18.0 的教训：不要猜图像内容，
     * 黑胶类真实封面会被「低饱和=占位图」这类判据误杀）。
     *
     * 调用前提：传入的是已 downsample 的软件位图（320px，36 次 getPixel
     * 开销可忽略）。硬件位图 getPixel 会抛异常 → runCatching 兜底返回 0，
     * 0 值不参与「同一张图」判定（见 toSnapshot 的复用条件）。
     */
    private fun bitmapKey(bmp: Bitmap): Long = runCatching {
        val w = bmp.width
        val h = bmp.height
        var hash = 1125899906842597L
        for (iy in 0..5) {
            for (ix in 0..5) {
                val px = bmp.getPixel(
                    (ix + 1) * w / 7,
                    (iy + 1) * h / 7,
                )
                hash = hash * 31L + px
            }
        }
        hash
    }.getOrDefault(0L)
}
