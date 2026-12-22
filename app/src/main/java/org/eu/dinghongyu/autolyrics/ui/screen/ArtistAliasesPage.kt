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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.eu.dinghongyu.autolyrics.lyric.ArtistAliases
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import org.eu.dinghongyu.autolyrics.util.TextMatch

/**
 * v1.15.0：歌手别名管理页。
 *
 * 同一个歌手在不同平台的元数据里名字不同（酷狗叫「Eric周兴哲」、
 * 网易云叫「周兴哲」），用播报名去搜会扑空。这里让用户自己补上
 * 「TA 在别的平台叫什么」，由 [ArtistAliases] 在检索时展开成额外变体。
 *
 * ## 一条重要的边界：别名只用于「搜候选」
 *
 * 别名默认不改变打分—— [LyricRepository.score] 拿播报原名与候选歌手名比对。
 * 所以：
 *  - 别名填对了：多几种写法去搜，命中率提升；
 *  - 别名填错了：大概率只是白发几次请求。
 *
 * v1.20.4（方案 B）：对**由别名变体召回**的候选有一条受限通道 ——
 * 候选歌手≈别名、歌名 ≥0.99、时长差 ≤2 秒（或两边都未知）三条全满足时，
 * 才把歌手项抬到 0.95（详见 `CandidateMatcher.aliasGuardMatches`），
 * 用于让「周杰伦 → Jay Chou」这类与原名无字面重合的艺名也能生效。
 * 这也是为什么这一页不提供「别名的别名」或优先级排序 ——
 * 机制简单才不会出难以排查的错歌问题。
 */
