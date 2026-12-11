/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

/**
 * v1.19.54：就地双语翻译。
 *
 * ## 用法
 *
 * ```kotlin
 * Text(tr("清理缓存", "Clear cache", "清理快取"))
 * Text(tr("已清理 %s", "Cleared %s", "已清理 %s").format(size))
 * ```
 *
 * 中文在前、英文在后，两种语言紧挨着写——这是整个方案的**核心取舍**：
 * 不用 key 表，就不会出现「key 拼错查不到」「改了中文忘改英文」
 * 「英文串错位到别条」这三类经典 i18n bug。
 *
 * ## 为什么不是 @Composable
 *
 * 大量调用点位于 `when` 分支、`listOf(...)` 构造、`Toast.makeText` 等
 * **非 Composable 上下文**。若签名带 `@Composable`，这些位置全部编译不过。
 * 这里改成读一个普通全局变量 [currentLanguage]（由 UI 根节点在语言变化时写入），
 * 于是任何位置都能调。
 *
 * 代价：语言切换时，普通变量不会触发重组。所以根节点额外提供一个
 * CompositionLocal（[LocalLanguageTick]）作为**重组触发器**——
 * 语言变化 → tick 自增 → 整个界面重组 → 所有 tr() 重新求值。
 *
 * ## 英文缺失时
 *
 * `en` 传 null 表示「这条没打算翻译」（例如纯技术标识、URL）。
 * 此时返回中文原文，而不是空串——宁可显示中文也不要显示空白。
 */
object I18n {

    /** 当前生效语言（true = 英文）。由 UI 根节点在组合时写入。 */
    @Volatile
    var english: Boolean = false

    /**
     * v1.19.62：是否使用台湾惯用繁体。
     *
     * 与 [english] 互斥。为 true 时 tr() 取第三参数 zhTw；
     * 第三参数缺失则回退简体原文（而不是简→繁字形转换——
     * 台湾用词与简体不同，「快取」不是「缓存」的字形变化）。
     */
    @Volatile
    var traditional: Boolean = false

    /** 语言切换的代数，作为重组触发器。 */
    @Volatile
    var tick: Int = 0

    /** 系统语言是否为中文（跟随系统时用）。 */
    fun systemIsChinese(): Boolean {
        val tag = Locale.getDefault().language
        return tag.startsWith("zh")
    }
}

/**
 * 语言版本号：读它能让调用方在语言切换时重组。
 *
 * 只有**需要跟随语言变化重算**的 Composable 才需要读；
 * 普通 tr() 调用在父层重组时自然重新求值。
 */
val LocalLanguageTick = staticCompositionLocalOf { 0 }

/**
 * 取当前语言的文案。简体在前、英文居中、台湾繁体在后。
 *
 * @param zh 简体中文文案（必填，也是其它语言缺失时的兜底）
 * @param en 英文文案；null = 不翻译，直接显示中文
 * @param zhTw 台湾惯用繁体文案；null = 该条尚未翻译，繁体模式回退简体。
 *   发版前由 scripts/check_i18n.py 强制检查所有 tr() 都必须带齐三语。
 */
fun tr(zh: String, en: String? = null, zhTw: String? = null): String = when {
    I18n.english && en != null -> en
    I18n.traditional && zhTw != null -> zhTw
    else -> zh
}

/**
 * 带格式参数的版本。
 *
 * Java 的 `String.format` 对 `%s` 占位符友好，且中英文语序不同的场合
 * 可以各自决定占位符位置（例如「已清理 %s」/ "%s cleared"）——
 * 这是不用字符串拼接的原因：拼接顺序写死就没法适配英文语序。
 */
fun tr(zh: String, en: String?, zhTw: String?, vararg args: Any?): String =
    String.format(tr(zh, en, zhTw), *args)

/** Composable 里读一下语言代数，强制本节点在语言切换时重组。 */
@Composable
@ReadOnlyComposable
fun languageTick(): Int = LocalLanguageTick.current