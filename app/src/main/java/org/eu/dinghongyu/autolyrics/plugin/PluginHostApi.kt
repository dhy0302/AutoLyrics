/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import android.content.pm.ApplicationInfo
import android.util.Base64
import android.util.Log
import org.eu.dinghongyu.autolyrics.util.Http
import org.eu.dinghongyu.autolyrics.util.localVersion
import org.json.JSONObject
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.security.MessageDigest

/**
 * 给插件脚本注入 `Platform` 对象。
 *
 * ## 只实现「真的实现了的」
 *
 * 上游宿主 API 有 37 项（crypto / base64 / bytes / compression / http / xml …）。
 * 这里按需实现，其余**明确不挂**：脚本调到不存在的成员会立刻抛
 * `TypeError`，被 [PluginRuntime] 翻译成一句人话。
 *
 * 反过来做——用一个万能对象吞掉所有调用并返回空值——会让插件
 * 在「以为成功」的状态下产出空歌词，最后写进 3 天负缓存，
 * 这类静默失败排查成本远高于直接报错。
 *
 * [runtimeModule] 里的 `supportedHostApis` 如实列出本宿主支持的条目，
 * 插件若自行探测（上游部分插件会）也能得到正确答案。
 *
 * ## 线程
 *
 * 只在 [PluginRuntime.call] 内部构造，生命周期等于一次脚本调用。
 * 唯一跨调用存活的是 [CacheStore] —— 插件缓存必须跨调用才有意义
 * （LrcShare 就靠它缓存 24 小时的会话令牌与全库目录快照）。
 */
