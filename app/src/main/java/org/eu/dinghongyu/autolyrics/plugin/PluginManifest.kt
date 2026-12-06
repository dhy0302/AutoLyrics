/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import org.json.JSONObject

/** manifest 不合法。消息直接给用户看，所以用中文写清楚是哪一项不对。 */
class PluginFormatException(message: String) : Exception(message)

/**
 * 一个可配置项，对应插件 manifest 里的 `configFields`。
 *
 * 只解析渲染需要的字段，`raw` 保留原始 JSON ——
 * 上游协议里还有 `options` / `group` / 校验规则等我们暂未用到的键，
 * 留着比丢掉好：将来加渲染类型时不用再改解析层。
 */
data class PluginConfigField(
    val key: String,
    val title: String,
    val summary: String,
    val type: String,
    val defaultValue: String,
    val raw: String,
)

/**
 * 插件 manifest。
 *
 * ## 为什么校验比看起来严
 *
 * 插件包是从网上来的，manifest 里每一个字段都可能被用来做路径拼接：
 * `entry` 会拼进安装目录、`includeDirs` 会被遍历、`icon` 会被读取。
 * 所以这里**不接受任何带 `..`、绝对路径、反斜杠的值**，
 * 宁可拒绝一个正常插件，也不让一个恶意包逃出插件目录。
 *
 * 校验规则对齐上游 Lyrico 的实现（`SourcePluginInstaller`）：
 *  - id 必须是反向域名
 *  - apiVersion 必须在 1..5
 *  - minHostApiVersion 不得高于本项目实现的宿主版本
 *  - entry 必须是 `.js` 且不逃逸
 */
