/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.lyric.LyricEngine
import org.eu.dinghongyu.autolyrics.plugin.InstalledPlugin
import org.eu.dinghongyu.autolyrics.plugin.PluginFormatException
import org.eu.dinghongyu.autolyrics.plugin.PluginInstaller
import org.eu.dinghongyu.autolyrics.plugin.PluginOffer
import org.eu.dinghongyu.autolyrics.plugin.PluginRegistry
import org.eu.dinghongyu.autolyrics.plugin.PluginSources
import org.eu.dinghongyu.autolyrics.plugin.PluginSubscription
import org.eu.dinghongyu.autolyrics.plugin.PluginUpdates
import org.eu.dinghongyu.autolyrics.plugin.SubscriptionStore
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import java.io.File
import java.io.FileOutputStream

/**
 * 插件管理页。
 *
 * ## 这一页要回答的三个问题
 *
 * 用户打开这一页时脑子里只有三件事：**我装了什么、还能装什么、怎么更新**。
 * 所以页面按这个顺序三段排：已安装 → 从文件安装 → 订阅目录。
 *
 * ## 为什么装完自动启用
 *
 * 「默认关闭」指的是**目录里的插件不自动打开**（见 [PluginSources] 的说明）。
 * 而用户主动点「安装」这个动作本身就是「我要用它」的表达 ——
 * 装完还要再去拨一次开关才生效，只会让人以为装坏了。
 *
 * ## 启停之后必须做两件事
 *
 * `PluginSources.reload()` 重扫目录并回填回退链，然后 `LyricEngine.refresh()`
 * 让当前播放的歌重新取词。只做前者的话，界面会显示「已启用」但歌词纹丝不动 ——
 * 因为这首歌的歌词早就从内置源取到并缓存了。这两步漏一步都是静默失效。
 */
