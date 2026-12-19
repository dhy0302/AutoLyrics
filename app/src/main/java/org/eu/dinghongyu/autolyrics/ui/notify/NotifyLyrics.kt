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

package org.eu.dinghongyu.autolyrics.ui.notify

import org.eu.dinghongyu.autolyrics.i18n.tr
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.eu.dinghongyu.autolyrics.R
import org.eu.dinghongyu.autolyrics.lyric.LyricEngine
import org.eu.dinghongyu.autolyrics.media.LyricsForegroundService
import org.eu.dinghongyu.autolyrics.util.AppScope
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 通知栏：**只显示正在播放的歌曲信息**，不再显示歌词。
 *
 * ## v1.18.7：删掉「通知栏歌词」这个功能
 *
 * 这个功能从 v1.8 一直存在，但它带来的问题比价值大：
 *
 *  - **长期存在一个修不好的 bug。** 「切到别的 App 后歌词停住」从 v1.14
 *    前后开始出现，为它连发 v1.18.2 / 1.18.4 / 1.18.5 三版修复，
 *    三次判断全错（进程冻结 → 协程静默死亡 → 主线程被节流），
 *    最后靠v1.18.6 埋了一整版探针仍未定位。
 *  - **高频刷通知。** 歌词每 50~100ms 就要 notify 一次，
 *    而系统对通知有频率限制，也确实吵。
 *
 * 用户最终选择：通知栏只要歌曲信息，歌词交给桌面悬浮窗。
 *
 * ⇒ 「通知栏歌词」开关（`Settings.notificationEnabled`）**一并删除**，
 *   字段与持久化项（`notify`）不再读写，参照v1.12.6 删 `inAppEnabled`
 *   的做法——那也是个「关掉也没用」的开关。
 *
 * ## 保留的是什么
 *
 * **歌曲信息本身照旧显示，通知也照旧存在**，因为它同时是
 * [org.eu.dinghongyu.autolyrics.media.LyricsForegroundService] 的前台身份载体。
 * 撤掉它等于让服务失去前台身份、进程被系统回收，
 * 于是连桌面歌词的取词也会停 —— 那是更大的损失。
 *
 * 桌面歌词的遥控器（开启/关闭）也留在这个通知上，
 * 它是通知存在的第二个理由。
 *
 * ## 顺带解决的旧债
 *
 * v1.18.3 曾引入三形态（歌词 / 非歌词 / 占位）与两个去重键
 * （`lastText` / `lastTrackOnlyText`），形态之间要互相清对方的键，
 * 极易漏发。现在**只剩一种形态**，两个去重键一并删除。
 */
object NotifyLyrics {

    /**
     * v1.18.2：通知 ID 与渠道对外暴露，供 [org.eu.dinghongyu.autolyrics.media.LyricsForegroundService]
     * 复用。
     *
     * ## 为什么前台服务要用同一个 ID
     *
     * 前台服务必须挂一条通知，而用户不希望通知栏出现两条。
     * 共用同一个 ID 之后，[android.app.NotificationManager.notify] 会**更新**既有通知
     * 而不是新增一条 —— 于是前台服务的「AutoLyrics 正在启动…」占位内容
     * 会被后续的歌曲信息直接覆盖，通知栏最终只剩一条。
     *
     * 反过来代价是：[cancel] 也不能真撤这条通知了 ——
     * 它已被前台服务征用为保活依托，撤掉等于让服务失去前台身份。
     * 所以 [cancel] 改成「更新为占位内容」，详见它的 KDoc。
     *
     * 由此得到一个可预期的行为：**用户在系统设置里手动清掉这条通知，
     * 等于停掉前台服务**（他确实不想要这个功能），此后桌面歌词不再更新。
     */
    const val NOTIFICATION_ID = 2001
    const val CHANNEL_ID = "lyric_channel"

    /** 小图标资源，供前台服务的占位通知复用，避免两处各写一个 drawable。 */
    val SMALL_ICON_RES: Int = R.drawable.ic_music_note