internal class PluginHostApi(
    private val plugin: InstalledPlugin,
    /** 应用 Context，只用于读版本号与包名；单元测试环境可能为 null。 */
    private val appCtx: android.content.Context?,
) {

    fun install(cx: Context, scope: Scriptable) {
        val platform = cx.newObject(scope)
        put(platform, "app", appModule(cx, scope))
        put(platform, "runtime", runtimeModule(cx, scope))
        put(platform, "cache", cacheModule(cx, scope))
        put(platform, "http", httpModule(cx, scope))
        put(platform, "log", logModule(cx, scope))
        put(platform, "i18n", i18nModule(cx, scope))
        put(platform, "base64", base64Module(cx, scope))
        put(platform, "crypto", cryptoModule(cx, scope))

        ScriptableObject.putProperty(scope, "Platform", platform)

        // 上游另有两个全局简写，插件里会直接写 `app.getInfo()`。
        ScriptableObject.putProperty(scope, "app", ScriptableObject.getProperty(platform, "app"))
        ScriptableObject.putProperty(scope, "runtime", ScriptableObject.getProperty(platform, "runtime"))
    }

    /* ------------------------------------------------------------------ */
    /*  模块                                                              */
    /* ------------------------------------------------------------------ */

    private fun appModule(cx: Context, scope: Scriptable): Scriptable {
        val o = cx.newObject(scope)
        put(
            o,
            "getInfo",
            fn("app.getInfo") {
                val v = appCtx?.let { localVersion(it) }
                val info = cx.newObject(scope)
                put(info, "name", "AutoLyrics")
                put(info, "packageName", appCtx?.packageName ?: "")
                put(info, "versionName", v?.name ?: "0")
                put(info, "versionCode", v?.code ?: 0)
                put(info, "buildType", if (isDebuggable()) "debug" else "release")
                put(info, "debug", isDebuggable())
                info
            },
        )
        put(
            o,
            "getUserAgent",
            fn("app.getUserAgent") {
                "AutoLyrics/" + (appCtx?.let { localVersion(it) }?.name ?: "0")
            },
        )
        return o
    }

    private fun runtimeModule(cx: Context, scope: Scriptable): Scriptable {
        val o = cx.newObject(scope)
        put(
            o,
            "getInfo",
            fn("runtime.getInfo") {
                val info = cx.newObject(scope)
                put(info, "pluginApiVersion", plugin.manifest.apiVersion)
                put(info, "hostApiVersion", PluginManifest.HOST_API_VERSION)
                // 引擎名照实写：插件会按引擎名走不同分支，写成 "quickjs" 会让它
                // 用上 QuickJS 独有的行为（例如对某些语法错误的容忍度）。
                put(info, "engine", "rhino")
                put(info, "engineVersion", "")
                put(info, "supportedHostApis", cx.newArray(scope, SUPPORTED_HOST_APIS.toTypedArray()))
                info
            },
        )
        return o
    }

    private fun cacheModule(cx: Context, scope: Scriptable): Scriptable {
        val o = cx.newObject(scope)
        // 上游约定：没有或已过期一律返回空字符串，而不是 null。
        put(o, "get", fn("cache.get") { args -> CacheStore.get(plugin.id, argStr(args, 0)) })
        put(
            o,
            "set",
            fn("cache.set") { args ->
                val key = argStr(args, 0)
                if (key.isNotEmpty()) {
                    CacheStore.set(plugin.id, key, argStr(args, 1), argLong(args, 2, 0L))
                }
                null
            },
        )
        put(o, "remove", fn("cache.remove") { args -> CacheStore.remove(plugin.id, argStr(args, 0)); null })
        put(o, "clear", fn("cache.clear") { CacheStore.clear(plugin.id); null })
        return o
    }

    private fun httpModule(cx: Context, scope: Scriptable): Scriptable {
        val o = cx.newObject(scope)
        put(
            o,
            "getText",
            fn("http.getText") { args ->
                val url = argStr(args, 0)
                if (url.isEmpty()) throw IllegalArgumentException("http.getText 需要 url")
                val opts = args.getOrNull(1) as? Scriptable
                Http.getBlocking(url, headersOf(opts), timeoutOf(opts))
            },
        )
        put(
            o,
            "postText",
            fn("http.postText") { args ->
                val url = argStr(args, 0)
                if (url.isEmpty()) throw IllegalArgumentException("http.postText 需要 url")
                val opts = args.getOrNull(2) as? Scriptable
                Http.postBlocking(
                    url = url,
                    body = argStr(args, 1),
                    contentType = optStr(opts, "contentType") ?: "application/json; charset=utf-8",
                    headers = headersOf(opts),
                    readTimeoutMs = timeoutOf(opts),
                )
            },
        )
        return o
    }

    private fun logModule(cx: Context, scope: Scriptable): Scriptable {
        val o = cx.newObject(scope)
        put(o, "debug", fn("log.debug") { args -> logAt(Log.DEBUG, args); null })
        put(o, "info", fn("log.info") { args -> logAt(Log.INFO, args); null })
        put(o, "warn", fn("log.warn") { args -> logAt(Log.WARN, args); null })
        put(o, "error", fn("log.error") { args -> logAt(Log.ERROR, args); null })
        return o
    }

    private fun i18nModule(cx: Context, scope: Scriptable): Scriptable {
        val o = cx.newObject(scope)
        put(
            o,
            "t",
            fn("i18n.t") { args ->
                val rest = args.drop(1).map { Context.toString(it) }.toTypedArray()
                I18n.translate(plugin, argStr(args, 0), rest)
            },
        )
        put(o, "getLocale", fn("i18n.getLocale") { I18n.resolveLocale(plugin) })
        return o
    }

    private fun base64Module(cx: Context, scope: Scriptable): Scriptable {
        val o = cx.newObject(scope)
        put(o, "encodeText", fn("base64.encodeText") { args -> enc64(argStr(args, 0)) })
        put(o, "decodeText", fn("base64.decodeText") { args -> dec64(argStr(args, 0)) })
        put(o, "encodeUrlText", fn("base64.encodeUrlText") { args -> enc64Url(argStr(args, 0)) })
        put(o, "decodeUrlText", fn("base64.decodeUrlText") { args -> dec64Url(argStr(args, 0)) })
        // toUrl / fromUrl 操作的是**已经编码好的 base64 字符串**，不是原文，
        // 所以只能做字符替换，不能重新编码一遍。
        put(o, "toUrl", fn("base64.toUrl") { args -> toUrl(argStr(args, 0)) })
        put(o, "fromUrl", fn("base64.fromUrl") { args -> fromUrl(argStr(args, 0)) })
        return o
    }

    private fun cryptoModule(cx: Context, scope: Scriptable): Scriptable {
        val o = cx.newObject(scope)
        put(o, "md5", fn("crypto.md5") { args -> md5Hex(argStr(args, 0)) })
        return o
    }

    /* ------------------------------------------------------------------ */
    /*  工具                                                              */
    /* ------------------------------------------------------------------ */

    private fun put(target: Scriptable, key: String, value: Any?) {
        ScriptableObject.putProperty(target, key, value)
    }

    /**
     * 造一个宿主函数。
     *
     * `getFunctionName` 要覆写：插件把报错写进日志时常常打 `e.stack`，
     * 没有名字的话整串都是 `anonymous`。
     */
    private fun fn(name: String, body: (Array<out Any?>) -> Any?): BaseFunction =
        object : BaseFunction() {
            override fun getFunctionName(): String = name

            override fun call(
                cx: Context,
                scope: Scriptable,
                thisObj: Scriptable,
                args: Array<out Any?>,
            ): Any? = body(args)
        }

    private fun argStr(args: Array<out Any?>, index: Int): String {
        val v = args.getOrNull(index) ?: return ""
        return Context.toString(v)
    }

    private fun argLong(args: Array<out Any?>, index: Int, def: Long): Long {
        val v = args.getOrNull(index) as? Number ?: return def
        return v.toLong()
    }

    private fun optRaw(o: Scriptable?, key: String): Any? {
        if (o == null) return null
        val v = ScriptableObject.getProperty(o, key)
        if (v == null || v === Scriptable.NOT_FOUND) return null
        return v
    }

    private fun optStr(o: Scriptable?, key: String): String? {
        val v = optRaw(o, key) ?: return null
        return Context.toString(v).takeIf { it.isNotEmpty() }
    }

    private fun optLong(o: Scriptable?, key: String, def: Long): Long =
        (optRaw(o, key) as? Number)?.toLong() ?: def

    /** 只取 `readTimeoutMs`：连接超时沿用宿主默认值，免得插件把建连也拖到几十秒。 */
    private fun timeoutOf(opts: Scriptable?): Long = optLong(opts, "readTimeoutMs", 0L)

    private fun headersOf(opts: Scriptable?): Map<String, String> {
        val headers = optRaw(opts, "headers") as? Scriptable ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        val ids = headers.ids
        if (ids != null) {
            ids.forEach { id ->
                val key = Context.toString(id)
                val value = ScriptableObject.getProperty(headers, key)
                if (value != null && value !== Scriptable.NOT_FOUND) {
                    out[key] = Context.toString(value)
                }
            }
        }
        return out
    }

    private fun logAt(level: Int, args: Array<out Any?>) {
        // 上游允许只传一个 message，此时 tag 用默认值。
        val tag = if (args.size >= 2) Context.toString(args[0]) else DEFAULT_LOG_TAG
        val message = if (args.size >= 2) {
            Context.toString(args[1])
        } else {
            Context.toString(args.getOrNull(0) ?: "")
        }
        Log.println(level, logTag(tag), message)
    }

    /**
     * 日志 tag 带上插件前缀。
     *
     * 上游约定 tag 最多 48 字符；把前缀算进去再截断，
     * 免得长 tag 把插件来源挤掉 —— 出问题时最先要知道的是「哪个插件在刷屏」。
     */
    private fun logTag(tag: String): String {
        val full = "P/" + plugin.id + "/" + tag
        return if (full.length <= 48) full else full.substring(0, 48)
    }

    private fun isDebuggable(): Boolean {
        val flags = appCtx?.applicationInfo?.flags ?: return false
        return flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    }

    private fun enc64(text: String): String =
        Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun dec64(text: String): String = try {
        String(Base64.decode(text.trim(), Base64.DEFAULT), Charsets.UTF_8)
    } catch (_: Throwable) {
        ""
    }

    private fun enc64Url(text: String): String =
        Base64.encodeToString(
            text.toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING,
        )

    private fun dec64Url(text: String): String = try {
        String(Base64.decode(padBase64(text.trim()), Base64.NO_WRAP or Base64.URL_SAFE), Charsets.UTF_8)
    } catch (_: Throwable) {
        ""
    }

    /** 标准 base64 转 URL 安全变体（`+` `/` 换成 `-` `_`，去掉补位）。 */
    private fun toUrl(base64: String): String =
        base64.trim().trimEnd('=').replace('+', '-').replace('/', '_')

    /** URL 安全变体转回标准 base64（补回 `=` 补位）。 */
    private fun fromUrl(url: String): String =
        padBase64(url.trim().replace('-', '+').replace('_', '/'))

    /** Android 的 Base64 解码器不接受缺补位的输入，统一补齐到 4 的倍数。 */
    private fun padBase64(s: String): String {
        val rem = s.length % 4
        return if (rem == 0) s else s + "=".repeat(4 - rem)
    }

    private fun md5Hex(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        digest.forEach { b ->
            val v = b.toInt() and 0xFF
            if (v < 0x10) sb.append('0')
            sb.append(Integer.toHexString(v))
        }
        return sb.toString()
    }

    companion object {
        private const val DEFAULT_LOG_TAG = "Plugin"

        /**
         * 本宿主真正实现了的条目。**改了实现就同步改列表**：
         * 插件会拿它做能力判断，列了却没实现等于骗它。
         */
        private val SUPPORTED_HOST_APIS = listOf(
            "app.getInfo", "app.getUserAgent",
            "runtime.getInfo",
            "cache.get", "cache.set", "cache.remove", "cache.clear",
            "http.getText", "http.postText",
            "log.debug", "log.info", "log.warn", "log.error",
            "i18n.t", "i18n.getLocale",
            "base64.encodeText", "base64.decodeText",
            "base64.encodeUrlText", "base64.decodeUrlText",
            "base64.toUrl", "base64.fromUrl",
            "crypto.md5",
        )
    }
}

