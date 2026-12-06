/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import android.content.Context
import java.io.File
import java.io.FileOutputStream

/**
 * 随 APK 分发的内置插件。
 *
 * ## 为什么要有这一层
 *
 * 插件原本只能从 GitHub 下载，而国内网络下 Releases 经常连不上 ——
 * 结果是「装了 App 却一个歌词源都没有」。把常用源放进 assets，
 * 首次启动直接装到插件目录，断网也能用；之后它们就是**普通插件**，
 * 走同一套启停、卸载、订阅更新逻辑。
 *
 * ## 卸载后不会被复活
 *
 * 用户卸载内置插件时写下"已移除"标记，下次启动跳过它。
 * 否则「卸载 → 重启 App → 又回来了」会让用户以为卸载功能坏了。
 * 想用回来可以在插件页点「恢复内置」。
 *
 * ## 已安装的插件一律不动
 *
 * 只要插件目录里已经有同 id 的插件，无论它来自订阅更新还是手动安装，
 * 都不用 assets 里的旧版本覆盖 —— 那会把用户升级过的版本降级回去。
 */
object BundledPlugins {

    private const val ASSET_DIR = "bundled"
    private const val PREFS_NAME = "autolyrics_bundled_plugins"
    private const val PREFIX_REMOVED = "removed:"

    /** assets 里所有内置插件的 id（文件名去掉 .zip），按 id 排序。 */
    fun assetIds(ctx: Context): List<String> =
        (ctx.assets.list(ASSET_DIR) ?: emptyArray())
            .filter { it.endsWith(".zip") }
            .map { it.removeSuffix(".zip") }
            .sorted()

    fun isBundled(ctx: Context, id: String): Boolean = id in assetIds(ctx)

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isRemoved(ctx: Context, id: String): Boolean =
        prefs(ctx).getBoolean(PREFIX_REMOVED + id, false)

    /** 用户卸载内置插件时调用，防止下次启动又装回来。 */
    fun markRemoved(ctx: Context, id: String) {
        prefs(ctx).edit().putBoolean(PREFIX_REMOVED + id, true).apply()
    }

    /** 清掉移除标记并重新安装。返回装好的插件；失败返回 null。 */
    fun restore(ctx: Context, id: String): InstalledPlugin? {
        if (!isBundled(ctx, id)) return null
        prefs(ctx).edit().remove(PREFIX_REMOVED + id).apply()
        return installOne(ctx, id, PluginSources.root(ctx))
    }

    /**
     * 首次启动安装所有未移除、且本机还没有的内置插件。
     *
     * @return 本次**新装**的插件 id。只有这些才需要默认启用 ——
     *   已存在的插件可能是用户手动关掉的，不能擅自打开。
     */
    fun installAll(ctx: Context): List<String> {
        val root = PluginSources.root(ctx)
        val installed = ArrayList<String>()
        for (id in assetIds(ctx)) {
            if (isRemoved(ctx, id)) continue
            // 订阅更新或手动装的高版本一律保留，不用包内的旧版本降级覆盖。
            if (PluginRegistry.find(root, id) != null) continue
            if (installOne(ctx, id, root) != null) installed += id
        }
        return installed
    }

    private fun installOne(ctx: Context, id: String, root: File): InstalledPlugin? {
        val tmp = File(ctx.cacheDir, "bundled-$id.zip")
        return try {
            FileOutputStream(tmp).use { out ->
                ctx.assets.open("$ASSET_DIR/$id.zip").use { it.copyTo(out) }
            }
            val outcome = PluginInstaller.install(tmp, root)
            outcome.installed.firstOrNull { it.id == id }
        } catch (_: Exception) {
            // 单个内置包坏了不能拖垮启动，其余插件照常装。
            null
        } finally {
            tmp.delete()
        }
    }
}
