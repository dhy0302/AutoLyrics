/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/**
 * v1.19.54：自定义字体管理。
 *
 * ## 为什么要把字体复制到私有目录
 *
 * 用 SAF 选中的字体只是拿到了一个 `content://` Uri 的**临时读权限**。
 * 用户一旦在原位置删除/移动该文件，或重启后权限过期，App 就会读不到字体
 * 而静默回退——用户会以为「设置没生效」。
 * 复制一份到 `filesDir/fonts/` 之后，字体成了 App 自己的资产，
 * 与源文件是否还存在无关（用户要求：以防用户删除字体）。
 *
 * ## 为什么不做字体子集化 / 不打包内置字体
 *
 * 中文字体动辄 5~20MB，子集化需要额外的字形处理链路（fonttools 之类），
 * 在纯 Kotlin/Android 上代价过高。这里只做「原样复制 + 运行时按需加载」，
 * 体积由用户选的字体决定，App 自身不增大。
 *
 * ## 线程
 *
 * [install] / [remove] 会读写文件，必须放在 IO 线程调用（见外观页的
 * `Dispatchers.IO`）。[load] 只读一个已缓存的小文件，但在首帧读盘，
 * 因此对外只暴露 [family] 这个 Compose 状态，由 UI 观察。
 */
object CustomFont {

    /** 私有目录下的字体文件名（固定名：再装一次直接覆盖，不留垃圾）。 */
    private const val FILE_NAME = "custom_font"

    /** 当前已加载的字体家族；null = 用系统默认字体。 */
    var family: FontFamily? by mutableStateOf(null)
        private set

    /** 已安装字体在界面上的显示名（原文件名）；null = 未安装。 */
    var displayName: String? by mutableStateOf(null)
        private set

    /** 字体文件本体。 */
    private fun fontFile(ctx: Context): File = File(File(ctx.filesDir, "fonts"), FILE_NAME)

    /** 名字记录文件——原文件名写在这里，用于「删除自定义字体（字体名）」的展示。 */
    private fun nameFile(ctx: Context): File = File(File(ctx.filesDir, "fonts"), "custom_font.name")

    /**
     * 进程启动时调用一次：若私有目录已有字体则加载。
     *
     * 不放在 [App.onCreate] 会怎样：用户重启 App 后 [family] 是 null，
     * 界面回到系统字体，直到他再进一次外观页——这是典型的「设置没保存」观感。
     */
    fun restore(ctx: Context) {
        val f = fontFile(ctx)
        if (!f.exists()) return
        val loaded = runCatching { Typeface.createFromFile(f) }.getOrNull() ?: return
        family = FontFamily(loaded)
        displayName = runCatching { nameFile(ctx).readText().trim() }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: f.name
    }

    /**
     * 从 SAF Uri 安装字体：复制到私有目录并立即生效。
     *
     * @return 安装后的显示名（原文件名）；失败返回 null（调用方负责提示）。
     */
    fun install(ctx: Context, uri: Uri): String? {
        // 确保目录存在（mkdirs 返回 false 也可能是已存在，不视为失败）。
        File(ctx.filesDir, "fonts").mkdirs()
        val target = fontFile(ctx)
        val name = queryDisplayName(ctx, uri) ?: "custom_font"

        // 先清理旧字体，避免复制失败时留下半截文件——半截字体
        // Typeface.createFromFile 会抛异常，比没有字体更糟。
        target.delete()
        val ok = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
        }.isSuccess
        if (!ok || !target.exists() || target.length() == 0L) {
            target.delete()
            return null
        }

        // 校验：能解析成 Typeface 才算合法字体文件（用户可能选到改名的 zip）。
        val typeface = runCatching { Typeface.createFromFile(target) }.getOrNull()
        if (typeface == null) {
            target.delete()
            return null
        }

        runCatching { nameFile(ctx).writeText(name) }
        family = FontFamily(typeface)
        displayName = name
        return name
    }

    /** 删除已装字体（只删 App 私有目录里的副本，用户原文件不受影响）。 */
    fun remove(ctx: Context) {
        fontFile(ctx).delete()
        nameFile(ctx).delete()
        family = null
        displayName = null
    }

    /** 已安装字体的显示名；未安装返回 null。给维护页判断是否显示删除入口。 */
    fun installedName(ctx: Context): String? {
        if (!fontFile(ctx).exists()) return null
        return runCatching { nameFile(ctx).readText().trim() }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: "custom_font"
    }

    /** 查 SAF Uri 的文件名（用户看到的原始名字）。 */
    private fun queryDisplayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()
}