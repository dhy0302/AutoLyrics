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

package org.eu.dinghongyu.autolyrics.ui.screen

import org.eu.dinghongyu.autolyrics.i18n.tr
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.lyric.LyricEngine
import org.eu.dinghongyu.autolyrics.lyric.LyricRepository
import org.eu.dinghongyu.autolyrics.media.PlaybackMonitor
import org.eu.dinghongyu.autolyrics.util.LyricPerfTrace
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import kotlinx.coroutines.launch

/**
 * 「歌词源」页：手动搜索排查。
 *
 * 当自动取词失败时，用它逐源看两件事：
 *  1. 能不能搜到候选（国内接口是否有地域/风控问题）
 *  2. 候选得分够不够（低于 0.70 连候选池都进不去，会被直接跳过）
 *
 * v1.13.8：自动取词改为多轮递降阈值（见 LyricRepository.scoreLadder，
 * 当前 1.00 / 0.97 / 0.95 / 0.90 / 0.85 / 0.80 / 0.75 / 0.70），
 * 每轮都从第一个源重新扫一遍。所以「候选得分」这一列的意义变了：
 * 它决定了这个候选能在第几轮被试到，而不是像从前那样「够 0.55 就用」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DebugScreen(modifier: Modifier = Modifier) {
    val state by LyricEngine.state.collectAsState()
    val track by PlaybackMonitor.track.collectAsState()
    val scope = rememberCoroutineScope()
    val override by SettingsStore.settings.collectAsState()

    var title by remember { mutableStateOf(track?.title ?: "") }
    var artist by remember { mutableStateOf(track?.artist ?: "") }
    var durationSec by remember { mutableStateOf(((track?.durationMs ?: 0L) / 1000).toString()) }
    var sourceId by remember { mutableStateOf(LyricRepository.allSources.first().id) }
    var loading by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<LyricRepository.DebugSearchHit>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    // 播放中的歌变化时，把查询框同步成当前曲目，省去手输
    var lastKey by remember { mutableStateOf("") }
    val key = track?.key().orEmpty()
    if (key.isNotEmpty() && key != lastKey) {
        lastKey = key
        title = track?.title.orEmpty()
        artist = track?.artist.orEmpty()
        durationSec = ((track?.durationMs ?: 0L) / 1000).toString()
    }

    // ⚠️ v1.20.3：**外层必须可滚动**。
    //
    // 修复前这里没有 verticalScroll —— 诊断卡片展开后内容高度超过屏幕，
    // 底部的「复制快照」按钮被推到可视区之外，用户看不到也点不到
    //（真机截图确认：屏幕上根本没有复制键）。
    //
    // 里面那个 LazyColumn(weight(1f)) 是候选列表，它自带滚动；
    // 两者嵌套时 LazyColumn 仍按权重占位，外层滚动负责卡片部分。
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
// v1.18.10：这里原先有两块诊断 UI ——
        //   HealthPanel()后台链路健康（心跳 / 看门狗 / 会话抓取）
        //   TraceExportRow() 探针日志（行数 / 刷新 / 清空 / 导出）
        // 两者都是 v1.18.4~v1.18.6 为排查「通知栏歌词后台停住」临时加的，
        // 那个功能已按用户要求在 v1.18.7 删除，诊断界面随之失去意义，
        // 且用户明确要求正式版里不要出现探针日志。⇒ 连同 Trace.kt 一起删除。
        //
        // ⚠️ **心跳变量与看门狗逻辑本身保留**（LyricEngine / PlaybackMonitor /
        // LyricsForegroundService 里的 indexHeartbeatAt、restartCount、
        // tickerRunning 等）：它们是自愈机制的一部分，
        // 删掉展示 ≠ 删掉自愈。展示没了，机制照旧运行。
        Spacer(Modifier.height(12.dp))

        // v1.20.1（第十一轮第二阶段）：逐字时间轴诊断。
        //
        // 放在搜索区**之前** —— 用户进这个页面的目的现在有两类：
        // 查"为什么搜不到歌词"（搜索区）与查"为什么逐字对不上"（本区）。
        // 诊断需要边播放边看，放在首屏更符合实际用法。
        KaraokeTimelineDiagnosticsCard()

        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text(tr("歌名", "Title", "歌名")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = artist,
            onValueChange = { artist = it },
            label = { Text(tr("歌手", "Artist", "歌手")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = durationSec,
            onValueChange = { durationSec = it },
            label = { Text(tr("时长（秒，用于匹配校验）", "Duration (seconds, used for match scoring)", "時長（秒，用於匹配校驗）")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))

        // 必须换行排：五个源连同「Lrclib（海外兜底）」这类长名字，
        // 塞在单个 Row 里会横向溢出、后半截直接被裁掉（用户看到的
        // 「只显示三四个」就是这个）。用户要求默认顺序改为
        // QQ → 网易云 → 酷狗 → 酷我 → Lrclib，见 SettingsStore.DEFAULT_ORDER。
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LyricRepository.allSources.forEach { source ->
                AssistChip(
                    onClick = { sourceId = source.id },
                    label = { Text(source.displayName, fontSize = 11.sp) },
                    colors = chipColors(selected = sourceId == source.id),
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        // 当前曲目已锁定的歌词来源
        val trackKey = track?.key().orEmpty()
        val ovSource = override.sourceOverride[trackKey]
        if (trackKey.isNotBlank() && ovSource != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            ) {
                Text(
                    tr("已锁定来源：${LyricRepository.sourceName(ovSource)}", "Pinned source: ${LyricRepository.sourceName(ovSource)}", "已鎖定來源：${LyricRepository.sourceName(ovSource)}"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                MiniAction(tr("清除", "Clear", "清除")) {
                    // ⭐⭐ v1.19.208：**必须直接 refresh**，不能只靠自动链路。
                    //
                    // ## 用户实测（v1.19.207）
                    //
                    // 「清除来源」后返回歌词页，歌词**没有**回到自动匹配的结果，
                    // 必须再点一次右上角重取才生效。而同页的「用此候选」
                    // 却能自动生效。
                    //
                    // ## 两条路径的差别就是这一行
                    //
                    // 「用此候选」末尾有 `LyricEngine.refresh(force = true)` 兜底，
                    // 清除这里没有 —— 当时我以为"`sourceOverride` 从有变无，
                    // `Config` 必然变化，自动链路一定会触发"，所以让它独自承担。
                    //
                    // 那个推理只对了一半：自动链路**确实**会触发，但它带着
                    // 一次性强制意图，而那个意图有 **3 秒 TTL**。
                    // 用户点完清除还要在调试页停一会儿、再走回歌词页，
                    // 轻易超过 3 秒 ⇒ 意图已过期 ⇒ 自动链路退回
                    // `forceRefresh = false` ⇒ 命中旧缓存（含 `forced:` 命名空间
                    // 下的 pin 结果）⇒ 歌词看起来"没变"。
                    //
                    // 而「用此候选」因为直接调了 `refresh(force = true)`，
                    // 不依赖那个 TTL，所以能生效。
                    //
                    // ## 修法
                    //
                    // 与「用此候选」写法完全对齐：改设置 + 直接强制刷新。
                    // 意图仍然登记（让随后可能到达的自动链路也是强制，
                    // 结果一致、不会覆盖），但**不再把它当作唯一手段**。
                    LyricEngine.requestForcedReloadFor(trackKey)
                    SettingsStore.update { s ->
                        s.copy(
                            sourceOverride = s.sourceOverride - trackKey,
                            sourceOverrideCandidate = s.sourceOverrideCandidate - trackKey,
                        )
                    }
                    LyricEngine.refresh(force = true)
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (title.isNotBlank() && !loading) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                )
                .clickable(enabled = title.isNotBlank() && !loading) {
                    loading = true
                    error = null
                    scope.launch {
                        val query = TrackInfo(
                            title = title,
                            artist = artist,
                            durationMs = (durationSec.toLongOrNull() ?: 0L) * 1000,
                        )
                        results = try {
                            LyricRepository.debugSearch(query, sourceId)
                        } catch (t: Throwable) {
                            error = t.message
                            emptyList()
                        }
                        loading = false
                    }
                }
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (loading) tr("搜索中…", "Searching…", "搜尋中…") else "用「${LyricRepository.sourceName(sourceId)}」搜索",
                style = MaterialTheme.typography.labelLarge,
                color = if (title.isNotBlank() && !loading) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
        }

        Spacer(Modifier.height(12.dp))
        Text(
            // 阈值从 LyricRepository 读，不在文案里再硬编码一份 ——
            // 否则将来调整档位，逻辑改了而这里还写着旧数字，会误导排查。
            text = tr("候选与匹配得分", "Candidates and match scores", "候選與匹配分數") +
                "（≥${LyricRepository.minAcceptScore} 进入候选池，" +
                "按 ${LyricRepository.scoreLadder.size} 轮阈值逐档放宽）",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )

        // ⚠️ 外层已是 verticalScroll，这里**不能用 weight(1f)**
        //（父容器高度无界，weight 无效）。改为固定高度上限 + 自身滚动。
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .padding(top = 6.dp)
        ) {
            itemsIndexed(results) { _, hit ->
                val candidate = hit.candidate
                CandidateCard(
                    hit = hit,
                    onUseCandidate = { applyOverride(trackKey, candidate.sourceId, candidate.id) },
                )
            }
            item {
                if (error != null) {
                    Text(tr("失败：$error", "Failed: $error", "失敗：$error"), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
                if (results.isEmpty() && !loading) {
                    Text(tr("暂无结果", "No results", "暫無結果"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                }
            }
        }

        // v1.19.43：这块占位随源数量增长（5 个源 ≈ 6 行），把上面 weight(1f)
        // 的候选列表挤得只剩一两行 —— 用户报「手动选择那里根本不方便上下滚动，
        // 看也看不见」。改为默认折叠，点标题展开；展开后限高 + 内部滚动，
        // 无论多少行都不再挤压候选区。
        var attemptsExpanded by remember { mutableStateOf(false) }

        // v1.19.69（P2-7）：取词耗时一行摘要。
        //
        // 这是**观测**不是优化：项目此前没有任何耗时数据，
        // 任务书 G 阶段要求先建基准再谈优化。数据来自 LyricPerfTrace，
        // 只记录最近一次 load 的端到端时间与命中阶段（mem/disk/net/forced）。
        //
        // v1.19.189（任务书 3.3）：`parse` 段现在**真的有数据了**。
        //
        // 改前 `recordParse()` 零调用点，这一行永远是 `parse -`——
        // 一个永远没数据字段比没有更糟：它让人以为"解析很快、不是瓶颈"，
        // 实际上根本没测过。
        //
        // 现在的语义（见 LyricPerfTrace.beginLoad 的 KDoc）：
        //  · `parse 9ms` → 这次从网络载荷现场解析花了 9ms
        //  · `parse -`   → 这次**没有现场解析**（命中缓存），不是"上次的残留"
        //
        // 所以看到 `mem` + `parse -` 是正确且有意义的状态，不是 bug。
        //
        // 放在折叠标题上方而不是里面：耗时是最常看的一行，
        // 藏进折叠区会让人每次都要多点一下。
        Text(
            text = tr("耗时：", "Timing: ", "耗時：") + LyricPerfTrace.summary(),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { attemptsExpanded = !attemptsExpanded }
                .padding(top = 4.dp, bottom = 4.dp),
        ) {
            Text(
                tr("上次自动取词过程", "Last automatic fetch", "上次自動取詞過程") + if (attemptsExpanded) "" else "（点开查看）",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (attemptsExpanded) tr("收起 ▲", "Collapse ▲", "收合 ▲") else tr("展开 ▼", "Expand ▼", "展開 ▼"),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (attemptsExpanded) {
            // v1.21.2：改用 Surface —— 它同时设定背景与 contentColor，
            // 避免"背景换了但前景色还是主题默认"导致夜间对比不足。
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp)
            ) {
                if (state.attempts.isEmpty()) {
                    // v1.21.2：显式给 color。背景是 surfaceVariant，
                    // 未指定 color 时会用主题默认前景 —— 夜间模式下与这块底色对比不足。
                    Text(
                        "—",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    state.attempts.forEach { attempt ->
                        Text(
                            text = "${if (attempt.ok) "✓" else "✗"} ${attempt.displayName}：${attempt.note}",
                            fontSize = 11.sp,
                            color = if (attempt.ok) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun CandidateCard(
    hit: LyricRepository.DebugSearchHit,
    onUseCandidate: () -> Unit,
) {
    val candidate = hit.candidate
    val score = hit.score
    // v1.13.8：门槛从 0.55 改为读 LyricRepository.minAcceptScore（0.70）——
    // 它同时是「进候选池」的底线与八轮递降的最后一档，两者必须一致。
    val good = score >= LyricRepository.minAcceptScore
    // v1.8.0：得分高亮从 primaryContainer 改成「左侧一条竖线 + 底色微亮」，
    // 不再往卡片里塞一整块彩色（M3 默认的彩色容器是「AI 味」重灾区）。
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (good) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.surfaceContainer,
            )
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (good) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.primary),
                )
                Spacer(Modifier.width(9.dp))
            }
            Text(
                "${candidate.title} — ${candidate.artist}",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (good) FontWeight.Medium else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            if (candidate.durationMs > 0) tr("时长 ${candidate.durationMs / 1000}s · id=${candidate.id}", "${candidate.durationMs / 1000}s · id=${candidate.id}", "時長 ${candidate.durationMs / 1000}s · id=${candidate.id}")
            else tr("时长未知 · id=${candidate.id}", "Duration unknown · id=${candidate.id}", "時長未知 · id=${candidate.id}"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // v1.20.5：评分拆解（与 CandidateMatcher.scoreParts 同源，显示的就是真实总分公式）
        val breakdown = if (hit.durationKnown) {
            tr(
                "拆解：歌名 %.2f×0.55 + 歌手 %.2f×0.25 + 时长 %.2f×0.20（差 %.1fs）",
                "Breakdown: title %.2f×0.55 + artist %.2f×0.25 + duration %.2f×0.20 (Δ%.1fs)",
                "拆解：歌名 %.2f×0.55 + 歌手 %.2f×0.25 + 時長 %.2f×0.20（差 %.1fs）",
            ).format(
                hit.titleSim,
                hit.artistSim,
                hit.durationSim,
                (hit.durationDiffMs ?: 0L) / 1000.0,
            )
        } else {
            tr(
                "拆解：歌名 %.2f×0.6875 + 歌手 %.2f×0.3125（时长未知，权重归一）",
                "Breakdown: title %.2f×0.6875 + artist %.2f×0.3125 (duration unknown, weights renormalized)",
                "拆解：歌名 %.2f×0.6875 + 歌手 %.2f×0.3125（時長未知，權重歸一）",
            ).format(hit.titleSim, hit.artistSim)
        }
        Text(
            breakdown,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
        )
        hit.viaAlias?.let { alias ->
            val guardState = if (hit.aliasAccepted) {
                tr("护栏通过", "guard passed", "護欄通過")
            } else {
                tr("护栏未过，按原名", "guard failed, scored by original", "護欄未過，按原名")
            }
            Text(
                tr("别名召回：$alias · $guardState", "Via alias: $alias · $guardState", "別名召回：$alias · $guardState"),
                style = MaterialTheme.typography.bodySmall,
                color = if (hit.aliasAccepted) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("得分 %.3f", "Score %.3f", "分數 %.3f").format(score),
                style = MaterialTheme.typography.bodySmall,
                color = if (good) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            // v1.19.207：**只保留「用此候选」**，「用此源」已删除。
            //
            // ## 为什么它是冗余的（用户指出）
            //
            // 候选列表本身就是「用某个源搜索」之后的结果 —— 每一张卡片的
            // `candidate.sourceId` 都等于当前搜索用的那个源。于是同一张卡片上
            // 「用此源」与「用此候选」锁定的**是同一个源**：
            //
            // ```
            // 用此源   → applyOverride(key, sourceId, null)      // 不锁候选
            // 用此候选 → applyOverride(key, sourceId, candidate.id) // 锁这个候选
            // ```
            //
            // 区别只在"要不要指定具体候选"。而用户的意图就是"我要这一条"，
            // 点「用此源」反而把它选中的这条丢掉、让源再按得分自动挑一次 ——
            // 那不是他在这个界面上想表达的意思。
            //
            // 再加上两个按钮并排、文案只差一个字，误点风险很高。
            // 所以删掉前者，只留「用此候选」。
            //
            // ## 样式
            //
            // `subtle` 去掉 ⇒ 与原来「用此源」完全一致的视觉：
            // 带 `surfaceContainerHighest` 底的圆角小框 + `primary` 色字。
            // （`subtle = true` 是透明底 + `onSurfaceVariant` 灰字，
            //  那原本是给次要动作用的；现在只剩一个动作，它才是主操作。）
            MiniAction(tr("用此候选", "Use this candidate", "使用此候選"), onClick = onUseCandidate)
        }
    }
}

/**
 * 排查页的次要动作按钮：透明底 + 细描边，比 M3 默认 Button 轻。
 *
 * [subtle] 放在 [onClick] **之前**，这样 `MiniAction(tr("清除", "Clear", "清除")) { ... }` 的尾随 lambda
 * 能正确绑到 onClick —— Kotlin 的尾随 lambda 只会绑定到最后一个形参。
 */
