/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.core.content.ContextCompat
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * 音乐触感的对外入口（v1.19.63 新增）。
 *
 * 界面只跟这个对象打交道，不直接碰服务或捕获层。
 *
 * ## 授权流程的责任划分
 *
 * MediaProjection 必须由 **Activity** 发起（`startActivityForResult`），
 * 服务拿不到。所以这里的 [createProjectionRequestIntent] 只负责「给出
 * 请求 Intent」，由界面去 startActivityForResult，拿到结果后再调
 * [startWithPermission]。
 *
 * 规格要求：「禁止在用户未主动开启功能时自动弹出授权界面」。
 * 所以本类**不会**自己去弹窗，只在用户点了开关之后才被调用。
 */
object MusicHapticsManager {

    /**
 * 记住最近一次授权结果。
 *
 * ## ⚠️ v1.19.192 审查结论：这两个字段**目前是只写不读的**
 *
 * 注释原本写的是「供『服务被回收后重建』时复用」，但查遍全仓库：
 * 只有 [startWithPermission] 往这里写，**没有任何地方读它**
 *（唯一想读的 `hasRecentPermission()` 零调用，已删除）。
 *
 * 也就是说「重建时复用授权」这个能力**从未实现**。这不影响当前功能
 * （服务重启后用户重新点开关就会重新授权），但它与注释描述不符 ——
 * 而 `MediaProjection` 凭据实际上**不能**跨进程/跨服务实例复用
 *（Android 10+ 要求每次投屏重新授权），所以这里"设计有效但未接入"
 * 的前提本身也站不住。
 *
 * 保留字段的理由：它们是"这次授权用了什么凭据"的现场记录，
 * 排查「授权成功但采集没起来」时需要看。若将来确认无用，连同
 * [startWithPermission] 里那两行赋值一起删。
 *
 * ⚠️ 不要照着旧注释去实现"重建复用" —— 那不是一个缺失的功能，
 * 而是一个 Android 平台不允许的功能。
 */
    private var lastResultCode: Int = 0
    private var lastResultData: Intent? = null

