/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import android.util.Log
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.io.File

/** 插件脚本执行失败。消息直接给用户/日志看，所以用中文写清楚是哪一步。 */
class PluginRuntimeException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 脚本超时信号。
 *
 * **必须是 `Error` 而不是 `Exception`** —— Rhino 内部大量 `catch (Exception)`
 * 做兜底转换，抛 Exception 会被它吞掉并变成普通的脚本错误，
 * 只能靠抛 `Error` 一路穿透到宿主。这是 Rhino 官方的超时中断方式。
 */
private class JsTimeoutError : Error("plugin script timeout")

/**
 * 当前线程上这次脚本调用的截止时刻。
 *
 * 用 `ThreadLocal` 而不是共享字段：`observeInstructionCount` 是
 * `ContextFactory` 上的全局钩子，它会回调到**正在跑脚本的那个线程**，
 * 而多个插件可能在不同 IO 线程上同时执行，共享一个截止时间会互相踩。
 */
private object JsDeadline {

    private val deadlineNanos = ThreadLocal<Long>()

    fun begin(timeoutMs: Long) {
        deadlineNanos.set(System.nanoTime() + timeoutMs * 1_000_000L)
    }

    fun end() {
        deadlineNanos.remove()
    }

    fun expired(): Boolean {
        val d = deadlineNanos.get() ?: return false
        return System.nanoTime() > d
    }
}

/**
 * 沙箱化的 Rhino 上下文工厂。
 *
 * 三件事在这里一次性定好：
 *
 * 1. **解释执行**（`setOptimizationLevel(-1)`）。Rhino 默认的优化器会生成
 *    JVM 字节码再加载，这在 ART 上跑不通（没有 `defineClass`），
 *    而且和 D8 的 desugar 有冲突。解释模式慢一些，但可用。
 * 2. **ES6 语法**。上游插件用了箭头函数、模板串、`const`/`let`，
 *    默认的 ES5 直接语法报错。
 * 3. **指令计数中断**。不加这个，一个 `while(true)` 就能把 IO 线程
 *    永久占死 —— 而歌词流水线只有那么多线程。
 */
private class SandboxContextFactory : ContextFactory() {

    override fun makeContext(): Context {
        val cx = super.makeContext()
        cx.setLanguageVersion(Context.VERSION_ES6)
        cx.setOptimizationLevel(-1)
        cx.setInstructionObserverThreshold(OBSERVE_INTERVAL)
        return cx
    }

    override fun observeInstructionCount(cx: Context, instructionCount: Int) {
        if (JsDeadline.expired()) throw JsTimeoutError()
    }

    companion object {
        /**
         * 每执行多少条指令回头看一眼表。
         *
         * 5000 条大约对应几十微秒的脚本执行，所以超时的判定精度足够，
         * 而 `nanoTime()` 的调用频率低到不影响性能。
         */
        const val OBSERVE_INTERVAL = 5000
    }
}

/**
 * 插件 JS 运行时。
 *
 * ## 对外只有一条缝
 *
 * [call] 收一段 JSON、吐一段 JSON，Rhino 的类型一个都不外泄。
 * 适配层（`PluginLyricSource`）因此可以像对待普通歌词源一样对待插件，
 * 不需要知道底下跑的是 JS 还是 HTTP。
 *
 * ## 为什么每次调用都重建上下文
 *
 * 一个 Rhino 的 `Context` 是**线程绑定**的，作用域对象也不是线程安全的。
 * 复用「编译好的脚本 + 全局作用域」看起来能省几十毫秒，代价是要么
 * 每插件一把锁（并发搜索直接串行化），要么在跨线程复用时踩到
 * Rhino 内部状态 —— 后者出错时的表现是「偶尔少几行歌词」，
 * 属于最难查的那类问题。
 *
 * 而这点开销在真实调用里可以忽略：一次 `search` 的网络往返是百毫秒级，
 * 脚本解析是几十毫秒级，而且每个源每次切歌只调 1~2 次。
 * 先保证正确，真嫌慢再谈缓存（缓存要连 `Context` 一起设计才有意义）。
 *
 * ## 沙箱边界
 *
 * - `initSafeStandardObjects()`：标准库里**不含** `Packages` / `java` /
 *   `javax` 这些能摸到宿主 Java 类的入口。
 * - `ClassShutter` 一律拒绝：即便某条路径绕过了上面那层，也看不到任何类。
 * - 两者叠加才是安全的；只做其中一个都有绕过手法。
 */
