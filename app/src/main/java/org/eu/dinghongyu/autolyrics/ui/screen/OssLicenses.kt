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
 *
 * 上述三个项目同样收录在 [OSS_REFERENCES] 里，会显示在 App 的「开源许可」页 ——
 * GPL-3.0 §5(d) 要求保留署名，只写在源码注释里等于没署。
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import org.eu.dinghongyu.autolyrics.i18n.tr

/**
 * 开源许可清单的数据模型与数据表。
 *
 * ## 为什么手写而不用 AboutLibraries 库
 *
 * 常见的做法是引入 `com.mikepenz:aboutlibraries`，让它在构建时扫描
 * Gradle 依赖并生成列表。但本项目有两个不适合：
 *
 *  1. **它自己就是一个要署名的开源库**，加了它这份清单里还得再列自己一行，
 *     有点讽刺。
 *  2. 它要求 Gradle 插件在构建期生成 JSON 资源，会和本项目已有的
 *     AGP 9 + Kotlin 2.4 + Compose 1.12 这套版本组合产生额外的兼容风险——
 *     为了一个纯展示页面去动构建链路，不划算。
 *
 * ## 版本号的来源
 *
 * **直接依赖**的版本号逐条抄自 `app/build.gradle.kts` 的 `dependencies`，
 * 带 BOM 解析结果的另在条目里注明。**传递依赖**的版本取自依赖声明方
 * 的 POM（例如 activity-compose 1.13.0 要求 core-ktx ≥ 1.18.0）——
 * Gradle 冲突消解取最高版本，所以这里写的是实际生效的下限。
 *
 * ⚠️ 两类都只覆盖「用户能感知到、且有独立项目主页」的库，不是完整的依赖树。
 * 升级依赖时记得同步这里（v1.19.53 随构建链升级全面刷新过一次）。
 */

/** 一个开源库条目。 */
internal data class OssLib(
    /** 展示名，例如 "SaltUI"。 */
    val name: String,
    /** Maven 坐标，同一项目的多个构件用 " / " 并列。 */
    val artifact: String,
    /**
     * 实际使用的版本号。
     *
     * 为 null 表示这不是代码依赖，而是解析流程的参考实现——
     * 它们没有「本项目用的版本」这回事，版本号列出来反而误导。
     */
    val version: String?,
    /** 许可证全称。 */
    val license: String,
    /** 项目主页 / 仓库。 */
    val url: String,
    /** 一句话说明它在本项目里干什么用（中文）。 */
    val usage: String,
    /**
     * v1.19.58：英文说明。
     *
     * 留成可空而不是必填，是为了让「刚加进来、还没来得及翻译」的条目
     * 不会编译失败——渲染时回退到中文（[displayUsage]），
     * 界面上表现为这一条仍是中文，而不是整页崩掉或出现空白。
     * 目前所有条目都已补齐。
     */
    val usageEn: String? = null,
    /**
     * 繁体中文说明（v1.21.2 补）。
     *
     * 同样可空：缺失时 [displayUsage] 回退简体，界面上这一条仍是中文，
     * 而不是空白行。
     */
    val usageZhTw: String? = null,
) {
    /** 按当前语言取说明；缺失时逐级回退，避免出现空白行。 */
    val displayUsage: String
        get() = tr(usage, usageEn, usageZhTw)
}

/**
 * 本项目通过 Gradle 依赖实际使用的开源库。
 *
 * ## 收录标准
 *
 *收录的是**用户能感知到、且有独立项目主页**的，分三类：
 *
 *  - `dependencies` 里点名声明的（SaltUI、OkHttp、Coil、AndroidX 全家桶等）
 *  - 构成了主要功能基础的（Compose、协程、Palette）
 *  - 随依赖树带进来的独立第三方（Accompanist、Material Components、Guava）
 *
 * AndroidX 的内部模块（`foundation-layout`、`collection-jvm` 之类）成百上千，
 * 全部列出只会淹没真正需要致谢的第三方，故不列。
 *
 * `debugImplementation` 的 `ui-tooling` 不在列表里 —— 它只进调试包，
 * 发布出去的 APK 里不存在，署它名属于虚假声明。
 */