@Composable
fun ArtistAliasesPage() {
    val s by SettingsStore.settings.collectAsState()
    var editing by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var adding by remember { mutableStateOf(false) }

    // 按写入顺序展示；Map 本身无序，先按 key 排一下避免每次重组顺序乱跳。
    //
    // 必须用 `entries.sortedBy{}` 而不是 `toList().sortedBy{}`：
    // 后者返回 List<Pair<K,V>>，元素是 Pair（只有 component1/component2，
    // 没有 key/value），写 entry.key 会编译报 Unresolved reference 'key'。
    val entries = remember(s.artistAliases) {
        s.artistAliases.entries.sortedBy { it.key }
    }

    Column {
        GroupHeader(tr("歌手别名", "Artist aliases", "歌手別名"))
        HintText(
            "同一个歌手在不同平台的名字不一样时，用播报的名字搜不到歌词。" +
                "在这里补上 TA 在别的平台的叫法，取词时会多搜几遍。",
        )

        SettingCard {
            NavigationRow(
                title = tr("添加别名", "Add alias", "新增別名"),
                subtitle = "播报名 → 该歌手的其他叫法",
                icon = null,
                onClick = { adding = true },
            )
        }

        if (entries.isEmpty()) {
            SettingCard {
                Text(
                    tr("还没有添加别名。内置表里的歌手无需重复添加。", "No aliases yet. Artists already covered by the built-in list need no new entry.", "尚未新增別名。內建清單中的歌手無需重複新增。"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            SettingCard {
                entries.forEachIndexed { i, entry ->
                    if (i > 0) SettingDivider()
                    AliasRow(
                        name = entry.key,
                        aliases = entry.value,
                        onClick = { editing = entry.key to entry.value },
                    )
                }
            }
        }

        // 内置表只读展示：让用户知道「哪些不用自己填」，
        // 也让填错的人意识到内置值未必正确。
        val builtIn = ArtistAliases.builtInForDisplay()
        if (builtIn.isNotEmpty()) {
            GroupHeader(tr("内置别名", "Built-in aliases", "內建別名"))
            HintText(tr("内置表由应用维护，是你填的条目之外的补充，两者都会用于检索。", "The built-in list ships with the app and supplements your entries; both are used when searching.", "內建清單由應用程式維護，是你填寫項目之外的補充，兩者都會用於搜尋。"))
            SettingCard {
                // 刻意不用 `forEachIndexed { i, (name, aliases) -> }` 的解构写法：
                // 在这个 lambda 里对 Map.Entry 做解构会让 Kotlin 报
                // `component1() is ambiguous` + `Unresolved reference 'forEachIndexed'`。
                // 取分量写就完全没问题。
                builtIn.entries.forEachIndexed { i, entry ->
                    if (i > 0) SettingDivider()
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            text = entry.key,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = entry.value.joinToString("、"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                }
            }
        }
    }

    if (adding) {
        AliasEditorDialog(
            initialName = "",
            initialAliases = emptyList(),
            onDismiss = { adding = false },
            onConfirm = { name, aliases ->
                SettingsStore.update { st ->
                    st.copy(
                        artistAliases = st.artistAliases + (name to aliases),
                    )
                }
                adding = false
            },
        )
    }

    editing?.let { (name, aliases) ->
        AliasEditorDialog(
            initialName = name,
            initialAliases = aliases,
            onDismiss = { editing = null },
            onConfirm = { newName, newAliases ->
                SettingsStore.update { st ->
                    // 改名 = 删掉旧的再加新的，否则改名会留下一个僵尸条目
                    val next = st.artistAliases - name
                    st.copy(artistAliases = next + (newName to newAliases))
                }
                editing = null
            },
            onDelete = {
                SettingsStore.update { st ->
                    st.copy(artistAliases = st.artistAliases - name)
                }
                editing = null
            },
        )
    }
}

@Composable
private fun AliasRow(
    name: String,
    aliases: List<String>,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = aliases.joinToString("、"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
        Text(
            text = tr("编辑", "Edit", "編輯"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 别名编辑弹窗。
 *
 * ## 键要用归一化形式存
 *
 * 存进 `Settings.artistAliases` 的键必须经 [TextMatch.normalize] 处理，
 * 与 [ArtistAliases] 查表时用的键**完全一致**。
 * 否则会出现「填了却查不到」——最隐蔽的一种失效：
 * 用户看到自己填的别名在那儿，却完全不生效，且没有任何报错。
 */
@Composable
private fun AliasEditorDialog(
    initialName: String,
    initialAliases: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (name: String, aliases: List<String>) -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var name by remember { mutableStateOf(initialName) }
    var aliasesText by remember {
        mutableStateOf(initialAliases.joinToString(","))
    }

    // 别名按中英文逗号都切分：用户大概率会随手打中文逗号，
    // 而 `split(",")` 不会切「，」——那会存进去一个带逗号的怪别名。
    val parsedAliases = aliasesText
        .split(',', '，', '、')
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()

    val canConfirm = name.isNotBlank() && parsedAliases.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialName.isBlank()) tr("添加歌手别名", "Add artist alias", "新增歌手別名") else tr("编辑歌手别名", "Edit artist alias", "編輯歌手別名")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(tr("播报里的歌手名", "Artist name as reported", "播報中的歌手名稱")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = aliasesText,
                    onValueChange = { aliasesText = it },
                    label = { Text(tr("其他平台的叫法", "Names used elsewhere", "其他平台的稱呼")) },
                    placeholder = { Text(tr("用逗号分隔，可填多个", "Comma-separated; multiple allowed", "以逗號分隔，可填寫多個")) },
                    supportingText = {
                        Text(
                            if (parsedAliases.isEmpty()) tr("至少填一个", "Fill in at least one", "至少填寫一個")
                            else "将额外搜索：${parsedAliases.joinToString("、")}",
                        )
                    },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                HintText(tr(
                    "多个别名用逗号（，或 ,）或顿号分隔，不要用空格或换行。例：Eric周兴哲，福兴哲",
                    "Separate multiple aliases with commas ( , or ，) or 、 — not spaces or line breaks. E.g. Eric周兴哲, 福兴哲",
                    "多個別名用逗號（，或 ,）或頓號分隔，不要用空格或換行。例：Eric周兴哲，福興哲",
                ))
                HintText(tr("别名只用于「多搜几遍」；只有候选歌手与别名吻合、歌名和时长也对得上时才会采用，填错基本不会选错歌。", "Aliases only widen the search — a candidate is accepted via an alias only when its artist matches the alias and title/duration also agree, so a typo is very unlikely to pick the wrong song.", "別名僅用於「多搜尋幾次」；只有候選歌手與別名吻合、歌名與時長也對得上時才會採用，填錯基本不會選錯歌。"))
            }
        },
        confirmButton = {
            TextButton(
                enabled = canConfirm,
                onClick = {
                    // 键归一化，与 ArtistAliases.keyOf 完全一致
                    val key = TextMatch.normalize(name.trim(), isArtist = true)
                    if (key.isNotBlank() && parsedAliases.isNotEmpty()) {
                        onConfirm(key, parsedAliases)
                    }
                },
            ) {
                Text(tr("保存", "Save", "儲存"), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text(tr("删除", "Delete", "刪除")) }
                }
                TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel", "取消")) }
            }
        },
    )
}
