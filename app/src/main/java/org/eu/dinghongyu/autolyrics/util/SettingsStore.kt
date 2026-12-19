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

package org.eu.dinghongyu.autolyrics.util

import android.content.Context
import org.eu.dinghongyu.autolyrics.data.AppLanguage
import org.eu.dinghongyu.autolyrics.data.PlayerThemeMode
import org.eu.dinghongyu.autolyrics.data.PrecisionMode
import org.eu.dinghongyu.autolyrics.data.UiStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 全部用户偏好。改任何一项都会立即落盘并通知所有观察者。 */
/**
 * 已下线的歌词源。读回旧配置时按此过滤，
 * 避免歌词源页出现不存在的幽灵条目。
 *
 * v1.18.18：QQ 音乐重新接入（改用明文 LRC 路径），从名单中移除。
 * 若将来再下线某个源，把它的 id 加回来即可。
 */
private val REMOVED_SOURCES = emptySet<String>()

/**
 * v1.19.1：默认顺序改为「QQ → 网易云 → 酷狗 → 酷我 → Lrclib」。
 *
 * 与 v1.8.1 同一套逻辑：只有当磁盘里的顺序**恰好等于某个历史默认值**
 * （说明用户从没手动调过）才重排；自己拖过的顺序一概保留。
 */
private const val KEY_ORDER_MIGRATED_V1191 = "orderMigratedV1191"

/** 出现过的历史默认顺序；命中任一即视为「用户没手动调过」。 */
private val HISTORICAL_DEFAULT_ORDERS = listOf(
    listOf("netease", "kugou", "lrclib"),
    listOf("kugou", "netease", "lrclib"),
    listOf("kugou", "netease", "lrclib", "kuwo", "qq"),
)

/**
 * v1.11.5：默认主题从夜间改为白天。
 *
 * 同样的问题——光改 [Settings.darkMode] 的默认值，对**已装过旧版**的老用户
 * 是无效的：他们磁盘里已经写着 `"darkMode": true`，`optBoolean` 会照读不误。
 * 结果就是"我明明更新了怎么还是夜间"。
 *
 * 但不能对老用户无脑改回白天：他把界面**主动**切成夜间，说明他就是喜欢深色，
 * 替他改回去等于无视用户自己的选择。
 *
 * 所以需要一个「用户是否主动点过那个太阳/月亮按钮」的标记：
 *  - 标记为true  → 尊重用户选择，原样保留
 *  - 标记为 false → 他从来没表达过偏好，按新默认走（白天）
 *
 * 与 KEY_ORDER_MIGRATED_V181 同构，都是「一次性判断 + 标记已迁移」。
 */
private const val KEY_DARK_TOUCHED = "darkModeTouchedV115"

