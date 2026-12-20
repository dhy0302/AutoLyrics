/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.eu.dinghongyu.autolyrics.R
import org.eu.dinghongyu.autolyrics.i18n.tr
import org.eu.dinghongyu.autolyrics.music.haptics.analysis.AudioFeatureAnalyzer
import org.eu.dinghongyu.autolyrics.music.haptics.capture.AudioCapture
import org.eu.dinghongyu.autolyrics.music.haptics.capture.AudioCaptureSession
import org.eu.dinghongyu.autolyrics.music.haptics.capture.CaptureFailure
import org.eu.dinghongyu.autolyrics.music.haptics.engine.HapticRateLimiter
import org.eu.dinghongyu.autolyrics.music.haptics.engine.MusicHapticMapper
import org.eu.dinghongyu.autolyrics.music.haptics.fallback.HapticFallbackPolicy
import org.eu.dinghongyu.autolyrics.music.haptics.fallback.LyricHapticFallback
import org.eu.dinghongyu.autolyrics.music.haptics.model.CaptureState
import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicFeatureFrame
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * 音乐触感前台服务（v1.19.63 新增）。
 *
 * ## 为什么必须是前台服务
 *
 * 音频捕获 + 持续 DSP 分析需要长期持有麦克风级别的资源，Android 只允许
 * 前台服务这么做。而且 **MediaProjection 本身要求**：Android 14+ 必须在
 * `getMediaProjection()` 之前启动对应类型的前台服务，否则崩溃。
 *
 * ## 与歌词服务的关系
 *
 * **完全独立**。`LyricsForegroundService` 是 dataSync 类型，本服务是
 * mediaProjection 类型，两者互不依赖：
 *  - 用户不开歌词悬浮窗、不开主界面，本服务也能运行（规格 A 项验收）；
 *  - 歌词服务被系统回收不影响触感；反之亦然。
 *
 * ## 资源纪律
 *
 * 所有可能阻塞或耗 CPU 的工作都在 [ioScope]（Dispatchers.IO），
 * 主线程只做 `startForeground` 与通知更新。规格明确：
 * 「不在主线程执行 FFT」「不在主线程读取 PCM」。
 */
class MusicHapticsService : Service() {

    private val serviceJob = SupervisorJob()
    private val ioScope = CoroutineScope(Dispatchers.IO + serviceJob)

    private var captureLoop: Job? = null

    private var projection: MediaProjection? = null

    /**
     * 本次 `projection.stop()` 是否由我们自己发起（v1.20.4，M-1）。
     *
     * `MediaProjection.stop()` 会回调自己的 `onStop`，而 `onStop` 无法区分
     * "外部撤销"与"我们自己停"。没有这个标记时，用户主动关闭功能会被
     * 报成「授权已失效，需重新授权」。
     *
     * @see releaseCapture
     */
    @Volatile
    private var stoppingByUser = false

    /**
     * 清理流程的幂等闸门（v1.19.195，抽自原先的 `stopped: Boolean`）。
     *
     * `stopEverything()` 可能被三条路径调到：`ACTION_STOP`、
     * `onStop` 里的 `stopSelf` → `onDestroy`、以及直接 `onDestroy`。
     * 没有闸门时清理会被执行 2~3 次。
     *
     * ## 为什么从裸布尔换成对象
     *
     * 原先是 `@Volatile private var stopped`，配套一条**反射测试**
     * 断言"字段存在且是 Boolean"。那条测试证明了字段存在，
     * 但**没证明第二次真的会跳过** —— 而"重复清理会不会出错"才是要守的东西。
     *
     * [CleanupGate] 的行为可被纯 JVM 测试直接驱动（见 `CleanupGateTest`）。
     */
    private val cleanupGate = CleanupGate()
    // v1.19.71：类型从 AudioCaptureSession? 放宽为 AudioCapture?，
    // 以便测试可通过 CaptureFactory 注入 Fake。
    // 现有用法（stop 及属性读取）全部走接口方法，行为不变。
    private var captureSession: AudioCapture? = null

    private var analyzer: AudioFeatureAnalyzer? = null