    private var appContext: Context? = null
    private var manager: NotificationManager? = null
    private var job: Job? = null

    /**
     * 上一次发出的**曲目快照**，用于去重（v1.19.165）。
     *
     * ## ⚠️ 改前只比较标题（"歌名 - 歌手"），副标题的专辑完全没参与
     *
     * ```
     * // 改前
     * if (title == lastTitle && overlayOn == lastOverlayOn && locked == lastLocked) return
     * ```
     *
     * 副标题是专辑名（`setContentText(track.album)`），而专辑**不在判据里**。
     * 于是「歌名与歌手都相同、专辑不同」的切换不会重发通知：
     *
     *  - 同一首歌的不同版本（录音室 / 现场 / 重制）通常歌名歌手一致、专辑不同
     *  - 合辑与单曲里同一首歌的专辑名不同
     *  - 某些播放器在切歌瞬间只更新专辑字段
     *
     * 用户看到的正是「状态栏的歌名/歌手/专辑都不变，还是上一首的」。
     *
     * ## 现在
     *
     * 直接存整个 [TrackInfo] 的判据键 [trackKeyOf]，它把**所有可见字段**
     *（歌名 / 歌手 / 专辑）都算进去。字段级比较而不是"标题字符串比较"，
     * 这样任何影响显示的字段一变就一定重发 —— 不需要每加一个字段就回来改这里。
     *
     * ⚠️ 不用 `TrackInfo.equals`：它是 data class，`durationMs`/`pkg`/`origin`
     * 也参与相等性，那些字段变化（例如同一首歌的进度上报）不需要重建通知。
     */
    private var lastTrackKey = ""

    /** v1.18.7：上次发通知时的桌面歌词开关状态——按钮文案随它翻转，故须参与去重。 */
    private var lastOverlayOn = false

    /** v1.19.46：上次发通知时的锁定状态——「锁定/解锁」按钮文案随它翻转，参与去重。 */
    private var lastLocked = false

    /**
     * 通知更新协程是否还活着（v1.19.165）。
     *
     * ## 为什么需要它
     *
     * 用户报「切歌后状态栏整条通知完全不刷新」。这类症状有个共同的可怕性质：
     * **协程死了和协程活着但逻辑没跑，看起来一模一样** ——
     * 都是"什么也没发生"。v1.18.5 那次「后台歌词停住」就是这么被误判了三版。
     *
     * 与其等下一次同样的故障再猜一轮，不如让**看门狗能直接看到它是否存活**：
     * [org.eu.dinghongyu.autolyrics.media.LyricsForegroundService] 的
     * 周期检查里调 [ensureAlive]，发现协程已死就重新 `attach`。
     *
     * 翻转只发生在协程真正结束/开始的那一刻，无轮询开销。
     */
    @Volatile
    var pipelineAlive: Boolean = false
        private set

    /**
     * 通知更新协程的代次（v1.19.165）。
     *
     * 每次 [attach] 起新协程前 `++`；旧协程在 `finally` 里只在
     * "代次没变"时才清 [pipelineAlive]，避免迟到的清理把新协程的
     * 存活标记抹掉（那是"看门狗每轮都白重启"的来路）。
     */
    private var pipelineGeneration = 0