data class Settings(
    /** 桌面悬浮窗歌词 */
    val overlayEnabled: Boolean = true,
    // v1.18.7：原 `notificationEnabled`（通知栏歌词开关）已删除。
    //
    // 通知栏不再显示歌词，功能与开关一起删掉。
    // **但通知本身仍在**—— 它是 `LyricsForegroundService` 的前台身份载体，
    // 也是桌面歌词的开启/关闭入口，撤掉等于自断保活。
    // 持久化键「notify」也不再读写（与 v1.12.6 删「inapp」同一做法）。
    //
    // v1.12.6：原`inAppEnabled`（App 内歌词页开关）已删除。
    // 它从未被任何逻辑读取，只在设置页与调试页摘要里显示，
    // 是个不起作用的装饰开关；App 内歌词页是主界面，恒定开启。
    // 持久化键「inapp」也不再读写。

    /** 歌词源的回退顺序（元素为 LyricSource.id） */
    val sourceOrder: List<String> = DEFAULT_ORDER,
    /** 实际启用的源；未启用的源会被跳过 */
    val enabledSources: Set<String> = DEFAULT_ORDER.toSet(),

    /** 悬浮窗字号 */
    val fontSizeSp: Float = 18f,
    /** 悬浮窗相对顶部的纵向位置（px） */
    val overlayY: Int = 120,
    /** 悬浮窗锁定后不可拖动、点击穿透 */
    val overlayLocked: Boolean = false,
    /** 悬浮窗透明背景（不渲染半透明底框，纯文字叠加在任意画面上） */
    val overlayTransparentBg: Boolean = false,
    /** 悬浮窗字体颜色（ARGB 整型，默认白色），调色盘可调 */
    val overlayTextColor: Int = 0xFFFFFFFF.toInt(),
    /**
     * 悬浮窗歌词显示模式：
     *  - "current"：仅显示当前句；
     *  - "current_next"：显示当前句 + 下一句（不再显示上一句）。
     */
    val overlayLineMode: String = "current_next",

    /**
     * 悬浮窗歌词是否逐字输出（卡拉 OK 式逐字染色）。
     * 关掉则拿到逐字歌词也按整行高亮。与歌词页的 [wordByWordEnabled] 相互独立。
     */
    val overlayWordByWord: Boolean = true,

    /**
     * v1.19.180：当前生效的自定义字体 id（对应 `fonts/f-<id>.ttf`）。
     *
     * null = 用系统默认字体。字体本体由 [CustomFont] 管理，
     * 这里只存"选中了哪一个"—— 切换字体因此只是改一个字符串，
     * 不搬文件、也不重建除 FontFamily 之外的东西。
     *
     * ⚠️ 它可能与磁盘状态不一致（用户在文件管理器里清了 App 数据、
     * 或旧版本留下的 id 已不存在）。[CustomFont.refresh] 找不到就当没设，
     * 静默退回系统字体，**不报错** —— 字体缺失不该阻断启动。
     */
    val customFontId: String? = null,

    /**
     * v1.19.180：自定义字体的**字重档位**（100..900，步长 100）。
     *
     * 400 = Normal，即"不平移"。它作用于整条 Typography
     * （见 `Theme.autoLyricsTypography`），不是逐处覆盖 fontWeight ——
     * 那样会被各组件自己的 `FontWeight.Bold` 顶掉。
     *
     * 存数值而不是枚举：滑条天然是连续的，存 Int 便于直接对应档位，
     * 将来加档也不必改持久化格式。
     */
    val customFontWeight: Int = 400,

    /**
     * 手动锁定的歌词源（trackKey → sourceId）。
     * 设置后该曲目只从该源取词，忽略默认的自动回退顺序。
     * 在「歌词源」页搜索后用「用此源」写入，可随时清除。
     */
    val sourceOverride: Map<String, String> = emptyMap(),

    /**
     * 手动锁定的具体候选（trackKey → candidateId）。
     * 与 [sourceOverride] 配合：指定后直接取该候选，不再按得分自动选最佳。
     */
    val sourceOverrideCandidate: Map<String, String> = emptyMap(),

    /**
     * v1.15.0：**用户自填**的歌手别名（播报名 → 该歌手在各平台的其他叫法）。
     *
     *## 为什么需要它
     *
     * 同一个歌手在不同平台的元数据里名字不同，于是用播报名去搜会扑空：
     * ```
     * 周兴哲   网易云=周兴哲    酷狗=Eric周兴哲    Lrclib=周兴哲
     * 福禄寿   网易云=福禄寿    酷狗=福禄寿FloruitShow
     * ```
     * 命中与否取决于「哪一家的写法恰好和播报方一致」，纯属运气。
     *
     * ## 它只用于「搜候选」，不用于「认定同一人」
     *
     * 这是本机制最重要的纪律：`[LyricRepository.score]` 永远拿
     * **播报原名**与候选的歌手名比对，别名不会参与打分。
     *
     * 原因是别名可能填错。若让别名也参与「认定」，
     * 一次错误映射就会让**别的歌手的候选**被判为同一个人——
     * 拿错歌词远比取不到歌词糟糕。
     * 所以别名只是「多搜几遍」，最终认定仍走原有的相似度逻辑。
     *
     * ## 一个歌手可以有多个别名
     *
     * 值是列表而非单个字符串：三个平台各叫一个名字时全都能填。
     *
     * ## 与内置表的关系
     *
     * 用户表**优先级更高**：同一个播报名两边都有时，
     * 用用户填的（见 [ArtistAliases]）。内置表只是保守起步的默认值，
     * 填错了用户能覆盖。
     */
    val artistAliases: Map<String, List<String>> = emptyMap(),

    /** **歌词页**是否显示译文 */
    val showTranslation: Boolean = true,
    /** **桌面悬浮窗**是否显示译文；与 [showTranslation] 相互独立 */
    val overlayTranslation: Boolean = false,
    /** 全局歌词偏移（毫秒），正=歌词延后出现 */
    val globalOffsetMs: Long = 0L,

    /**
     * **A：关闭进度平滑滤波**（v1.20.5）。
     *
     * ## 为什么需要这个开关
     *
     * 一阶低通（只 PRECISE 档开启）会带来约
     * `pollMs × (1-α)/α` 的**稳态滞后** —— 50ms 档实测约 93ms。
     * 真机诊断显示：时钟与播放位置只差 1ms，
     * 而用户仍感觉逐字"比实际唱得慢" —— 滞后就发生在平滑这一步。
     *
     * 关掉它，PRECISE 从"50ms 轮询 + 93ms 平滑"变成"50ms 轮询"，
     * 反而**快于** STANDARD。代价是失去对播放器上报抖动的过滤。
     *
     * 默认关闭（保持现状）—— 这是行为改变，必须由用户主动选择。
     */
    val lagFixNoSmoothing: Boolean = false,

    /**
     * **B：保留平滑但补偿实测滞后**（v1.20.5）。
     *
     * 与 [lagFixNoSmoothing] 的区别：这里保留抖动过滤，
     * 再用**实测**的滞后量做前馈补偿。
     *
     * ⚠️ 补偿量**不是常量**：`PlaybackMonitor` 在每次 `smooth` 时
     * 测量 `raw - smoothed` 并取 EMA，因此每首歌、每次播放
     * （甚至每次改档位）都是重新测出来的。
     *
     * 代价：seek 之后约 350ms 内会轻微超前（前馈假设稳态，
     * 而跳变后的几帧不是）。
     *
     * 两个开关同时开启时 [lagFixNoSmoothing] 优先 ——
     * 没有平滑就没有滞后需要补偿。
     */
    val lagFixCompensate: Boolean = false,

    /** 进度刷新精度档位 */
    val precisionMode: PrecisionMode = PrecisionMode.STANDARD,
    /** 拿到逐字歌词时是否做卡拉 OK 式逐字染色（**歌词页**）；关掉则一律整行高亮 */
    val wordByWordEnabled: Boolean = true,
    /** 歌词页是否启用流动背景（关闭则为静态磨砂封面） */
    val fluidBackground: Boolean = true,
    /**
     * v1.8.2：暂停播放时冻结背景动画。
     *
     * 背景是全屏 GPU 运算，一直开着即使暂停也不停。多数时候暂停意味着
     * 「不看了」，冻住它能省下可观的电量。默认开启——这是省电的保守选择。
     */
    val freezeBackdropOnPause: Boolean = true,
    /**
     * **歌词页**高亮色（已唱歌词/ 逐字擦亮的亮色）；未唱色由它按比例派生。
     *
     * v1.19.32：改回**单一自选色**。v1.19.31 曾按全局白天/夜间分成两套，
     * 但那不是 Salt 的做法 —— Salt 是播放页主题自带字色（见 [PlayerTheme]），
     * 与全局深浅色无关，字色跟着播放页主题走，用户只在这一处调色。
     * 取值 0 表示「不覆盖，用主题自带的字色」。
     *
     * 注意 [overlayTextColor]（悬浮窗）不在本次范围内，仍是独立的单一自选色。
     */
    val inAppTextColor: Int = 0,
    /**
     * **歌词页主题选取方式**（跟随全局 / 强制深色 / 强制浅色）。
     *
     * v1.19.34：默认跟随全局白天/夜间 —— 设置页右上角那个太阳/月亮切到
     * 白天，歌词页就是浅色流光；切到夜间就是深色流光。也可手动强制。
     *
     * 实际生效的主题由 [playerThemeMode].resolve(darkMode) 求出。
     */
    val playerThemeMode: PlayerThemeMode = PlayerThemeMode.FOLLOW_GLOBAL,
    /** **歌词页**歌词字号（sp） */
    val inAppFontSizeSp: Float = 21f,
    /** 歌词页精简模式：隐藏封面/歌名/歌手/进度条，只留歌词 */
    val inAppMinimal: Boolean = false,
    /**
     * v1.17.0：歌词页是否保持屏幕常亮。
     *
     * 用 `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON` 实现 ——
     * 它只影响本App 自己的窗口，不会去改系统级的「屏幕超时」设置，
     * 离开歌词页自动失效，不需要手动恢复。
     *
     * 默认关闭：常亮是耗电大户，只有真的拿它当桌面歌词本用的人才需要。
     */
    val keepScreenOn: Boolean = false,

    /**
     * v1.8.3：**处于歌词页时自动隐藏桌面悬浮窗**（普通模式与精简模式都算）。
     *
     * 理由很直接：歌词页本身就是全屏展示同一首歌词，
     * 此时桌面上再飘一个悬浮窗是同一份内容出现两次 —— 挡别的 App、
     * 截屏时也入镜。默认开启。
     *
     * 这是**临时隐藏**，不会改动 [overlayEnabled] 这个持久开关：
     * 离开歌词页（退到后台、跳去别的设置页）后悬浮窗会按原开关状态回来。
     * 早先版本如果直接去改 `overlayEnabled`，用户切走 App 后会发现
     * 悬浮窗"莫名其妙没了"，还得自己去设置里重新打开。
     */
    val hideOverlayInLyricsPage: Boolean = true,

    /** 暂停时自动隐藏悬浮窗 */
    val autoHideOnPause: Boolean = true,
    /** 黑名单模式：名单内的应用不监听 */
    val blockedPackages: Set<String> = emptySet(),

    /**
     * v1.8.1：夜间模式开关。`true` = 夜间（墨黑底+ 象牙白字），`false` = 白天（米白底 + 深墨字）。
     *
     * v1.11.5 起**默认白天**（此前默认夜间）。理由：歌词页之外的界面（设置、
     * 关于、歌词源）都是浅底更耐看的信息型页面，夜间模式只是把同一套布局
     * 反相；真正需要深色的是歌词页，而它的背景本来就由封面流体渐变决定，
     * 跟这个开关无关。所以默认白天、想要暗色再手动切。
     *
     * 只影响 App 内的 Compose 界面（歌词页 / 设置页 / 歌词源页 / 悬浮窗外的所有页面）。
     * 桌面悬浮窗歌词是压在别的 App 之上的，永远用深底浅字（见 [overlayTextColor]），
     * 不跟这个开关走 —— 否则白底白字在别的 App 上会直接消失。
     */
    val darkMode: Boolean = false,

    /**
     * App 内界面风格。v1.19.53 起二选一（Material 3 Expressive / Miuix），
     * 默认 M3E（Salt 经典已删除——它与 M3E 太像）。
     *
     * 只作用于设置页、歌词源页等 App 内界面；歌词页与桌面悬浮窗不受影响
     * （见 [UiStyle] 的说明）。
     */
    val uiStyle: UiStyle = UiStyle.M3E,

    /**
     * v1.19.53：OLED 纯黑模式。夜间（darkMode = true）时把 App 内界面的
     * 背景从深灰换成纯黑（#000000），OLED 屏幕上黑色像素不发光，更省电。
     * 白天模式不受影响；歌词页与桌面悬浮窗不受影响。
     */
    val oledBlack: Boolean = false,

    /**
     * v1.19.53：歌词居中显示。`false`（默认）= 居左，与 Salt / Apple Music
     * 的阅读型排版一致；`true` = 每行水平居中（长句折行时两行都居中）。
     *
     * 只影响 App 内歌词页；桌面悬浮窗是压在别的 App 上的小窗，
     * 居中会让它看起来像弹窗而不是字幕条，故不变。
     */
    val lyricCentered: Boolean = false,

    /**
     * v1.19.54：夜间模式跟随系统。`true`（默认）= 由系统深色开关决定明暗，
     * 手动切白天/夜间时自动置 false；`false` = 用手动值 [darkMode]。
     *
     * 注意 [darkMode] 仍保留为「手动模式下用户选的值」——两者不能合并成一个
     * 三态字段，因为 SettingsStore 里大量代码在用 darkMode 的布尔语义
     * （主题、状态栏图标、miuix 配色），改动面太大且易错。
     */
    val darkModeFollowSystem: Boolean = true,

    /**
     * v1.19.54：App 显示语言。默认跟随系统（系统是中文显示中文，其余英文）。
     */
    val language: AppLanguage = AppLanguage.AUTO,

    // ---------------- v1.19.58：缓存规则（高级页可调） ----------------
    //
    // 全部用「0 = 无限」的约定，而不是 Int.MAX_VALUE：
    //  - 滑条上「无限」是独立的一档刻度，写 0 便于在 UI 里单独识别并显示「无限」；
    //  - 计算时统一走 [CachePolicy]，由它把 0 翻译成 Long.MAX_VALUE，
    //    避免每处调用点各写一遍判断。

    /**
     * 正缓存（成功取到歌词）的有效期，**单位：天**。0 = 永不过期（默认）。
     *
     * 用户要求把原来的 30 天默认改成无限：歌词不会因为时间而变得不正确，
     * 过期只会造成无谓的重新联网。想省流量/省空间的人可以自己调小。
     */
    val cacheTtlDays: Int = 0,

    /**
     * 负缓存（确认没有这首歌的歌词）的有效期，**单位：天**。0 = 永不过期。
     *
     * 默认 3 天（保留原行为）：负缓存过期太快会反复查同一首不存在的歌，
     * 太慢则新上架的歌词要等很久才被发现。
     */
    val cacheNegativeTtlDays: Int = 3,

    /**
     * 磁盘缓存文件数上限。0 = 不限。
     *
     * 默认 500。数量与体积是独立的两道闸门，任一越界都会按 mtime 淘汰最旧的。
     */
    val cacheMaxFiles: Int = 500,

    /** 磁盘缓存体积上限，**单位：MB**。0 = 不限。默认 20。 */
    val cacheMaxMegabytes: Int = 20,

    // ---------------- v1.19.63：音乐触感 ----------------
    //
    // 全部默认关闭（hapticsEnabled = false）：这个功能要授权 MediaProjection、
    // 常驻前台服务、持续读取音频，属于「重」功能，不能默认替用户开启。

    /** 音乐触感总开关。默认关。 */
    val hapticsEnabled: Boolean = false,

    /**
     * 强度档位：0 = 轻柔，1 = 适中（默认），2 = 强烈。
     *
     * 存 Int 而不是枚举，是为了让它直接进滑条/选项组而不必转换；
     * 取值范围由 UI 约束，读取时 coerceIn 兜底。
     */
    val hapticsIntensity: Int = 1,

    /**
     * 灵敏度 0~100，默认 50。
     *
     * 影响**触发门槛**（越高越容易触发），不影响振幅——
     * 与强度是两个正交的旋钮。
     */
    val hapticsSensitivity: Int = 50,

    /**
     * 歌词辅助回退是否启用，默认开。
     *
     * 含义：当完整音频捕获不可用（播放器禁止捕获/授权失效）时，
     * 用现有逐字歌词时间轴产生轻微触感。
     * 规格要求这只能作为**降级方案**，且界面上不能宣称是「音乐分析」。
     */
    val hapticsLyricFallback: Boolean = true,

    /**
     * 省电模式，默认关。
     *
     * 开启后降低分析频率、降低触感密度、暂停时停止读取音频。
     */
    val hapticsPowerSaving: Boolean = false,

    /**
     * v1.19.51：Monet 动态取色（Material You）。`true` 时 App 内 M3 配色
     * 跟随系统壁纸（`dynamicLight/DarkColorScheme`，Android 12+ 才有此 API；
     * Android 12 以下设备上即使为 true 也会回落到内置配色）。
     *
     * 只影响 MaterialTheme.colorScheme（设置页/歌词源页等 App 内界面的
     * 强调色与表面色）；SaltUI 组件配色与歌词页主题不受影响。
     * 默认开启（用户 2026-12-11 指定「请用 monet 颜色动态取色和强调色」）。
     */
    val dynamicColor: Boolean = true,

    /**
     * v1.19.51：预测性返回手势（Android 13+）。`true` 时在应用根层级
     * 按返回会触发系统的预测性返回动画（预览回桌面）；`false` 时行为
     * 回到旧版——按返回立即退出，无预测动画。
     *
     * 实现机制：manifest 开启 `enableOnBackInvokedCallback`，Compose 的
     * BackHandler（关闭覆盖页）经由 OnBackInvokedCallback 派发，天然兼容。
     * 关闭时注册一个永远启用的兜底 OnBackPressedCallback 直接 finish——
     * 有回调接住返回事件，系统就不播放预测动画，观感即「立即退出」。
     * Android 13 以下无此 API，开关不出现。
     * 默认开启（用户 2026-12-11 指定）。
     */
    val predictiveBack: Boolean = true,

    /**
     * v1.19.52：自定义强调色（ARGB）。`0` = 使用内置钢蓝（不覆盖主题配色）。
     *
     * 只在「动态取色」关闭（或设备低于 Android 12）时生效——开启动态取色时
     * 强调色由壁纸派生，自定义值被跳过（设置项保留，关掉 Monet 后自动恢复）。
     * 应用位置：M3 ColorScheme.primary（开关、标题、选中态等强调处）。
     */
    val accentColor: Int = 0,

    /**
     * v1.21.0：**界面点击触觉反馈**。默认关闭。
     *
     * ## 与「音乐触感」完全无关
     *
     * [hapticsEnabled] 那套是跟着音乐节奏输出触感（需要 MediaProjection、
     * 前台服务、持续读音频）；这里是**点 UI 控件时的一次轻震**。
     * 两者数据、通道、生命周期都独立，不要互相读取对方的开关。
     *
     * ## 为什么默认关闭
     *
     * 用户明确要求「默认状态关闭」。这也符合最小惊讶原则——
     * 震动是少数会被部分人视为干扰的反馈类型，不该替用户默认开启。
     *
     * ## 触发范围（有意收窄）
     *
     * 只覆盖 4 类「离散、低频、值得确认」的操作：开关切换、单选组选中、
     * 悬浮窗工具栏按钮、滑条跨过刻度。**不覆盖**滚动、页面转场、
     * 逐字歌词推进——那些要么高频，要么本身就是视觉反馈。
     */
    val uiHapticsEnabled: Boolean = false,
) {
    companion object {
        /**
         * 源优先级：酷狗 → 网易云 → Lrclib。
         *
         * v1.8.1 按用户要求把酷狗提到首位：
         *  - 酷狗 KRC 是**真正的逐字**格式（每字带起止时间），逐字歌词体验最好；
         *  - 匿名取词稳定，不限量词受授权曲目的影响。
         * 网易云降为第二（公开接口的 `lrc.lyric` 常常只是整行，
         *  真正的逐字 YRC 需要登录，而v1.8.0 已移除登录），Lrclib 作为末位兜底。
         *
         * v1.6.0 曾移除 QQ 音乐：官方网关对匿名请求有 IP 级限流，取词稳定性不足。
         */
        /**
         * 默认回退顺序（用户 2026-12-06 指定）：
         * QQ → 网易云 → 酷狗 → 酷我 → Lrclib。
         *
         * 依据是实测命中率：QQ 与网易云的逐字覆盖最好，放前面；
         * 酷狗次之；酷我按录音版本给词，命中不稳定；Lrclib 只做海外兜底。
         */
        val DEFAULT_ORDER = listOf("qq", "netease", "kugou", "kuwo", "lrclib")
    }
}

