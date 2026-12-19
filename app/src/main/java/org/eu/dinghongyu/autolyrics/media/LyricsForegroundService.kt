/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

import org.eu.dinghongyu.autolyrics.i18n.tr

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.eu.dinghongyu.autolyrics.lyric.LyricEngine
import org.eu.dinghongyu.autolyrics.util.AppScope
import org.eu.dinghongyu.autolyrics.ui.notify.NotifyLyrics
import org.eu.dinghongyu.autolyrics.ui.overlay.OverlayController

/**
 * v1.18.2：前台服务 —— 让通知栏歌词在**App 退到后台后还能持续更新**。
 *
 * ## 这个 bug 的完整因果（找了很久，值得写清楚）
 *
 * 用户报：「切到别的 App 后，通知栏歌词停在退出歌词页时的那一句，
 * 永久不变，连切歌也不变；但打开 App 进歌词页就正常，
 * 点通知栏的『开启桌面歌词』也会恢复正常。」
 *
 * 最后那条现象是**决定性证据**。因为
 * [org.eu.dinghongyu.autolyrics.ui.notify.OverlayActionReceiver] 全文只做
 * `SettingsStore.update { overlayEnabled = true }`，
 * **没有任何一行 `NotifyLyrics.attach()`**。
 *
 * 那它凭什么让通知恢复更新？只有一种解释：
 * **点通知按钮这个动作本身把进程唤醒了**（进程已死则拉起，
 * 被冻结则解冻）。恢复的是「进程能执行代码」这件事，
 * 而不是「重启了某个协程」。
 *
 * 于是根因浮出水面：**本 App 原本没有任何前台组件。**
 * `AndroidManifest.xml` 里只有 `MediaNotificationListener`，而它
 * **不是前台服务** —— 它只在系统连接时回调一次 `onListenerConnected`，
 * 之后不提供任何「持续运行」的保证。
 *
 * 没有前台服务 ⇒ 退到后台后进程随时被系统冻结/回收 ⇒
 * 所有后台协程（[PlaybackMonitor] 的 ticker、[org.eu.dinghongyu.autolyrics.lyric.LyricEngine]
 * 的 index 计算、[NotifyLyrics] 的 collect）**全部停止执行**。
 *
 * ## 为什么静态读代码永远找不到这个 bug
 *
 * 因为**没有任何一行代码是错的**。`combine`、去重、`indexAt` 全部正确，
 * 它们只是「根本没机会被调用」。
 * 我前几天在纯逻辑层反复排查（combine conflation、去重键、smooth 停滞…），
 * 全部方向性错误 —— 纯逻辑差分测试对「进程被冻结」这类问题天然无效。
 *
 * 教训：**「一边正常一边僵死」且「某个 UI 动作能恢复」，
 * 优先怀疑执行环境（进程生命周期/调度），而不是数据流。**
 *
 * ## 为什么必须用前台服务
 *
 * Android 后台持续运行的正规手段只有前台服务。
 * 常见误区是以为「NotificationListenerService 已经算前台了」—— 不是。
 * 它是为了拿权限（`getActiveSessions` 需要它），不是为了保活。
 * 系统对它没有持续运行的承诺。
 *
 * ## 为什么不另发一条通知（用户选定的方案）
 *
 * 前台服务必须挂一条通知。备选是额外发一条内容固定的「运行中」通知，
 * 用户选了**合并**：前台服务与歌词通知**共用同一个 ID**，
 * 于是占位通知会被歌词内容直接覆盖，通知栏只留一条、就是当前歌词。
 *
 * 代价：用户在系统设置里清掉这条通知 = 停掉前台服务。
 * 这是可接受的 —— 他确实不想要这个功能。
 */
class LyricsForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * 服务停止的原因（v1.19.92 新增）。
     *
     * ## 为什么需要区分
     *
     * "用户主动关闭"与"被系统限流/超时终止"在 UI 上的含义完全不同：
     * 前者是用户意图，不该弹提示；后者说明功能被系统拿走了，
     * 用户需要知道（否则只会觉得"歌词又坏了"）。
     */
    /** 最近一次停止的原因（供 UI/诊断读取）。 */
    @Volatile
    var lastStopReason: StopReason = StopReason.NONE
        private set

    enum class StopReason {
        /** 尚未停止 / 正常运行中。 */
        NONE,

        /** 用户主动关闭（设置里关开关、退出应用）。 */
        USER,

        /** Android 15+ FGS 超时（dataSync 6 小时限额用尽）。 */
        SYSTEM_TIMEOUT,
    }

    override fun onCreate() {
        lastStopReason = StopReason.NONE
        super.onCreate()
        running = true
        // ⚠️ v1.19.92（3.3）：**onCreate 里不再做任何 Binder 工作**。
        //
        // ## 修复前的顺序问题
        //
        // 原来这里是：
        //     MediaSessionWatcher.ensureStarted(this)   // ← 内含 getActiveSessions
        //     OverlayController.attach(this)
        //     NotifyLyrics.attach(this)
        //
        // 而 `startForegroundCompat()` 在 **onStartCommand** 里。
        // Android 要求 `startForegroundService()` 后 5 秒内必须
        // `startForeground()`，否则抛
        // `ForegroundServiceDidNotStartInTimeException`。
        //
        // `MediaSessionWatcher.start()` 末尾会同步调 `refresh()` →
        // `MediaSessionManager.getActiveSessions()`（跨进程 Binder，
        // 耗时受系统服务与设备状态影响）+ 每个会话 `new MediaController`
        // + `registerCallback`。这些全在**主线程**、且在 startForeground 之前
        // —— 直接吃掉那 5 秒预算。
        //
        // ## 现在
        //
        // onCreate 只置标记。链路的搭建分两段：
        // · `OverlayController.attach` / `NotifyLyrics.attach` 都是轻量投递
        //   （内部自己切线程），留在 onCreate 无妨；
        // · `MediaSessionWatcher` 移到 onStartCommand 的 **startForeground 之后**，
        //   且 MediaSessionWatcher 内部已改为异步（投专用单线程）。
        OverlayController.attach(this)
        NotifyLyrics.attach(this)
        startWatchdog()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground 必须在 startService 之后 5 秒内调用，
        // 否则系统抛 ANR / ForegroundServiceDidNotStartInTimeException。
        // 所以这里先用占位内容把它顶上去，真正的歌词随后由
        // NotifyLyrics 的 collect 更新（同 ID，覆盖掉这条占位）。
        // 用户/App 主动要求停止（ACTION_STOP 由 Manager 或 UI 发出）。
        if (intent?.action == ACTION_STOP) {
            lastStopReason = StopReason.USER
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        running = true
        // ⭐ 3.3：媒体会话监听放在 startForeground **之后**。
        //
        // 修复前在 onCreate 里、且在 startForeground 之前同步做
        //（内含 getActiveSessions Binder），会挤压那 5 秒预算。
        //
        // 注意：`MediaSessionWatcher.ensureStarted` 本身已在 v1.19.92 改为
        // **内部异步**（投到专用单线程），所以这里直接调不会阻塞 ——
        // 不需要再包一层线程（那会双重异步）。
        MediaSessionWatcher.ensureStarted(this)
        NotifyLyrics.attach(this)
        startWatchdog()
        // START_STICKY：进程被回收后系统会重新拉起并回调 onStartCommand，
        // 于是歌词链路能自愈。这是「后台被杀后自己恢复」的关键一环。
        return START_STICKY
    }

    /**
     * Android 15+ 前台服务超时回调（v1.19.92 新增，任务书 3.1）。
     *
     * ## 为什么会收到它
     *
     * 本服务当前声明为 `dataSync`。Android 15（API 35）起，
     * `dataSync` / `mediaProcessing` 类型在后台 24 小时内累计最多运行 **6 小时**，
     * 达到上限后系统回调本方法。此时必须在**几秒内** `stopSelf()`，
     * 否则系统抛 `RemoteServiceException: A foreground service of type
     * dataSync did not stop within its timeout` —— 那是**崩溃级**的故障。
     *
     * ## 为什么必须实现（而不是靠"用户会打开 App 重置计时器"）
     *
     * 计时器只在用户把应用切到前台时重置。熄屏挂机听歌一整夜 + 白天再用，
     * 很容易累计到 6 小时。不实现 `onTimeout` 就等于"用几小时后必崩"。
     *
     * ## 收到之后做什么
     *
     * 优雅收尾：撤通知、停自身。**不**尝试重启服务 —— 系统明确禁止在
     * 超时后立刻重启同类型服务（会抛 `ForegroundServiceStartNotAllowedException`），
     * 重试只是把问题推给下一个崩溃点。
     *
     * 真正的长期方案是改用不受此限制的服务类型（见 docs/ROUND7_AUDIT.md
     * 与 CHANGELOG 关于 `specialUse` 的说明）—— 那需要 Play 政策评估，
     * 不是纯代码决策。
     *
     * @param startId 超时的那个 `startId`
     * @param fgsType 超时时的前台服务类型（`ServiceInfo.FOREGROUND_SERVICE_TYPE_*`）
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        android.util.Log.w(
            TAG,
            "FGS timeout: startId=$startId type=$fgsType; dataSync 6h quota exhausted, stopping service",
        )
        // 标记为"非用户主动停止"，让 UI 能区分"被我关了"与"被系统限流了"。
        lastStopReason = StopReason.SYSTEM_TIMEOUT
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        watchdogJob?.cancel()
        watchdogJob = null
        // 不主动 cancel 通知：它是用户可见的界面。
        // 服务被系统回收时让最后一条内容留着，比留一片空白更合理。
        super.onDestroy()
    }

    /**
     * v1.18.4：**看门狗** —— 定期检查播放轮询链路是否还活着，死了就重启它。
     *
     * ## 为什么前台服务自己不够
     *
     * v1.18.2 只保证了「进程不被冻结」，但进程活着 ≠ 协程活着。
     * [PlaybackMonitor] 的 ticker 里跑着跨进程 Binder 调用，播放器进程
     * 被系统回收时会抛 `DeadObjectException`。旧版循环体**没有任何 try**，
     * 异常直接终止协程 —— 而且是**静默**终止：不崩溃、不打日志。
     *
     * 于是症状与「进程被冻结」**完全一样**：歌词停在最后一句、切歌也不变、
     * 打开 App 就恢复。因为打开 App 时 [PlaybackMonitor.update] 会被
     * 手动调一次（[org.eu.dinghongyu.autolyrics.ui.MainActivity.onResume]），
     * 状态瞬间"活"过来 —— 这个假象把人一次次引向「进程被冻结」的错误方向。
     *
     * 真正的判据是心跳：[PlaybackMonitor.lastHeartbeatAt] 超过阈值不动
     * 就说明轮询停了，此时重启整条链路。
     *
     * ## 为什么阈值取 5秒
     *
     * 空闲档的轮询间隔是 [PlaybackMonitor] 的 IDLE_POLL_MS = 1000ms，
     * 播放档最快 50ms。取 5 秒意味着**连续 5 轮空闲轮询都没跑**
     * 才判定为死，足以排除偶发的系统调度延迟，又不会让用户等太久
     * （最坏情况下 5 秒后自动恢复）。
     */
    private fun startWatchdog() {
        watchdogJob?.cancel()
        // v1.18.5：看门狗搬离 `Dispatchers.Main` —— 这是它此前完全失效的原因。
        //
        // v1.18.4 的看门狗跑在 `AppScope.main` 上，而它要检测的
        // [LyricEngine.startIndexLoop] 当时也在主线程。
        // **自愈机制与被自愈对象在同一根线程上**：
        // 主线程被系统限制时，两者一起停摆，看门狗压根没被执行过。
        //
        // 这就是「加了看门狗却一点用没有」的直接解释 ——
        // 不是判定逻辑写错了，是它一次都没跑起来。
        //
        // 放在 IO 上还有一个附带好处：[ensurePlaybackTickerAlive] 里会调
        // [MediaSessionWatcher.ensureStarted]，那是纯 Binder 链路操作，
        // 本就不该占主线程。
        watchdogJob = AppScope.io.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                if (!running) return@launch
                runCatching { ensurePlaybackTickerAlive() }
            }
        }
    }

    /**
     * 心跳检查 + 必要时重启。
     *
     * 拆出来而不是内联在协程里，是为了让 [ensureStarted] 与看门狗
     * 能复用同一份判定逻辑。
     */
    private fun ensurePlaybackTickerAlive() {
        val now = SystemClock.elapsedRealtime()

        // ---- 第零级：通知更新协程（v1.19.165 新增）----
        //
        // 用户报「切歌后状态栏的歌名/歌手/专辑全都不变」。
        // 那类症状可能是"协程已死"而不是"逻辑没跑" ——
        // 两者在外部观察上完全一样（都是什么都不发生）。
        //
        // 这里用**存活标记**判断（不是心跳时间）：没换歌时通知本来就不该更新，
        // 用心跳会天然误判。协程真结束才翻 false。
        //
        // 放最前面：它最靠近用户直接看到的症状。
        NotifyLyrics.ensureAlive(this)

        // ---- 第二级：歌词行下标计算（v1.18.5 新增）----
        //
        // 放在前面检查，因为它更靠近真正的症状：
        // 这一级停了，通知栏就冻住，而第一级心跳一切正常。
        // v1.18.4 只查了第一级，所以漏掉了它。
        //
        // 注意判定用「心跳停滞」而不是「indexRunning == false」：
        // 后者在暂停/ 没歌时也会是假阳性之外的情况，
        // 而心跳停滞对「协程已死」和「线程被节流」两种成因都成立 ——
        // 对后者来说，协程确实没在跑，重启它是**唯一正确的处置**。
        val idxBeat = LyricEngine.indexHeartbeatAt
        if (idxBeat != 0L && now - idxBeat > LyricEngine.INDEX_STALE_MS) {
            LyricEngine.startIndexLoop(AppScope.io)
        }

        // ---- 第一级：播放进度轮询（v1.18.4）----
        val last = PlaybackMonitor.lastHeartbeatAt
        // 从未跑过（刚创建）：不干预，让它自己起来。
        if (last == 0L) return
        if (now - last <= STALE_HEARTBEAT_MS) return

        // 心跳停滞 —— 判定轮询已死，重启。
        MediaSessionWatcher.ensureStarted(this)
        PlaybackMonitor.restartTicker(AppScope.io)
    }

    private fun startForegroundCompat() {
        val placeholder = Notification.Builder(this, NotifyLyrics.CHANNEL_ID)
            .setSmallIcon(NotifyLyrics.SMALL_ICON_RES)
            .setContentTitle("AutoLyrics")
            .setContentText(tr("正在启动…", "Starting…", "正在啟動…"))
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
        // ⭐ v1.19.171：类型由 `DATA_SYNC` 改为 `SPECIAL_USE`（原因见 Manifest 里的长注释）。
        //
        // `dataSync` 在 Android 14+ 有累计时长上限，且被系统视为
        // **可优化的短时任务** —— 很多 OEM ROM 在 App 进后台后直接冻结这类进程。
        // 症状正是用户报的「后台切歌，第一首会变，之后通知栏与桌面歌词一起停住」。
        //
        // `specialUse` 没有时长上限，是唯一既合规、又如实描述
        // 「持续读取播放状态」这个用途的类型。
        //
        // ⚠️ `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` 是 API 34 加入的常量：
        // 34 以下传它会在 `startForeground` 时被系统拒绝，所以按版本分流。
        val type = when {
            Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            // 30~33：这两档没有 specialUse；dataSync 在那几版也没有时长上限，
            // 用它完全够（限制是 34 才引入的）。
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID_SERVICE, placeholder, type)
    }

    companion object {
        /** 与 [NotifyLyrics] 共用同一个通知 ID，前台服务的占位通知会被歌词覆盖。 */
        const val NOTIFICATION_ID_SERVICE = NotifyLyrics.NOTIFICATION_ID

        /** 停止服务的动作（v1.19.92：用于区分用户主动停止与系统超时）。 */
        const val ACTION_STOP = "org.eu.dinghongyu.autolyrics.action.STOP_LYRICS_SERVICE"

        /** 日志标签（v1.19.92：onTimeout 诊断用）。 */
        private const val TAG = "LyricsFgService"

        /** v1.18.4：看门狗的检查间隔（毫秒）。 */
        private const val WATCHDOG_INTERVAL_MS = 3_000L

        /**
         * v1.18.4：心跳停滞多久判定轮询已死（毫秒）。
         *
         * 空闲档轮询间隔是 1000ms，连续 5 次没动才判死，
         * 既排除偶发调度延迟，又让最坏情况的恢复时间控制在这之内。
         */
        private const val STALE_HEARTBEAT_MS = 5_000L

        @Volatile
        private var running = false

        /** v1.18.4：看门狗协程。 */
        private var watchdogJob: Job? = null

        /**
         * 前台服务当前是否在运行。
         *
         * [NotifyLyrics] 用它决定「撤下歌词时是真的移除通知、
         * 还是改成占位内容」—— 前台服务在跑时必须走后者，
         * 否则服务失去前台身份、进程被回收，老问题立刻复发。
         *
         * 由 [onCreate] / [onStartCommand] 置 true、[onDestroy] 置 false，
         * 而不是只在 `ensureStarted` 里置 —— 后者只代表「发起过启动请求」，
         * 系统若拒绝启动（后台启动限制等），状态会与实际不符。
         */
        val isRunning: Boolean get() = running

        /**
         * 启动前台服务。幂等：已在前台运行时重复调用直接返回。
         *
         * 调用点放在 [org.eu.dinghongyu.autolyrics.App.onCreate] ——
         * 进程每次启动都跑一遍，保证「冷启动（完全没有 Activity）也有前台服务」。
         */
        /**
         * 最近一次启动失败的原因（null = 没失败过）。
         *
         * v1.19.92（3.2）：修复前这里是一个裸 `runCatching`，
         * **异常被完全吞掉** —— 用户只会看到"歌词不恢复"，没有任何线索。
         */
        @Volatile
        var lastStartError: String? = null
            private set

        fun ensureStarted(context: Context) {
            if (running) return
            val app = context.applicationContext
            val intent = Intent(app, LyricsForegroundService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(intent)
                } else {
                    app.startService(intent)
                }
                lastStartError = null
            } catch (e: Throwable) {
                // ⭐ v1.19.92（3.2）：**不再静默吞掉**。
                //
                // ## 这里会抛什么
                //
                // Android 12+ 起，从后台启动前台服务可能被拒，抛
                // `ForegroundServiceStartNotAllowedException`
                //（它是 `IllegalStateException` 的子类）。
                // Android 15 进一步收紧：持有 SYSTEM_ALERT_WINDOW 的应用
                // 需要有**可见**悬浮窗才能豁免。
                //
                // 本项目 `App.onCreate()` 会调本方法，而那时悬浮窗**通常还没建**
                // —— 所以"应用被系统组件在后台唤起"这个场景确实可能被拒。
                //
                // ## 为什么不能只 log
                //
                // 吞掉异常 = 用户看到"歌词不恢复"却毫无线索，
                // 我也拿不到诊断信息。所以记录原因，供 HealthPanel / 日志查看。
                //
                // ## 为什么不在这里重试
                //
                // 后台启动被拒是**系统策略**，立刻重试只会被再拒一次
                //（任务书明确禁止"无意义循环重试制造后台启动问题"）。
                // 正确的恢复点是"用户再次打开 App"（那时应用在前台，必然允许）。
                val kind = e.javaClass.simpleName
                lastStartError = kind + ": " + (e.message ?: "")
                android.util.Log.w(TAG, "startForegroundService rejected ($kind); will retry when app is foreground", e)
            }
            // 刻意不在这里置 running = true：
            // 请求发出 ≠ 服务真的起来了。真实状态由 onCreate/onDestroy 维护，
            // 这样 ensureStarted 在服务已死时仍会重试，不会误判为「已在跑」。
        }
    }
}