    /** v1.19.65：歌词辅助回退（捕获不可用时使用）。 */
    private val lyricFallback = LyricHapticFallback()
    private var lyricFallbackJob: Job? = null
    private var lastLyricIndex: Int = -1

    /**
     * 启动歌词辅助循环。
     *
     * 思路：轮询 PlaybackMonitor 的播放位置，配合当前歌词的行时间轴，
     * 每进入一行输出一次轻微触感。**不做任何音频分析**，
     * 状态里也会明确标 `usingLyricFallback = true`。
     */
    private fun startLyricFallbackLoop() {
        if (lyricFallbackJob?.isActive == true) return
        lyricFallbackJob = ioScope.launch {
            while (isActive) {
                try {
                    val s = SettingsStore.current()
                    if (!s.hapticsEnabled || !s.hapticsLyricFallback) {
                        lyricFallback.clearActive()
                        break
                    }
                    // ⚠️ v1.19.66 关键修复：不能依赖 LyricEngine.index！
                    //
                    // 那个 StateFlow 由 LyricsForegroundService 里的
                    // startIndexLoop 驱动。用户若没开歌词相关功能
                    // （悬浮窗/歌词页），那个循环根本不跑，index 永远 -1，
                    // 于是歌词辅助一次都不会触发——这正是用户在 Spotify 上
                    // 「已显示使用歌词辅助但完全没有振动」的原因。
                    //
                    // 改为**自己算**：读 LyricEngine.state 里的歌词，
                    // 配合 PlaybackMonitor 的播放位置，用 LyricParser.indexAt
                    // 就地求出当前行下标。不依赖任何外部循环。
                    val st = org.eu.dinghongyu.autolyrics.lyric.LyricEngine.state.value
                    val lines = st.lyric?.lines
                    val pos = org.eu.dinghongyu.autolyrics.media.PlaybackMonitor.positionMs.value
                    val adjusted = pos - s.globalOffsetMs - (st.lyric?.offsetMs ?: 0L)
                    val idx = if (lines.isNullOrEmpty()) {
                        -1
                    } else {
                        runCatching {
                            org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
                                .indexAt(lines, adjusted)
                        }.getOrDefault(-1)
                    }
                    if (idx >= 0 && idx != lastLyricIndex) {
                        lastLyricIndex = idx
                        val ev = lyricFallback.onLineStart(
                            lineStartMs = 0L,
                            nowMs = SystemClock.elapsedRealtime(),
                            hasWordLevel = false,
                        )
                        if (ev != null) fallback.play(ev)
                    } else if (idx >= 0) {
                        // v1.19.66：同一行内按固定间隔补轻脉冲，
                        // 否则一句歌词 3~5 秒才振一次、用户以为没反应。
                        val pulse = lyricFallback.tickPulse(SystemClock.elapsedRealtime())
                        if (pulse != null) fallback.play(pulse)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // v1.19.68（工程整改 B1-1）：取消必须放出去。
                    // 此前这里是 catch (_: Throwable)，而 CancellationException
                    // 是 Throwable 的子类，于是 stopLyricFallback() 里的
                    // job.cancel() 语义失效——循环要到下一次 delay 才发现被取消，
                    // 最坏情况会多输出一次幽灵触感。
                    throw e
                } catch (_: Throwable) {
                    // 歌词引擎未就绪（还没取到词、切歌瞬间）等：跳过这一轮，
                    // 下一轮再试。这里吞掉是合理的——单个采样失败不该终止循环。
                }
                delay(120)
            }
        }
    }
    private val mapper = MusicHapticMapper()
    private val limiter = HapticRateLimiter()
    private lateinit var fallback: HapticFallbackPolicy

    /** 上次切歌时的曲目 key，用于检测换歌并重置分析历史。 */
    private var lastTrackKey: String? = null

    /** 复用读取缓冲，避免每次 read 分配。 */
    private var readBuffer: ByteArray = ByteArray(0)

    override fun onCreate() {
        super.onCreate()
        fallback = HapticFallbackPolicy(this)
        MusicHapticsStatus.update { it.copy(outputMode = fallback.activeModeName) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                // v1.20.4（M-3）：重新启动时清掉"已停止"标记，
                // 否则关一次之后再开就没反应了。
                //
                // v1.19.195：改为 [CleanupGate.reset]。语义比"清个布尔"更清楚 ——
                // 那是"开始一轮新的生命周期"，闸门要重新可以进入。
                cleanupGate.reset()
                handleStart(intent)
            }
            ACTION_STOP -> {
                stopEverything()
                return START_NOT_STICKY
            }
            else -> {
                // 无 action（系统重启服务）：没有授权凭据，无法继续。
                // 规格禁止「通过定时器无限重启一个已被用户关闭的功能」，
                // 所以这里直接停止而不是尝试恢复。
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        // v1.20.4（M-1）：每次启动都要清掉"主动停止"标记。
        // 否则上一次关闭时置的 true 会残留，导致**真正的**外部撤销
        //（用户从系统投屏指示器撤销）被误判为"我们自己停的"而忽略 ——
        // 那种情况下用户会看到歌词突然不动，却没有任何提示。
        stoppingByUser = false
        // ---- 1) 先启动前台通知 ----
        // Android 14+ 必须在 getMediaProjection 之前 startForeground，
        // 且类型必须是 mediaProjection。
        createChannelIfNeeded()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // ---- 2) 取 MediaProjection ----
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (data == null) {
            fail(CaptureState.ERROR, "missing projection result data")
            return
        }

        val manager = getSystemService(MediaProjectionManager::class.java)
        val mp = try {
            manager?.getMediaProjection(resultCode, data)
        } catch (t: Throwable) {
            null
        }
        if (mp == null) {
            fail(CaptureState.PROJECTION_REVOKED, "getMediaProjection failed")
            return
        }
        projection = mp

        // ---- 3) 注册撤销回调 ----
        // 用户撤销 / 系统终止时必须立刻停一切。规格要求「立即停止 AudioRecord、
        // 取消待执行触感、释放 MediaProjection、更新状态、通知用户重新授权」。
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                // ⭐ v1.20.4（M-1）：区分"我们自己 stop"与"外部撤销"。
                //
                // `releaseCapture()` 里会 `projection.stop()`，那会回调到这里。
                // 若不加判断，用户点「关闭音乐触感」就会看到
                //「投影授权已失效，需重新授权」—— 而那正是他自己关的。
                //
                // v1.19.195：判据抽到 [ProjectionRevokeDecision]，纯 JVM 可测。
                // 原先这里是一个内联 if，配三条"字段存在性"反射测试 ——
                // 那种测试证明不了判断对错，而错误提示是用户直接看到的。
                if (ProjectionRevokeDecision.decide(stoppingByUser) ==
                    ProjectionRevokeDecision.Outcome.IGNORE
                ) {
                    // 主动停止：调用方负责后续清理与状态，这里什么都不做。
                    // 不写 REVOKED、不 stopSelf（stopEverything 会处理）。
                    return
                }
                ioScope.launch {
                    releaseCapture()
                    MusicHapticsStatus.update {
                        it.copy(
                            captureState = CaptureState.PROJECTION_REVOKED,
                            captureDetail = tr(
                                "投影授权已失效，需重新授权",
                                "Screen-capture permission revoked; re-authorize",
                                "投影授權已失效，需重新授權",
                            ),
                        )
                    }
                    stopSelf()
                }
            }
        }, null)