/**
 * 插件缓存。
 *
 * 按插件 id 分区，仅在进程内有效。**当前不落盘**：上游插件把它当
 * 有寿命的中间态用（会话令牌、目录快照），重启后重新拉一次即可；
 * 落盘则要连带处理清理、大小上限与敏感数据，收益不成比例。
 *
 * 用 `synchronized` + 普通 `HashMap` 而不是 `ConcurrentHashMap`：
 * 访问频率是「每首歌几次」，锁竞争不存在，
 * 少一层并发语义就少一类难查的问题。
 */
internal object CacheStore {

    private class Entry(val value: String, val expiresAt: Long)

    private val lock = Any()
    private val store = HashMap<String, HashMap<String, Entry>>()

    fun get(pluginId: String, key: String): String = synchronized(lock) {
        val bucket = store[pluginId] ?: return@synchronized ""
        val entry = bucket[key] ?: return@synchronized ""
        if (entry.expiresAt != 0L && System.currentTimeMillis() > entry.expiresAt) {
            bucket.remove(key)
            return@synchronized ""
        }
        entry.value
    }

    /** `ttlMs` 为 0 表示永不过期（上游约定）。 */
    fun set(pluginId: String, key: String, value: String, ttlMs: Long) {
        synchronized(lock) {
            val bucket = store.getOrPut(pluginId) { HashMap() }
            bucket[key] = Entry(value, if (ttlMs > 0) System.currentTimeMillis() + ttlMs else 0L)
        }
    }