@Composable
fun PluginPage() {
    val appCtx = LocalContext.current.applicationContext
    val settings by SettingsStore.settings.collectAsState()
    val subs by SubscriptionStore.subscriptions.collectAsState()
    val revision by PluginSources.revision.collectAsState()
    val scope = rememberCoroutineScope()

    var installed by remember { mutableStateOf<List<InstalledPlugin>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var removeTarget by remember { mutableStateOf<InstalledPlugin?>(null) }
    var showAddSub by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(revision) {
        installed = PluginSources.installed(appCtx)
    }

    // 目录条目由「已装」与「订阅缓存」共同决定，两者任一变化都要重算。
    val offers = remember(installed, subs) {
        PluginUpdates.best(PluginUpdates.offers(installed, subs))
    }

    /** 装/卸/启停之后的统一收尾：重扫 + 回填回退链 + 让当前歌重新取词。 */
    fun settle() {
        scope.launch {
            withContext(Dispatchers.IO) { PluginSources.reload(appCtx) }
            LyricEngine.refresh()
        }
    }

    fun enable(id: String, on: Boolean) {
        SettingsStore.update { st ->
            st.copy(
                enabledSources = if (on) st.enabledSources + id else st.enabledSources - id,
            )
        }
        settle()
    }

    // 首次进入且目录从未取成功过时，静默拉一次 —— 否则「可安装」区域永远是空的，
    // 用户会以为订阅没生效。已有缓存时不打扰（refresh 内部也有 5 分钟 TTL）。
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val pending = SubscriptionStore.list().any { it.enabled && it.fetchedAt == 0L }
        if (!pending) return@LaunchedEffect
        busy = true
        val report = runCatching { PluginUpdates.refresh(force = false) }.getOrNull()
        busy = false
        if (report != null && !report.ok) {
            notice = report.errors.firstOrNull()
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val result = runCatching { installFromUri(appCtx, uri) }
            busy = false
            result.fold(
                onSuccess = { list ->
                    if (list.isEmpty()) {
                        notice = "安装包里没有插件"
                    } else {
                        // 用户亲手选的包，等同「我要用」—— 直接启用，同时让它排在最前
                        val ids = list.map { it.id }
                        SettingsStore.update { st ->
                            st.copy(
                                enabledSources = st.enabledSources + ids,
                                sourceOrder = ids + st.sourceOrder.filterNot { it in ids },
                            )
                        }
                        settle()
                        notice = "已安装并启用：" + list.joinToString("、") { it.displayName }
                    }
                },
                onFailure = { notice = it.message ?: "安装失败" },
            )
        }
    }

    Column {
        if (busy || notice != null) {
            NoticeBar(busy = busy, text = notice, onDismiss = { notice = null })
        }

        GroupHeader("已安装")
        if (installed.isEmpty()) {
            HintText("还没有安装任何插件。可以从下面的「订阅目录」里挑一个，或用本地 ZIP 安装。")
        } else {
            ExplainBlock(
                "插件是用户自行选择安装的第三方歌词源。" +
                    "它们与内置源的版权状态、可用性都不同，启用与否由你决定。"
            )
            SettingCard {
                installed.forEachIndexed { index, plugin ->
                    if (index > 0) SettingDivider()
                    PluginRow(
                        plugin = plugin,
                        enabled = plugin.id in settings.enabledSources,
                        // 只有同时声明了搜索与取词，才能真的进回退链
                        usable = plugin.manifest.canSearch && plugin.manifest.canLyrics,
                        isBundled = org.eu.dinghongyu.autolyrics.plugin.BundledPlugins.isBundled(appCtx, plugin.id),
                        onToggle = { on -> enable(plugin.id, on) },
                        onRemove = { removeTarget = plugin },
                    )
                }
            }
        }

        val restorable = remember(revision) {
            org.eu.dinghongyu.autolyrics.plugin.BundledPlugins.assetIds(appCtx)
                .filter { org.eu.dinghongyu.autolyrics.plugin.BundledPlugins.isRemoved(appCtx, it) }
        }
        if (restorable.isNotEmpty()) {
            GroupHeader("可恢复的内置插件")
            ExplainBlock("这些插件随应用自带，之前被你卸载过。恢复后会重新装回并启用。")
            SettingCard {
                restorable.forEachIndexed { index, id ->
                    if (index > 0) SettingDivider()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = id.removePrefix("com.").removeSuffix(".source"),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        DialogAction("恢复", primary = false) {
                            scope.launch {
                                busy = true
                                val restored = withContext(Dispatchers.IO) {
                                    org.eu.dinghongyu.autolyrics.plugin.BundledPlugins.restore(appCtx, id)
                                }
                                busy = false
                                if (restored != null) {
                                    SettingsStore.update { st ->
                                        st.copy(
                                            enabledSources = st.enabledSources + id,
                                            sourceOrder = listOf(id) + st.sourceOrder.filterNot { it == id },
                                        )
                                    }
                                    settle()
                                    notice = "已恢复 ${restored.displayName}"
                                } else {
                                    notice = "恢复失败：$id"
                                }
                            }
                        }
                    }
                }
            }
        }

        GroupHeader("从文件安装")
        SecondaryButton("选择一个插件 ZIP") {
            // 各家文件管理器给 zip 报的 MIME 五花八门（application/zip、
            // application/x-zip-compressed、application/octet-stream……），
            // 按 MIME 过滤会把用户想选的文件挡在外面。放开选，装的时候再校验。
            picker.launch(arrayOf("*/*"))
        }
        HintText("插件包就是上游发布的那个 .zip，里面是一个 manifest.json 加若干 .js。")

        GroupHeader("订阅目录")
        HintText("添加一个目录地址后，可以从里面挑插件安装，有新版本时也能在这里更新。")
        if (subs.isEmpty()) {
            ExplainBlock("还没有订阅。官方目录可以直接添加，也可以填入别人分享的目录地址。")
        } else {
            SettingCard {
                subs.forEachIndexed { index, sub ->
                    if (index > 0) SettingDivider()
                    SubscriptionRow(
                        sub = sub,
                        onToggle = { on -> SubscriptionStore.setEnabled(sub.url, on) },
                        onRemove = { SubscriptionStore.remove(sub.url) },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.weight(1f)) {
                SecondaryButton("添加订阅") { showAddSub = true }
            }
            Box(Modifier.weight(1f)) {
                SecondaryButton(if (busy) "刷新中…" else "刷新全部") {
                    if (busy) return@SecondaryButton
                    scope.launch {
                        busy = true
                        val report = runCatching { PluginUpdates.refresh(force = true) }
                        busy = false
                        notice = report.fold(
                            onSuccess = { r ->
                                if (r.ok) {
                                    "已刷新 ${r.checked} 个订阅"
                                } else {
                                    r.errors.joinToString("\n")
                                }
                            },
                            onFailure = { it.message ?: "刷新失败" },
                        )
                    }
                }
            }
        }
        if (subs.isEmpty()) {
            SecondaryButton("添加官方目录") {
                runCatching {
                    SubscriptionStore.add(SubscriptionStore.OFFICIAL_CATALOG, "Lyrico 官方源")
                }.onFailure { notice = it.message }
            }
        }

        if (offers.isNotEmpty()) {
            GroupHeader("可安装")
            ExplainBlock("下面这些来自你订阅的目录。装好之后会出现在「已安装」里，也能在「歌词源」页调整顺序。")
            SettingCard {
                offers.forEachIndexed { index, offer ->
                    if (index > 0) SettingDivider()
                    OfferRow(
                        offer = offer,
                        busy = busy,
                        onInstall = {
                            scope.launch {
                                busy = true
                                val result = runCatching { PluginUpdates.install(appCtx, offer) }
                                busy = false
                                result.fold(
                                    onSuccess = { hit ->
                                        SettingsStore.update { st ->
                                            st.copy(
                                                enabledSources = st.enabledSources + hit.id,
                                                sourceOrder = listOf(hit.id) +
                                                    st.sourceOrder.filterNot { it == hit.id },
                                            )
                                        }
                                        settle()
                                        notice = "已安装并启用：${hit.displayName} ${hit.manifest.versionName}"
                                    },
                                    onFailure = { notice = it.message ?: "安装失败" },
                                )
                            }
                        },
                    )
                }
            }
        }

        HintText(
            "插件由第三方提供，会向你选择启用的源发起网络请求。" +
                "来源不可信或长期不更新时可以随时在这里卸载。"
        )
    }

    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = {
                Text(
                    "卸载 ${target.displayName}？",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            text = {
                Text(
                    "会从本机删除这个插件的全部文件并关闭它。已经缓存下来的歌词不受影响。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            confirmButton = {
                DialogAction("卸载", primary = true) {
                    removeTarget = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            PluginRegistry.remove(PluginSources.root(appCtx), target.id)
                            // 内置插件卸载后必须留下标记，否则下次启动会原样装回来。
                            org.eu.dinghongyu.autolyrics.plugin.BundledPlugins.markRemoved(appCtx, target.id)
                        }
                        SettingsStore.update { st ->
                            st.copy(enabledSources = st.enabledSources - target.id)
                        }
                        settle()
                        notice = "已卸载 ${target.displayName}"
                    }
                }
            },
            dismissButton = {
                DialogAction("取消", primary = false) { removeTarget = null }
            },
        )
    }

    if (showAddSub) {
        AddSubscriptionDialog(
            onDismiss = { showAddSub = false },
            onAdd = { url, name ->
                showAddSub = false
                val added = runCatching { SubscriptionStore.add(url, name) }
                added.fold(
                    onSuccess = {
                        scope.launch {
                            busy = true
                            val report = runCatching { PluginUpdates.refresh(force = true) }
                            busy = false
                            notice = report.fold(
                                onSuccess = { r ->
                                    if (r.ok) "订阅已添加" else r.errors.firstOrNull() ?: "订阅已添加，但目录暂时取不到"
                                },
                                onFailure = { "订阅已添加，但目录暂时取不到：${it.message}" },
                            )
                        }
                    },
                    onFailure = { notice = it.message ?: "添加失败" },
                )
            },
        )
    }
}