private val OSS_LIBS: List<OssLib> = listOf(
    OssLib(
        name = "SaltUI",
        artifact = "salt-ui / salt-ui-android",
        version = "2.0.10",
        license = "Apache License 2.0",
        url = "https://github.com/Moriafly/SaltUI",
        usage = "应用主题容器（SaltTheme）与歌词页组件的设计语言来源；",
        usageZhTw = "應用主題容器（SaltTheme）與歌詞頁元件的設計語言來源；" +
            "流光背景的合成管线也是对 SaltPlayer 的逆向复刻",
        usageEn = "Design language for the theme container (SaltTheme) and lyrics-page components; the flowing-background pipeline is also a reverse-engineered reproduction of SaltPlayer",
    ),
    OssLib(
        name = "Miuix",
        artifact = "top.yukonga.miuix.kmp:miuix-ui-android",
        version = "0.9.3",
        license = "Apache License 2.0",
        url = "https://github.com/compose-miuix-ui/miuix",
        usage = "「Miuix 风格」界面风格的卡片、开关与主题配色（MIUI/HyperOS 观感）",
        usageZhTw = "「Miuix 風格」介面風格的卡片、開關與主題配色（MIUI/HyperOS 觀感）",
        usageEn = "Cards, switches and theme colours for the \"Miuix style\" interface style (MIUI/HyperOS look)",
    ),
    OssLib(
        name = "Jetpack Compose",
        artifact = "androidx.compose.ui:ui / ui-tooling-preview",
        version = "1.12.1",
        license = "Apache License 2.0",
        url = "https://developer.android.com/jetpack/compose",
        usage = "全部界面基于它构建，版本由 Compose BOM 2026.09.00 统一管理",
        usageZhTw = "全部介面基於它建構，版本由 Compose BOM 2026.09.00 統一管理",
        usageEn = "Every screen is built on it; the version is unified by Compose BOM 2026.09.00",
    ),
    OssLib(
        name = "Compose Material 3",
        artifact = "androidx.compose.material3:material3",
        version = "1.4.0",
        license = "Apache License 2.0",
        url = "https://developer.android.com/jetpack/compose/designsystems/material3",
        usage = "设置页与歌词页的 Material 3 主题、控件与对话框实现；",
        usageZhTw = "設定頁與歌詞頁的 Material 3 主題、控件與對話框實作；" +
            "「Material 3 Expressive」风格的动效参数取自其 expressive 规范",
        usageEn = "Material 3 theming, controls and dialogs for the settings and lyrics pages; the \"Material 3 Expressive\" motion parameters come from its expressive spec",
    ),
    OssLib(
        name = "Compose Multiplatform",
        artifact = "org.jetbrains.compose",
        version = "1.7.0-alpha03",
        license = "Apache License 2.0",
        url = "https://github.com/JetBrains/compose-multiplatform",
        usage = "SaltUI 依赖链引入的 JetBrains 版 Compose 产物，本项目未直接声明",
        usageZhTw = "SaltUI 依賴鏈引入的 JetBrains 版 Compose 產物，本專案未直接宣告",
        usageEn = "The JetBrains build of Compose pulled in via the SaltUI dependency chain; not declared directly by this project",
    ),
    OssLib(
        name = "AndroidX Core KTX",
        artifact = "androidx.core:core-ktx",
        version = "1.18.0",
        license = "Apache License 2.0",
        url = "https://developer.android.com/jetpack/androidx/releases/core",
        usage = "Kotlin 扩展函数与向后兼容的系统 API（版本随 activity-compose 1.13.0 的要求提升）",
        usageZhTw = "Kotlin 擴充函式與向後相容的系統 API（版本隨 activity-compose 1.13.0 的要求提升）",
        usageEn = "Kotlin extension helpers and backward-compatible platform APIs (version raised to meet activity-compose 1.13.0)",
    ),
    OssLib(
        name = "AndroidX Lifecycle",
        artifact = "androidx.lifecycle:lifecycle-runtime-ktx / -compose",
        version = "2.9.4",
        license = "Apache License 2.0",
        url = "https://developer.android.com/jetpack/androidx/releases/lifecycle",
        usage = "生命周期感知的状态与协程作用域，界面状态按生命周期启停订阅",
        usageZhTw = "生命週期感知的狀態與協程作用域，介面狀態按生命週期啟停訂閱",
        usageEn = "Lifecycle-aware state and coroutine scopes; UI subscriptions start and stop with the lifecycle",
    ),
    OssLib(
        name = "AndroidX Activity Compose",
        artifact = "androidx.activity:activity-compose",
        version = "1.13.0",
        license = "Apache License 2.0",
        url = "https://developer.android.com/jetpack/androidx/releases/activity",
        usage = "Activity 与 Compose 的桥接；预测性返回手势的进度回调也由它提供",
        usageZhTw = "Activity 與 Compose 的橋接；預測性返回手勢的進度回呼也由它提供",
        usageEn = "Bridges Activity and Compose; also provides the predictive-back gesture progress callback",
    ),
    OssLib(
        name = "AndroidX SavedState",
        artifact = "androidx.savedstate:savedstate-ktx",
        version = "1.2.1",
        license = "Apache License 2.0",
        url = "https://developer.android.com/jetpack/androidx/releases/savedstate",
        usage = "界面状态在进程被系统回收重建后的恢复",
        usageZhTw = "介面狀態在行程被系統回收重建後的復原",
        usageEn = "Restores UI state after the process is reclaimed and recreated by the system",
    ),
    OssLib(
        name = "AndroidX Palette",
        artifact = "androidx.palette:palette-ktx",
        version = "1.0.0",
        license = "Apache License 2.0",
        url = "https://developer.android.com/jetpack/androidx/releases/palette",
        usage = "从专辑封面提取主色，用于歌词高亮与背景基调",
        usageZhTw = "從專輯封面擷取主色，用於歌詞高亮與背景基調",
        usageEn = "Extracts dominant colours from album art for lyric highlighting and the background base tone",
    ),
    OssLib(
        name = "OkHttp",
        artifact = "okhttp",
        version = "4.12.0",
        license = "Apache License 2.0",
        url = "https://github.com/square/okhttp",
        usage = "向酷狗、网易云、Lrclib、酷我、QQ 音乐请求歌词与专辑封面",
        usageZhTw = "向酷狗、網易雲、Lrclib、酷我、QQ 音樂請求歌詞與專輯封面",
        usageEn = "Requests lyrics and album art from Kugou, NetEase, Lrclib, Kuwo and QQ Music",
    ),
    OssLib(
        name = "Coil",
        artifact = "coil-compose",
        version = "2.6.0",
        license = "Apache License 2.0",
        url = "https://github.com/coil-kt/coil",
        usage = "专辑封面的异步加载与磁盘缓存",
        usageZhTw = "專輯封面的非同步載入與磁碟快取",
        usageEn = "Asynchronous loading and disk caching of album art",
    ),
    OssLib(
        name = "Material Components for Android",
        artifact = "material",
        version = "1.10.0",
        license = "Apache License 2.0",
        url = "https://github.com/material-components/material-components-android",
        usage = "Material3 主题与部分控件的基础实现（随 SaltUI 依赖链引入）",
        usageZhTw = "Material3 主題與部分控件的基礎實作（隨 SaltUI 依賴鏈引入）",
        usageEn = "Base implementation of the Material3 theme and some controls (pulled in via the SaltUI dependency chain)",
    ),
    OssLib(
        name = "Kotlin Coroutines",
        artifact = "kotlinx-coroutines-android / -core",
        version = "1.9.0",
        license = "Apache License 2.0",
        url = "https://github.com/Kotlin/kotlinx.coroutines",
        usage = "歌词抓取、播放状态轮询、逐字动画时钟的异步调度",
        usageZhTw = "歌詞抓取、播放狀態輪詢、逐字動畫時鐘的非同步排程",
        usageEn = "Scheduling for lyric fetching, playback polling and the word-by-word animation clock",
    ),
    OssLib(
        name = "Kotlin Standard Library",
        artifact = "kotlin-stdlib",
        version = "2.4.21",
        license = "Apache License 2.0",
        url = "https://github.com/JetBrains/kotlin",
        usage = "语言运行时",
        usageZhTw = "語言執行階段",
        usageEn = "Language runtime",
    ),
    OssLib(
        name = "Guava ListenableFuture",
        artifact = "listenablefuture",
        version = "1.0",
        license = "Apache License 2.0",
        url = "https://github.com/google/guava",
        usage = "OkHttp 依赖链带入的占位接口，本项目未直接调用",
        usageZhTw = "OkHttp 依賴鏈帶入的佔位介面，本專案未直接呼叫",
        usageEn = "Placeholder interfaces dragged in by the OkHttp dependency chain; not called directly here",
    ),
)