    fun remove(pluginId: String, key: String) {
        synchronized(lock) {
            store[pluginId]?.remove(key)
        }
    }

    fun clear(pluginId: String) {
        synchronized(lock) {
            store.remove(pluginId)
        }
    }
}

/**
 * 插件国际化。
 *
 * 资源在 manifest 的 `i18n.resources` 里声明（locale → 相对路径），
 * 文件内是嵌套 JSON，文案用位置占位符（`%1$s`）。
 *
 * 找不到的键**返回键本身**：界面上显示 `config.enrich.title`
 * 而不是空白 —— 空白会让人以为插件本来就没有配置项，
 * 显示键名至少指明了「缺的是哪一条」。
 */
internal object I18n {

    private val lock = Any()
    private val cache = HashMap<String, JSONObject>()

    fun resolveLocale(plugin: InstalledPlugin): String {
        val declared = plugin.manifest.locales.keys
        if (declared.isEmpty()) return plugin.manifest.defaultLocale ?: "en"

        val tag = java.util.Locale.getDefault().toLanguageTag()
        // 依次降级：zh-Hans-CN → zh-Hans → zh
        val candidates = buildList {
            add(tag)
            val parts = tag.split('-')
            if (parts.size >= 2) add(parts[0] + "-" + parts[1])
            if (parts.isNotEmpty()) add(parts[0])
        }
        candidates.forEach { candidate ->
            declared.firstOrNull { it.equals(candidate, ignoreCase = true) }?.let { return it }
        }
        return plugin.manifest.defaultLocale ?: declared.first()
    }

