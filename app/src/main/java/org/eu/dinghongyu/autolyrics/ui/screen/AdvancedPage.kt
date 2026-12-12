/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.i18n.tr
import org.eu.dinghongyu.autolyrics.util.CapacityChangeTracker
import org.eu.dinghongyu.autolyrics.lyric.LyricCacheStats
import org.eu.dinghongyu.autolyrics.lyric.LyricRepository
import org.eu.dinghongyu.autolyrics.util.CachePolicy
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * 「高级」页（v1.19.58）。
 *
 * ## 为什么单独开一页
 *
 * 缓存规则是**调一次就很少再动**的参数，但解释成本高（正缓存 / 负缓存 /
 * 容量上限分别管什么、0 代表什么）。塞进「关于 → 维护」会让那个页面
 * 从「几个按钮」膨胀成十几个滑条，反而把常用的「清缓存」挤没了。
 *
 * 单独一页的好处是可以在每个滑条下面写清楚它管什么，
 * 而不必为了省空间把说明挪到 HintText 里堆在底部。
 *
 * ## 0 = 无限
 *
 * 所有滑条都遵循「拉到最左 = 无限」。这样「不想被限制」和「不想设一个
 * 很大的数字」是同一个操作，不必让用户去猜「999 是不是等于无限」。
 * 显示层由 [CachePolicy] 翻译成实际数值，业务代码不感知 0 这个约定。
 *
 * ## 与两套 UI 风格的关系
 *
 * 页面只用 [GroupHeader] / [SettingCard] / [SettingDivider] / [SliderRow] /
 * [HintText] 这些既有组件 —— 它们内部已经按 [org.eu.dinghongyu.autolyrics.data.UiStyle]
 * 分派到 M3E / Miuix 两套观感，所以本页**天然跟随界面风格设置**，
 * 不需要任何额外适配。颜色也全部取 MaterialTheme.colorScheme，
 * 因此明暗、强调色、OLED 纯黑、动态取色都自动生效。
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
@Composable
fun AdvancedPage() {
    val s by SettingsStore.settings.collectAsState()
    val ctx = LocalContext.current

    // ⭐ v1.19.77 第五轮（任务书 6.2 / 6.3 / C13）：
    // **统计口径必须与容量上限管理的对象一致**。
    //
    // 修复前用的是 `CacheCleaner.sizeBytes(ctx)` —— 那是整个 `cacheDir`，
    // 大头是 Coil 的封面缓存（可能上百 MB），而 `prune()` 只管
    // `cacheDir/lyrics`。于是封面占 100MB、歌词只有几百 KB 时，
    // 界面显示"已用 100MB"，而 20MB 的歌词上限**永远不触发** ——
    // 两个数字说的根本不是同一批文件。
    //
    // 现在显示歌词缓存的真实占用 + 文件数（与 prune 同口径），
    // 用户才能真正判断两个滑块设得合不合理。
    var stats by remember { mutableStateOf<LyricCacheStats?>(null) }

    // 统计刷新的触发点（任务书 6.3）：
    //  · 进入页面
    //  · 容量设置变化并完成 prune 后
    //  · 清理全部缓存后（由 MaintenanceSection 回调）
    // 用 statsVersion 自增而不是在每处直接调 IO —— 避免重复代码。
    var statsVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(statsVersion) {
        stats = withContext(Dispatchers.IO) { LyricRepository.cacheStats() }
    }

    // ⭐ 容量设置变化后**防抖**触发一次 prune（任务书 4.2 / C09）。
    //
    // 拖动滑块会连续触发几十次 update。若每次都 prune，就是几十次
    // 目录扫描 —— 那正是任务书禁止的"每次改动都扫目录"。
    // 用 snapshotFlow + debounce 等用户停手，再清一次。
    //
    // 依赖 cacheMaxFiles / cacheMaxMegabytes 两个值：
    // 只有容量变化才需要 prune；改 TTL 不需要（TTL 是读取时判定的）。
    // ⚠️ v1.19.79 第六轮（P0-A）：**这段之前是完全失效的**。
    //
    // ## 修复前的写法与它的死因
    //
    // ```
    // LaunchedEffect(s.cacheMaxFiles, s.cacheMaxMegabytes) {
    //     snapshotFlow { s.cacheMaxFiles to s.cacheMaxMegabytes }
    //         .drop(1)
    //         .debounce(400)
    //         .collect { prune() }
    // }
    // ```
    //
    // 三步推导，全程无需运行时：
    //   1. 用户改容量 → `s` 变化 → **LaunchedEffect 的 key 变化** → 旧 Effect 被取消
    //   2. 新 Effect 重建 `snapshotFlow`，它**立即发射当前值**（此时已是新值）
    //   3. 这次首发射被 **`drop(1)` 丢弃** → 之后状态不再变化 → 没有第二次发射
    //
    // 结果：`collect` 的 lambda **从进入页面到离开页面一次都没执行过**。
    // 不是"有时不触发"，是"从来没触发"。
    //
    // 根因：**把 key 建在了它自己要监听的那组状态上** —— 状态一变 Effect 就
    // 重建，而重建后的新流首个值必被 drop，等于自我否定了监听。
    //
    // ## 现在
    //
    // `LaunchedEffect(Unit)`：**整个页面生命周期只建一次**，永不因状态变化重建。
    // 去掉 `drop(1)`：只在"值确实变化过"时触发清理，判据交给
    // `distinctUntilChanged` + 一个初始基线（而不是靠丢首发射）。
    //
    // 基线用 `remember` 存"上次已处理的容量"，首次收集时直接写入基线、
    // 不执行清理（进入页面不该清一次），之后每次变化才清。
    LaunchedEffect(Unit) {
        // 变化判据交给生产类，测试直接验证它（而不是在测试里复制一份 if）
        val tracker = CapacityChangeTracker(
            initialFiles = s.cacheMaxFiles,
            initialMegabytes = s.cacheMaxMegabytes,
        )
        snapshotFlow { s.cacheMaxFiles to s.cacheMaxMegabytes }
            // 同一组值重复发射（例如别的设置变化引起的重组）不该重复清理
            .distinctUntilChanged()
            .debounce(400)   // 用户停手 400ms 后
            .collect { (files, megabytes) ->
                // 首发射 / 未变化 → 不清理（原 drop(1) 的语义，但不再丢事件）
                if (!tracker.onObserved(files, megabytes)) return@collect
                // ⭐ v1.19.88（P1）：**这个顺序是有意的，不是随便写的**。
                //
                // `requestDiskPrune()` 现在是 suspend 的：它返回时清理**确实已完成**
                //（修复前它只是 launch 一个任务就返回，紧接着读统计拿到的是清理前的值）。
                //
                // 所以下一行 `statsVersion++` 触发的重读，拿到的是清理后的真实磁盘状态。
                // 两行顺序不能调换 —— 调换就是原来那个 bug。
                withContext(Dispatchers.IO) { LyricRepository.requestDiskPrune() }
                statsVersion++
            }
    }

    Column {
        // ---- 有效期 ----
        GroupHeader(tr("缓存有效期", "Cache lifetime", "快取有效期"))

        SettingCard {
            SliderRow(
                label = tr("歌词缓存有效期", "Lyric cache lifetime", "歌詞快取有效期"),
                // 0 天显示「无限」而不是「0 天」——前者是用户真正想表达的意思
                valueLabel = if (s.cacheTtlDays <= 0) {
                    tr("无限", "Unlimited", "無限")
                } else {
                    tr("${s.cacheTtlDays} 天", "${s.cacheTtlDays} days", "${s.cacheTtlDays} 天")
                },
                value = s.cacheTtlDays.coerceIn(0, 365).toFloat(),
                valueRange = 0f..365f,
                // 0 是最左端；之后按 5 天跳一档，避免 365 个刻度拉不动
                steps = 72,
                // v1.19.59：数值可点开手输，滑条自动跳到对应位置
                editableValue = s.cacheTtlDays.toFloat(),
                valueUnit = tr("天", "days", "天"),
                editableRange = 0f..365f,
                subtitle = tr(
                    "已经取到的歌词保存多久。到期后会重新联网获取。拉到最左为无限（推荐）：歌词不会因为时间变旧，过期只会白费流量。",
                    "How long fetched lyrics are kept. After expiry they are re-downloaded. Leftmost means unlimited (recommended): lyrics do not get stale, so expiring only wastes data.", "已取得的歌詞保存多久。到期後會重新連線取得。拉到最左為無限（建議）：歌詞不會因為時間而過時，到期只會白白耗費流量。",
                ),
            ) { v ->
                // 滑条是连续值，取整到 5 的倍数（steps=72 已经保证了，
                // 这里再兜一次防止浮点误差落到 4/6 这种值上）
                // 手输时允许任意整数（不强制 5 的倍数），拖滑条时才吸附到刻度
                val days = v.toInt().coerceIn(0, 365)
                SettingsStore.update { it.copy(cacheTtlDays = days) }
            }
            SettingDivider()
            SliderRow(
                label = tr("无歌词记录有效期", "No-lyrics record lifetime", "無歌詞紀錄有效期"),
                valueLabel = if (s.cacheNegativeTtlDays <= 0) {
                    tr("无限", "Unlimited", "無限")
                } else {
                    tr("${s.cacheNegativeTtlDays} 天", "${s.cacheNegativeTtlDays} days", "${s.cacheNegativeTtlDays} 天")
                },
                value = s.cacheNegativeTtlDays.coerceIn(0, 90).toFloat(),
                valueRange = 0f..90f,
                steps = 17,
                editableValue = s.cacheNegativeTtlDays.toFloat(),
                valueUnit = tr("天", "days", "天"),
                editableRange = 0f..90f,
                subtitle = tr(
                    "确认「这首歌没有歌词」的记录保存多久。设太长会让新上架的歌词迟迟发现不了，设太短会反复查同一首不存在的歌。默认 3 天。",
                    "How long a confirmed \"this song has no lyrics\" result is remembered. Too long delays newly added lyrics; too short re-queries the same missing song repeatedly. Default 3 days.", "確認「這首歌沒有歌詞」的紀錄保存多久。設太長會讓新上架的歌詞遲遲無法發現，設太短會反复查詢同一首不存在的歌。預設 3 天。",
                ),
            ) { v ->
                val days = v.toInt().coerceIn(0, 90)
                SettingsStore.update { it.copy(cacheNegativeTtlDays = days) }
            }
        }
        HintText(
            tr(
                "网络异常导致的取词失败不写入缓存，网络恢复后会自动重试，与「确实没有歌词」区分对待。",
                "Fetch failures caused by network errors are never cached; they retry once the network recovers, and are treated differently from \"this song really has no lyrics\".", "網路異常導致的取詞失敗不會寫入快取，網路恢復後會自動重試，與「確實沒有歌詞」區別對待。",
            )
        )

        // ---- 容量 ----
        GroupHeader(tr("缓存容量", "Cache size", "快取容量"))
        SettingCard {
            SliderRow(
                label = tr("文件数上限", "File count limit", "檔案數上限"),
                valueLabel = if (s.cacheMaxFiles <= 0) {
                    tr("不限", "No limit", "不限")
                } else {
                    tr("${s.cacheMaxFiles} 个", "${s.cacheMaxFiles} files", "${s.cacheMaxFiles} 個")
                },
                value = s.cacheMaxFiles.coerceIn(0, 5000).toFloat(),
                valueRange = 0f..5000f,
                steps = 49,
                editableValue = s.cacheMaxFiles.toFloat(),
                valueUnit = tr("个", "files", "個"),
                editableRange = 0f..5000f,
                subtitle = tr(
                    "最多保留多少个缓存文件。超出后按「最久未使用」删除最旧的。",
                    "Maximum number of cached files. Beyond this, the least recently used ones are deleted first.", "最多保留多少個快取檔案。超出後依「最久未使用」刪除最舊的。",
                ),
            ) { v ->
                val n = v.toInt().coerceIn(0, 5000)
                SettingsStore.update { it.copy(cacheMaxFiles = n) }
            }
            SettingDivider()
            SliderRow(
                label = tr("占用空间上限", "Storage limit", "佔用空間上限"),
                valueLabel = if (s.cacheMaxMegabytes <= 0) {
                    tr("不限", "No limit", "不限")
                } else {
                    "${s.cacheMaxMegabytes} MB"
                },
                value = s.cacheMaxMegabytes.coerceIn(0, 500).toFloat(),
                valueRange = 0f..500f,
                steps = 49,
                editableValue = s.cacheMaxMegabytes.toFloat(),
                valueUnit = "MB",
                editableRange = 0f..500f,
                subtitle = tr(
                    "缓存目录最多占多少空间。与文件数上限是两道独立的闸门，任一项超了都会触发清理。",
                    "Maximum size of the cache directory. This and the file count are independent limits; exceeding either triggers cleanup.", "快取目錄最多佔用多少空間。與檔案數上限是兩道獨立的關卡，任一項超過都會觸發清理。",
                ),
            ) { v ->
                val mb = v.toInt().coerceIn(0, 500)
                SettingsStore.update { it.copy(cacheMaxMegabytes = mb) }
            }
        }
        HintText(
            if (s.cacheMaxFiles <= 0 && s.cacheMaxMegabytes <= 0) {
                tr(
                    "当前两项都不限。缓存会一直增长，直到系统空间不足时由 Android 自行清理。",
                    "Both limits are off. The cache grows until Android reclaims space on its own.", "目前兩項皆不限。快取會持續成長，直到系統空間不足時由 Android 自行清理。",
                )
            } else {
                // ⭐ v1.19.77：显示**歌词缓存**的真实占用（与容量上限同口径），
                // 而不是整个 cacheDir（那里大头是封面图）。
                val used = stats?.totalBytes ?: 0L
                val count = stats?.fileCount ?: 0
                val maxLabel = if (s.cacheMaxMegabytes <= 0) {
                    tr("不限", "unlimited", "不限")
                } else {
                    "${s.cacheMaxMegabytes} MB"
                }
                // ⚠️ 这里刻意**不用 `+` 拼接**：静态检查会把每个拼接片段
                // 当成独立字符串字面量，从而误报"未接入 tr()"。
                // 代价是单行较长，但换来检查脚本能正常工作。
                tr(
                    "歌词缓存 ${CachePolicy.formatBytes(used)} / $maxLabel，共 $count 个文件；任一项超限时按最久未使用删除最旧的文件（不含封面等其它缓存）。",
                    "Lyrics cache ${CachePolicy.formatBytes(used)} / $maxLabel, $count files; when either limit is exceeded the least recently used files go first (cover images and other caches are not counted).",
                    "歌詞快取 ${CachePolicy.formatBytes(used)} / $maxLabel，共 $count 個檔案；任一項超限時依最久未使用刪除最舊的檔案（不含封面等其它快取）。",
                )
            }
        )

        // v1.19.62：「维护」板块从关于页移到这里（用户指定）。
        // 清缓存、重取歌词与上面的缓存规则是同一类操作，放一起更好找。
        // ⭐ v1.19.79（P1-C）：接上清理完成回调 —— 清理后立刻重取真实磁盘统计。
        MaintenanceSection(onCacheCleared = { statsVersion++ })

        Spacer(Modifier.height(24.dp))
    }
}