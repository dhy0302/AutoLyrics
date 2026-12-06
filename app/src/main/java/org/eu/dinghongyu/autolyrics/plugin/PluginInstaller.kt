/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * 把插件 ZIP 装到本机。
 *
 * ## 为什么不用 `ZipFile` 一把解压
 *
 * 插件包来自网上，条目名是攻击面。`../` 穿越、绝对路径、盘符、
 * 反斜杠分隔符、NUL 字节、超深目录、超大解压比 —— 这些都得边解边挡，
 * 而不是解完再检查（那时文件已经落在目标目录外面了）。
 *
 * 所以这里逐条目处理：**先校验名字，再决定写不写**，
 * 并且用 `canonicalPath` 做第二道防线（防符号链接与规范化绕过）。
 *
 * ## 目录布局
 *
 * ```
 * <root>/<pluginId>/<versionCode>/manifest.json
 *                                /source.js
 *                                /lib 下的各个 js
 * ```
 *
 * 注意：这里**不能**写带星号通配的路径。Kotlin 的块注释可以嵌套，
 * 注释正文里出现「斜杠 + 星号」会被词法器当成嵌套注释开始，
 * 一个 `*` `/` 收不回来，整段代码就都成了未闭合注释。
 *
 * 同一插件的旧版本会被整体删掉，不保留多版本 —— 升级失败时用户重装即可，
 * 留多版本只会在「当前跑的是哪一份」上制造歧义。
 */
object PluginInstaller {

    /** 解压后总大小上限（含所有插件）。 */
    const val MAX_ARCHIVE_BYTES = 30L * 1024 * 1024

    /** 单个插件目录上限。 */
    const val MAX_PLUGIN_BYTES = 5L * 1024 * 1024

    const val MAX_ENTRIES = 1000
    const val MAX_MANIFEST_BYTES = 128L * 1024

    /** 安装结果。 */
    data class Outcome(
        val installed: List<InstalledPlugin>,
        val skipped: List<Pair<String, String>>,
    )

    /**
     * 安装一个 ZIP。
     *
     * @param zip 本地文件（订阅下载的、或用户手动选的）
     * @param root 插件根目录，通常是 `filesDir/plugins`
     * @throws PluginFormatException 整包不可用（条目越界、没有 manifest、全部插件不合法）
     */
    fun install(zip: File, root: File): Outcome {
        if (!zip.isFile) throw PluginFormatException("插件包不存在")
        if (zip.length() > MAX_ARCHIVE_BYTES) {
            throw PluginFormatException("插件包过大（上限 ${MAX_ARCHIVE_BYTES / 1024 / 1024} MB）")
        }

        val staging = File(root, ".staging-${System.nanoTime()}")
        staging.mkdirs()
        try {
            unzipSafely(zip, staging)

            val manifests = findManifests(staging)
            if (manifests.isEmpty()) throw PluginFormatException("压缩包里没有找到 manifest.json")

            val installed = mutableListOf<InstalledPlugin>()
            val skipped = mutableListOf<Pair<String, String>>()

            for (m in manifests) {
                val pluginRoot = m.parentFile ?: continue
                val text = try {
                    readLimited(m, MAX_MANIFEST_BYTES)
                } catch (e: PluginFormatException) {
                    skipped += (pluginRoot.name to (e.message ?: "manifest 读取失败"))
                    continue
                }

                val manifest = try {
                    PluginManifests.parse(text)
                } catch (e: PluginFormatException) {
                    skipped += (pluginRoot.name to (e.message ?: "manifest 不合法"))
                    continue
                }

                // 入口必须真实存在，否则装上了也只会在运行时炸。
                if (!File(pluginRoot, manifest.entry).isFile) {
                    skipped += (manifest.id to "入口文件不存在：${manifest.entry}")
                    continue
                }

                val size = dirSize(pluginRoot)
                if (size > MAX_PLUGIN_BYTES) {
                    skipped += (manifest.id to "插件过大（${size / 1024} KB，上限 ${MAX_PLUGIN_BYTES / 1024} KB）")
                    continue
                }

                val target = File(File(root, manifest.id), manifest.versionCode.toString())
                target.parentFile?.let { old ->
                    // 同一插件的旧版本整体清掉，避免多版本并存
                    if (old.isDirectory) old.listFiles()?.forEach { it.deleteRecursively() }
                }
                target.deleteRecursively()
                target.parentFile?.mkdirs()
                copyDir(pluginRoot, target)

                installed += InstalledPlugin(manifest, target)
            }

            if (installed.isEmpty()) {
                val reason = skipped.firstOrNull()?.second ?: "没有可安装的插件"
                throw PluginFormatException(reason)
            }
            return Outcome(installed, skipped)
        } finally {
            staging.deleteRecursively()
        }
    }

    /* ------------------------------------------------------------------ */
    /*  解压                                                              */
    /* ------------------------------------------------------------------ */

    private fun unzipSafely(zip: File, dest: File) {
        val destCanonical = dest.canonicalPath + File.separator
        var total = 0L
        var entries = 0

        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries++
                if (entries > MAX_ENTRIES) throw PluginFormatException("压缩包条目过多（上限 $MAX_ENTRIES）")

                val name = entry.name
                PluginManifests.requireSafePath(name, "压缩包条目")

                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }

                val target = File(dest, name)
                // 第二道防线：规范化后必须仍在目标目录内
                if (!target.canonicalPath.startsWith(destCanonical)) {
                    throw PluginFormatException("压缩包条目逃出安装目录：$name")
                }
                target.parentFile?.mkdirs()

                FileOutputStream(target).use { out ->
                    val buf = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_ARCHIVE_BYTES) {
                            throw PluginFormatException("插件包解压后过大（上限 ${MAX_ARCHIVE_BYTES / 1024 / 1024} MB）")
                        }
                        out.write(buf, 0, n)
                    }
                }
                zis.closeEntry()
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /*  目录工具                                                          */
    /* ------------------------------------------------------------------ */

    private fun findManifests(dir: File, depth: Int = 0): List<File> {
        if (depth > 8) return emptyList()
        val out = mutableListOf<File>()
        dir.listFiles()?.sortedBy { it.name }?.forEach { f ->
            if (f.isDirectory) {
                // 跳过 .staging 之类隐藏目录
                if (!f.name.startsWith(".")) out += findManifests(f, depth + 1)
            } else if (f.name == "manifest.json") {
                out += f
            }
        }
        return out
    }

    private fun readLimited(file: File, limit: Long): String {
        if (file.length() > limit) throw PluginFormatException("manifest.json 过大")
        return file.readText(Charsets.UTF_8)
    }

    private fun dirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun copyDir(from: File, to: File) {
        to.mkdirs()
        from.listFiles()?.forEach { f ->
            val dest = File(to, f.name)
            if (f.isDirectory) {
                // 嵌套插件目录不跟着走：一个包里的多个插件各自独立安装
                if (File(f, "manifest.json").isFile) return@forEach
                copyDir(f, dest)
            } else {
                dest.parentFile?.mkdirs()
                f.copyTo(dest, overwrite = true)
            }
        }
    }
}