@Composable
private fun MiniAction(text: String, subtle: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (subtle) Color.Transparent
                else MaterialTheme.colorScheme.surfaceContainerHighest,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (subtle) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 锁定本曲的歌词来源（与候选），并让歌词页**自动**重新取词。
 *
 * ## ⭐⭐⭐ v1.19.205：为什么这里不再调 `refresh(force = true)`
 *
 * 改前是「改设置 + 调 refresh」两条并行路径。而改设置本身就会触发
 * [LyricEngine] 的自动链路（`configFlow` 含 `sourceOverride`），
 * 两条路径共用同一个 `loadJob` 槽位、互相取消 ——
 * 谁最后写谁赢，序不定，于是出现「源名变了歌词没变」
 * 和「必须再点一次重取」两种症状轮流出现。
 *
 * 现在只保留**一条**路径：改设置 → 自动链路触发 → 自动取词。
 *
 * ## 为什么这样仍会绕过缓存
 *
 * 自动链路默认走 `forceRefresh = false`，而 pin 的结果缓存在
 * `forced:<sourceId>:` 命名空间下。用户刚点「用此候选」时若命中该源的旧缓存，
 * 会看不到更新。
 *
 * 所以这里发一个**一次性强制意图**（[LyricEngine.requestForcedReloadFor]），
 * 自动链路读到它就把这一次升级为 `forceRefresh = true`。
 * 意图只作用于这一次触发，不影响之后的正常加载。
 */
private fun applyOverride(trackKey: String, sourceId: String, candidateId: String) {
    if (trackKey.isBlank()) return

    // ⚠️ 必须先读旧值：下面要判断「这次改动会不会让自动链路触发」。
    val before = SettingsStore.current()
    val sourceChanged = before.sourceOverride[trackKey] != sourceId
    val candidateChanged = before.sourceOverrideCandidate[trackKey] != candidateId

    // ⚠️ 顺序很重要：意图必须在改设置**之前**登记。
    //
    // 改设置会同步写 StateFlow，其订阅者在稍后派发时读意图。
    // 若先改设置再登记，极短时间内到达的订阅者会读不到意图，
    // 从而走缓存 —— 那正是这次要消除的症状。
    LyricEngine.requestForcedReloadFor(trackKey)
    SettingsStore.update { s ->
        s.copy(
            sourceOverride = s.sourceOverride + (trackKey to sourceId),
            // v1.19.207：`candidateId` 改为非空 —— 「用此源」删掉之后
            // 唯一的调用点恒定传入候选 id，不再有"只锁源不锁候选"的语义。
            sourceOverrideCandidate = s.sourceOverrideCandidate + (trackKey to candidateId),
        )
    }

    // ⭐ 兜底：**候选换了但源没换**时，自动链路不会触发。
    //
    // 自动链路的判据是 `Config`（含 `override` = sourceOverride）。
    // 已 pin 源 A 时再选源 A 的**另一个候选**，`sourceOverride[A]` 仍是 A
    // ⇒ `Config` 不变 ⇒ `distinctUntilChanged` 把这次改动整个吞掉
    // ⇒ 既不取词，那条一次性意图还会残留下来。
    //
    // 这种情形只有「候选变了」这一个信号，因此**必须**在这里直接发请求。
    // 源变了的情形交给自动链路（它能覆盖到），两条路不重叠。
    if (!sourceChanged && candidateChanged) {
        LyricEngine.refresh(force = true)
    }
}

@Composable
private fun chipColors(selected: Boolean) = AssistChipDefaults.assistChipColors(
    containerColor = if (selected) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.surfaceContainer,
    labelColor = if (selected) MaterialTheme.colorScheme.onPrimary
    else MaterialTheme.colorScheme.onSurfaceVariant,
)

/**
 * 逐字时间轴诊断卡片（v1.20.1，第十一轮第二阶段）。
 *
 * ## 它显示的是"真实时钟"，不是重新推算的值
 *
 * `KaraokeClock` 的值来自 `produceState` 内的增量累加，
 * 而本卡片显示的是它在**每一帧真实持有的 `value`** ——
 * 通过 [org.eu.dinghongyu.autolyrics.lyric.KaraokeDiagnostics] 上报。
 *
 * ⚠️ 绝不在本卡片里用"播放位置 + 某公式"重新算一个数冒充时钟值：
 * 那会把被测量换成测量方法本身。
 *
 * ## 数据年龄必须显示
 *
 * 时钟只在「当前行 active 且有逐字」时推进。切到没有逐字的行后，
 * 快照会停住 —— 此时把旧值当实时读会得出完全相反的结论
 *（"时钟不走了" vs "这行本来就没有逐字"）。
 * 所以卡片顶部永远显示采样年龄与是否过期。
 *
 * ## 关闭时的开销
 *
 * 开关关闭 → 时钟不 publish → 本卡片不订阅快照（`collectAsState` 仍会
 * 订阅一个恒为 null 的 StateFlow，但没有任何推送）。**零帧开销。**
 */
@Composable
private fun KaraokeTimelineDiagnosticsCard() {
    val diagEnabled by org.eu.dinghongyu.autolyrics.lyric.KaraokeDiagnostics.enabled.collectAsState()
    val snapshot by org.eu.dinghongyu.autolyrics.lyric.KaraokeDiagnostics.snapshot.collectAsState()

    // 每秒刷新一次"现在"，用于算数据年龄。
    // 只在开关开启时启动 —— 关闭时这个循环不存在。
    var nowNanos by remember { mutableLongStateOf(0L) }
    LaunchedEffect(diagEnabled) {
        if (!diagEnabled) return@LaunchedEffect
        while (true) {
            nowNanos = System.nanoTime()
            delay(500)
        }
    }

    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    var copiedLog by remember { mutableStateOf(false) }
    var savedPath by remember { mutableStateOf<String?>(null) }

    // ⚠️ v1.21.2：**必须用 Surface，不能用 background()**。
    //
    // ## 修复前的问题（用户真机截图确认）
    //
    // 原写法是 `Column(... .background(surfaceVariant.copy(alpha=0.5f)) ...)`。
    // `background()` 只画一块底色，**不改变 `LocalContentColor`** ——
    // 里面的 `Text` 未显式指定 color 时，用的是主题默认前景色（深色主题下接近白）。
    //
    // 于是：接近白的文字画在"半透明浅灰叠深色底"上 ——
    // 夜间模式下这块底色偏亮、文字也偏亮，对比度不足，几乎看不清。
    // 截图里「逐字时间轴诊断」「时钟」「行与字」三处标题都是这个问题。
    //
    // `Surface` 会同时设置**背景色与配套的 contentColor**（`contentColorFor()`），
    // 保证前后景成对。这是 Material3 的标准做法，也是这次该用它的理由。
    //
    // 半透明改为不透明：`alpha=0.5f` 会让实际底色取决于下层，
    // 在 OLED 纯黑下与普通夜间下呈现不同结果 —— 两套主题都要可靠，
    // 就不能让"最终颜色"成为下层的函数。
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
    Column(Modifier.padding(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr("逐字时间轴诊断", "Karaoke timeline diagnostics", "逐字時間軸診斷"),
                style = MaterialTheme.typography.titleSmall,
            )
            Switch(
                checked = diagEnabled,
                onCheckedChange = { org.eu.dinghongyu.autolyrics.lyric.KaraokeDiagnostics.setEnabled(it) },
            )
        }

        if (!diagEnabled) {
            Text(
                tr(
                    "开启后可在播放时观察真实时钟值、行边界与末字时间差。关闭时无任何帧开销。",
                    "Turn on to watch the real clock value, line boundaries and last-word gaps during playback. No per-frame cost while off.",
                    "開啟後可在播放時觀察真實時鐘值、行邊界與末字時間差。關閉時無任何幀開銷。",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        val s = snapshot
        if (s == null) {
            Text(
                tr(
                    "等待采样…（需正在播放且当前行有逐字）",
                    "Waiting for a sample… (needs playback with word-level lyrics)",
                    "等待採樣…（需正在播放且當前行有逐字）",
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            return@Column
        }

        val ageMs = if (nowNanos > 0L) s.ageMs(nowNanos) else -1L
        val stale = nowNanos > 0L && s.isStale(nowNanos)

        // ---- 采样状态：年龄与是否过期必须最显眼 ----
        Text(
            buildString {
                append(
                    if (stale) {
                        tr("⚠️ 数据已过期 ", "⚠️ STALE ", "⚠️ 資料已過期 ")
                    } else {
                        tr("采样 ", "Sample ", "採樣 ")
                    },
                )
                append("${ageMs}ms")
                append("  ")
                append(if (s.clockRunning) tr("时钟运行", "clock running", "時鐘運行") else tr("时钟挂起", "clock paused", "時鐘掛起"))
            },
            style = MaterialTheme.typography.labelMedium,
            color = if (stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )

        Spacer(Modifier.height(6.dp))

        // ---- 核心差值（带方向说明，不能只给裸数字）----
        DiagRow(
            label = tr("时钟 − 播放位置", "clock − position", "時鐘 − 播放位置"),
            value = "${s.clockMinusPositionMs}ms",
            note = tr("正值 = 羽化提前", "positive = wipe ahead", "正值 = 羽化提前"),
        )
        DiagRow(
            label = tr("末字结束 − 下一行起", "last word end − next line", "末字結束 − 下一行起"),
            value = if (s.nextLineTimeMs < 0) "—" else "${s.lastWordOverrunMs}ms",
            // 三态说明：诊断里最怕"看到一个数字却不知道方向"，
            // 负值（行间停顿）与正值（会被截断）是完全不同的结论。
            note = when {
                s.nextLineTimeMs < 0 -> tr("无下一行", "no next line", "無下一行")
                s.lastWordOverrunMs > 0 -> tr("正值 = 会被截断", "positive = will be cut", "正值 = 會被截斷")
                s.lastWordOverrunMs == 0L -> tr("恰好衔接", "exact", "恰好銜接")
                else -> tr("负值 = 行间停顿", "negative = gap before next line", "負值 = 行間停頓")
            },
            warn = s.lastWordOverrunMs > 0,
        )
        DiagRow(
            label = tr("末字结束 − 行声明结束", "last word end − line end", "末字結束 − 行結束"),
            value = if (s.lineDurationMs <= 0) "—" else "${s.lastWordOverLineMs}ms",
            note = if (s.lineDurationMs <= 0) {
                tr("行未声明时长", "line has no duration", "行未宣告時長")
            } else {
                tr("正值 = 字累计超出声明", "positive = words exceed header", "正值 = 字累計超出宣告")
            },
            warn = s.lastWordOverLineMs > 0,
        )

        Spacer(Modifier.height(8.dp))

        // ---- 时钟细节 ----
        Text(
            tr("时钟", "Clock", "時鐘"),
            style = MaterialTheme.typography.labelLarge,
        )
        DiagRow(tr("value（真实）", "value (real)", "value（真實）"), "${s.clockValueMs}ms")
        DiagRow(
            tr("上次跳变幅度", "last jump size", "上次跳變幅度"),
            if (s.lastResyncDeltaMs == 0L) "—" else "${s.lastResyncDeltaMs}ms",
            // 必须区分"本次"与"历史"：实测出现过 96ms 配 resyncJump=false，
            // 不说明会被读成"本次跳变了但标记说没跳"。
            note = if (s.hadResyncJump) {
                tr("本次跳变 · 正=时钟落后", "this sample · + = behind", "本次跳變 · 正=時鐘落後")
            } else {
                tr("历史值（本次未跳变）", "historical (no jump now)", "歷史值（本次未跳變）")
            },
        )
        DiagRow(tr("距上次校准帧数", "frames since resync", "距上次校準幀數"), "${s.framesSinceResync}")
        DiagRow(
            tr("异常帧 / 硬跳变", "abnormal frame / jump", "異常幀 / 硬跳變"),
            "${if (s.hadAbnormalFrame) "是" else "否"} / ${if (s.hadResyncJump) "是" else "否"}",
        )

        Spacer(Modifier.height(8.dp))

        // ---- 行与字 ----
        Text(tr("行与字", "Line and words", "行與字"), style = MaterialTheme.typography.labelLarge)
        DiagRow(
            tr("行下标 / 起始", "index / start", "行下標 / 起始"),
            "${s.lineIndex} / ${s.lineTimeMs}ms",
        )
        DiagRow(
            tr("行声明时长", "line duration", "行宣告時長"),
            if (s.lineDurationMs <= 0) {
                "—"
            } else if (s.lineDurationSuspicious()) {
                "${s.lineDurationMs}ms ⚠️"
            } else {
                "${s.lineDurationMs}ms"
            },
            note = if (s.lineDurationSuspicious()) {
                tr("上游填了可疑值（超出歌曲时长）", "suspicious value from source", "上游填了可疑值（超出歌曲時長）")
            } else {
                null
            },
            warn = s.lineDurationSuspicious(),
        )
        DiagRow(
            tr("下一行起始", "next line start", "下一行起始"),
            if (s.nextLineTimeMs < 0) "—" else "${s.nextLineTimeMs}ms",
        )
        DiagRow(
            tr("当前字", "current word", "當前字"),
            "[${s.currentWordIndex}] \"${s.currentWordText}\" " +
                "${s.currentWordStartMs}ms+${s.currentWordDurationMs}ms",
        )
        DiagRow(
            tr("当前字进度", "current progress", "當前字進度"),
            "${(s.currentWordProgress * 100).toInt()}%",
        )
        DiagRow(
            tr("末字", "last word", "末字"),
            "\"${s.lastWordText}\" ${s.lastWordStartMs}ms+${s.lastWordDurationMs}ms",
        )
        DiagRow(
            tr("末字已唱完", "last word done", "末字已唱完"),
            if (s.lastWordDone) tr("是", "yes", "是") else tr("否", "no", "否"),
        )

        // 整行字表：判断"累积误差"的唯一依据 —— 逐字起始时间摆在一起才看得出趋势。
        // 采样是静态的（字起始时间不随播放变），所以复制一次即可。
        if (s.wordsTimeline.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                tr("整行字表（文本|起始|时长）", "word table (text|start|dur)", "整行字表（文字|起始|時長）"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            s.wordsTimeline.split(";").forEach { item ->
                Text(
                    "  $item",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // ---- 播放与来源 ----
        Text(tr("播放与来源", "Playback and source", "播放與來源"), style = MaterialTheme.typography.labelLarge)
        DiagRow(tr("播放位置", "position", "播放位置"), "${s.positionMs}ms")
        // 轮询是离散的：两次写入之间位置冻结。这个数显示当前值有多旧。
        DiagRow(
            tr("位置新鲜度", "position age", "位置新鮮度"),
            if (s.positionAgeMs < 0) "—" else "${s.positionAgeMs}ms",
            note = tr(
                "越小越新；接近轮询间隔说明快更新了",
                "lower is fresher; near pollMs means about to refresh",
                "越小越新；接近輪詢間隔說明快更新了",
            ),
            warn = s.positionAgeMs > s.pollMs * 3 / 2,
        )
        DiagRow(tr("播放中", "playing", "播放中"), if (s.playing) tr("是", "是", "is") else tr("否", "no", "否"))
        DiagRow(tr("原始位置（平滑前）", "raw position", "原始位置（平滑前）"), "${s.rawPositionMs}ms")
        // ⭐ 这一行是"整体慢"的直接度量：平滑把位置拖后了多少。
        // 实测补偿量 —— 与"平滑引入的滞后"成对出现：
        // 前者是瞬时值，后者是 EMA（实际用于补偿的那个数）。
        DiagRow(
            tr("实测补偿量（EMA）", "measured compensation (EMA)", "實測補償量（EMA）"),
            "${s.measuredSmoothLagMs}ms",
            note = tr(
                "每首歌每次播放重测，非固定值",
                "re-measured per track and per play",
                "每首歌每次播放重測，非固定值",
            ),
        )
        DiagRow(
            tr("修正开关 A/B", "fix toggles A/B", "修正開關 A/B"),
            "${if (s.lagFixNoSmoothing) "A✓" else "A✗"} / ${if (s.lagFixCompensate) "B✓" else "B✗"}",
            note = tr("A=关平滑  B=补偿", "A=no smoothing  B=compensate", "A=關平滑  B=補償"),
        )
        DiagRow(
            tr("平滑引入的滞后", "smoothing lag", "平滑引入的落後"),
            "${s.smoothingLagMs}ms",
            note = tr(
                "正值 = 平滑把位置拖后了",
                "positive = smoothing pushed position back",
                "正值 = 平滑把位置拖後了",
            ),
            warn = s.smoothingLagMs > 40,
        )
        DiagRow(
            tr("精度模式", "precision mode", "精度模式"),
            "${s.precisionMode} / ${s.pollMs}ms",
            note = if (s.smoothing) {
                tr(
                    "⚠️ 平滑开启 → 可能比「标准」更慢",
                    "⚠️ smoothing on → may lag more than Standard",
                    "⚠️ 平滑開啟 → 可能比「標準」更慢",
                )
            } else {
                tr("无平滑", "no smoothing", "無平滑")
            },
            warn = s.smoothing,
        )
        DiagRow(tr("歌词源", "source", "歌詞源"), s.sourceId.ifBlank { "—" })
        DiagRow(tr("原始格式", "raw format", "原始格式"), s.formatName)

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniAction(
                text = if (copied) {
                    tr("已复制", "Copied", "已複製")
                } else {
                    tr("复制快照", "Copy snapshot", "複製快照")
                },
            ) {
                val text = buildDiagnosticsText(s, ageMs, stale)
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("karaoke-diag", text))
                copied = true
            }
        }

        // ================================================================
        // 整首歌记录（v1.20.6）
        // ================================================================
        //
        // 为什么需要它：末字被截断只发生在一瞬间，用户不可能刚好点到
        // 上面的"复制快照"。所以改成**边播边记**，事后一次性导出。
        //
        // 一行只记一条（约 2~5 秒一次），加上低频的异常事件 ——
        // 4 分钟的歌大约 60~100 条，整份可以直接粘贴。
        Spacer(Modifier.height(14.dp))
        Text(
            tr("整首歌记录", "Whole-track log", "整首歌記錄"),
            style = MaterialTheme.typography.labelLarge,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            tr(
                "边播放边记录每一行的结算结果（含末字超出量）与异常事件。播完再复制，不用守着一瞬间。",
                "Records every line's outcome (including last-word overrun) plus abnormal events while playing. Copy afterwards — no need to catch the moment.",
                "邊播放邊記錄每一行的結算結果（含末字超出量）與異常事件。播完再複製，不用守著一瞬間。",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))

        val recOn by org.eu.dinghongyu.autolyrics.lyric.KaraokeTimelineRecorder.recording.collectAsState()
        val recCount by org.eu.dinghongyu.autolyrics.lyric.KaraokeTimelineRecorder.count.collectAsState()

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr("记录中（$recCount 条）", "Recording ($recCount)", "記錄中（$recCount 條）"),
                style = MaterialTheme.typography.bodySmall,
            )
            Switch(
                checked = recOn,
                onCheckedChange = { org.eu.dinghongyu.autolyrics.lyric.KaraokeTimelineRecorder.setRecording(it) },
            )
        }

        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniAction(
                text = if (copiedLog) {
                    tr("已复制", "Copied", "已複製")
                } else {
                    tr("复制全部记录", "Copy full log", "複製全部記錄")
                },
            ) {
                val text = org.eu.dinghongyu.autolyrics.lyric.KaraokeTimelineRecorder.export()
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("karaoke-log", text))
                copiedLog = true
            }
            MiniAction(tr("清空记录", "Clear log", "清空記錄"), subtle = true) {
                org.eu.dinghongyu.autolyrics.lyric.KaraokeTimelineRecorder.clear()
            }
            // 长日志复制容易丢字符，也能直接存成文件发出来。
            // 用 app 的外部私有目录 —— 不需要存储权限，
            // 路径会显示出来（有些文件管理器能直达）。
            MiniAction(tr("保存为文件", "Save to file", "儲存為檔案"), subtle = true) {
                val text = org.eu.dinghongyu.autolyrics.lyric.KaraokeTimelineRecorder.export()
                val dir = java.io.File(context.getExternalFilesDir(null), "karaoke-logs")
                dir.mkdirs()
                val name = "karaoke-" + java.text.SimpleDateFormat(
                    "yyyyMMdd-HHmmss", java.util.Locale.US,
                ).format(java.util.Date()) + ".txt"
                val f = java.io.File(dir, name)
                savedPath = if (runCatching { f.writeText(text) }.isSuccess) {
                    f.absolutePath
                } else {
                    null
                }
            }
        }
        if (savedPath != null) {
            Text(
                tr("已保存：", "Saved: ", "已儲存：") + savedPath,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            org.eu.dinghongyu.autolyrics.lyric.KaraokeTimelineRecorder.summary(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    }
}

/** 诊断行：左标签、右值、可选说明。 */
@Composable
private fun DiagRow(
    label: String,
    value: String,
    note: String? = null,
    warn: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Column(horizontalAlignment = Alignment.End) {
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 生成可粘贴的诊断文本。
 *
 * 每行都带**方向说明** —— 一个孤立的 "+93ms" 无法判断是超前还是滞后，
 * 那种数据拿给别人看只会造成误读。
 */
private fun buildDiagnosticsText(
    s: org.eu.dinghongyu.autolyrics.lyric.KaraokeSnapshot,
    ageMs: Long,
    stale: Boolean,
): String = buildString {
    appendLine("=== AutoLyrics karaoke timeline diagnostics ===")
    appendLine("sampledAge=${ageMs}ms stale=$stale")
    appendLine("source=${s.sourceId} format=${s.formatName}")
    appendLine("--- clock ---")
    appendLine("clockValue=${s.clockValueMs}ms running=${s.clockRunning}")
    appendLine("position=${s.positionMs}ms")
    appendLine("precisionMode=${s.precisionMode} pollMs=${s.pollMs} smoothing=${s.smoothing}")
    appendLine("rawPosition=${s.rawPositionMs}ms smoothingLag=${s.smoothingLagMs}ms (positive = smoothing lag)")
    appendLine("positionAge=${s.positionAgeMs}ms (lower is fresher)")
    appendLine("lineDurationSuspicious=${s.lineDurationSuspicious()}")
    appendLine("measuredSmoothLagEma=${s.measuredSmoothLagMs}ms (re-measured per track)")
    appendLine("lagFixNoSmoothing=${s.lagFixNoSmoothing} lagFixCompensate=${s.lagFixCompensate}")
    appendLine("clock-position=${s.clockMinusPositionMs}ms (positive = wipe ahead)")
    appendLine("lastResyncDelta=${s.lastResyncDeltaMs}ms (positive = clock behind)")
    appendLine("framesSinceResync=${s.framesSinceResync}")
    appendLine("abnormalFrame=${s.hadAbnormalFrame} resyncJump=${s.hadResyncJump}")
    appendLine("--- line ---")
    appendLine("lineIndex=${s.lineIndex} lineStart=${s.lineTimeMs}ms lineDur=${s.lineDurationMs}ms")
    appendLine("nextLineStart=${s.nextLineTimeMs}ms")
    appendLine("lastWordEnd=${s.lastWordEndMs}ms")
    appendLine("lastWordEnd-nextLine=${s.lastWordOverrunMs}ms (positive = will be cut)")
    appendLine("lastWordEnd-lineEnd=${s.lastWordOverLineMs}ms (positive = words exceed header)")
    appendLine("--- words ---")
    if (s.wordsTimeline.isNotBlank()) {
        appendLine("timeline(text|start|dur):")
        s.wordsTimeline.split(";").forEach { appendLine("  $it") }
    }
    appendLine("curWord=[${s.currentWordIndex}]'${s.currentWordText}' ${s.currentWordStartMs}+${s.currentWordDurationMs}ms")
    appendLine("curProgress=${(s.currentWordProgress * 100).toInt()}%")
    appendLine("lastWord='${s.lastWordText}' ${s.lastWordStartMs}+${s.lastWordDurationMs}ms done=${s.lastWordDone}")
    append("=== end ===")
}