/** 顶部状态条：转圈 + 一句话。失败信息也走这里，不额外弹窗。 */
@Composable
private fun NoticeBar(busy: Boolean, text: String?, onDismiss: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { onDismiss() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = if (busy && text == null) "处理中…" else text.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 一段稍长的说明，比 [HintText] 更适合放「为什么这样设计」类的内容。 */
@Composable
private fun ExplainBlock(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 10.dp),
    )
}

/** 已安装插件的一行。 */
@Composable
private fun PluginRow(
    plugin: InstalledPlugin,
    enabled: Boolean,
    usable: Boolean,
    isBundled: Boolean,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    val m = plugin.manifest
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = usable) { onToggle(!enabled) }
            .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = plugin.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = m.versionName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
                if (isBundled) {
                    Spacer(Modifier.width(6.dp))
                    TinyTag("内置")
                }
                if (m.isEsm) {
                    Spacer(Modifier.width(6.dp))
                    TinyTag("ES 模块")
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = when {
                    !usable -> "只声明了搜索，没有取词能力 —— 用不上"
                    enabled -> "已启用 · ${m.id}"
                    else -> "已禁用 · ${m.id}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    !usable -> MaterialTheme.colorScheme.error
                    enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // 卸载入口刻意做小、做灰：这是个不可逆操作，不该和开关抢注意力
        Text(
            text = "卸载",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onRemove)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
        Spacer(Modifier.width(4.dp))
        androidx.compose.material3.Switch(
            checked = enabled,
            onCheckedChange = if (usable) onToggle else null,
            enabled = usable,
            colors = ivorySwitchColors(),
        )
    }
}

