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

import org.eu.dinghongyu.autolyrics.R
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import org.eu.dinghongyu.autolyrics.data.UiStyle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import android.content.Context

/**
 * 设置二级页的分类。每个分类对应一个独立页面。
 *
 * v1.8.0 起设置页是两级：一级只列分类（[SettingsScreen]），二级放具体项
 * （[SettingsSubPageContent]）。这样一级页永远是 6 行左右，不会因为
 * 设置项继续增加而变得冗长。
 */
enum class SettingsPage(val title: String, val summary: String, @DrawableRes val icon: Int) {
    DISPLAY(
        "显示方式",
        "悬浮窗 / 歌词页",
        R.drawable.ic_cat_display,
    ),
    LYRIC_PAGE(
        "歌词页",
        "颜色、字号、逐字、背景",
        R.drawable.ic_cat_lyric,
    ),
    OVERLAY(
        "桌面悬浮窗",
        "字号、行数、颜色、行为",
        R.drawable.ic_cat_overlay,
    ),
    SOURCES(
        "歌词源",
        "启用顺序与回退",
        R.drawable.ic_cat_source,
    ),
    APPS(
        "监听范围",
        "不监听的应用",
        R.drawable.ic_cat_apps,
    ),
    /** v1.15.0：歌手别名管理（用户可自填，弥补各平台歌手名写法不一） */
    ALIASES(
        "歌手别名",
        "各平台歌手名写法不一",
        R.drawable.ic_cat_apps,
    ),
    ENGINE(
        "取词引擎",
        "精度、偏移、缓存",
        R.drawable.ic_cat_engine,
    ),
    ABOUT(
        "关于",
        "版本、仓库、许可",
        R.drawable.ic_cat_about,
    ),
}

/**
 * 设置一级页：只列分类目录。
 *
 * 每行右侧的副标题是该分类的**当前状态摘要**（例如「悬浮窗 开·通知栏 开」），
 * 用户不点进去也能看出个大概——这是把 30 多个开关收进 6 个格子后必须补的信息量。
 */
@Composable
fun SettingsScreen(
    permTick: Int,
    onOpenPage: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by SettingsStore.settings.collectAsState()
    val ctx = LocalContext.current

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp, end = 16.dp, bottom = 32.dp,
        ),
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, top = 12.dp, bottom = 4.dp),
            ) {
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                // 权重占满剩余空间，把切换按钮顶到最右，与「设置」标题同一行
                Box(Modifier.weight(1f))
                ThemeToggleButton(
                    dark = settings.darkMode,
                    onToggle = { SettingsStore.toggleDarkMode() },
                )
            }
        }

        item {
            SettingCard {
                SettingsPage.entries.forEachIndexed { index, page ->
                    if (index > 0) SettingDivider()
                    NavigationRow(
                        title = page.title,
                        subtitle = summaryOf(page, settings, ctx),
                        icon = page.icon,
                        onClick = { onOpenPage(page) },
                        // MIUIX 风格下目录行错峰入场
                        staggerIndex = index,
                    )
                }
            }
        }

        // 界面风格三选一（v1.19.50：Emil/Glass 因 Glasmio 依赖链体积失控已删除；
        // v1.19.51：新增 Material 3 Expressive——material3 1.4.0 正式 API，零新依赖）。
        item {
            GroupHeader("界面风格")
            val styleOptions = remember {
                UiStyle.entries.map { it.label to it.id }
            }
            SettingCard {
                OptionGroup(
                    options = styleOptions,
                    selected = settings.uiStyle.id,
                    onSelect = { id ->
                        SettingsStore.update { s -> s.copy(uiStyle = UiStyle.fromId(id)) }
                    },
                )
            }
        }

        // v1.19.51：外观与系统——Monet 动态取色 + 预测性返回手势。
        // 两个开关都按系统版本门控：设备不支持就不出现这一项，
        // 避免「开关拨了没反应」的困惑。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            item {
                GroupHeader("外观与系统")
                SettingCard {
                    SwitchRow(
                        label = "动态取色（Material You）",
                        subtitle = "强调色跟随系统壁纸自动生成",
                        checked = settings.dynamicColor,
                        onCheckedChange = { v ->
                            SettingsStore.update { s -> s.copy(dynamicColor = v) }
                        },
                    )
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            item {
                SettingCard {
                    SwitchRow(
                        label = "预测性返回手势",
                        subtitle = "在应用根层级返回时预览回到桌面",
                        checked = settings.predictiveBack,
                        onCheckedChange = { v ->
                            SettingsStore.update { s -> s.copy(predictiveBack = v) }
                        },
                    )
                }
            }
        }
    }
}