object SettingsStore {

    private const val PREF = "autolyrics"
    private const val KEY = "settings"

    /**
     * v1.12.1：落盘防抖时长（毫秒）。
     *
     * 取 300ms 是权衡：短到几乎察觉不到延迟（用户松手后很快就写盘了），
     * 长到足以把「一次拖动」合并成一次写入。
     */
    private const val SAVE_DEBOUNCE_MS = 300L

    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private lateinit var prefs: android.content.SharedPreferences

    /**
     * v1.12.1：待执行的落盘任务。
     *
     * 每次 [update] 都取消它并重新挂一个延迟任务，
     * 于是连续调用只有**最后一次**会真正写盘。
     */
    private var saveJob: kotlinx.coroutines.Job? = null

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        _settings.value = load()
    }

    /**
     * 串行化「读-改-写共享设置」的全部路径（v1.19.72 第三轮，第 8 项）。
     *
     * ## 修复前的竞态
     *
     * `_settings.value = block(_settings.value)` 是**读-改-写三步**：
     * ```
     * val old = _settings.value      // 读
     * val new = block(old)           // 改
     * _settings.value = new          // 写
     * ```
     * 两个线程同时 update 时：
     *   线程A 读 old → 线程B 读 old → A 写 newA → B 写 newB
     * → **A 的修改被 B 覆盖（丢更新）**
     *
     * 真实触发点：设置页拖滑块（主线程）+ 看门狗/服务里改设置（IO 线程）。
     * 表现是"刚调好的某一项莫名回退"。
     *
     * 注意：`MutableStateFlow` 本身保证**单个赋值**的原子与可见性，
     * 但它不保证「读 + 改 + 写」这三步整体原子。必须是互斥。
     */
    private val updateLock = Any()

    fun update(block: (Settings) -> Settings) {
        // 内存值立即更新 —— 这是关键：界面必须马上跟着变，
        // 用户拖校准滑块时要能看到歌词实时前后移动。
        // 防抖只针对「写磁盘」，绝不针对「改内存」。
        synchronized(updateLock) {
            _settings.value = block(_settings.value)
        }
        scheduleSave()
    }

    /**
     * v1.13.5：改内存并**立刻落盘**，跳过防抖。
     *
     * ## 什么时候该用
     *
     * 防抖是为「连续高频改动」设计的（拖校准滑块一次触发几十次）。
     * 但**低频且用户明确在意**的改动不该走那条路：
     * 调色板选色一年未必改一次，攒那 300ms 毫无收益，
     * 反而开出一个真实的丢失窗口 —— 选完色 300ms 内进程被系统回收，
     * 重开 App 颜色就退回了。App.onTerminate 在真机上根本不会被调用，
     * 平时只靠「离开所有 Activity 时 flush」兜底。
     *
     * 颜色这类改动就属于后者：宁可多写一次磁盘，也不能丢。
     */
    fun updateNow(block: (Settings) -> Settings) {
        synchronized(updateLock) {
            _settings.value = block(_settings.value)
        }
        flush()
    }

    /**
     * v1.12.1：把落盘推迟到「用户停下来」之后。
     *
     * ## 为什么需要
     * 旧实现是每次 [update] 立刻 [save]，而 [save] 要把30 个字段
     * 全量序列化成 JSON 再写 SharedPreferences。
     *
     * 最典型的场景是设置页的「全局偏移」滑块（`steps = 59`）：
     * 手指从最左拖到最右会触发**约 60 次** [update]，
     * 也就是 60 次全量序列化 + 60 次磁盘写。
     *
     * 更糟的是 [org.eu.dinghongyu.autolyrics.lyric.LyricEngine] 里
     * 位置流combine 了 `SettingsStore.settings`，
     * 于是每写一次盘就顺带让**整个歌词页重算一次**——
     * 拖动滑块时的卡顿与掉帧就是这么来的。
     *
     * ## 为什么不能简单改成「只在停止时才更新内存」
     * 那会让滑块失去实时反馈，拖起来完全没有反馈，
     * 用户根本没法「边拖边看」校准效果——而实时看效果正是这个滑块的用途。
     */
    /**
     * 串行化 saveJob 的替换（v1.19.72 第三轮，第 8 项）。
     *
     * ## 修复前
     *
     * `saveJob?.cancel(); saveJob = launch {...}` 无同步。两线程同时改设置时：
     *    A.cancel(旧) → B.cancel(旧) → A.launch(jobA) → B.launch(jobB)
     * → jobA 从未被取消，**两个 job 都在防抖后 save()**，
     * 两次全量序列化 + 两次磁盘写。
     *
     * 对 SharedPreferences 的并发 commit 本身是安全的（系统加锁），
     * 所以**不会损坏数据**，但会白做一次 IO —— 在拖滑块的场景下
     * 这些多余写会累积成卡顿。
     */
    private val saveLock = Any()

    private fun scheduleSave() {
        if (!::prefs.isInitialized) return
        synchronized(saveLock) {
            saveJob?.cancel()
            saveJob = AppScope.io.launch {
                delay(SAVE_DEBOUNCE_MS)
                save()
            }
        }
    }

    /**
     * 立刻落盘，忽略防抖。
     *
     * 给「进程即将退出」这类没有时间等防抖窗口的场景兜底，
     * 避免用户刚改完设置就划掉 App 导致丢失。
     */
    /**
     * 立刻落盘。
     *
     * ## v1.19.72 第三轮（第 8 项）：加锁 + 说明"为什么这里的 cancel 不够"
     *
     * `cancel()` 是**协作式**的：如果被取消的 job 已经进入 `save()`
     * （即已过了 delay），它不会被打断，会继续把这次写做完。
     * 于是 flush 的 `save()` 与那个 job 的 `save()` 会**并发执行**。
     *
     * 对 SharedPreferences 来说并发 commit 安全（系统内部加锁），
     * 所以这不是数据损坏问题，而是**重复 IO**。
     *
     * 真正的必要性在于 saveJob 字段本身：不加锁时两个线程的
     * `cancel + 置 null` 会交错，可能把对方刚创建的 job 变成孤儿
     * （字段被置 null 但 job 还在跑 → 永远无人取消）。
     * 加锁至少保证"字段与实际 job 一致"。
     */
    fun flush() {
        synchronized(saveLock) {
            saveJob?.cancel()
            saveJob = null
        }
        if (::prefs.isInitialized) save()
    }

    /**
     * 切换明暗主题。
     *
     * 走这个入口而不是在调用方直接 `update { it.copy(darkMode = ...) }`，
     * 是为了顺手把 [KEY_DARK_TOUCHED] 置true —— 这是「用户主动表达过偏好」
     * 的唯一来源。以后再改默认主题时，就不会把他 resetting 掉。
     */
    /**
     * 把主题**设为指定的目标明暗**，并关闭「跟随系统」（v1.19.72 第四轮，2.2）。
     *
     * ## 为什么不是"翻转 darkMode"
     *
     * 修复前是 `s.copy(darkMode = !s.darkMode, darkModeFollowSystem = false)` ——
     * 翻的是**手动值**，而界面表达的目标态由 [effectiveDark] 决定，两者不等价。
     *
     * 任务书指定的复现条件：系统夜间 + 跟随系统开 + 手动 `darkMode = false`
     *
     * 1. 按钮图标按 `effectiveDark = true` 显示"太阳"（表示点下去变浅色）
     * 2. 点击 → `darkMode = !false = true`，`followSystem = false`
     * 3. 结果 `effectiveDark = true` → **仍是深色，界面一点没变**
     *
     * 用户看到的就是"这个按钮是坏的"。
     *
     * ## 为什么需要调用方传 targetDark
     *
     * `SettingsStore` 是纯数据层，**不能**依赖 Compose 的 `isSystemInDarkTheme()`
     * （那是 Compose 运行时 API，且需要 Composition 上下文）。
     * 调用方（设置页 / 外观页）本来就持有 `effectiveDark`，传进来最直接。
     *
     * ## 为什么一次 update 写两个字段
     *
     * `copy()` 是一次性构造新对象，`_settings.value` 是一次赋值 ——
     * 不存在"已关跟随但还没改 darkMode"的中间状态。
     * 若分成两次 `update`，中间那一帧会让界面闪一下（跟随已关、明暗未变）。
     *
     * @param targetDark 目标状态：true = 深色，false = 浅色。
     *   应传 `!effectiveDark`（快捷按钮）或用户明确选择的值（外观页开关）。
     */
    fun setDarkTheme(targetDark: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_TOUCHED, true).apply()
        update { s ->
            s.copy(darkMode = targetDark, darkModeFollowSystem = false)
        }
    }

    /**
     * 切换明暗（v1.19.72 起标记为"语义不足"，新代码请用 [setDarkTheme]）。
     *
     * ## 为什么它不能继续用
     *
     * 它只能翻**手动值**，无法知道"当前实际主题"是什么。
     * 在「跟随系统 + 系统夜间 + 手动 false」这个组合下，
     * 翻转 `darkMode` 之后实际主题不变，用户感知为"点了没反应"。
     *
     * 保留这个函数只是为了不破坏可能存在的旧调用点；
     * 若无调用者，下个版本可删。
     */
    // 注：@Deprecated 的 message 是**编译期给开发者看的警告**，不是界面文案，
    // 所以用英文（也与项目里其它 @Deprecated 一致）。check_i18n.py 会把
    // 中文串字面量判为"未接入 tr()"，这里不该为它开白名单。
    @Deprecated(
        message = "Cannot express target state; use setDarkTheme(targetDark) instead",
        replaceWith = ReplaceWith("setDarkTheme(!effectiveDark)"),
    )
    fun toggleDarkMode() {
        prefs.edit().putBoolean(KEY_DARK_TOUCHED, true).apply()
        update { s ->
            s.copy(darkMode = !s.darkMode, darkModeFollowSystem = false)
        }
    }

    /**
     * 读出明暗偏好，处理「默认值变了但老配置还在」的情况。
     *
     * 判据只有一条：[KEY_DARK_TOUCHED]。
     *  - 用户**主动切过**（标记为 true）→ 尊重他的选择，原样返回磁盘上的值；
     *  - 从未切过 → 他没有表达过偏好，一律跟随新默认（白天 = false）。
     *
     * 「从未切过」也涵盖两种磁盘状态：老配置里根本没有 `darkMode` 字段
     * （v1.8.1 之前），或者有但值是旧默认的 true。两者都归为「无偏好」。
     *
     * 这个函数是幂等的：返回 false 之后即便磁盘上仍是 true，下次读还是 false，
     * 所以不需要额外的「已迁移」标记（不像 [KEY_ORDER_MIGRATED_V1191] 那样
     * 需要写回，因为这里的结果只取决于 touched 这一个布尔量）。
     */
    private fun resolveDarkMode(jo: JSONObject): Boolean {
        val touched = prefs.getBoolean(KEY_DARK_TOUCHED, false)
        return if (touched) jo.optBoolean("darkMode", false) else false
    }

    fun current(): Settings = _settings.value

    private fun load(): Settings {
        val raw = prefs.getString(KEY, null) ?: return Settings()
        return try {
            val jo = JSONObject(raw)
            val fallback = Settings()
            // 过滤已下线源的 id（见 REMOVED_SOURCES）。
            val storedOrder = jo.optJSONArray("order")?.toStringList()
                ?.filterNot { it in REMOVED_SOURCES }
                ?.takeIf { it.isNotEmpty() }
            // v1.8.1：旧默认顺序（网易云打头）。用户若从未手动调过顺序，
            // 就把它重排为新的默认；自己动过的保留。
            val looksUntouched = storedOrder != null && storedOrder in HISTORICAL_DEFAULT_ORDERS
            val orderMigrated = prefs.getBoolean(KEY_ORDER_MIGRATED_V1191, false)
            val order = when {
                storedOrder == null -> fallback.sourceOrder
                looksUntouched && !orderMigrated -> fallback.sourceOrder
                else -> storedOrder
            }
            if (!orderMigrated && (looksUntouched || storedOrder == null)) {
                prefs.edit().putBoolean(KEY_ORDER_MIGRATED_V1191, true).apply()
            }
            val enabled = jo.optJSONArray("enabled")?.toStringList()
                ?.filterNot { it in REMOVED_SOURCES }
                ?.toSet()
                ?.takeIf { it.isNotEmpty() } ?: fallback.enabledSources
            val blocked = jo.optJSONArray("blocked")?.toStringList()?.toSet() ?: emptySet()
            val mode = PrecisionMode.entries.getOrNull(jo.optInt("precision", 1))
                ?: fallback.precisionMode

            Settings(
                overlayEnabled = jo.optBoolean("overlay", true),
                sourceOrder = order,
                enabledSources = enabled,
                fontSizeSp = jo.optDouble("font", 18.0).toFloat(),
                overlayY = jo.optInt("overlayY", 120),
                overlayLocked = jo.optBoolean("locked", false),
                overlayTransparentBg = jo.optBoolean("transparentBg", false),
                overlayTextColor = jo.optInt("textColor", 0xFFFFFFFF.toInt()),
                overlayLineMode = jo.optString("lineMode").takeIf { it == "current" || it == "current_next" }
                    ?: fallback.overlayLineMode,
                overlayWordByWord = jo.optBoolean("overlayWordByWord", true),
                // 字体 id：空串/缺失都视为"未设置"。用 optString 的默认 null 会
                // 得到 "null" 字面量，所以显式判空。
                customFontId = jo.optString("customFontId", "").takeIf { it.isNotBlank() },
                // 字重：夹到合法档位，防止手改配置文件塞进 12345 这种值。
                customFontWeight = jo.optInt("customFontWeight", 400)
                    .let { w -> if (w in 100..900) (w / 100) * 100 else 400 },
                sourceOverride = jo.optJSONObject("override")?.toMap().orEmpty(),
                sourceOverrideCandidate = jo.optJSONObject("overrideCand")?.toMap().orEmpty(),
                artistAliases = jo.optJSONObject("artistAliases")?.toStringListMap().orEmpty(),
                showTranslation = jo.optBoolean("trans", true),
                overlayTranslation = jo.optBoolean("overlayTrans", false),
                globalOffsetMs = jo.optLong("offset", 0L),
                lagFixNoSmoothing = jo.optBoolean("lagFixNoSmoothing", false),
                lagFixCompensate = jo.optBoolean("lagFixCompensate", false),
                precisionMode = mode,
                wordByWordEnabled = jo.optBoolean("wordByWord", true),
                fluidBackground = jo.optBoolean("fluid", true),
                freezeBackdropOnPause = jo.optBoolean("freezeBackdrop", true),
                keepScreenOn = jo.optBoolean("keepScreenOn", false),
                // v1.19.32：恢复单一自选色。
                // 迁移链：v1.19.30 的单色 inAppTextColor → v1.19.31 的两套
                // (inAppTextColorLight/Dark) → 现在回到单色。
                // 取值 0 = 「用播放页主题自带的字色」（新默认）。
                //
                // ⚠️ 旧版本的**默认白**也算「没调过」，必须识别出来丢掉 ——
                // 否则升级后歌词色被钉死成白色，切浅色主题时白字压亮底，
                // 什么都看不清（用户实图反馈）。v1.19.30 默认 0xFFFFFFFF，
                // v1.19.31 两套默认 0xFFEBEEF1（夜间）/ 0xFF1E1715（白天）。
                inAppTextColor = jo.optInt("inAppTextColor", 0).let { legacy ->
                    val legacyIsDefault = legacy == 0 || legacy == 0xFFFFFFFF.toInt()
                    if (!legacyIsDefault) {
                        legacy
                    } else {
                        val darkCustom = jo.optInt("inAppTextColorDark", 0)
                        val lightCustom = jo.optInt("inAppTextColorLight", 0)
                        // v1.19.31 的默认值是 SaltUI 的 0xFFEBEEF1 / 0xFF1E1715，
                        // 那是「跟随主题的默认」，不算用户自定义 → 丢弃，用主题自带。
                        if (darkCustom != 0 && darkCustom != 0xFFEBEEF1.toInt()) darkCustom
                        else if (lightCustom != 0 && lightCustom != 0xFF1E1715.toInt()) lightCustom
                        else 0
                    }
                },
                // v1.19.34：旧版存的是 playerTheme（DARK/LIGHT 的 ordinal），
                // 迁移成新语义：旧的 DARK → 强制深色、LIGHT → 强制浅色；
                // 没有旧值 → 跟随全局。
                playerThemeMode = jo.optInt("playerThemeMode", -1).let { v ->
                    if (v >= 0) {
                        PlayerThemeMode.entries.getOrNull(v) ?: PlayerThemeMode.FOLLOW_GLOBAL
                    } else {
                        when (jo.optInt("playerTheme", -1)) {
                            0 -> PlayerThemeMode.DARK
                            1 -> PlayerThemeMode.LIGHT
                            else -> PlayerThemeMode.FOLLOW_GLOBAL
                        }
                    }
                },
                inAppFontSizeSp = jo.optDouble("inAppFont", 21.0).toFloat().coerceIn(12f, 40f),
                inAppMinimal = jo.optBoolean("inAppMinimal", false),
                hideOverlayInLyricsPage = jo.optBoolean("hideOverlayInLyrics", true),
                autoHideOnPause = jo.optBoolean("hidePause", true),
                blockedPackages = blocked,
                darkMode = resolveDarkMode(jo),
                // v1.19.48：界面风格。字符串持久化（非 ordinal），未知值回退 SALT。
                // v1.19.50：EMIL/GLASS 已删除——老配置里的 "glass"/"emil" 由
                // UiStyle.fromId 找不到对应枚举而自动回退 SALT，无需迁移代码。
                uiStyle = UiStyle.fromId(jo.optString("uiStyle")),
                // v1.19.51：Monet 取色与预测性返回。老配置缺键走默认值（均开）。
                dynamicColor = jo.optBoolean("dynamicColor", true),
                predictiveBack = jo.optBoolean("predictiveBack", true),
                accentColor = jo.optInt("accentColor", 0),
                oledBlack = jo.optBoolean("oledBlack", false),
                lyricCentered = jo.optBoolean("lyricCentered", false),
                darkModeFollowSystem = jo.optBoolean("darkFollowSystem", true),
                language = AppLanguage.fromId(jo.optString("language")),
                // v1.19.58：缓存规则。缺省值与 Settings 的默认值保持一致，
                // 老版本升级上来没有这几个键，必须落到同样的默认
                // （正缓存无限、负缓存 3 天、500 文件、20MB）。
                cacheTtlDays = jo.optInt("cacheTtlDays", 0),
                cacheNegativeTtlDays = jo.optInt("cacheNegativeTtlDays", 3),
                cacheMaxFiles = jo.optInt("cacheMaxFiles", 500),
                cacheMaxMegabytes = jo.optInt("cacheMaxMegabytes", 20),
                // v1.19.63：音乐触感。缺省与 Settings 默认值一致（全关）。
                hapticsEnabled = jo.optBoolean("hapticsEnabled", false),
                hapticsIntensity = jo.optInt("hapticsIntensity", 1),
                hapticsSensitivity = jo.optInt("hapticsSensitivity", 50),
                hapticsLyricFallback = jo.optBoolean("hapticsLyricFallback", true),
                hapticsPowerSaving = jo.optBoolean("hapticsPowerSaving", false),
                // v1.21.0：界面点击触觉。默认关（缺键时 false，与 Settings 默认一致）。
                // 键名刻意与 haptics* 区分开：那组是音乐触感，两者语义完全不同。
                uiHapticsEnabled = jo.optBoolean("uiHapticsEnabled", false),
                // v1.10.x 的 "liquidGlass" 键会被静默忽略：
                // 液态玻璃已整体移除，但老配置里还留着这个键，
                // 读出来丢掉即可（optInt 不用写，缺字段走默认值 0）。
            )
        } catch (_: Throwable) {
            // 配置损坏时回退默认值，避免 App 打不开
            Settings()
        }
    }

    private fun save() {
        val s = _settings.value
        val jo = JSONObject()
        jo.put("overlay", s.overlayEnabled)
        jo.put("order", JSONArray().apply { s.sourceOrder.forEach { put(it) } })
        jo.put("enabled", JSONArray().apply { s.enabledSources.forEach { put(it) } })
        jo.put("blocked", JSONArray().apply { s.blockedPackages.forEach { put(it) } })
        jo.put("font", s.fontSizeSp.toDouble())
        jo.put("overlayY", s.overlayY)
        jo.put("locked", s.overlayLocked)
        jo.put("transparentBg", s.overlayTransparentBg)
        jo.put("textColor", s.overlayTextColor)
        jo.put("lineMode", s.overlayLineMode)
        jo.put("overlayWordByWord", s.overlayWordByWord)
        // 字体 id 为 null 时不写键（而不是写 "null" 字符串）：
        // 读取侧判空即可，避免出现 "null" 这种能把 takeIf 骗过的值。
        s.customFontId?.let { jo.put("customFontId", it) } ?: jo.put("customFontId", "")
        jo.put("customFontWeight", s.customFontWeight)
        // v1.8.0：不再写入 cookies 键——登录功能已删除，
        // 这次保存会把老配置里残留的登录 Cookie 一并覆盖掉。
        val overrideJo = JSONObject()
        s.sourceOverride.forEach { (k, v) -> overrideJo.put(k, v) }
        jo.put("override", overrideJo)
        val overrideCandJo = JSONObject()
        s.sourceOverrideCandidate.forEach { (k, v) -> overrideCandJo.put(k, v) }
        jo.put("overrideCand", overrideCandJo)
        // v1.15.0：歌手别名。值是字符串数组，故用 JSONArray 套在 JSONObject 里。
        val aliasJo = JSONObject()
        s.artistAliases.forEach { (k, v) ->
            if (v.isNotEmpty()) aliasJo.put(k, JSONArray().apply { v.forEach { put(it) } })
        }
        jo.put("artistAliases", aliasJo)
        jo.put("trans", s.showTranslation)
        jo.put("overlayTrans", s.overlayTranslation)
        jo.put("offset", s.globalOffsetMs)
        jo.put("lagFixNoSmoothing", s.lagFixNoSmoothing)
        jo.put("lagFixCompensate", s.lagFixCompensate)
        jo.put("precision", s.precisionMode.ordinal)
        jo.put("wordByWord", s.wordByWordEnabled)
        jo.put("fluid", s.fluidBackground)
        jo.put("freezeBackdrop", s.freezeBackdropOnPause)
        jo.put("inAppTextColor", s.inAppTextColor)
        jo.put("playerThemeMode", s.playerThemeMode.ordinal)
        jo.put("inAppFont", s.inAppFontSizeSp.toDouble())
        jo.put("inAppMinimal", s.inAppMinimal)
        jo.put("keepScreenOn", s.keepScreenOn)
        jo.put("hideOverlayInLyrics", s.hideOverlayInLyricsPage)
        jo.put("hidePause", s.autoHideOnPause)
        jo.put("darkMode", s.darkMode)
        jo.put("uiStyle", s.uiStyle.id)
        // v1.19.51：Monet 取色与预测性返回开关
        jo.put("dynamicColor", s.dynamicColor)
        jo.put("predictiveBack", s.predictiveBack)
        jo.put("accentColor", s.accentColor)
        jo.put("oledBlack", s.oledBlack)
        jo.put("lyricCentered", s.lyricCentered)
        jo.put("darkFollowSystem", s.darkModeFollowSystem)
        jo.put("language", s.language.id)
        jo.put("cacheTtlDays", s.cacheTtlDays)
        jo.put("cacheNegativeTtlDays", s.cacheNegativeTtlDays)
        jo.put("cacheMaxFiles", s.cacheMaxFiles)
        jo.put("cacheMaxMegabytes", s.cacheMaxMegabytes)
        jo.put("hapticsEnabled", s.hapticsEnabled)
        jo.put("hapticsIntensity", s.hapticsIntensity)
        jo.put("hapticsSensitivity", s.hapticsSensitivity)
        jo.put("hapticsLyricFallback", s.hapticsLyricFallback)
        jo.put("hapticsPowerSaving", s.hapticsPowerSaving)
        jo.put("uiHapticsEnabled", s.uiHapticsEnabled)
        prefs.edit().putString(KEY, jo.toString()).apply()
    }

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { i -> optString(i).takeIf { it.isNotBlank() } }

    private fun JSONObject.toMap(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        keys().forEach { k -> optString(k).takeIf { it.isNotBlank() }?.let { out[k] = it } }
        return out
    }

    /**
     * v1.15.0：读回歌手别名（`{播报名: [别名, ...]}`）。
     *
     * 逐条用 [toStringList] 过滤掉空串，并丢掉解析后为空的条目——
     * 手写 JSON 很容易多打逗号或留空数组，不能让脏数据进来。
     */
    private fun JSONObject.toStringListMap(): Map<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        keys().forEach { k ->
            if (k.isBlank()) return@forEach
            val arr = optJSONArray(k) ?: return@forEach
            val list = arr.toStringList()
            if (list.isNotEmpty()) out[k] = list
        }
        return out
    }
}
