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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.eu.dinghongyu.autolyrics.i18n.tr
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import android.content.Context

/**
 * 设置二级页的分类。每个分类对应一个独立页面。
 *
 * v1.8.0 起设置页是两级：一级只列分类（[SettingsScreen]），二级放具体项
 * （[SettingsSubPageContent]）。这样一级页永远是 6 行左右，不会因为
 * 设置项继续增加而变得冗长。
 */
enum class SettingsPage(
    private val titleZh: String,
    private val summaryZh: String,
    @DrawableRes val icon: Int,
    private val titleEn: String = titleZh,
    private val summaryEn: String = summaryZh,
    /**
     * v1.19.63：台湾惯用繁体。
     *
     * 默认回退到简体原文；新加的页面必须显式填，否则繁体模式下这一行
     * 会显示简体。check_i18n.py 会检查这里的缺失（见 enum 白名单说明）。
     */
    private val titleZhTw: String = titleZh,
    private val summaryZhTw: String = summaryZh,
) {
    /**
     * v1.19.52：外观——收纳所有「长什么样」的设置：界面风格 / 强调色（Monet）/
     * 预测性返回 / 显示方式，以及歌词页与桌面悬浮窗的导航入口。
     * 原「显示方式」页（只有悬浮窗总开关一项）已整体并入。
     */
    APPEARANCE(
        titleZh = "外观",
        summaryZh = "风格、强调色、显示方式",
        icon = R.drawable.ic_cat_display,
        titleEn = "Appearance",
        summaryEn = "Style, accent, display",
    ),
    LYRIC_PAGE(
        titleZh = "歌词页",
        summaryZh = "颜色、字号、逐字、背景",
        icon = R.drawable.ic_cat_lyric,
        titleEn = "Lyrics page",
        summaryEn = "Color, size, word-by-word, background",
    ),
    OVERLAY(
        titleZh = "桌面悬浮窗",
        summaryZh = "字号、行数、颜色、行为",
        icon = R.drawable.ic_cat_overlay,
        titleEn = "Desktop overlay",
        summaryEn = "Size, lines, color, behavior",
    ),
    SOURCES(
        titleZh = "歌词源",
        summaryZh = "启用顺序与回退",
        icon = R.drawable.ic_cat_source,
        titleEn = "Lyric sources",
        summaryEn = "Priority and fallback",
    ),
    APPS(
        titleZh = "监听范围",
        summaryZh = "不监听的应用",
        icon = R.drawable.ic_cat_apps,
        titleEn = "App scope",
        summaryEn = "Apps excluded",
    ),
    /** v1.15.0：歌手别名管理（用户可自填，弥补各平台歌手名写法不一） */
    ALIASES(
        titleZh = "歌手别名",
        summaryZh = "各平台歌手名写法不一",
        icon = R.drawable.ic_cat_alias,
        titleEn = "Artist aliases",
        summaryEn = "Names differ across platforms",
    ),
    ENGINE(
        titleZh = "取词引擎",
        summaryZh = "精度、偏移、缓存",
        icon = R.drawable.ic_cat_engine,
        titleEn = "Lyric engine",
        summaryEn = "Precision, offset, cache",
    ),
    /** v1.19.58：高级——缓存有效期与容量上限等「调一次就不动」的参数。 */
    ADVANCED(
        titleZh = "高级",
        summaryZh = "缓存有效期与容量",
        icon = R.drawable.ic_cat_advanced,
        titleEn = "Advanced",
        summaryEn = "Cache lifetime and size",
    ),
    /**
     * v1.19.67：实验室——收纳仍在测试改进中的功能（当前只有音乐触感）。
     *
     * 单独成一级目录而不是塞进「高级」：实验室里的东西状态不一样
     * （可能不完善、可能随版本变化），用户需要一眼知道「这块不稳定」。
     * 位置上按用户要求放在「高级」之后、「关于」之前。
     */
    LAB(
        titleZh = "实验室",
        summaryZh = "音乐触感（测试中）",
        icon = R.drawable.ic_cat_lab,
        titleEn = "Labs",
        summaryEn = "Music haptics (testing)",
        titleZhTw = "實驗室",
        summaryZhTw = "音樂觸感（測試中）",
    ),
    ABOUT(
        titleZh = "关于",
        summaryZh = "版本、仓库、许可",
        icon = R.drawable.ic_cat_about,
        titleEn = "About",
        summaryEn = "Version, repo, licenses",
    ),
    ;

    /**
     * v1.19.54：title/summary 用 getter 而非构造参数——枚举项在类初始化时
     * 求值一次，写成 tr() 构造参数会导致切语言后这一页的标题不跟着变。
     *
     * ⚠️ 必须写在枚举项之后：Kotlin 要求枚举常量先于成员声明。
     */
    val title: String get() = tr(titleZh, titleEn, titleZhTw)
    val summary: String get() = tr(summaryZh, summaryEn, summaryZhTw)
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
    // v1.19.61：跟随系统打开时，按钮图标必须显示**实际生效**的明暗，
    // 否则系统已切夜间而图标还是太阳，用户会以为按钮坏了。
    // ⭐ v1.19.72 第四轮（2.1）：不再自己算 —— 读全局唯一来源。
    //
    // 修复前这里写的是 `if (settings.darkModeFollowSystem) isSystemInDarkTheme()
    // else settings.darkMode`，与 MainActivity 里那份完全相同（重复实现）。
    // 三处独立实现里已经有一处（AppearancePage）算错了，这就是重复的代价。
    val effectiveDark = org.eu.dinghongyu.autolyrics.ui.theme.LocalEffectiveDark.current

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
                    text = tr("设置", "Settings", "設定"),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                // 权重占满剩余空间，把切换按钮顶到最右，与「设置」标题同一行
                Box(Modifier.weight(1f))
                ThemeToggleButton(
                    dark = effectiveDark,
                    // ⭐ v1.19.72（2.2）：传目标态而非"翻转手动值"。
                    // 按钮图标按 effectiveDark 显示"点下去会变成什么"，
                    // 这里就传那个目标 —— 两者语义对齐，点击必然生效。
                    onToggle = { SettingsStore.setDarkTheme(!effectiveDark) },
                )
            }
        }

        item {
            SettingCard {
                // v1.19.52：歌词页与桌面悬浮窗移进「外观」页导航，一级目录不再出现。
                //
                // ⭐ v1.19.71：`remember` 补上 key。
                //
                // 无 key 的 remember 在**第一次组合时算一次**，之后永远返回缓存。
                // 对于 `SettingsPage.entries` 这种编译期常量，理论上结果不变；
                // 但它是 `entries`（Java enum 的静态数组），在某些类加载时序下
                // 可能返回不完整列表；更重要的是，无 key 的 remember 会在
                // AnimatedContent 的旧 content 复用槽位时把旧的列表实例带过去。
                //
                // 补 key 后，只要 entries 引用变了就重算，代价为零（过滤 10 个元素）。
                val topPages = remember(SettingsPage.entries) {
                    SettingsPage.entries.filter { it != SettingsPage.LYRIC_PAGE && it != SettingsPage.OVERLAY }
                }
                topPages.forEachIndexed { index, page ->
                    if (index > 0) SettingDivider()
                    NavigationRow(
                        title = page.title,
                        subtitle = summaryOf(page, settings, ctx),
                        icon = page.icon,
                        onClick = { onOpenPage(page) },
                        // MIUIX/M3E 风格下目录行错峰入场
                        staggerIndex = index,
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
            contentDescription = if (dark) tr("切换到白天模式", "Switch to light mode", "切換至白天模式")
                else tr("切换到夜间模式", "Switch to dark mode", "切換至夜間模式"),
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
    // v1.19.52：外观页摘要 = 界面风格 + 桌面歌词状态，两项都是用户最想一眼看到的。
    SettingsPage.APPEARANCE -> buildList {
        add(s.uiStyle.label)
        // v1.19.58：这些状态摘要也会显示在目录页上，必须双语——
        // 漏掉的话英文模式下这一行仍然是中文（最容易漏的地方，
        // 因为它们不长得像「界面文案」，实际却直接渲染出来）。
        add(
            if (s.overlayEnabled) tr("桌面歌词 开", "Overlay on", "桌面歌詞 開")
            else tr("桌面歌词 关", "Overlay off", "桌面歌詞 關")
        )
    }.joinToString(" · ")

    SettingsPage.LYRIC_PAGE -> buildList {
        add("${s.inAppFontSizeSp.toInt()}sp")
        if (s.inAppMinimal) add(tr("精简模式", "Minimal mode", "精簡模式"))
        if (s.wordByWordEnabled) add(tr("逐字", "Word", "逐字"))
        if (s.showTranslation) add(tr("译文", "Translation", "譯文"))
    }.joinToString(" · ")

    SettingsPage.OVERLAY -> buildList {
        add("${s.fontSizeSp.toInt()}sp")
        add(
            if (s.overlayLineMode == "current_next") tr("含下一句", "With next line", "含下一句")
            else tr("仅当前句", "Current line only", "僅目前句")
        )
        if (s.overlayLocked) add(tr("已锁定", "Locked", "已鎖定"))
    }.joinToString(" · ")

    SettingsPage.SOURCES -> {
        val names = s.sourceOrder
            .filter { it in s.enabledSources }
            .map { org.eu.dinghongyu.autolyrics.lyric.LyricRepository.sourceName(it) }
        if (names.isEmpty()) tr("全部已禁用", "All disabled", "全部已停用") else names.joinToString(" → ")
    }

    SettingsPage.APPS ->
        if (s.blockedPackages.isEmpty()) tr("全部监听", "All apps", "全部監聽")
        else tr("${s.blockedPackages.size} 个已屏蔽", "${s.blockedPackages.size} blocked", "${s.blockedPackages.size} 個已封鎖")

    SettingsPage.ALIASES ->
        if (s.artistAliases.isEmpty()) tr("未添加", "None", "未新增")
        else tr("${s.artistAliases.size} 个歌手", "${s.artistAliases.size} artists", "${s.artistAliases.size} 位歌手")

    SettingsPage.ENGINE -> buildList {
        add(s.precisionMode.label)
        if (s.globalOffsetMs != 0L) {
            add(tr("偏移 ${s.globalOffsetMs}ms", "Offset ${s.globalOffsetMs} ms", "偏移 ${s.globalOffsetMs}ms"))
        }
    }.joinToString(" · ")

    // v1.19.58：高级页摘要给出最关键的「有效期」状态，
    // 不用点进去也能看出缓存是不是被设成了有限期。
    SettingsPage.ADVANCED -> buildList {
        add(
            if (s.cacheTtlDays <= 0) tr("缓存永久", "Cache permanent", "快取永久")
            else tr("缓存 ${s.cacheTtlDays} 天", "Cache ${s.cacheTtlDays} d", "快取 ${s.cacheTtlDays} 天")
        )
        if (s.cacheMaxFiles <= 0 && s.cacheMaxMegabytes <= 0) {
            add(tr("容量不限", "No size limit", "容量不限"))
        } else {
            add(tr("已限容量", "Size limited", "已限制容量"))
        }
    }.joinToString(" · ")

    // v1.19.63：音乐触感的摘要给「当前捕获状态」，这是用户最想一眼确认的。
    SettingsPage.LAB -> when {
        !s.hapticsEnabled -> tr("已关闭", "Off", "已關閉")
        else -> {
            val intensity = when (s.hapticsIntensity) {
                0 -> tr("轻柔", "Light", "輕柔")
                2 -> tr("强烈", "Strong", "強烈")
                else -> tr("适中", "Medium", "適中")
            }
            intensity
        }
    }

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
    onOpenPage: (SettingsPage) -> Unit = {},
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp, end = 16.dp, bottom = 40.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item { PageBody(page, permTick, onOpenPage) }
    }
}

/** 各二级页的正文。由 [SettingsSubPageContent] 包在 LazyColumn 里。 */
@Composable
private fun PageBody(page: SettingsPage, permTick: Int, onOpenPage: (SettingsPage) -> Unit) {
    val settings by SettingsStore.settings.collectAsState()
    Column {
        when (page) {
            // v1.19.52：外观页是「外观相关设置」的集散地；原显示方式页并入其中。
            SettingsPage.APPEARANCE -> AppearancePage(onOpenPage)
            SettingsPage.LYRIC_PAGE -> LyricPageSettings()
            SettingsPage.OVERLAY -> OverlaySettings()
            SettingsPage.SOURCES -> SourceSettings()
            SettingsPage.APPS -> BlockedAppsPage(permTick)
            SettingsPage.ALIASES -> ArtistAliasesPage()
            SettingsPage.ENGINE -> EngineSettings()
            SettingsPage.ADVANCED -> AdvancedPage()
            SettingsPage.LAB -> MusicHapticsPage()
            SettingsPage.ABOUT -> AboutPage()
        }
    }
}