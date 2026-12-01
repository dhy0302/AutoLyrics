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
 */

package org.eu.dinghongyu.autolyrics.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 统一的 HTTP 出口：所有歌词源共用同一个 OkHttpClient，避免重复建连。 */
object Http {

    const val UA_PC =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    /** lrclib 要求带应用标识的 UA。 */
    const val UA_BOT = "AutoLyrics/1.0 (Android; +https://example.invalid)"

    private const val TIMEOUT_SEC = 10L

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /**
     * v1.12.1：把同步 `execute()` 换成 `enqueue()` + 挂起。
     *
     * ## 为什么必须换
     *
     * 旧版 `execute()` 是**阻塞**调用，它把当前线程（IO 线程）钉死直到拿到响应。
     * 问题是它**听不见协程的取消**：用户快速切歌时，`LyricEngine` 会
     * `loadJob?.cancel()`，但正在飞的那次 HTTP 完全不知道自己该停，
     * 只能干等 socket 超时（10 秒）或响应回来。
     *
     * 表现就是：连点几下切歌，界面要卡好几秒才动 —— 那条旧请求还在霸着锁。
     *
     * `enqueue()` 走OkHttp 自己的调度线程，回调回来后再 `resume` 挂起协程，
     * 于是 `invokeOnCancellation { call.cancel() }` 能在取消发生的**那一刻**
     * 直接掐断连接，socket 立刻释放。
     */
    private suspend fun execute(request: Request): String =
        suspendCancellableCoroutine<String> { cont ->
            val call = client.newCall(request)
            // 取消时立刻断连。这一句是本次改动的核心。
            cont.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    // 已取消时不再 resume，否则会抛 IllegalStateException
                    if (cont.isCancelled) return
                    cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    // 注意这个 `return` 跳出的是 onResponse 自己（局部返回）。
                    // 绝不能写成 `suspendCancellableCoroutine { cont -> if (...) return ... }`
                    // 那种 —— 块参数是 crossinline，跨 lambda 返回会编译失败。
                    if (!cont.isActive) {
                        response.close()
                        return
                    }
                    // v1.12.1：**只让「读 body」这段的异常走 resumeWithException**。
                    //
                    // 旧版把 resume 也包在 try 里，于是若 resume 本身抛了
                    // （极端竞态下的重复 resume），catch 会再调一次
                    // resumeWithException —— 它在 catch 里抛出就没人接了，
                    // 会一路冒到 OkHttp 的 Dispatcher 线程变成**后台线程崩溃**。
                    // 分开写之后，resume 抛出的异常由 OkHttp 自己处理。
                    val text = try {
                        response.use {
                            if (!it.isSuccessful) error("HTTP ${it.code} @ ${request.url}")
                            it.body?.string() ?: error("empty body @ ${request.url}")
                        }
                    } catch (e: Throwable) {
                        cont.resumeWithException(e)
                        return
                    }
                    cont.resume(text)
                }
            })
        }

    /** 成功返回 body，非 2xx 或异常一律抛错，由调用方决定回退。 */
    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): String =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url).header("User-Agent", UA_PC)
            headers.forEach { (k, v) -> builder.header(k, v) }
            execute(builder.build())
        }

    /**
     * POST JSON（QQ 音乐的 `musicu.fcg` 统一网关只接受 POST 的 `comm` 包体）。
     * 成功返回 body，非 2xx 或异常一律抛错。
     */
    suspend fun postJson(url: String, json: String, headers: Map<String, String> = emptyMap()): String =
        withContext(Dispatchers.IO) {
            val mediaType = "application/json; charset=utf-8".toMediaType()
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", UA_PC)
                .post(json.toRequestBody(mediaType))
            headers.forEach { (k, v) -> builder.header(k, v) }
            execute(builder.build())
        }

    suspend fun postJsonOrNull(url: String, json: String, headers: Map<String, String> = emptyMap()): String? =
        try {
            postJson(url, json, headers)
        } catch (e: CancellationException) {
            // v1.12.1：**取消必须放出去，不能当「查不到」**。
            // CancellationException 是 Throwable 的子类，
            // 若被下面的 catch (_: Throwable) 吞掉，协程会带着 null 继续往下走，
            // 于是一路回退到下一个源继续发请求 —— 切歌后仍在为旧歌查歌词，
            // 「可取消」就等于白做了。
            throw e
        } catch (_: Throwable) {
            null
        }

    /**
     * POST `application/x-www-form-urlencoded` 表单，返回 body；失败返回 null。
     */
    suspend fun postFormOrNull(
        url: String,
        form: String,
        cookie: String = "",
    ): String? = try {
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", UA_PC)
                .header("Referer", "https://music.163.com/")
                .header("Origin", "https://music.163.com")
                .header("Accept", "application/json, text/plain, */*")
                .post(form.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            if (cookie.isNotBlank()) builder.header("Cookie", cookie)
            execute(builder.build())
        }
    } catch (e: CancellationException) {
        // 同 postJsonOrNull：取消不放行
        throw e
    } catch (_: Throwable) {
        null
    }

    /**
     * 「查不到」是正常的业务分支（可能接口风控、地域限制、单曲无词），
     * 不希望它打断多源回退链，所以这里统一吞掉异常返回 null。
     *
     * v1.12.1：但**取消不算「查不到」**，见 [postJsonOrNull] 里的说明。
     */
    suspend fun getOrNull(url: String, headers: Map<String, String> = emptyMap()): String? =
        try {
            get(url, headers)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }

    /**
     * 流式下载到文件，返回写入字节数。
     *
     * ## 为什么不能复用 [get]
     *
     * [get] 把 body 读成 `String` —— 插件包是 ZIP，按文本读会直接毁掉内容。
     * 也不能先读成 `ByteArray` 再写：包体上限 30MB，全量驻留内存没有必要。
     *
     * ## 取消
     *
     * 与 [execute] 同理走 `enqueue()`：`execute()` 看不见协程取消，
     * 用户退订或切换页面时那条连接会一直霸着直到超时。
     * 这里在 `invokeOnCancellation` 里 `call.cancel()`，socket 立刻释放。
     *
     * 失败或取消都会删掉半截文件 —— 半截 ZIP 交给安装器只会得到一个
     * 莫名其妙的「压缩包不完整」，不如在这里就清干净。
     */
    suspend fun downloadTo(
        url: String,
        dest: java.io.File,
        maxBytes: Long = 32L * 1024 * 1024,
        headers: Map<String, String> = emptyMap(),
    ): Long = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).header("User-Agent", UA_PC)
        headers.forEach { (k, v) -> builder.header(k, v) }
        val request = builder.build()

        suspendCancellableCoroutine<Long> { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isCancelled) return
                    cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!cont.isActive) {
                        response.close()
                        return
                    }
                    val written = try {
                        response.use { resp ->
                            if (!resp.isSuccessful) error("HTTP ${resp.code} @ $url")
                            val body = resp.body ?: error("empty body @ $url")
                            val declared = body.contentLength()
                            if (declared > maxBytes) {
                                error("文件过大（$declared 字节，上限 $maxBytes）")
                            }
                            var total = 0L
                            dest.parentFile?.mkdirs()
                            dest.outputStream().buffered().use { out ->
                                body.byteStream().use { input ->
                                    val buf = ByteArray(DEFAULT_BUFFER_SIZE)
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n <= 0) break
                                        total += n
                                        if (total > maxBytes) {
                                            error("文件过大（超过上限 $maxBytes 字节）")
                                        }
                                        out.write(buf, 0, n)
                                    }
                                }
                            }
                            total
                        }
                    } catch (e: Throwable) {
                        dest.delete()
                        if (cont.isActive) cont.resumeWithException(e)
                        return
                    }
                    if (cont.isActive) cont.resume(written) else dest.delete()
                }
            })
        }
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /**
     * 阻塞式 GET —— **只给插件脚本用**。
     *
     * 插件是 JS，而 JS 是同步的：脚本里写不出 `await`，宿主也只能给它一个
     * 「调用即返回」的函数。所以这里不能复用上面的挂起通道，必须真的把
     * 当前线程挡住直到响应回来。
     *
     * 调用方（`PluginRuntime`）保证自己在 IO 线程上，所以挡住的不是主线程。
     * 仍然共用同一个 `OkHttpClient`，连接池与调度器都是同一份。
     *
     * @param readTimeoutMs > 0 时单独放宽读超时（插件可配，例如 15 秒）；
     *   不传则沿用默认 10 秒。`newBuilder()` 共享连接池，只是换了个超时值。
     */
    fun getBlocking(
        url: String,
        headers: Map<String, String> = emptyMap(),
        readTimeoutMs: Long = 0,
    ): String {
        val c = if (readTimeoutMs > 0) {
            client.newBuilder().readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS).build()
        } else {
            client
        }
        val builder = Request.Builder().url(url).header("User-Agent", UA_PC)
        headers.forEach { (k, v) -> builder.header(k, v) }
        return c.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} @ $url")
            resp.body?.string() ?: error("empty body @ $url")
        }
    }

    /** 阻塞式 POST，用途与约束同 [getBlocking]。 */
    fun postBlocking(
        url: String,
        body: String,
        contentType: String = "application/json; charset=utf-8",
        headers: Map<String, String> = emptyMap(),
        readTimeoutMs: Long = 0,
    ): String {
        val c = if (readTimeoutMs > 0) {
            client.newBuilder().readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS).build()
        } else {
            client
        }
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", UA_PC)
            .post(body.toRequestBody(contentType.toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        return c.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} @ $url")
            resp.body?.string() ?: error("empty body @ $url")
        }
    }
}