    fun attach(context: Context) {
        val app = context.applicationContext
        appContext = app
        manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        createChannel()

        job?.cancel()
        // v1.18.7：collect 不再监听 LyricEngine.index，也不再拼歌词文本。
        //
        // ## 为什么连state 都要再 map 一层
        //
        // 直接订阅 `state` 会让这个 collect 被**歌词变化**唤醒 ——
        // State 里带着 lyric / attempts / message，歌词每隔几百毫秒换一行，
        // 整个 State 就不同，combine 随之发射。也就是说我们会在
        // 「每秒十几次」的空转里做十几次同样的去重判断。
        //
        // 只 `map { it.track }` 之后，唤醒源只剩
        // **换歌** 与 **悬浮窗开关变化** —— 频率降到接近零。
        //
        // 歌词仍然照常取词、照常进桌面悬浮窗，只是不再经过通知栏。
        //
        // 线程用 `AppScope.io`：notify() 与 PendingIntent.getBroadcast
        // 都要过 Binder，属于阻塞调用，不能留在主线程。
        // v1.19.51：⚠️ `.collect { }` 绝不能省 —— combine(...) 是冷流，
        // 只构建不订阅的话 transform 永远不执行。
        //
        // 这正是 v1.19.46 把 collect 改成三流时引入的回归（v1.19.52 修复）：
        // 当时把 `.collect { (track, overlayOn) -> ... }` 重写进 combine 的
        // transform lambda，却忘了在末尾补 collect，于是整条通知更新链
        // 静默死亡 —— 前台服务发出的「正在启动…」占位通知再也没有人覆盖，
        // 按钮也全部消失。静态检查只查 combine 元数，查不出「没 collect」，
        // CI 编译也通过（Flow 不订阅是合法表达式），只有真机观察能抓到。
        //
        // 注意写法是 `.collect { }` 而不是 `.collect()`：Flow 的无参 collect
        // 不存在（只有 collect(collector) 与 collect(action) 两个签名），
        // 无参写法编译报「No value passed for parameter 'collector'」。
        // combine 的 transform 已经把每条发射处理掉了，collector 用空 lambda。
        job = AppScope.io.launch {
            // ⚠️ 代次守护：`attach` 会先 `job?.cancel()` 再起新协程，而
            // **取消是异步的** —— 旧协程的 `finally` 完全可能在
            // 「新协程已把 pipelineAlive 置 true」之后才执行，
            // 把标记错误地翻成 false，于是看门狗每轮都白重启一次。
            // 与 `ShellTransitionController.generation` 同一套思路。
            val gen = ++pipelineGeneration
            pipelineAlive = true
            try {
                combine(
                    LyricEngine.state.map { it.track },
                    SettingsStore.settings.map { it.overlayEnabled },
                    SettingsStore.settings.map { it.overlayLocked },
                ) { track, overlayOn, locked ->
                    // ⭐ v1.19.165：**每条发射都必须吞掉自己的异常**。
                    //
                    // ## 修的是什么（用户报：切歌后状态栏整条通知完全不刷新）
                    //
                    // `postTrackOnly` 里除了 `notify()` 本身，还有几处**没有**
                    // 被 `runCatching` 包住：`baseBuilder` 的 `PendingIntent.getActivity`、
                    // `addOverlayActions` 里的 `PendingIntent.getBroadcast`、
                    // 以及 `Notification.Builder.build()`。任何一个抛异常
                    //（`SecurityException` / `IllegalArgumentException` /
                    //  个别 ROM 的 `RemoteException`），异常会顺着 collect 冒到协程，
                    // **整条通知更新协程就此永久终止**。
                    //
                    // 终止之后没有任何东西会重新 `attach` 它 ——
                    // 于是通知永远停在最后一次成功的内容上：
                    // 切歌、歌手、专辑全都不再变。这正是用户看到的现象。
                    //
                    // 与 v1.18.5 那次「协程静默死亡」是同一类故障：
                    // 症状看起来像"逻辑没跑到"，实际是"协程已经不存在了"。
                    //
                    // 现在把整段投放包在 `runCatching` 里。单次失败只丢这一次更新，
                    // 下一首歌照常能进来。
                    runCatching { postTrackOnly(track, overlayOn, locked) }
                }.collect { }
            } finally {
                // 协程真结束了（被取消或异常穿透）就标记下来，
                // 让 [ensureAlive] 能在下一轮看门狗里把它救回来。
                // 只有「自己仍是当前这一代」才置 false —— 否则交接班时
                // 会把新一代的存活标记抹掉（见上面 gen 的说明）。
                if (gen == pipelineGeneration) pipelineAlive = false
            }
        }
    }

