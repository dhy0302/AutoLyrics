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

package org.eu.dinghongyu.autolyrics.ui.components

import org.eu.dinghongyu.autolyrics.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.eu.dinghongyu.autolyrics.R
import org.eu.dinghongyu.autolyrics.data.TransportCapabilities
import org.eu.dinghongyu.autolyrics.media.PlaybackMonitor

/**
 * 歌词页底部的播放器控制条：进度条 + 上一首/播放暂停/下一首。
 *
 * 进度条有个关键细节：拖动期间必须屏蔽外部（200ms轮询）推来的位置，
 * 否则手指会被"打回去"。所以拖动中用 [dragValue] 自持，松手才真正 seek。
 *
 * ## v1.13.10：订阅下沉（性能）
 *
 * 原来 `positionMs` / `durationMs` 是由 [org.eu.dinghongyu.autolyrics.ui.screen.HomeScreen]
 * 订阅后当参数传进来的。位置每 100~200ms 变一次（省电档 200ms / 标准 100ms /
 * 精准 50ms），意味着**整个 HomeScreen 每秒重组 5~20 次** ——
 * 而 HomeScreen 里有流体渐变背景、专辑封面卡、逐字歌词列表。
 *
 * 可实际上这两个值**只有本组件消费**（grep 确认：HomeScreen 里仅 462/463 两行
 * 用到，且都只是转发给这里）。所以订阅放在本组件内部，
 * 重组范围就从「整页」缩到「进度条」这一个子树。
 *
* 这与HomeScreen 里 v1.12.1 对 `lyricPosition` 做的 lambda 化是同一类优化的
     * 延伸：**高频状态不进重组树，只在真正的消费点订阅。**
     *
     * 两者可以共存而互不干扰：父组件重组时本组件也会重组，但**只有父组件
     * 自己的状态变化时**才如此；位置变化只触发本组件，不牵连整页。
     */
@Composable
fun PlayerBar(
    isPlaying: Boolean,
    capabilities: TransportCapabilities,
    accent: Color,
    /**
     * v1.19.32：时间与控制按钮的基色。
     *
     * 原先固定白色，但歌词页有浅色主题（白底深字），白字压亮底会看不清。
     * 由调用方按主题给：深色主题白、浅色主题深灰。
     */
    onTextColor: Color = Color.White,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 刻意订阅在这里而非上层。注意 `by collectAsState` 需要 getValue import，
    // 该文件已因 `remember { mutableStateOf }` 引入。
    val positionMs by PlaybackMonitor.positionMs.collectAsState()
    val durationMs by PlaybackMonitor.durationMs.collectAsState()

    val max = durationMs.coerceAtLeast(1L).toFloat()

    /**
     * v1.8.2 性能：**非拖动时把进度量化到整秒**。
     *
     * 原来直接用 `positionMs`（每 100ms 变一次），Slider 也就每 100ms 重建一次
     * —— 而进度条上显示的时间本来就是 `formatClock`（精度到秒），
     * 每秒移动 10 次里有 9 次渲染结果完全相同。
     *
     * 量化到 1s 后，Slider 稳定在每秒只重建一次，观感无差别（人类看不出
     * 0.1 秒的进度差异），但把这一处的重组频率降到了原来的 1/10。
     *
     * 拖动中不受影响：此时用 [dragValue]，本来就是交互驱动的。
     */
    // 拖动中的取值由下面的 dragging/dragValue 提供，这里只算"非拖动态"的量化进度。
    val shown = (positionMs / 1000L * 1000L).toFloat().coerceIn(0f, max)

    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }

    // 拖动中显示拖动值，否则显示量化到整秒的播放位置。
    val shownNow = if (dragging) dragValue else shown

    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatClock(shownNow.toLong()),
                fontSize = 11.sp,
                color = onTextColor.copy(alpha = 0.75f),
                modifier = Modifier.width(44.dp),
            )
            Slider(
                value = shownNow,
                onValueChange = { v ->
                    dragging = true
                    dragValue = v
                },
                onValueChangeFinished = {
                    if (!dragging) return@Slider
                    dragging = false
                    onSeek(dragValue.toLong())
                },
                valueRange = 0f..max,
                enabled = capabilities.canSeek,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = onTextColor.copy(alpha = 0.25f),
                ),
            )
            Text(
                text = formatClock((max).toLong()),
                fontSize = 11.sp,
                color = onTextColor.copy(alpha = 0.75f),
                modifier = Modifier.width(44.dp),
            )
        }

        if (!capabilities.canSeek) {
            Text(
                text = tr("该播放器不支持拖动进度", "This player does not support seeking", "此播放器不支援拖曳進度"),
                fontSize = 11.sp,
                color = onTextColor.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }

        Spacer(Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ControlButton(
                icon = R.drawable.ic_skip_previous,
                desc = tr("上一首", "Previous track", "上一首"),
                enabled = capabilities.canSkipPrev,
                tint = onTextColor,
                onClick = onPrevious,
            )
            ControlButton(
                icon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                desc = if (isPlaying) tr("暂停", "Pause", "暫停") else tr("播放", "Play", "播放"),
                enabled = capabilities.canPlayPause,
                onClick = onPlayPause,
                size = 40.dp,
                tint = accent,
            )
            ControlButton(
                icon = R.drawable.ic_skip_next,
                desc = tr("下一首", "Next track", "下一首"),
                enabled = capabilities.canSkipNext,
                tint = onTextColor,
                onClick = onNext,
            )
        }
    }
}

@Composable
private fun ControlButton(
    icon: Int,
    desc: String,
    enabled: Boolean,
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp = 32.dp,
    tint: Color,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            painter = painterResource(icon),
            contentDescription = desc,
            tint = if (enabled) tint else tint.copy(alpha = 0.3f),
            modifier = Modifier.size(size),
        )
    }
}

/** mm:ss */
fun formatClock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val m = total / 60
    val s = total % 60
    return "%d:%02d".format(m, s)
}