    fun translate(plugin: InstalledPlugin, key: String, args: Array<String>): String {
        val locale = resolveLocale(plugin)
        val json = load(plugin, locale) ?: load(plugin, plugin.manifest.defaultLocale ?: locale)
        val template = json?.let { lookup(it, key) } ?: return key
        if (args.isEmpty()) return template
        return try {
            String.format(java.util.Locale.getDefault(), template, *args)
        } catch (_: Throwable) {
            // 占位符与参数对不上时不要炸，原样给出去
            template
        }
    }

    /** 让 manifest 里的 `@plugin.description` 这类引用能显示成人话。 */
    fun resolveRef(plugin: InstalledPlugin, raw: String): String =
        if (raw.startsWith("@")) translate(plugin, raw.substring(1), emptyArray()) else raw

    private fun load(plugin: InstalledPlugin, locale: String): JSONObject? = synchronized(lock) {
        val cacheKey = plugin.id + "|" + locale
        cache[cacheKey]?.let { return@synchronized it }
        val rel = plugin.manifest.locales[locale] ?: return@synchronized null
        val file = java.io.File(plugin.dir, rel)
        if (!file.isFile) return@synchronized null
        val parsed = runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull()
            ?: return@synchronized null
        cache[cacheKey] = parsed
        parsed
    }

    /**
     * 取一个翻译条目。
     *
     * ⚠️ 上游 locales 用的是**扁平键**：`"plugin.name": "酷狗音乐"`，
     * 不是嵌套对象 `{"plugin":{"name":"酷狗音乐"}}`。早先这里只按 `a.b.c`
     * 拆成嵌套路径去找，`plugin.name` 永远取不到，`translate` 便把键名原样
     * 返回 —— 界面上就显示成 `@plugin.name`。
     *
     * 所以先试扁平键（上游事实标准），再退回嵌套路径（兼容性兜底）。
     * 顺序不能反：万一真有嵌套对象恰好也叫 `plugin.name`，扁平键才是插件作者
     * 写了的那条。
     */
    private fun lookup(root: JSONObject, key: String): String? {
        root.opt(key)?.let { flat ->
            if (flat is String && flat.isNotEmpty()) return flat
        }
        var node: Any = root
        key.split('.').forEach { seg ->
            node = (node as? JSONObject)?.opt(seg) ?: return null
        }
        return (node as? String)?.takeIf { it.isNotEmpty() }
    }
}