    fun detach() {
        job?.cancel()
        job = null
        // 递增代次后再清标记：旧协程的 `finally` 若迟到，会因代次不符
        // 而跳过写 `pipelineAlive`，不会覆盖这里（也不会覆盖下一次 attach）。
        ++pipelineGeneration
        pipelineAlive = false
        cancel()
    }

    /**
     * 看门狗入口：通知更新协程若已死就重启它（v1.19.165）。
     *
     * 由 [org.eu.dinghongyu.autolyrics.media.LyricsForegroundService] 的周期检查调用。
     *
     * ## 为什么必须有
     *
     * 用户报「切歌后状态栏整条通知完全不刷新」。根因可能是 `collect` 里
     * 某次 `PendingIntent`/`build()` 抛异常把协程打死（已用 `runCatching`
     * 兜住），但**兜底不能只靠"我以为不会抛"** —— 只要将来有任何一处
     * 漏网，或者系统在低内存下取消了协程，通知就会永久冻结在一个旧标题上。
     *
     * 那种状态下唯一的出路是重启整条管线。这与播放轮询、歌词下标的
     * 看门狗是同一套思路（见 `PlaybackMonitor.restartTicker` /
     * `LyricEngine.startIndexLoop`）：**判据用存活标记，不用"上次更新时间"** ——
     * 后者在"没换歌"时天然不动，会造成误判。
     *
     * @return `true` 表示确实重启了（供诊断/测试观察）
     */
    fun ensureAlive(context: Context): Boolean {
        if (pipelineAlive) return false
        // 无论此前是否 attach 过，只要协程不活就必须重建。
        //
        // ⚠️ 不能加「`appContext == null` 就返回」——
        // 那个条件只在**从未** attach 时成立，而那种情况下这里恰恰是该
        // 建立管线的地方（例如服务比 Activity 先起来）。
        // 早先我写的就是这条，会让"第一次启动时通知不更新"变成必现。
        attach(context)
        return true
    }

    /**
     * 撤下通知。
     *
     * **v1.18.3 起只在两种情况下调用**：[detach]（App 真的不要通知了），
     * 以及前台服务没在跑时的兜底。
     *
     * 日常的「歌词关闭」「暂停」都走 [postTrackOnly]——
     * 通知必须留着当桌面歌词的遥控器，不能撤。
     *
     * ## 为什么前台服务在跑时不能真正撤下
     *
     * [org.eu.dinghongyu.autolyrics.media.LyricsForegroundService] 靠这条通知
     * 才拿得到「前台」身份 —— 一旦 `manager.cancel()` 把它移除，
     * 系统会认为服务没有前台通知，轻则警告，重则直接回收进程，
     * 于是又回到「后台冻结、歌词僵死」的老问题。
     */
    private fun cancel() {
        val mgr = manager
        val ctx = appContext
        if (LyricsForegroundService.isRunning && ctx != null) {
            // 前台服务在跑时，把通知**改成占位内容**而不是移除 ——
            // 它是服务保持前台身份的唯一依托，移走等于自断保活。
            runCatching {
                mgr?.notify(
                    NOTIFICATION_ID,
                    baseBuilder(ctx, tr("AutoLyrics 运行中", "AutoLyrics running", "AutoLyrics 執行中"))
                        .setOngoing(true)
                        .setCategory(Notification.CATEGORY_SERVICE)
                        .build(),
                )
            }
        } else {
            runCatching { mgr?.cancel(NOTIFICATION_ID) }
        }
        resetDedup()
    }

    /** 清空去重键，强制下次 collect 一定重发通知。 */
    private fun resetDedup() {
        lastTrackKey = ""
        lastOverlayOn = false
        lastLocked = false
    }

