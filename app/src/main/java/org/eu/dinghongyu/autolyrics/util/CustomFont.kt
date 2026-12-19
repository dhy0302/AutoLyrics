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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
     * 把已解析的 [Typeface] 包成带**字重声明**的 FontFamily（v1.19.172）。
     *
     * ## 为什么不能直接 `FontFamily(typeface)`
     *
     * 那个重载只登记**一个字重**（默认 400/W400）。而本项目大量使用
     * `FontWeight.Bold`（当前歌词行、悬浮窗标题、工具栏文案…），
     * Compose 在家族里找不到 W700 字型时只能做**合成加粗**
     *（在字形轮廓外描一层），效果比真 Bold 弱 ——
     * 用户反馈的「字体有点细」正是这个观感。
     *
     * ## 现在的做法：按多档字重登记**同一个字体文件**
     *
     * ```kotlin
     * FontFamily(
     *     Font(file, FontWeight.Normal),
     *     Font(file, FontWeight.Medium),
     *     Font(file, FontWeight.SemiBold),
     *     Font(file, FontWeight.Bold),
     * )
     * ```
     *
     * 这样每一档都有**明确的字型**可匹配，Compose 不再走合成加粗路径。
     *
     * ## 为什么传 `File` 而不是已解析的 `Typeface`
     *
     * 当前 Compose 版本的 `Font` 只有 `File` / `String+AssetManager` /
     * `ParcelFileDescriptor` 等重载，**没有 `Typeface` 重载**
     *（CI 编译报"None of the following candidates is applicable"
     * 时列出了全部候选，可以确认）。传 `File` 反而更合适：
     * 懒加载、按需解码，不必在 `restore()` 里先做一次 `createFromFile`。
     *
     * ⚠️ 这不会让单字重字体凭空多出真 Bold 字形 —— 字体文件里没有 W700 时，
     * 四档拿到的仍是同一份轮廓，屏幕上不会变粗。它消除的是
     * **合成加粗带来的畸变/发虚**（笔画被描边后边缘变糊，反而显得更细）。
     */
    private fun familyOf(file: File): FontFamily = FontFamily(
        Font(file, FontWeight.Normal),
        Font(file, FontWeight.Medium),
        Font(file, FontWeight.SemiBold),
        Font(file, FontWeight.Bold),
    )

    /**
     * 进程启动时调用一次：若私有目录已有字体则加载。
     *
     * 不放在 [App.onCreate] 会怎样：用户重启 App 后 [family] 是 null，
     * 界面回到系统字体，直到他再进一次外观页——这是典型的「设置没保存」观感。
     */
    fun restore(ctx: Context) {
        val f = fontFile(ctx)
        if (!f.exists()) return
        // 先确认文件真的能解析成字体（用户可能选到改名的 zip / 损坏文件）。
        // 解析失败就不设置 family，界面保持系统字体，而不是崩在排版阶段。
        runCatching { Typeface.createFromFile(f) }.getOrNull() ?: return
        family = familyOf(f)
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

        // ⭐ v1.19.95（第七轮 8）：**安全替换** —— 先写临时文件，全部校验通过才换。
        //
        // ## 修复前的破坏性顺序
        //
        // ```
        // target.delete()                              // ① 先删旧字体
        // input.copyTo(target.outputStream())          // ② 再拷新字体
        // ```
        //
        // ①② 之间任何失败都会让用户**丢失原来的字体**：
        //  · SAF 读失败（用户撤销了权限、文件被移走）
        //  · 磁盘满 / 复制中断
        //  · 进程被杀（换字体时退到后台被系统回收）
        //  · 新文件是改名的 zip，`Typeface.createFromFile` 抛异常
        //
        // 自定义字体属于**用户数据**。装新的失败不该毁掉正在用的。
        //
        // ## 现在的顺序
        //
        // ```
        // 1. 写到 fonts/custom_font.tmp（独立文件，不碰正式文件）
        // 2. 校验：存在、非空
        // 3. 校验：Typeface.createFromFile(tmp) 能解析
        // 4. 以上都过 → renameTo(target) 原子替换
        // 5. 元数据（名字）最后写，且失败也不影响字体本身可用
        // ```
        //
        // `renameTo` 在同一文件系统内是原子的（都写在 `filesDir/fonts` 下），
        // 所以正式文件任何时刻都是"完整旧版本"或"完整新版本"，不存在半截。
        //
        // rename 失败时**不做 fallback 覆盖**（那会退回破坏性行为）：
        // 删临时文件、保留原字体、返回 null 让调用方提示失败。
        val tmp = File(target.parentFile, target.name + ".tmp")
        // 清掉上一次可能残留的临时文件（进程被杀会留下）
        runCatching { tmp.delete() }

        val copied = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
                true
            } ?: false
        }.getOrDefault(false)
        if (!copied || !tmp.exists() || tmp.length() == 0L) {
            runCatching { tmp.delete() }
            return null    // ← 原字体**原封不动**
        }

        // 校验：能解析成 Typeface 才算合法字体文件（用户可能选到改名的 zip）。
        val typeface = runCatching { Typeface.createFromFile(tmp) }.getOrNull()
        if (typeface == null) {
            runCatching { tmp.delete() }
            return null    // ← 原字体仍然不动
        }

        // 全部校验通过 → 替换。
        //
        // ## 为什么先备份再换（而不是直接删旧的）
        //
        // `File.renameTo` 在 Java 里**不保证覆盖已存在文件**
        //（取决于底层文件系统，Android 上多数会失败）。
        // 所以必须先腾出目标名 —— 但那一步会让"旧字体已删、新字体还没就位"。
        //
        // 解法：**先把旧字体改名成 .bak**（而不是删掉），
        // 新字体就位成功后再删 .bak；若新字体就位失败，把 .bak 改回去。
        //
        // 这样"原字体始终可用"是**可恢复的**，而不是"尽量少丢"：
        // 任何一个失败点都能回到原状态。
        val backup = File(target.parentFile, target.name + ".bak")
        val hadOld = target.exists()
        if (hadOld) {
            runCatching { backup.delete() }            // 清上次残留
            if (!target.renameTo(backup)) {
                // 连备份都做不到：放弃这次安装，**一个字都不动**
                runCatching { tmp.delete() }
                return null
            }
        }

        if (!tmp.renameTo(target)) {
            // 新字体就位失败 → 把旧字体改回来，恢复原状
            runCatching { tmp.delete() }
            if (hadOld) runCatching { backup.renameTo(target) }
            return null
        }

        // 新字体已就位，删掉备份（失败也无害，只是个多余文件）
        if (hadOld) runCatching { backup.delete() }

        runCatching { nameFile(ctx).writeText(name) }
        // 用**已就位的正式文件**构造家族（不是 tmp、也不是 typeface）：
        // 与 [restore] 走同一条路径，避免"装完能用、重启后不能用"这类分叉。
        family = familyOf(target)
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