/**
 * 歌词格式解析流程参考过的开源项目。
 *
 * ## 为什么必须出现在 App 里
 *
 * 此前这三个项目只写在源码头部注释与 README 的致谢表里，装App 的用户在
 * 「开源许可」页看不到 —— 而其中两个是 GPL-3.0。GPL-3.0 §5(d) 要求
 * 「以合理方式标注作品的版权，并保留版权声明」，只藏在源码注释里对
 * 最终用户不构成署名。
 *
 * ## 到底用到了什么程度
 *
 * **仅用于理解协议与格式**。所有解析器（`KrcParser` / `YrcParser` /
 * `QrcParser` / `LyricParser`）均为本项目独立实现，以正则重新写出，
 * 未复制上述项目的源代码。这也是本项目选择 GPL-3.0 发布的原因之一。
 */
private val OSS_REFERENCES: List<OssLib> = listOf(
    OssLib(
        name = "lx-music-desktop",
        artifact = "lyswhut/lx-music-desktop",
        version = null,
        license = "Apache License 2.0",
        url = "https://github.com/lyswhut/lx-music-desktop",
        usage = "KRC 解密流程参考：base64 → 去 krc1 头 → 16 字节密钥循环异或 → zlib",
        usageZhTw = "KRC 解密流程參考：base64 → 去 krc1 頭 → 16 位元組密鑰循環互斥或 → zlib",
        usageEn = "Reference for the KRC decryption flow: base64 → strip the krc1 header → 16-byte key cyclic XOR → zlib",
    ),
    OssLib(
        name = "ESLyric-LyricsSource",
        artifact = "Robotxm/ESLyric-LyricsSource",
        version = null,
        license = "GNU General Public License v3.0",
        url = "https://github.com/Robotxm/ESLyric-LyricsSource",
        usage = "KRC 解密的交叉验证，以及 YRC 逐字格式的参考",
        usageZhTw = "KRC 解密的交叉驗證，以及 YRC 逐字格式的參考",
        usageEn = "Cross-check for KRC decryption and reference for the YRC word-level format",
    ),
    OssLib(
        name = "QQMusicApi",
        artifact = "jsososo/QQMusicApi",
        version = null,
        license = "GNU General Public License v3.0",
        url = "https://github.com/jsososo/QQMusicApi",
        usage = "第三方歌词网关的接口契约参考",
        usageZhTw = "第三方歌詞閘道的介面契約參考",
        usageEn = "Interface-contract reference for third-party lyric gateways",
    ),
    OssLib(
        name = "Metrolist",
        artifact = "MetrolistGroup/Metrolist",
        version = null,
        license = "GNU General Public License v3.0",
        url = "https://github.com/MetrolistGroup/Metrolist",
        usage = "播放器流动背景的形态参考：模糊封面 + 暗色蒙层；",
        usageZhTw = "播放器流動背景的形態參考：模糊封面 + 暗色遮罩；" +
            "本项目采用网格扭曲 + 平移缩放的独立实现",
        usageEn = "Shape reference for the player's flowing background: blurred cover plus dark overlay; this project uses its own implementation based on mesh warping with pan and zoom",
    ),
    OssLib(
        name = "LDDC",
        artifact = "chenmozhijin/LDDC",
        version = null,
        license = "GNU General Public License v3.0",
        url = "https://github.com/chenmozhijin/LDDC",
        usage = "酷我歌词加密协议与 `[kuwo:xxx]` 逐字换算的协议参考；",
        usageZhTw = "酷我歌詞加密協定與 `[kuwo:xxx]` 逐字換算的協定參考；" +
            "其 `tripledes.py` 亦为 QQ QRC 解密的同族实现",
        usageEn = "Protocol reference for Kuwo's lyric encryption and the `[kuwo:xxx]` word-level conversion rule; its `tripledes.py` is the same family of implementation as the QQ QRC decryption",
    ),
    OssLib(
        name = "Lyrico-Plugins",
        artifact = "Replica0110/Lyrico-Plugins",
        version = null,
        license = tr("上游未声明许可证（仅作协议参考）", "No upstream license declared (protocol reference only)", "上游未聲明授權（僅供協定參考）"),
        url = "https://github.com/Replica0110/Lyrico-Plugins",
        usage = "酷我加密通道与 QQ QRC 解密的协议参考（酷我协议上游注明源自 LDDC 的 KwApi.kt）；本项目为 Kotlin 重写，未复制其代码",
        usageZhTw = "酷我加密通道與 QQ QRC 解密的協定參考（酷我協定上游註明源自 LDDC 的 KwApi.kt）；本專案為 Kotlin 重寫，未複製其程式碼",
        usageEn = "Protocol reference for Kuwo's encrypted channel and QQ QRC decryption (the Kuwo protocol notes upstream that it derives from LDDC's KwApi.kt); this project is a Kotlin rewrite and copies no code",
    ),
)

/** 供「开源许可」页渲染「本应用使用了以下开源项目」分组。 */
internal fun ossLibs(): List<OssLib> = OSS_LIBS

/** 供「开源许可」页渲染「解析流程参考」分组。 */
internal fun ossReferences(): List<OssLib> = OSS_REFERENCES