    /**
     * v1.18.7：唯一的通知形态 —— 标题「歌名 - 歌手」。
     *
     * v1.18.3 时它叫「不显示歌词形态」，是三种形态之一。
     * 现在歌词功能整个删掉，它就成了**唯一**形态，
     * 于是名字里的「TrackOnly」已无意义（不再有「另一种」形态）。
     *
     * 副标题改成专辑名（若有）—— 原来写的是「通知栏歌词已关闭」，
     * 那句话现在会让人困惑：明明歌词功能都没了，还提示「已关闭」。
     */
    private fun postTrackOnly(
        track: org.eu.dinghongyu.autolyrics.data.TrackInfo?,
        overlayOn: Boolean,
        locked: Boolean,
    ) {
        val context = appContext ?: return
        val title = track?.let { "${it.title} - ${it.artist}" } ?: tr("AutoLyrics 运行中", "AutoLyrics running", "AutoLyrics 執行中")

        // v1.19.165：判据改为**所有可见字段**（歌名 / 歌手 / 专辑），
        // 不再只比标题字符串。见 [lastTrackKey] 的说明。
        val trackKey = trackKeyOf(track)
        if (trackKey == lastTrackKey && overlayOn == lastOverlayOn && locked == lastLocked) return
        lastTrackKey = trackKey
        lastOverlayOn = overlayOn
        lastLocked = locked

        val builder = baseBuilder(context, title)
            // 副标题用专辑名（若有）。原来这里写的是「通知栏歌词已关闭」，
            // 那句话现在会让人困惑：歌词功能都删了，还提示「已关闭」。
            .setContentText(track?.album?.takeIf { it.isNotBlank() })
            .setOngoing(false)
            .setCategory(Notification.CATEGORY_STATUS)
        addOverlayActions(builder, overlayOn, locked)
        runCatching { manager?.notify(NOTIFICATION_ID, builder.build()) }
    }

    /**
     * 通知去重用的曲目快照键（v1.19.165）。
     *
     * 只取**会影响通知显示**的字段：歌名、歌手、专辑。
     *
     * ⚠️ 刻意不含 `durationMs` / `pkg` / `origin`：
     * 它们是播放行为字段，一首歌播放期间会变，放进来会让通知被无意义地重建。
     * 同理不能用 `TrackInfo.equals`（data class 全字段相等）。
     */
    internal fun trackKeyOf(track: org.eu.dinghongyu.autolyrics.data.TrackInfo?): String =
        if (track == null) "" else "${track.title}\u0001${track.artist}\u0001${track.album}"

    /**
     * 两种形态共用的通知骨架：小图标 + 标题 + **点击跳歌词页**。
     *
     * v1.18.3 新增 [setContentIntent] —— 之前通知没有点击行为，
     * 点了什么都不会发生。目标必须是「歌词页」而不是「打开 App」：
     * App 可能在后台某个二级页上，只启动 Activity 会停在那里。
     */
    private fun baseBuilder(context: Context, title: String): Notification.Builder =
        Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(SMALL_ICON_RES)
            .setContentTitle(title)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(lyricsPageIntent(context))