        // ---- 4) 起捕获循环 ----
        // AudioPlaybackCapture 是 API 29 起的 API。低版本设备上直接
        // 如实告知「不支持」，不做任何伪装（规格：不能伪造兼容性）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startCaptureLoop()
        } else {
            fail(
                CaptureState.CAPTURE_NOT_ALLOWED,
                tr(
                    "系统音频捕获需要 Android 10 (API 29) 及以上",
                    "System audio capture requires Android 10 (API 29) or later",
                    "系統音訊擷取需要 Android 10 (API 29) 以上",
                ),
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun startCaptureLoop() {
        val mp = projection ?: return

        // v1.19.64：AudioRecord 缺少 RECORD_AUDIO 时**不会报错**，
        // 而是「创建成功但读到全 0」——这正是用户看到的
        // 「已授权但捕获到的音频接近静音」。必须在这里显式拦下并说明。
        val hasRecordPermission = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.RECORD_AUDIO,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasRecordPermission) {
            fail(
                CaptureState.CAPTURE_NOT_ALLOWED,
                tr(
                    "缺少「录音」权限，无法读取播放音频。请在设置中授予后重试。",
                    "Missing record-audio permission; cannot read playback audio. Grant it in Settings and retry.",
                    "缺少「錄音」權限，無法讀取播放音訊。請在設定中授予後重試。",
                ),
            )
            return
        }

        MusicHapticsStatus.update { it.copy(captureState = CaptureState.STARTING, captureDetail = null) }

        val settings = SettingsStore.current()
        // v1.19.71（第三阶段 P1-2）：通过工厂创建，便于测试注入 Fake。
        //
        // 默认实现与之前**完全一致**（同一个构造函数、同样的参数）。
        // 加这一层只是因为 `AudioCaptureSession` 内部直接 new AudioRecord，
        // 在 JVM/instrumentation 里都无法替换，导致容错逻辑（read 返回负数、
        // 协程取消、PCM 全空）没有任何自动化覆盖。
        //
        // 为什么不用依赖注入框架：为一个注入点引入 Hilt/Koin 是过度设计，
        // 一个 @Volatile 的 lambda 足够，且不影响任何现有调用路径。
        val session = CaptureFactory.create(mp)
        captureSession = session

        val failure = session.start()
        if (failure != null) {
            val state = when (failure) {
                is CaptureFailure.NotAllowed -> CaptureState.CAPTURE_NOT_ALLOWED
                is CaptureFailure.ConfigFailed -> CaptureState.CAPTURE_NOT_ALLOWED
                is CaptureFailure.InitFailed -> CaptureState.ERROR
            }
            fail(state, failure.message)
            return
        }

        // 用实际协商的采样率构造分析器 —— AudioRecord 有权调整采样率，
        // 用请求值算频率会得到错位的频段。
        val fftSize = if (settings.hapticsPowerSaving) 1024 else 2048
        val step = if (settings.hapticsPowerSaving) 1024 else 512
        val a = AudioFeatureAnalyzer(
            sampleRate = session.actualSampleRate,
            fftSize = fftSize,
            channels = session.actualChannels,
            stepSamples = step,
        )
        analyzer = a
        // v1.19.64：读取块**不能**等于 AudioRecord 的内部缓冲——那样
        // read() 会阻塞到读满整块（约 160ms）才返回，触感延迟会高得无法跟拍。
        // 内部缓冲保持大（抗 underrun），但我们每次只读一小块（约 23ms），
        // 于是读得频繁、延迟低，分析器再用滑动窗口累积。
        readBuffer = ByteArray(READ_CHUNK_BYTES)

        MusicHapticsStatus.update {
            it.copy(
                captureState = CaptureState.CAPTURING,
                captureDetail = null,
                sampleRate = session.actualSampleRate,
                outputMode = fallback.activeModeName,
                deviceCapability = describeCapabilities(),
                outputAvailable = fallback.capabilities.hasVibrator,
            )
        }

        captureLoop?.cancel()
        captureLoop = ioScope.launch {
            var silentFrames = 0
            // v1.19.66：记录本次会话见过的最大能量。
            // 若一直是 0.00 说明捕获到的是纯静音（播放器禁止），
            // 若有过非零值说明链路通、只是当前段落安静——两者处置完全不同。
            var peakRmsSeen = 0f
            var lastUiPushMs = 0L
            var framesInWindow = 0
            var windowStart = SystemClock.elapsedRealtime()
            // v1.19.64：复用列表，避免每批分配
            val frames = ArrayList<MusicFeatureFrame>(32)

            while (isActive) {
                val n = session.read(readBuffer)
                val now = SystemClock.elapsedRealtime()

                if (n < 0) {
                    // AudioRecord.ERROR_DEAD_OBJECT 等：会话已失效，无法就地恢复。
                    // v1.19.68：带上原始错误原因，而不是只报一个数字。
                    // AudioRecord 的负返回码本身信息量很低，
                    // 真正能定位问题的是 section 里保留的异常。
                    MusicHapticsStatus.update {
                        it.copy(
                            captureState = CaptureState.ERROR,
                            captureDetail = "AudioRecord read error $n" +
                                (session.lastReadError?.let { " · $it" } ?: ""),
                        )
                    }
                    break
                }
                if (n == 0) {
                    delay(5)
                    continue
                }

                // v1.19.64：一次 read 可能包含多帧，**全部**处理。
                // 旧实现只取最后一帧，前面全丢了——这是帧率只有 5Hz、
                // 能量恒为 0 的直接原因之一。
                frames.clear()
                // v1.19.68：分析阶段的异常单独归类（ANALYSIS_FAILED），
                // 与初始化失败区分开。任务书要求用户能分辨这两者——
                // 初始化失败基本没救，分析失败往往下一批就好了。
                // 这里只是保护：真出异常不该让整个服务连带崩掉，
                // 但也不能静默吞掉，必须让用户看到。
                // ⭐⭐ v1.20.5（第九轮 P1-4）：**不能用 runCatching 包这个调用**。
                //
                // `runCatching` 捕获的是 `Throwable` —— 包括
                // `CancellationException`。而分析循环正是被 `captureLoop?.cancel()`
                // 取消的（stop / releaseCapture / 投影撤销都会走到那里）。
                //
                // 修复前的后果链条：
                // ```
                // captureLoop.cancel()
                //   → analyzeAll() 内部抛出 CancellationException
                //   → runCatching 捕获它，返回 Result.failure
                //   → 状态被写成 ANALYSIS_FAILED（用户看到"分析失败"）
                //   → continue → 循环继续跑（取消被吞掉）
                // ```
                // 结果是"用户已经关了功能，分析循环还在转"，
                // 而且状态显示成"失败"而不是"已停止"。
                //
                // 现在显式 rethrow 取消，只把**真正的**分析异常记为 ANALYSIS_FAILED。
                val analyzed = try {
                    a.analyzeAll(readBuffer, n, now, frames)
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: Throwable) {
                    MusicHapticsStatus.update {
                        it.copy(
                            captureState = CaptureState.ANALYSIS_FAILED,
                            captureDetail = e.javaClass.simpleName + ": " + (e.message ?: ""),
                        )
                    }
                    // 跳过这一批，继续下一轮（分析失败通常可恢复）
                    continue
                }
                framesInWindow += a.framesLastBatch

                if (frames.isEmpty()) continue

                val s = SettingsStore.current()
                mapper.intensityLevel = s.hapticsIntensity
                mapper.sensitivity = s.hapticsSensitivity

                for (frame in frames) {
                    if (frame.rmsEnergy > peakRmsSeen) peakRmsSeen = frame.rmsEnergy

                    // ---- 「有授权但没数据」判定 ----
                    if (frame.rmsEnergy < 0.02f) {
                        silentFrames++
                        if (silentFrames == NO_DATA_FRAMES_THRESHOLD) {
                            // v1.19.65：确认「播放器禁止捕获」后，若用户允许
                            // 歌词辅助，就切过去——否则这个功能对 Spotify 这类
                            // 播放器等于完全无效（用户实测：Spotify 无任何振动）。
                            val s2 = SettingsStore.current()
                            val fallbackOn = s2.hapticsLyricFallback
                            if (fallbackOn) {
                                lyricFallback.markActive(this@MusicHapticsService)
                                startLyricFallbackLoop()
                            }
                            MusicHapticsStatus.update {
                                it.copy(
                                    captureState = CaptureState.NO_AUDIO_DATA,
                                    captureDetail = if (fallbackOn) {
                                        tr(
                                            "该播放器禁止被捕获，已切换为歌词辅助（不是音乐分析）",
                                            "This player disallows capture; switched to lyric assist (not music analysis)",
                                            "該播放器禁止被擷取，已切換為歌詞輔助（不是音樂分析）",
                                        )
                                    } else {
                                        tr(
                                            "已授权但捕获到的音频接近静音（峰值 %.3f）：当前播放器可能禁止被捕获",
                                            "Authorized but captured audio is near-silent (peak %.3f): this player may disallow capture",
                                            "已授權但擷取到的音訊接近靜音（峰值 %.3f）：目前播放器可能禁止被擷取",
                                        ).format(peakRmsSeen)
                                    },
                                )
                            }
                        }
                    } else {
                        if (silentFrames >= NO_DATA_FRAMES_THRESHOLD) {
                            MusicHapticsStatus.update {
                                it.copy(captureState = CaptureState.CAPTURING, captureDetail = null)
                            }
                            // v1.19.65：声音回来了 → 停掉歌词辅助，
                            // 否则两条链路同时输出触感（双重振动、互相打扰）。
                            stopLyricFallback()
                        }
                        silentFrames = 0
                    }

                    // ---- 触感输出 ----
                    if (s.hapticsEnabled) {
                        val event = mapper.map(frame)
                        if (event != null && limiter.allow(event.type, frame.timestampMs)) {
                            fallback.play(event)
                        }
                    }
                }

                // ---- 节流推送状态（300ms 一次，避免频繁重组）----
                if (now - lastUiPushMs >= 300L) {
                    lastUiPushMs = now
                    val last = frames.last()
                    MusicHapticsStatus.publishFrame(last)
                    // 真实帧率按窗口内累计帧数 / 窗口时长计算，
                    // 不能再用「每批 +1」（那测的是 read 次数不是帧数）。
                    val elapsedMs = (now - windowStart).coerceAtLeast(1L)
                    val hz = framesInWindow * 1000f / elapsedMs
                    MusicHapticsStatus.update {
                        it.copy(
                            bpm = a.estimatedBpm,
                            bpmConfidence = a.beatConfidence,
                            bassEnergy = last.bassEnergy,
                            rmsEnergy = last.rmsEnergy,
                            analysisCostMs = a.lastAnalysisCostMs,
                            analysisHz = hz,
                        )
                    }
                    // 窗口每秒重置一次（用 1s 窗口，帧率读数更稳定）
                    if (elapsedMs >= 1000L) {
                        windowStart = now
                        framesInWindow = 0
                    }
                }
            }
        }
    }

    /** 停止歌词辅助循环并清除标记。 */
    private fun stopLyricFallback() {
        lyricFallbackJob?.cancel()
        lyricFallbackJob = null
        lastLyricIndex = -1
        lyricFallback.reset()
        if (MusicHapticsStatus.current().usingLyricFallback) {
            lyricFallback.clearActive()
        }
    }

    private fun describeCapabilities(): String {
        val c = fallback.capabilities
        if (!c.hasVibrator) return tr("无振动器", "No vibrator", "無振動器")
        val amp = if (c.hasAmplitudeControl) {
            tr("支持振幅控制", "amplitude control", "支援振幅控制")
        } else {
            tr("不支持振幅控制", "no amplitude control", "不支援振幅控制")
        }
        return "${fallback.activeModeName} · $amp"
    }

    /** 进入失败态并停止。 */
    private fun fail(state: CaptureState, detail: String) {
        MusicHapticsStatus.update {
            it.copy(captureState = state, captureDetail = detail)
        }
        releaseCapture()
        stopSelf()
    }

    /** 释放捕获资源（幂等）。 */
    /**
     * 释放捕获相关的全部资源（v1.20.4：加"主动停止"标记）。
     *
     * ## M-1：为什么需要 [stoppingByUser]
     *
     * `MediaProjection.stop()` 会**主动触发**它自己注册的 `onStop` 回调。
     * 而 `onStop` 的职责是处理"用户撤销 / 系统终止"，会把状态写成
     * `PROJECTION_REVOKED` + "投影授权已失效，需重新授权"。
     *
     * 于是用户点「关闭音乐触感」→ `stopEverything` → `releaseCapture`
     * → `projection.stop()` → `onStop` → **显示「授权已失效，需重新授权」**。
     * 用户以为权限出了问题，实际是他自己刚关掉的。
     *
     * 现在用 [stoppingByUser] 区分：主动停止时不写 REVOKED，也不 `stopSelf`
     *（调用方自己会处理）。
     *
     * ## 真撤销路径保持不变
     *
     * 用户从系统投屏指示器撤销时，`onStop` 由系统调用，
     * 此时 [stoppingByUser] 为 false → 照常写 `PROJECTION_REVOKED`。
     * 这条路径**必须**保留，否则用户不知道为什么歌词突然不动了。
     */
    private fun releaseCapture() {
        // ⭐ v1.19.195：改为分步记录（[ReleaseLedger]），不再静默吞异常。
        //
        // ## 修复前的三个问题
        //
        // ```kotlin
        // runCatching { captureSession?.stop() }
        // captureSession = null                      // ← 先清引用，失败也查不到
        // runCatching { projection?.stop() }
        // projection = null
        // ```
        //
        // 1. `AudioRecord.release()` 在某些 ROM 上抛 IllegalStateException，
        //    被 runCatching 吞掉后**没有任何痕迹** —— 用户报"关掉后仍在采集"
        //    时完全无从下手。
        // 2. 引用无条件清空，即使 stop() 失败也查不到那个还活着的对象。
        // 3. "请求停止"与"释放成功"混为一个 DISABLED 状态，无法区分。
        //
        // ## 现在
        //
        // 每步独立捕获、独立记录，**一步失败不阻止后续步骤**（captureLoop
        // 已经 cancel 了，若因为 AudioRecord 释放失败就跳过 projection.stop()，
        // 投屏会一直挂着 —— 那是比异常更严重的后果）。
        //
        // 失败信息写进 captureDetail，正常时保持 null（不污染界面）。
        captureLoop?.cancel()
        captureLoop = null

        val ledger = ReleaseLedger()
        ledger.step("captureSession.stop") { captureSession?.stop() }
        captureSession = null
        // 标记"这次 stop 是我们自己发起的"，让 onStop 不要误报授权失效。
        //
        // 放在 projection.stop() 之前：那个调用会同步触发 onStop 回调，
        // 回调里读的就是这个标记。
        stoppingByUser = true
        ledger.step("projection.stop") { projection?.stop() }
        projection = null
        analyzer = null

        // 诊断：只有真失败时才写 detail。
        ledger.summaryOrNull()?.let { detail ->
            MusicHapticsStatus.update { it.copy(captureDetail = detail) }
        }
    }

    private fun stopEverything() {
        // 幂等（v1.20.4，M-3）：三条路径可能重复到达这里 ——
        // ACTION_STOP、onStop 的 stopSelf→onDestroy、直接 onDestroy。
        //
        // v1.19.195：闸门抽到 [CleanupGate]，纯 JVM 可测。
        // 原先只有一个 `stopped` 布尔，配一条"字段存在且是 Boolean"的
        // 反射测试 —— 那条测试证明了字段存在，但**没证明第二次真的会跳过**。
        if (!cleanupGate.tryEnter()) return
        stopLyricFallback()
        fallback.cancel()
        fallback.release()
        releaseCapture()
        // ⚠️ v1.19.195：**先读走** releaseCapture 写下的诊断，再清 detail。
        //
        // 顺序错了会让诊断永远看不到：releaseCapture 发现
        // AudioRecord.release() 抛异常、把原因写进 captureDetail，
        // 而紧接着这里无条件 `captureDetail = null` 把它抹掉 ——
        // 那正是"异常被吞掉"的另一种形式，只是吞在下一行。
        //
        // 保留方式：把失败信息留在状态里（用户点关闭后仍能在诊断页看到
        // 上次释为什么没干净）。正常路径下它是 null，不污染界面。
        val releaseDetail = MusicHapticsStatus.current().captureDetail
        MusicHapticsStatus.update {
            it.copy(
                enabled = false,
                captureState = CaptureState.DISABLED,
                captureDetail = releaseDetail,
            )
        }
        MusicHapticsStatus.resetRuntimeFields()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * 服务销毁时的清理（v1.20.4，第八轮 M-2）。
     *
     * ## 修复前
     *
     * 这里**重复实现**了一份清理：`releaseCapture()` + `fallback.release()` +
     * `serviceJob.cancel()`。而 `stopEverything()`（ACTION_STOP 走的路径）是
     * `stopLyricFallback()` + `fallback.cancel()` + `fallback.release()` +
     * `releaseCapture()`。
     *
     * 两份逻辑**立刻就不一致了** —— onDestroy 漏了 `stopLyricFallback()`：
     * `lyricFallbackJob` 不被取消，`lastLyricIndex` / `lyricFallback` 内部
     * 状态不重置。后续任何清理步骤的改动都只会改到一处。
     *
     * ## 现在
     *
     * 直接复用 [stopEverything]，只有一份清理逻辑。
     *
     * ⚠️ 注意 `serviceJob.cancel()` 必须**在** `stopEverything()` 之后：
     * `stopEverything` 内部要写 `MusicHapticsStatus`，若先取消 serviceJob
     * 可能让那些写操作所在的协程提前结束。这是"先清理资源、后停协程"的顺序。
     */
    override fun onDestroy() {
        // 幂等：ACTION_STOP 已经调过 stopEverything 时，这里不会重复执行
        runCatching { stopEverything() }
        serviceJob.cancel()
        super.onDestroy()
    }

    // ---------------- 通知 ----------------

    private fun createChannelIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            tr("音乐触感", "Music haptics", "音樂觸感"),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = tr(
                "在播放音乐时提供触感反馈",
                "Provides haptic feedback while music plays",
                "在播放音樂時提供觸感回饋",
            )
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            REQ_STOP,
            Intent(this, MusicHapticsService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cat_engine)
            .setContentTitle(tr("音乐触感运行中", "Music haptics running", "音樂觸感執行中"))
            .setContentText(
                tr(
                    "正在分析系统播放的音频以生成触感",
                    "Analyzing system audio to generate haptics",
                    "正在分析系統播放的音訊以產生觸感",
                ),
            )
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_haptics_stop),
                    tr("停止", "Stop", "停止"),
                    stopIntent,
                ).build(),
            )
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        const val ACTION_START = "org.eu.dinghongyu.autolyrics.music.haptics.START"
        const val ACTION_STOP = "org.eu.dinghongyu.autolyrics.music.haptics.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val CHANNEL_ID = "music_haptics"
        private const val NOTIFICATION_ID = 0x4D48
        private const val REQ_STOP = 3001

        /** 连续多少帧近静音才判定「有授权但没数据」。约 45 帧 ≈ 0.5 秒。 */
        private const val NO_DATA_FRAMES_THRESHOLD = 45

        /**
         * 每次 read 的字节数。
         *
         * 4096 字节 @44.1kHz 立体声 PCM16 = 1024 帧 ≈ 23ms。
         * 步长 512 时每批约产出 2 个分析帧，既够密又不会让 read 阻塞太久。
         */
        private const val READ_CHUNK_BYTES = 4096

        /** 构造启动 Intent（需要已获得的 MediaProjection 授权结果）。 */
        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, MusicHapticsService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }

        /** 构造停止 Intent。 */
        fun stopIntent(context: Context): Intent =
            Intent(context, MusicHapticsService::class.java).apply { action = ACTION_STOP }
    }
}