    /**
     * 创建 MediaProjection 授权请求 Intent。
     *
     * 调用方（Activity）应用 `registerForActivityResult` 或
     * `startActivityForResult` 发起它。
     */
    fun createProjectionRequestIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        // v1.19.66：Android 14+ 的授权弹窗默认可能让用户选「单个应用」，
        // 一旦选了单个应用，AudioPlaybackCapture 就只能拿到那个应用的音频
        // ——正是「抖音行、Spotify 不行」的一种可能成因。
        // 这里显式请求**整个屏幕**范围，保证捕获对全系统生效。
        return if (Build.VERSION.SDK_INT >= 34) {
            try {
                manager?.createScreenCaptureIntent(
                    android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay(),
                )
            } catch (t: Throwable) {
                // 个别 ROM 未实现该方法，退回默认请求（不因此让功能不可用）
                manager?.createScreenCaptureIntent()
            }
        } else {
            manager?.createScreenCaptureIntent()
        }
    }

    /**
     * 用户授权成功后启动服务。
     *
     * @param resultCode Activity 回调的 resultCode（必须 RESULT_OK）
     * @param data 回调的 Intent（含授权凭据）
     * @return true 表示已发起启动
     */
    fun startWithPermission(context: Context, resultCode: Int, data: Intent): Boolean {
        if (resultCode != android.app.Activity.RESULT_OK) return false
        lastResultCode = resultCode
        lastResultData = data

        SettingsStore.updateNow { it.copy(hapticsEnabled = true) }
        MusicHapticsStatus.update {
            it.copy(enabled = true, captureState = org.eu.dinghongyu.autolyrics.music.haptics.model.CaptureState.WAITING_PERMISSION)
        }

        val intent = MusicHapticsService.startIntent(context, resultCode, data)
        return try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (t: Throwable) {
            // 前台服务启动失败（权限被拒/系统限制）也是要**如实上报**的状态，
            // 不能假装成功（规格明令禁止）。
            MusicHapticsStatus.update {
                it.copy(
                    captureState = org.eu.dinghongyu.autolyrics.music.haptics.model.CaptureState.ERROR,
                    captureDetail = t.javaClass.simpleName + ": " + (t.message ?: ""),
                )
            }
            false
        }
    }

    /**
     * 停止功能并释放资源。
     *
     * 会同时把设置里的开关置 false —— 因为「停止」是用户的明确意图，
     * 下次不应自动恢复（规格：不要定时器无限重启已关闭的功能）。
     */
    fun stop(context: Context) {
        SettingsStore.updateNow { it.copy(hapticsEnabled = false) }
        try {
            context.startService(MusicHapticsService.stopIntent(context))
        } catch (t: Throwable) {
            // v1.19.69（P2-2 审查）：这处吞异常是**合理**的，但原因要说准。
            //
            // startService 抛的只有两类：服务不存在（本来就没跑）、
            // 或后台限制。两种情况下「停止」这个意图都已经达成，
            // 若在这里抛出去，用户点了关闭却看到崩溃。
            //
            // 但「不影响用户操作」不等于「不需要知道」：把原因记录下来，
            // 挂到状态里，便于排查「关闭后仍在振动」这类问题。
            MusicHapticsStatus.update {
                it.copy(
                    captureDetail = "stop: " + t.javaClass.simpleName +
                        ": " + (t.message ?: ""),
                )
            }
        }
        MusicHapticsStatus.update {
            it.copy(
                enabled = false,
                captureState = org.eu.dinghongyu.autolyrics.music.haptics.model.CaptureState.DISABLED,
                captureDetail = null,
            )
        }
        MusicHapticsStatus.resetRuntimeFields()
    }

    /*
     * v1.19.192：`hasRecentPermission()` 已删除。
     *
     * 它返回 `lastResultData != null`，注释说用于「服务重建时判断」，
     * 但全仓库零调用 —— 也就是说这个判断从未发生过。
     *
     * ## 为什么它是"看起来最该保留"的那一个
     *
     * 任务书 5.6 特别点名要求审查它：「需要特别审查音乐触感服务重建与
     * 授权恢复，不得直接删除」。我按这个要求查了调用链：
     *
     * ```
     * startWithPermission()  → 写 lastResultData
     * hasRecentPermission()  → 读 lastResultData（零调用）
     * 服务重建路径            → 只读 SettingsStore.hapticsEnabled，
     *                          不查任何授权凭据
     * ```
     *
     * 所以删掉它不会影响服务重建 —— 因为服务重建**从来没有**依赖过它。
     *
     * ## 更重要的结论：那个"授权恢复"本身不成立
     *
     * `MediaProjection` 的授权凭据不能跨授权会话复用（Android 10+ 每次投屏
     * 都要重新弹窗）。所以"重建时复用授权"不是未实现的特性，而是
     * 平台不允许的。这一点已写进 [lastResultData] 的 KDoc，
     * 免得后来者照着旧注释去实现一个做不到的东西。
     */

    /**
     * v1.19.65：测试振动专用的**长期存活**引擎。
     *
     * 之前每次点测试都 new 一个 HapticFallbackPolicy，用完立刻 release。
     * 两个问题：
     *  1. release → cancel 会把刚发出的振动取消（已修）；
     *  2. 频繁重建 Vibrator 句柄在某些 ROM 上会静默失效。
     * 这里缓存一个实例，第一次创建后一直复用。
     */
    private var testEngine: org.eu.dinghongyu.autolyrics.music.haptics.fallback.HapticFallbackPolicy? = null

    private fun engineFor(context: Context): org.eu.dinghongyu.autolyrics.music.haptics.fallback.HapticFallbackPolicy {
        return testEngine ?: org.eu.dinghongyu.autolyrics.music.haptics.fallback.HapticFallbackPolicy(
            context.applicationContext,
        ).also { testEngine = it }
    }

    /**
     * 手动测试振动（只验证**输出**，不代表音乐分析可用）。
     *
     * v1.19.64：把结果写进状态，让界面能诊断「为什么没振」。
     * 之前这里静默丢弃——用户按了没反应也不知道是没振动器、
     * 还是系统禁用了振动、还是调用抛异常。
     *
     * @return 诊断信息（成功时为引擎名，失败时是原因）
     */
    fun testHaptic(context: Context): String {
        val engine = engineFor(context)
        val s = SettingsStore.current()
        // 测试用固定高强度：目的是确认「振动器能不能响」，
        // 不该被用户当前的低强度设置掩盖成「没反应」。
        val intensity = when (s.hapticsIntensity) {
            0 -> 0.55f
            2 -> 1.0f
            else -> 0.85f
        }

        val result = runCatching {
            val caps = engine.capabilities
            if (!caps.hasVibrator) {
                return@runCatching "no vibrator"
            }
            engine.play(
                org.eu.dinghongyu.autolyrics.music.haptics.model.MusicHapticEvent(
                    timestampMs = android.os.SystemClock.elapsedRealtime(),
                    type = org.eu.dinghongyu.autolyrics.music.haptics.model.HapticEventType.STRONG_BEAT,
                    intensity = intensity,
                    durationMs = 60L,
                    confidence = 1f,
                ),
            )
            val mode = engine.activeModeName
            val amp = if (caps.hasAmplitudeControl) "amp ok" else "no amp control"
            "$mode · $amp"
        }.getOrElse { "failed: " + (it.message ?: it.javaClass.simpleName) }

        // ⚠️ v1.19.65 关键修复：这里**不能**立刻 release()。
        // HapticFallbackPolicy.release() 会调用 cancel() → Vibrator.cancel()，
        // 于是刚发出的振动被当场取消，用户完全感觉不到——
        // 这正是「点测试振动没有任何反应」的直接原因。
        // 振动是一次性 fire-and-forget，Vibrator 无需释放，
        // 让它自然播完即可（引擎是临时对象，GC 会回收）。
        MusicHapticsStatus.update { it.copy(deviceCapability = result) }
        return result
    }
}