/**
 * 日/夜模式切换按钮（v1.8.1）。
 *
 * ## 图标语义按用户描述定：**显示的是"点下去会变成什么"**
 *  - 白天模式 → 显示**太阳**（点一下变夜间）
 *  - 夜间模式 → 显示**月亮**（点一下变白天）
 *
 * 这个方向和 Android 系统设置里那类开关的惯例一致：图标是"目标态"而非"当前态"，
 * 所以用户永远不需要在脑子里做一次取反。
 *
 * ## 为什么不在按钮上再加个开关轨道 / 胶囊底
 * 试想过做成 Material3 Switch 那种带轨道的，但两侧的滑动块会把"太阳↔月亮"
 * 两个完全不同的图形在水平方向上挤压变形，缩到 36dp 宽时月牙的弧度会失真。
 * 纯图标 + 轻微底色块最稳：底色块用 `surfaceContainerHigh` 跟随主题，
 * 白天是米白、夜间是深灰，都不是彩色，不会引入新的"AI 味"。
 */
@Composable
private fun ThemeToggleButton(
    dark: Boolean,
    onToggle: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(if (dark) R.drawable.ic_moon else R.drawable.ic_sun),
            contentDescription = if (dark) "切换到白天模式" else "切换到夜间模式",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(19.dp),
        )
    }
}

/** 一级目录右侧的状态摘要。 */
private fun summaryOf(
    page: SettingsPage,
    s: org.eu.dinghongyu.autolyrics.util.Settings,
    ctx: Context,
): String = when (page) {
    // v1.18.7：「通知栏歌词」功能已删，摘要里只剩桌面歌词一项。
    // 原来还要带「通知栏 开/关」，那个开关没有了。
    SettingsPage.DISPLAY -> buildList {
        add(if (s.overlayEnabled) "桌面歌词 开" else "桌面歌词 关")
    }.joinToString(" · ")

    SettingsPage.LYRIC_PAGE -> buildList {
        add("${s.inAppFontSizeSp.toInt()}sp")
        if (s.inAppMinimal) add("精简模式")
        if (s.wordByWordEnabled) add("逐字")
        if (s.showTranslation) add("译文")
    }.joinToString(" · ")

    SettingsPage.OVERLAY -> buildList {
        add("${s.fontSizeSp.toInt()}sp")
        add(if (s.overlayLineMode == "current_next") "含下一句" else "仅当前句")
        if (s.overlayLocked) add("已锁定")
    }.joinToString(" · ")

    SettingsPage.SOURCES -> {
        val names = s.sourceOrder
            .filter { it in s.enabledSources }
            .map { org.eu.dinghongyu.autolyrics.lyric.LyricRepository.sourceName(it) }
        if (names.isEmpty()) "全部已禁用" else names.joinToString(" → ")
    }

    SettingsPage.APPS -> if (s.blockedPackages.isEmpty()) "全部监听" else "${s.blockedPackages.size} 个已屏蔽"

    SettingsPage.ALIASES -> if (s.artistAliases.isEmpty()) "未添加" else "${s.artistAliases.size} 个歌手"

    SettingsPage.ENGINE -> buildList {
        add(s.precisionMode.label)
        if (s.globalOffsetMs != 0L) add("偏移 ${s.globalOffsetMs}ms")
    }.joinToString(" · ")

    // 副标题直接给版本号：这一页最想被用户确认的就是「我装的是哪一版」，
    // 挂在目录页上比点进去再看更省事（v1.11.0 移除液态玻璃时就是这么用的）。
    SettingsPage.ABOUT -> resolveAppVersionName(ctx)
}

/**
 * 二级页的内容。由 [org.eu.dinghongyu.autolyrics.ui.MainActivity] 在带返回栏的
 * Scaffold 里调用，所以这里不需要自己处理顶部inset。
 */
@Composable
fun SettingsSubPageContent(
    page: SettingsPage,
    permTick: Int,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp, end = 16.dp, bottom = 40.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item { PageBody(page, permTick) }
    }
}

/** 各二级页的正文。由 [SettingsSubPageContent] 包在 LazyColumn 里。 */
@Composable
private fun PageBody(page: SettingsPage, permTick: Int) {
    val settings by SettingsStore.settings.collectAsState()
    Column {
        when (page) {
            SettingsPage.DISPLAY -> DisplayPage()
            SettingsPage.LYRIC_PAGE -> LyricPageSettings()
            SettingsPage.OVERLAY -> OverlaySettings()
            SettingsPage.SOURCES -> SourceSettings()
            SettingsPage.APPS -> BlockedAppsPage(permTick)
            SettingsPage.ALIASES -> ArtistAliasesPage()
            SettingsPage.ENGINE -> EngineSettings()
            SettingsPage.ABOUT -> AboutPage()
        }
    }
}