/** 目录里的一个可安装条目。 */
@Composable
private fun OfferRow(offer: PluginOffer, busy: Boolean, onInstall: () -> Unit) {
    // 先落到局部 val：`offer.installedVersionCode` 是属性访问，
    // 在 when 的分支条件链里拿不到智能转换，直接比较会编译不过。
    val installedNow = offer.installedVersionCode
    val stateText: String? = when {
        offer.incompatibleReason != null -> offer.incompatibleReason
        installedNow == null -> "未安装"
        offer.versionCode > installedNow -> "可更新 ${offer.versionName}"
        offer.versionCode < installedNow -> "目录里是旧版 ${offer.versionName}"
        else -> "已是最新 ${offer.versionName}"
    }
    val actionable = offer.actionable && !busy

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = offer.name,
                style = MaterialTheme.typography.bodyLarge,
                color = if (offer.incompatibleReason != null) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stateText.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = if (offer.incompatibleReason != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = if (offer.actionable) {
                if (offer.installedVersionCode == null) "安装" else "更新"
            } else {
                "—"
            },
            style = MaterialTheme.typography.labelLarge,
            color = if (actionable) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = actionable, onClick = onInstall)
                .background(
                    if (actionable) MaterialTheme.colorScheme.surfaceContainerHighest
                    else MaterialTheme.colorScheme.surfaceContainer
                )
                .padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

/** 一条订阅。 */
@Composable
private fun SubscriptionRow(
    sub: PluginSubscription,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = sub.displayName,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = sub.lastError.ifBlank {
                    if (sub.fetchedAt == 0L) "还没取过目录" else "上次刷新 ${relativeTime(sub.fetchedAt)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (sub.lastError.isNotBlank()) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "删除",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onRemove)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
        Spacer(Modifier.width(4.dp))
        androidx.compose.material3.Switch(
            checked = sub.enabled,
            onCheckedChange = onToggle,
            colors = ivorySwitchColors(),
        )
    }
}

/** 小标签，用字重而非颜色表达状态 —— 颜色只跟随主题。 */
@Composable
private fun TinyTag(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

/** 对话框里的按钮，样式与设置页的描边风格一致。 */
@Composable
private fun DialogAction(text: String, primary: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal,
        color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/**
 * 添加订阅的对话框。
 *
 * 只校验「能不能变成 http(s) 地址」，其余交给 [SubscriptionStore.add] ——
 * 它才是唯一知道「重复 / 超上限」这些规则的地方，界面不该有第二份判断。
 */
@Composable
private fun AddSubscriptionDialog(
    onDismiss: () -> Unit,
    onAdd: (url: String, name: String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "添加订阅",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("目录地址") },
                    placeholder = { Text("https://…/catalog.json") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("备注名（可留空）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "常见的是 catalog.json；如果对方只发了 release-manifest.json，" +
                        "也可以直接填那个地址。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        },
        confirmButton = {
            DialogAction("添加", primary = true) { onAdd(url, name) }
        },
        dismissButton = {
            DialogAction("取消", primary = false, onClick = onDismiss)
        },
    )
}

/**
 * 把用户选中的 URI 落到缓存文件再安装。
 *
 * 必须先落盘：安装器要按 ZIP 条目随机读取（先扫描 manifest，再决定解哪些），
 * 而 `content://` 流是一次性的、不支持定位。30MB 的包在内存里转存也不是不行，
 * 但没有理由为此多占一份内存。
 */
private suspend fun installFromUri(ctx: Context, uri: Uri): List<InstalledPlugin> =
    withContext(Dispatchers.IO) {
        val limit = PluginInstaller.MAX_ARCHIVE_BYTES
        val tmp = File(ctx.cacheDir, "plugin-import-${System.nanoTime()}.zip")
        try {
            val stream = ctx.contentResolver.openInputStream(uri)
                ?: throw PluginFormatException("读不到所选文件")
            stream.use { src ->
                FileOutputStream(tmp).use { dst ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > limit) {
                            throw PluginFormatException("安装包超过 ${limit / 1024 / 1024} MB 上限")
                        }
                        dst.write(buf, 0, n)
                    }
                }
            }
            PluginInstaller.install(tmp, PluginSources.root(ctx)).installed
        } finally {
            tmp.delete()
        }
    }

/** 粗略的相对时间。订阅列表只需要「多久没刷了」这个量级，不需要精确到秒。 */
private fun relativeTime(at: Long): String {
    val delta = System.currentTimeMillis() - at
    if (delta < 0) return "刚刚"
    val minutes = delta / 60_000
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "${minutes} 分钟前"
        minutes < 60 * 24 -> "${minutes / 60} 小时前"
        else -> "${minutes / (60 * 24)} 天前"
    }
}