    /**
     * 点通知 → 跳到歌词页的 [PendingIntent]。
     *
     * ## FLAG_ACTIVITY_SINGLE_TOP 是必需的
     *
     * [org.eu.dinghongyu.autolyrics.ui.MainActivity] 声明为 `singleTop`，
     * 带这个 flag 才能在 App 已运行时走 `onNewIntent` 而不是重建 Activity。
     * 配合 MainActivity 里的 `handleGotoLyrics` 覆盖冷启动与复用两条路径。
     */
    private fun lyricsPageIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            REQUEST_CONTENT,
            Intent(context, org.eu.dinghongyu.autolyrics.ui.MainActivity::class.java)
                .setAction(org.eu.dinghongyu.autolyrics.ui.MainActivity.EXTRA_GOTO_LYRICS)
                .putExtra(
                    org.eu.dinghongyu.autolyrics.ui.MainActivity.EXTRA_GOTO_LYRICS,
                    true,
                )
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /**
     * 通知栏按钮。v1.18.7 起只剩「开启/关闭桌面歌词」；
     * **v1.19.46：锁定/解锁以第二个按钮回归**（用户要求）。
     *
     * 锁定后悬浮窗整体点击穿透（`FLAG_NOT_TOUCHABLE`），悬浮窗内
     * 点不了任何东西；v1.18.8 起解锁小窗也已按用户要求删除，
     * 此前解锁只能回设置页 —— 通知栏按钮让解锁不用离开当前 App。
     *
     * 文案都是**双向**的：开着给「关闭桌面歌词」，关着给「开启桌面歌词」；
     * 锁着给「解锁桌面歌词」，没锁给「锁定桌面歌词」——
     * 用户不用先判断当前状态。
     */
    private fun addOverlayActions(
        builder: Notification.Builder,
        overlayOn: Boolean,
        locked: Boolean,
    ) {
        val context = appContext ?: return
        builder.addAction(
            Notification.Action.Builder(
                null,
                if (overlayOn) tr("关闭桌面歌词", "Disable overlay", "關閉桌面歌詞") else tr("开启桌面歌词", "Enable overlay", "開啟桌面歌詞"),
                broadcast(context, if (overlayOn) 1001 else 1002, OverlayActionReceiver.ACTION_TOGGLE_OVERLAY),
            ).build(),
        )
        // v1.19.46：锁定/解锁。requestCode 新增往下排（1005/1006），
        // 与既有 1001/1002 不复用 —— FLAG_UPDATE_CURRENT 按 (requestCode, action)
        // 整体替换，复用码会让两个按钮互相覆盖 Extras。
        builder.addAction(
            Notification.Action.Builder(
                null,
                if (locked) tr("解锁桌面歌词", "Unlock overlay", "解鎖桌面歌詞") else tr("锁定桌面歌词", "Lock overlay", "鎖定桌面歌詞"),
                broadcast(context, if (locked) 1006 else 1005, OverlayActionReceiver.ACTION_TOGGLE_LOCK),
            ).build(),
        )
    }

    /**
     * 造一条指向 [OverlayActionReceiver] 的 [PendingIntent]。
     *
     * ## requestCode 必须逐按钮不同
     *
     * `PendingIntent` 靠 `(requestCode, action)` 判定是否同一个，
     * 而 `FLAG_UPDATE_CURRENT` 会**就地替换** Extras。
     * 若几个按钮复用同一组码，后发的会把先发的覆盖掉，
     * 结果就是所有按钮都触发同一个动作。
     * v1.18.7 起只剩开启/关闭桌面歌词一组（1001/1002）；
     * v1.19.46 锁定/解锁回归，往下新增一组（1005/1006）。
     */
    private fun broadcast(context: Context, requestCode: Int, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, OverlayActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun createChannel() {
        val nm = manager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, tr("播放信息", "Now playing", "播放資訊"), NotificationManager.IMPORTANCE_LOW).apply {
            // v1.18.7：通知不再显示歌词，只报当前播的是什么歌。
            // 文案必须跟着改，否则系统设置里会看到
            // 一个叫「播放信息」却写着「实时显示当前播放的歌词」的渠道。
            description = tr("显示当前正在播放的歌曲，并提供桌面歌词开关", "Shows the current track and provides the overlay toggle", "顯示目前正在播放的歌曲，並提供桌面歌詞開關")
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        runCatching { nm.createNotificationChannel(channel) }
    }

    /**
     * v1.18.3：点击通知（[lyricsPageIntent]）用的 requestCode。
     *
     * 单独一个常量而不是复用 1001~1006：
     * 那是 [broadcast] 的区间，两边混用会让 Action 与点通知互相覆盖。
     * 2000 段留空，与 [NOTIFICATION_ID] 的 2001 也不冲突。
     */
    private const val REQUEST_CONTENT = 2000
}