/**
 * 音频捕获会话的创建工厂（v1.19.71 第三阶段 P1-2 新增）。
 *
 * ## 为什么需要它
 *
 * `AudioCaptureSession` 内部直接 `new AudioRecord(...)`，无法在测试里替换。
 * 于是服务的容错路径——`read()` 返回负数要停止循环、协程取消后不能再读、
 * PCM 全空要进 NO_AUDIO_DATA——**完全没有自动化保护**。
 *
 * ## 设计约束
 *
 * - **默认值就是原来的调用**，不改任何行为
 * - 无依赖注入框架（为一个注入点引框架是过度设计）
 * - `@Volatile` 保证测试线程改动对服务线程可见
 *
 * ## 使用约定
 *
 * 生产代码**不得**修改 [create]。只有测试的 setUp/tearDown 可以临时替换，
 * 且必须复原（见 `MusicHapticsCaptureTest`）。
 */
internal object CaptureFactory {

    /**
     * 默认：真实实现。
     *
     * 参数是 `MediaProjection`，因为 `AudioCaptureSession` 需要它拿 audioPlaybackCaptureConfig。
     */
    @Volatile
    var create: (android.media.projection.MediaProjection) -> AudioCapture =
        { mp -> AudioCaptureSession(mp) }

    /** 仅测试用：恢复默认实现。 */
    fun reset() {
        create = { mp -> AudioCaptureSession(mp) }
    }
}