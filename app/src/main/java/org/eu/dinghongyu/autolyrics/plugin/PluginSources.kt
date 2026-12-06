/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.eu.dinghongyu.autolyrics.lyric.LyricRepository
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import java.io.File

/**
 * 已安装插件的登记入口。
 *
 * ## 只交出「能被回退链使用」的插件
 *
 * 一个插件要能被当成歌词源，必须同时具备两个能力：
 * `searchSongs` 与 `getLyrics` —— 少任何一个都跑不完「先搜候选、再取词」
 * 这条链。只声明了搜索的插件（比如纯封面源）不在这里返回，
 * 否则它会进入回退链、每次都白跑一次搜索。
 *
 * ## 默认关闭
 *
 * 插件 id 不在用户启用集合里就不进回退链。理由不只是省流量：
 * 这些源的版权状态与合规责任各不相同，应当是用户自己选择的，
 * 而不是升级 App 之后凭空多出几次网络请求。
 */
object PluginSources {

    /** 插件安装根目录（`filesDir/plugins`）。 */
    private const val DIR = "plugins"

    /**
     * 插件集合的版本号。
     *
     * 设置页的两个地方要看插件列表：「插件」页本身，以及「歌词源」页的
     * 排序列表。后者只在进入页面时扫一次目录，若不用这个信号，
     * 会出现「刚装完插件，切到歌词源页却看不到它」—— 而目录确实已经变了。
     */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** 插件安装根目录。安装器、注册表、订阅更新都必须用同一个，不要各写一份。 */
    fun root(appContext: android.content.Context): File = File(appContext.filesDir, DIR)

    /**
     * 读取「已安装且已启用」的插件，包装成歌词源。
     *
     * 每次调用都重新扫目录：插件目录只有几十个文件，扫一次是毫秒级，
     * 而缓存会引入「装了但列表里没有」这种最难查的状态
     * （与 [PluginRegistry] 不缓存的理由相同）。
     *
     * 在 `App.onCreate` 里调用一次；装/卸插件后需要再调一次并回填
     * [org.eu.dinghongyu.autolyrics.lyric.LyricRepository.setPluginSources]。
     */
    fun load(appContext: android.content.Context): List<PluginLyricSource> {
        val root = root(appContext)
        val enabled = SettingsStore.current().enabledSources
        if (enabled.isEmpty()) return emptyList()

        // 同一 id 在目录里理论上只会有一个版本（安装器升级时会清掉旧的），
        // 但「理论上」不值得赌：多版本会产出两个同 id 的源，回退链里
        // 就会出现两条一模一样的条目，而且哪个生效取决于扫描顺序。
        return PluginRegistry.scan(root)
            .filter { it.manifest.canSearch && it.manifest.canLyrics }
            .filter { it.id in enabled }
            .groupBy { it.id }
            .map { group -> group.value.maxByOrNull { it.manifest.versionCode } }
            .filterNotNull()
            .sortedBy { it.id }
            .map { PluginLyricSource(it) }
    }

    /**
     * 装、卸、启用、停用插件之后调用：重扫目录并回填回退链。
     *
     * 把这两步包在一起是有原因的：只刷列表不回填，症状是
     * **「插件明明启用了却完全没反应」**，而且不报任何错。
     * 与其让每个调用点自己记得写两行，不如只留一个入口。
     */
    fun reload(appContext: android.content.Context) {
        LyricRepository.setPluginSources(load(appContext))
        _revision.value++
    }

    /**
     * 已安装的全部插件（不论启用与否）。
     *
     * 给设置页用：关掉的插件也得显示出来，否则用户永远没法把它打开。
     */
    fun installed(appContext: android.content.Context): List<InstalledPlugin> =
        PluginRegistry.scan(root(appContext))
            .groupBy { it.id }
            .map { group -> group.value.maxByOrNull { it.manifest.versionCode } }
            .filterNotNull()
            .sortedBy { it.manifest.name }
}