object PluginRuntime {

    private const val TAG = "PluginRuntime"

    /** 单次脚本调用上限。超时按「整个调用」算，不是每个函数。 */
    const val DEFAULT_TIMEOUT_MS = 15_000L

    /** 合并后的脚本体上限，挡住病态大包（安装阶段已有 5MB 限制，这里是二次防线）。 */
    private const val MAX_SOURCE_BYTES = 2L * 1024 * 1024

    /**
     * 应用 Context。
     *
     * 只为了给 `Platform.app.getInfo()` 提供真实版本号 —— 项目里没有 BuildConfig
     * （AGP 8 默认不生成），只能从 PackageManager 读。为 null 时那些字段给默认值，
     * 不影响取歌词。
     */
    @Volatile
    private var appContext: android.content.Context? = null

    /** 在 `App.onCreate` 里调一次。重复调用无副作用。 */
    fun init(context: android.content.Context) {
        appContext = context.applicationContext
    }

    /**
     * 全局工厂只装一次。
     *
     * `initGlobal` 对同一个进程只能成功一次，再调会抛异常；若已经被别的
     * 代码装过，就不硬抢 —— 代价只是失去超时中断，功能仍然可用。
     * 所以这里用 `runCatching` 而不是让它冒出去。
     */
    private val factoryReady: Boolean by lazy {
        runCatching {
            if (!ContextFactory.hasExplicitGlobal()) {
                ContextFactory.initGlobal(SandboxContextFactory())
            }
            true
        }.getOrElse {
            Log.w(TAG, "无法安装沙箱上下文工厂，脚本超时保护将失效", it)
            false
        }
    }

    /**
     * 调用插件里的一个全局函数。
     *
     * @param function 入口函数名，如 `searchSongs` / `getLyrics`
     * @param requestJson 请求对象，会被当成 JS 字面量求值后传给函数
     * @return 函数返回值的 JSON 序列化
     * @throws PluginRuntimeException 语法错误、函数不存在、脚本抛错、超时
     */
    fun call(
        plugin: InstalledPlugin,
        function: String,
        requestJson: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        if (!factoryReady) {
            Log.w(TAG, "上下文工厂未就绪，仍尝试执行 ${plugin.id}")
        }
        val source = assemble(plugin)

        val cx = Context.enter()
        try {
            JsDeadline.begin(timeoutMs)

            // 顺序有讲究：shutter 必须在任何脚本被执行之前装好
            cx.setClassShutter(ClassShutter { _ -> false })
            val scope = cx.initSafeStandardObjects()
            PluginHostApi(plugin, appContext).install(cx, scope)

            try {
                cx.evaluateString(scope, source, "${plugin.id}/${plugin.manifest.entry}", 1, null)
            } catch (t: Throwable) {
                throw wrap(t, plugin, "脚本加载失败", timeoutMs)
            }

            val fn = ScriptableObject.getProperty(scope, function)
            if (fn !is Function) {
                throw PluginRuntimeException("插件未实现 $function（可能是能力声明与代码不一致）")
            }

            // JSON 直接当 JS 表达式求值：外面套一层括号，避免 `{` 被当成语句块。
            // 这段文本是我们自己生成的，不含用户可控的裸代码。
            val argument = try {
                cx.evaluateString(scope, "($requestJson)", "request", 1, null)
            } catch (t: Throwable) {
                throw wrap(t, plugin, "请求参数构造失败", timeoutMs)
            }

            val result = try {
                fn.call(cx, scope, scope, arrayOf<Any?>(argument))
            } catch (t: Throwable) {
                throw wrap(t, plugin, "$function 执行失败", timeoutMs)
            }

            if (result == null || result === Undefined.instance) {
                throw PluginRuntimeException("$function 没有返回值")
            }
            return NativeJSON.stringify(cx, scope, result, null, null)?.toString()
                ?: throw PluginRuntimeException("$function 的返回值无法序列化为 JSON")
        } finally {
            JsDeadline.end()
            Context.exit()
        }
    }

