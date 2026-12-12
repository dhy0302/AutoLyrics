/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.eu.dinghongyu.autolyrics.i18n.tr
import org.eu.dinghongyu.autolyrics.music.haptics.MusicHapticsManager
import org.eu.dinghongyu.autolyrics.music.haptics.MusicHapticsStatus
import org.eu.dinghongyu.autolyrics.music.haptics.model.CaptureState
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * 「音乐触感」设置页（v1.19.63 新增）。
 *
 * ## 结构
 *
 * 总开关 → 强度 / 灵敏度 → 音乐分析说明 → 歌词辅助回退 → 后台运行状态
 * → 省电模式 → 测试 / 诊断信息。
 *
 * 完全复用现有组件（[GroupHeader] / [SettingCard] / [SettingRow] /
 * [SettingDivider] / [SwitchRow] / [SliderRow] / [OptionGroup] / [HintText]），
 * 因此自动跟随 M3E/Miuix 两套风格、明暗、强调色、OLED、动态取色。
 *
 * ## 隐私文案必须明确
 *
 * 规格要求授权说明清楚告知：音频**只在本机处理、不上传**。
 * 这句话必须出现在总开关旁边，不能藏在二级页面里。
 */
@Composable
fun MusicHapticsPage() {
    val s by SettingsStore.settings.collectAsState()
    val status by MusicHapticsStatus.state.collectAsState()
    val ctx = LocalContext.current
    var showDiagnostics by remember { mutableStateOf(false) }

    // MediaProjection 授权：必须先拿到系统弹窗的结果才能启动服务。
    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK && result.data != null) {
            MusicHapticsManager.startWithPermission(ctx, result.resultCode, result.data!!)
        } else {
            // 用户拒绝：保持关闭，不反复弹窗（规格禁止自动弹授权）。
            SettingsStore.updateNow { it.copy(hapticsEnabled = false) }
            MusicHapticsStatus.update {
                it.copy(captureState = CaptureState.WAITING_PERMISSION, enabled = false)
            }
        }
    }

    // v1.19.64（用户实测：完全没有振动）：RECORD_AUDIO 是**危险权限**，
    // 只在 Manifest 里声明是拿不到的，必须运行时请求。
    // AudioPlaybackCapture 底层走 AudioRecord，没有这个权限时
    // AudioRecord 会「创建成功但读到全 0」——正是「已授权但静音」的真凶之一。
    val recordAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            // 录音权限到手，继续请求屏幕录制授权
            val intent = MusicHapticsManager.createProjectionRequestIntent(ctx)
            if (intent == null) {
                SettingsStore.updateNow { st -> st.copy(hapticsEnabled = false) }
            } else {
                projectionLauncher.launch(intent)
            }
        } else {
            SettingsStore.updateNow { st -> st.copy(hapticsEnabled = false) }
            MusicHapticsStatus.update {
                it.copy(
                    captureState = CaptureState.CAPTURE_NOT_ALLOWED,
                    captureDetail = tr(
                        "需要「录音」权限才能读取播放音频（仅本机处理，不上传）",
                        "Record-audio permission is required to read playback audio (on-device only, never uploaded)",
                        "需要「錄音」權限才能讀取播放音訊（僅本機處理，不上傳）",
                    ),
                    enabled = false,
                )
            }
        }
    }

    Column {
        // ---------------- 实验室状态提示（v1.19.67）----------------
        // 用户要求：在实验室页面用文字明确说明功能仍在开发测试中。
        // 放在最顶部而不是折叠起来，是因为「这块可能不完善」属于
        // 用户决定要不要开启之前就必须知道的信息。
        LabNoticeCard()

        // ---------------- 功能条目 ----------------
        GroupHeader(tr("音乐触感", "Music haptics", "音樂觸感"))
        SettingCard {
            SwitchRow(
                label = tr("启用音乐触感", "Enable music haptics", "啟用音樂觸感"),
                subtitle = tr(
                    "让手机随音乐节奏与低频冲击振动。需要授予“屏幕录制”权限以读取播放音频；音频只在本机处理，不会上传。",
                    "Vibrate with the beat and bass of the music. Requires screen-capture permission to read playback audio; audio is processed on-device only and never uploaded.",
                    "讓手機隨音樂節奏與低頻衝擊振動。需要授予「螢幕錄製」權限以讀取播放音訊；音訊只在本機處理，不會上傳。",
                ),
                checked = s.hapticsEnabled,
            ) { on ->
                if (on) {
                    // v1.19.64：顺序改为「先录音权限 → 再屏幕录制授权」。
                    // 两步都必须拿到，缺任一个都会「看似运行但读不到声音」。
                    val hasRecord = androidx.core.content.ContextCompat.checkSelfPermission(
                        ctx, android.Manifest.permission.RECORD_AUDIO,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (hasRecord) {
                        val intent = MusicHapticsManager.createProjectionRequestIntent(ctx)
                        if (intent == null) {
                            SettingsStore.updateNow { st -> st.copy(hapticsEnabled = false) }
                        } else {
                            projectionLauncher.launch(intent)
                        }
                    } else {
                        recordAudioLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    }
                } else {
                    MusicHapticsManager.stop(ctx)
                }
            }

            // v1.19.68：设备无振动器时**单独一行醒目提示**。
            // 此前只有 deviceCapability 一行技术描述，用户看不出
            // 「分析在跑但永远不会震」——这正是任务书要求的
            // 「区分分析有效 与 触感输出正常」。
            if (!status.outputAvailable && status.captureState == CaptureState.CAPTURING) {
                SettingDivider()
                SettingRow(
                    label = tr(
                        "此设备无法产生触感",
                        "This device cannot produce haptics",
                        "此裝置無法產生觸感",
                    ),
                    subtitle = tr(
                        "音频分析仍在运行，但设备没有可用的振动器，因此不会有任何振动。",
                        "Audio analysis is running, but this device has no usable vibrator, so nothing will vibrate.",
                        "音訊分析仍在執行，但此裝置沒有可用的振動器，因此不會有任何振動。",
                    ),
                )
            }

            // 设备能力（技术描述）
            if (status.deviceCapability.isNotEmpty()) {
                SettingDivider()
                SettingRow(
                    label = tr("设备能力", "Device capability", "裝置能力"),
                    subtitle = status.deviceCapability,
                )
            }
        }

        // ---------------- 强度与灵敏度 ----------------
        GroupHeader(tr("手感", "Feel", "手感"))
        SettingCard {
            OptionGroup(
                options = listOf(
                    tr("轻柔", "Light", "輕柔") to "0",
                    tr("适中", "Medium", "適中") to "1",
                    tr("强烈", "Strong", "強烈") to "2",
                ),
                selected = s.hapticsIntensity.toString(),
                onSelect = { v ->
                    SettingsStore.update { it.copy(hapticsIntensity = v.toIntOrNull() ?: 1) }
                },
            )
            SettingDivider()
            SliderRow(
                label = tr("灵敏度", "Sensitivity", "靈敏度"),
                valueLabel = "${s.hapticsSensitivity}",
                value = s.hapticsSensitivity.toFloat(),
                valueRange = 0f..100f,
                steps = 19,
                subtitle = tr(
                    "越高越容易触发；只影响触发门槛，不改变振动幅度。",
                    "Higher triggers more easily; affects the threshold only, not amplitude.",
                    "越高越容易觸發；只影響觸發門檻，不改變振動幅度。",
                ),
                editableValue = s.hapticsSensitivity.toFloat(),
                valueUnit = "",
                editableRange = 0f..100f,
            ) { v ->
                SettingsStore.update { it.copy(hapticsSensitivity = v.toInt().coerceIn(0, 100)) }
            }
        }

        // ---------------- 分析说明 ----------------
        GroupHeader(tr("音乐分析", "Music analysis", "音樂分析"))
        SettingCard {
            SettingRow(
                label = tr("分析范围", "What is analyzed", "分析範圍"),
                subtitle = tr(
                    "分析系统允许捕获的播放音频（多应用混音），不做人声/鼓/贝斯分轨——这是 Android 的平台限制，不是实现取舍。",
                    "Analyzes capture-permitted playback audio (a mix of apps). No vocal/drum/bass separation — that is an Android platform limit, not an implementation choice.",
                    "分析系統允許擷取的播放音訊（多應用混音），不做人聲／鼓／貝斯分軌——這是 Android 的平台限制，不是實作取捨。",
                ),
            )
        }
        HintText(
            tr(
                "若当前播放器禁止被捕获，将拿不到音频；此时可按下方设置回退到歌词辅助。",
                "If the current player disallows capture, no audio is available; you can fall back to lyric assist below.",
                "若目前播放器禁止被擷取，將拿不到音訊；此時可依下方設定回退到歌詞輔助。",
            ),
        )

        // ---------------- 歌词辅助回退 ----------------
        GroupHeader(tr("歌词辅助回退", "Lyric assist fallback", "歌詞輔助回退"))
        SettingCard {
            SwitchRow(
                label = tr("允许回退到歌词触感", "Allow lyric-based haptics", "允許回退到歌詞觸感"),
                subtitle = tr(
                    "捕获不可用时，按逐字歌词时间轴产生轻微触感。这不是音乐分析，只是降级方案。",
                    "When capture is unavailable, produce light haptics from the word-level lyric timeline. This is not music analysis — it is a fallback.",
                    "擷取不可用時，依逐字歌詞時間軸產生輕微觸感。這不是音樂分析，只是降級方案。",
                ),
                checked = s.hapticsLyricFallback,
            ) { v -> SettingsStore.update { it.copy(hapticsLyricFallback = v) } }
        }

        // ---------------- 后台运行状态 ----------------
        GroupHeader(tr("后台运行状态", "Background status", "背景執行狀態"))
        SettingCard {
            SettingRow(
                label = captureStateLabel(status.captureState),
                subtitle = status.captureDetail ?: captureStateHint(status.captureState),
            )
            if (status.usingLyricFallback) {
                SettingDivider()
                SettingRow(
                    label = tr("当前使用歌词辅助", "Using lyric assist", "目前使用歌詞輔助"),
                    subtitle = tr(
                        "完整音乐分析不可用，已降级为歌词触感。",
                        "Full music analysis unavailable; degraded to lyric haptics.",
                        "完整音樂分析不可用，已降級為歌詞觸感。",
                    ),
                )
            }
        }

        // ---------------- 省电 ----------------
        GroupHeader(tr("省电", "Power", "省電"))
        SettingCard {
            SwitchRow(
                label = tr("省电模式", "Power saving", "省電模式"),
                subtitle = tr(
                    "降低分析频率与触感密度，暂停时停止读取音频。",
                    "Reduces analysis rate and haptic density; stops reading audio while paused.",
                    "降低分析頻率與觸感密度，暫停時停止讀取音訊。",
                ),
                checked = s.hapticsPowerSaving,
            ) { v -> SettingsStore.update { it.copy(hapticsPowerSaving = v) } }
        }

        // ---------------- 测试与诊断 ----------------
        GroupHeader(tr("测试与诊断", "Test & diagnostics", "測試與診斷"))
        SettingCard {
            SecondaryButton(tr("测试振动", "Test vibration", "測試振動")) {
                // v1.19.64：把结果直接告诉用户。之前静默执行，
                // 按了没反应也不知道是设备没振动器还是系统关了振动。
                val r = MusicHapticsManager.testHaptic(ctx)
                val msg = if (r.contains("no vibrator")) {
                    tr("此设备没有可用的振动器", "No vibrator available", "此裝置沒有可用的振動器")
                } else if (r.contains("failed")) {
                    tr("振动调用失败：$r", "Vibration call failed: $r", "振動呼叫失敗：$r")
                } else {
                    tr("已振动（$r）；若无感觉请检查系统“触感反馈”开关",
                        "Vibrated ($r); if you feel nothing, check the system haptics setting",
                        "已振動（$r）；若無感覺請檢查系統「觸感回饋」開關")
                }
                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
            }
            SettingDivider()
            SettingRow(
                label = tr(
                    "注：测试按钮只验证振动输出，不代表音乐分析已可用。",
                    "Note: this only verifies vibration output, not that music analysis works.",
                    "註：測試按鈕只驗證振動輸出，不代表音樂分析已可用。",
                ),
            )
            SettingDivider()
            // 诊断信息默认折叠：普通用户不需要看十几个技术参数。
            SettingRow(
                label = tr("诊断信息", "Diagnostics", "診斷資訊"),
                subtitle = if (showDiagnostics) {
                    tr("点击收起", "Tap to collapse", "點擊收合")
                } else {
                    tr("点击展开", "Tap to expand", "點擊展開")
                },
                modifier = Modifier.clickable { showDiagnostics = !showDiagnostics },
            )
            if (showDiagnostics) {
                SettingDivider()
                DiagnosticRows(status)
            }
        }
    }
}