data class PluginManifest(
    val id: String,
    val name: String,
    val versionCode: Int,
    val versionName: String,
    val author: String,
    val description: String,
    val apiVersion: Int,
    val minHostApiVersion: Int,
    /**
     * `script`（传统脚本，缺省）或 `module`（ES 模块）。
     *
     * 上游从 QQ 0.6.0 起引入 ESM，manifest 里写 `"scriptType": "module"`，
     * 并且约定这种情况 `minHostApiVersion` 必须 ≥ 5。ES 模块用
     * `import` 代替 `includeDirs`，两者的拼装方式完全不同
     * （见 [PluginRuntime] 的去壳拼接）。
     */
    val scriptType: String,
    val entry: String,
    val includeDirs: List<String>,
    val capabilities: Set<String>,
    val icon: String?,
    val configFields: List<PluginConfigField>,
    val updateUrl: String?,
    /** `i18n` 段落原样保留：locale → 资源文件相对路径。 */
    val locales: Map<String, String>,
    val defaultLocale: String?,
) {

    /** 是否是 ES 模块。Rhino 本身不支持 ESM，运行时靠去壳拼接兜住。 */
    val isEsm: Boolean get() = scriptType == "module"

    val canSearch: Boolean get() = CAP_SEARCH in capabilities
    val canLyrics: Boolean get() = CAP_LYRICS in capabilities
    val canCovers: Boolean get() = CAP_COVERS in capabilities

    companion object {
        const val CAP_SEARCH = "searchSongs"
        const val CAP_LYRICS = "getLyrics"
        const val CAP_COVERS = "searchCovers"

        /**
         * 本项目实现的宿主 API 版本。
         *
         * 上游 LrcShare/QQ 等插件声明的是 4，我们按 5 实现 ——
         * 声明 5 是为了将来接 API5 的结构化歌词扩展，
         * 但**没有实现的字段不会假装支持**：解析层只认它真能处理的载荷。
         */
        const val HOST_API_VERSION = 5

        private val ID_RE = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$""")
        private val KNOWN_CAPS = setOf(CAP_SEARCH, CAP_LYRICS, CAP_COVERS)

        /** 供 [PluginManifests] 复用，避免两处各写一份规则。 */
        internal fun isValidId(value: String): Boolean = ID_RE.matches(value)

        /** 未知能力直接忽略：上游将来加新能力时，旧宿主应当照常装、只是不提供那条路径。 */
        internal fun knownCapsOf(values: List<String>): Set<String> = values.filter { it in KNOWN_CAPS }.toSet()
    }
}

object PluginManifests {

    /**
     * 解析并校验 manifest 文本。
     *
     * @throws PluginFormatException 任何一项不合规，消息可直接展示给用户。
     */
    fun parse(text: String): PluginManifest {
        val jo = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw PluginFormatException("manifest.json 不是合法 JSON")
        }

        val id = jo.optString("id").trim()
        if (!PluginManifest.isValidId(id)) {
            throw PluginFormatException("插件 id 不合法（要求反向域名，如 com.example.source）：$id")
        }

        val apiVersion = jo.optInt("apiVersion", 1)
        if (apiVersion !in 1..5) {
            throw PluginFormatException("插件协议版本 $apiVersion 不受支持（仅支持 1..5）")
        }

        val minHost = jo.optInt("minHostApiVersion", 1)
        if (minHost > PluginManifest.HOST_API_VERSION) {
            throw PluginFormatException("插件要求宿主 API 版本 $minHost，本应用只支持到 ${PluginManifest.HOST_API_VERSION}")
        }

        val scriptType = jo.optString("scriptType", "script").trim().ifEmpty { "script" }
        if (scriptType != "script" && scriptType != "module") {
            throw PluginFormatException("scriptType 只能是 script 或 module：$scriptType")
        }
        // 上游 devkit 的同款校验：ES 模块是新宿主能力，声明周期得跟上。
        // 这条不满足说明 manifest 自相矛盾，装进去也跑不动。
        if (scriptType == "module" && minHost < 5) {
            throw PluginFormatException("ES 模块插件要求 minHostApiVersion ≥ 5（当前 $minHost）")
        }

        val entry = jo.optString("entry", "source.js").trim().ifEmpty { "source.js" }
        if (!entry.endsWith(".js")) throw PluginFormatException("入口文件必须是 .js：$entry")
        requireSafePath(entry, "入口文件")

        val includeDirs = jo.optJSONArray("includeDirs")?.let { arr ->
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        } ?: emptyList()
        includeDirs.forEach { requireSafePath(it, "包含目录") }

        val icon = jo.optString("icon").takeIf { it.isNotBlank() }
        icon?.let { requireSafePath(it, "图标") }

        // 缺省或空数组按旧插件处理：默认只会 searchSongs。
        val caps = jo.optJSONArray("capabilities")?.let { arr ->
            PluginManifest.knownCapsOf((0 until arr.length()).map { arr.optString(it) })
        }?.takeIf { it.isNotEmpty() } ?: setOf(PluginManifest.CAP_SEARCH)

        val configFields = jo.optJSONArray("configFields")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val key = o.optString("key").trim()
                if (key.isEmpty()) return@mapNotNull null
                PluginConfigField(
                    key = key,
                    title = o.optString("title", key),
                    summary = o.optString("summary", ""),
                    type = o.optString("type", "text"),
                    defaultValue = o.optString("defaultValue", ""),
                    raw = o.toString(),
                )
            }
        } ?: emptyList()

        val i18n = jo.optJSONObject("i18n")
        val locales = i18n?.optJSONObject("resources")?.let { res ->
            res.keys().asSequence().associateWith { res.optString(it) }
        } ?: emptyMap()
        // 这些路径将来会拼到插件目录上去读文件，和 entry/icon 一样必须校验。
        locales.values.forEach { requireSafePath(it, "本地化资源") }

        return PluginManifest(
            id = id,
            name = jo.optString("name", id).trim().ifEmpty { id },
            versionCode = jo.optInt("versionCode", 0),
            versionName = jo.optString("versionName", "0"),
            author = jo.optString("author", ""),
            description = jo.optString("description", ""),
            apiVersion = apiVersion,
            minHostApiVersion = minHost,
            scriptType = scriptType,
            entry = entry,
            includeDirs = includeDirs,
            capabilities = caps,
            icon = icon,
            configFields = configFields,
            updateUrl = jo.optString("updateUrl").takeIf { it.isNotBlank() },
            locales = locales,
            defaultLocale = i18n?.optString("defaultLocale")?.takeIf { it.isNotBlank() },
        )
    }

    /**
     * 拒绝任何可能逃出插件目录的相对路径。
     *
     * 注意这里**连反斜杠都拒绝**：ZIP 规范只允许正斜杠，
     * 而 Windows 上 `a\..\..\x` 这种写法在部分解压实现里仍会被当成路径分隔符。
     */
    fun requireSafePath(path: String, label: String) {
        if (path.isBlank()) throw PluginFormatException("$label 不能为空")
        if (path.contains('\u0000')) throw PluginFormatException("$label 含非法字符")
        if (path.contains('\\')) throw PluginFormatException("$label 不允许反斜杠：$path")
        if (path.startsWith("/")) throw PluginFormatException("$label 不允许绝对路径：$path")
        if (Regex("""^[a-zA-Z]:""").containsMatchIn(path)) {
            throw PluginFormatException("$label 不允许盘符：$path")
        }
        val parts = path.split('/')
        if (parts.any { it == ".." }) throw PluginFormatException("$label 不允许目录穿越：$path")
        if (parts.size > 16) throw PluginFormatException("$label 层级过深：$path")
    }
}

/**
 * 已安装到本机的一个插件。
 *
 * [dir] 是插件根目录（内含 manifest.json 与入口脚本），
 * 运行时从这里读脚本，不做任何拷贝。
 */
data class InstalledPlugin(
    val manifest: PluginManifest,
    val dir: java.io.File,
) {
    val id: String get() = manifest.id
    /**
     * 给用户看的名字。manifest 里的 `name` 可能是 `@plugin.name` 占位符，
     * 真名在 locales 里 —— 直接显示 manifest.name 会让一批插件全叫同一个名字。
     */
    val displayName: String get() = I18n.resolveRef(this, manifest.name)
}