    /**
     * 拼出一个插件要执行的完整脚本。
     *
     * 上游宿主的做法是 `includeDirs` 里每个 `.js` 按**文件名排序**、
     * 再拼入口文件，全部塞进同一个全局作用域。插件依赖这个顺序
     * （`01_api.js` 先于 `02_lyrics.js`），也依赖后一个文件能看见前一个
     * 用 `var` 声明的全局。
     *
     * 每个片段尾部补一个 `;`：上游文件不一定都以分号结尾，直接拼接
     * 可能让下一段的首行被上一段吃掉（`...= f()(function(){})` 这种）。
     * 补在**同一行行尾**，因此合并前后的行号一一对应 —— 报错行号还能用。
     */
    private fun assemble(plugin: InstalledPlugin): String {
        val dir = plugin.dir
        val parts = mutableListOf<String>()

        plugin.manifest.includeDirs.forEach { rel ->
            val sub = File(dir, rel)
            if (!sub.isDirectory) return@forEach
            sub.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".js") }
                ?.sortedBy { it.name }
                ?.forEach { parts += readScript(it) }
        }
        parts += readScript(File(dir, plugin.manifest.entry))

        if (parts.isEmpty()) throw PluginRuntimeException("插件没有任何脚本文件")
        val merged = parts.joinToString("") { it.trimEnd() + ";\n" }
        if (merged.toByteArray(Charsets.UTF_8).size > MAX_SOURCE_BYTES) {
            throw PluginRuntimeException("插件脚本过大（上限 ${MAX_SOURCE_BYTES / 1024 / 1024} MB）")
        }
        return merged
    }

    private fun readScript(file: File): String {
        if (!file.isFile) throw PluginRuntimeException("缺少脚本文件：${file.name}")
        return runCatching { file.readText(Charsets.UTF_8) }
            .getOrElse { throw PluginRuntimeException("脚本读取失败：${file.name}（${it.message}）") }
    }

    /**
     * 把 Rhino 抛出来的东西翻译成一句人话。
     *
     * Rhino 的异常层次不好看：语法错误是 `EvaluatorException`，
     * 脚本里 `throw new Error(...)` 是 `EcmaError`，脚本里 `throw` 一个
     * 普通值又是 `JavaScriptException`。对用户来说都是「插件报错了」，
     * 但带上行号和原因才有排查价值。
     */
    private fun wrap(
        t: Throwable,
        plugin: InstalledPlugin,
        phase: String,
        timeoutMs: Long,
    ): PluginRuntimeException {
        // 超时可能被 Rhino 包装成别的异常，所以先看截止时间再说
        if (JsDeadline.expired()) {
            return PluginRuntimeException(
                "${plugin.displayName} 脚本执行超时（上限 $timeoutMs 毫秒）",
                t,
            )
        }
        val detail = when (t) {
            is RhinoException -> {
                val line = t.lineNumber()
                val where = if (line > 0) "第 $line 行" else "未知行"
                val why = t.details()?.takeIf { it.isNotBlank() } ?: t.message ?: t.javaClass.simpleName
                "$where：$why"
            }
            is OutOfMemoryError -> "内存不足（脚本可能申请了过多数据）"
            else -> t.message ?: t.javaClass.simpleName
        }
        Log.w(TAG, "${plugin.id} $phase：$detail", t)
        return PluginRuntimeException("${plugin.displayName} $phase：$detail", t)
    }
}