/** 诊断参数列表（只在展开时渲染）。 */
@Composable
private fun DiagnosticRows(status: org.eu.dinghongyu.autolyrics.music.haptics.MusicHapticsState) {
    val rows = buildList {
        add(tr("采样率", "Sample rate", "取樣率") to
            if (status.sampleRate > 0) "${status.sampleRate} Hz" else "—")
        add(tr("分析帧率", "Analysis rate", "分析幀率") to
            if (status.analysisHz > 0f) "%.1f Hz".format(status.analysisHz) else "—")
        add(tr("单帧耗时", "Cost per frame", "單幀耗時") to "${status.analysisCostMs} ms")
        // v1.19.65：区分「还没攒够样本」与「有数据但不够可信」。
        // 前者显示「正在估计」，后者显示置信度让用户知道为什么没节拍感。
        add(tr("BPM", "BPM", "BPM") to
            (status.bpm?.let { "%.0f".format(it) }
                ?: if (status.bpmConfidence > 0f) {
                    tr("低置信度（%.0f%%）", "low confidence (%.0f%%)", "低信心度（%.0f%%）")
                        .format(status.bpmConfidence * 100)
                } else {
                    tr("正在估计…", "estimating…", "正在估計…")
                }))
        add(tr("BPM 置信度", "BPM confidence", "BPM 信心度") to "%.2f".format(status.bpmConfidence))
        add(tr("低频能量", "Bass energy", "低頻能量") to "%.2f".format(status.bassEnergy))
        add(tr("整体能量", "Overall energy", "整體能量") to "%.2f".format(status.rmsEnergy))
        add(tr("输出模式", "Output mode", "輸出模式") to
            status.outputMode.ifEmpty { "—" })
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(
                    text = k,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = v,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** 捕获状态的短标签。 */
@Composable
private fun captureStateLabel(state: CaptureState): String = when (state) {
    CaptureState.DISABLED -> tr("未启用", "Disabled", "未啟用")
    CaptureState.WAITING_PERMISSION -> tr("等待授权", "Waiting for permission", "等待授權")
    CaptureState.STARTING -> tr("正在启动", "Starting", "正在啟動")
    CaptureState.CAPTURING -> tr("正在捕获音频", "Capturing audio", "正在擷取音訊")
    CaptureState.NO_AUDIO_DATA -> tr("未收到音频数据", "No audio data", "未收到音訊資料")
    CaptureState.CAPTURE_NOT_ALLOWED -> tr("播放器不允许捕获", "Player disallows capture", "播放器不允許擷取")
    CaptureState.PROJECTION_REVOKED -> tr("授权已失效", "Permission revoked", "授權已失效")
    CaptureState.ERROR -> tr("初始化失败", "Initialization failed", "初始化失敗")
    // v1.19.68：运行中分析失败与初始化失败分开显示。
    CaptureState.ANALYSIS_FAILED -> tr("分析失败", "Analysis failed", "分析失敗")
    CaptureState.STOPPING -> tr("已停止", "Stopped", "已停止")
}

/** 状态的一句话说明（无 detail 时显示）。 */
@Composable
private fun captureStateHint(state: CaptureState): String = when (state) {
    CaptureState.DISABLED -> tr(
        "打开上方开关后开始。",
        "Turn on the switch above to start.",
        "開啟上方開關後開始。",
    )
    CaptureState.WAITING_PERMISSION -> tr(
        "需要授予屏幕录制权限才能读取播放音频。",
        "Screen-capture permission is required to read playback audio.",
        "需要授予螢幕錄製權限才能讀取播放音訊。",
    )
    CaptureState.CAPTURING -> tr(
        "正在实时分析音频。",
        "Analyzing audio in real time.",
        "正在即時分析音訊。",
    )
    CaptureState.NO_AUDIO_DATA -> tr(
        "授权正常但捕获到的是静音，通常是播放器禁止被捕获。",
        "Permission is fine but captured audio is silent — usually the player disallows capture.",
        "授權正常但擷取到的是靜音，通常是播放器禁止被擷取。",
    )
    CaptureState.CAPTURE_NOT_ALLOWED -> tr(
        "该播放器禁止被捕获，可尝试其他播放器或启用歌词辅助。",
        "This player disallows capture; try another player or enable lyric assist.",
        "該播放器禁止被擷取，可嘗試其他播放器或啟用歌詞輔助。",
    )
    CaptureState.PROJECTION_REVOKED -> tr(
        "授权已被系统或用户撤销，需要重新授权。",
        "Permission was revoked; re-authorize to continue.",
        "授權已被系統或使用者撤銷，需要重新授權。",
    )
    CaptureState.ERROR -> tr(
        "初始化捕获会话失败，可尝试关闭后重新开启。",
        "Failed to initialize the capture session; try turning it off and on again.",
        "初始化擷取工作階段失敗，可嘗試關閉後重新開啟。",
    )
    CaptureState.ANALYSIS_FAILED -> tr(
        "音频分析出错，通常会自动重试；持续出现请尝试重新开启。",
        "Audio analysis failed. It usually retries automatically; if it persists, try restarting.",
        "音訊分析出錯，通常會自動重試；持續出現請嘗試重新開啟。",
    )
    CaptureState.STARTING -> tr("正在创建音频会话…", "Creating audio session…", "正在建立音訊工作階段…")
    CaptureState.STOPPING -> tr("正在释放资源…", "Releasing resources…", "正在釋放資源…")
}

/**
 * 实验室状态说明卡（v1.19.67）。
 *
 * ## 为什么单独做一个醒目的卡片
 *
 * 这个页面里的功能有几个明确的现状：
 *  - 依赖 `AudioPlaybackCapture`，**播放器可以选择不让抓**（Spotify 就是）；
 *  - 拿到的是混音不是分轨，节拍识别在某些曲风上不稳；
 *  - 参数（阈值、强度映射）仍在按真机反馈调整。
 *
 * 这些都写在卡片里，而不是让用户自己撞出来。规格亦要求
 * 「不能把所有失败都显示成播放器不支持」，所以这里把已知限制列清楚。
 */
@Composable
private fun LabNoticeCard() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                text = tr("实验性功能", "Experimental", "實驗性功能"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = tr(
                "本页功能仍在测试与改进中，行为可能随版本调整，也可能在某些设备或播放器上不可用。请把它当作尝鲜而不是成品。",
                "These features are still being tested and refined. Behaviour may change between versions and may not work on every device or player. Treat them as a preview, not a finished product.",
                "本頁功能仍在測試與改進中，行為可能隨版本調整，也可能在某些裝置或播放器上不可用。請把它當作搶先體驗而不是成品。",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = tr(
                "已知限制：① 部分播放器禁止被捕获音频（如 Spotify），此时只能回退到歌词辅助，而歌词辅助不是音乐分析；② 捕获到的是混合音频，无法分离人声与乐器；③ 节奏识别在口播、古典等弱鼓点内容上可能不稳定。",
                "Known limits: (1) some players disallow audio capture (Spotify among them); the app then falls back to lyric assist, which is not music analysis; (2) captured audio is a mix — vocals and instruments cannot be separated; (3) tempo detection may be unstable on speech, classical, or other drum-light content.",
                "已知限制：① 部分播放器禁止被擷取音訊（如 Spotify），此時只能回退到歌詞輔助，而歌詞輔助不是音樂分析；② 擷取到的是混合音訊，無法分離人聲與樂器；③ 節奏辨識在口播、古典等弱鼓點內容上可能不穩定。",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
        )
    }
}
