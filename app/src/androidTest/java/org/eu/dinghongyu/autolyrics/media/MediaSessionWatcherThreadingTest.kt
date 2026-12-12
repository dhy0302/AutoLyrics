/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 播放检测链路的**平台线程约束**测试（v1.20.1 P0 回归修复）。
 *
 * ## 为什么 JVM 测试不够
 *
 * 本轮回归的根因是 Android 平台特有的：
 *
 * ```
 * 在无 Looper 的后台线程上调用
 *   MediaSessionManager.addOnActiveSessionsChangedListener(l, component)   // 两参数
 * → 内部要构造默认 Handler → 抛 RuntimeException
 * ```
 *
 * JVM 单元测试跑在普通 JVM 上，**没有 Looper 概念**，永远复现不了这个问题。
 * 必须用 Android 运行时（instrumented）才能验证。
 *
 * ## 本文件测的是"平台事实"，不是"我们的实现细节"
 *
 * | 测试 | 验证的平台事实 |
 * | --- | --- |
 * | [无 Looper 线程构造 Handler 会失败] | 证明根因链路的第一个环节真实存在 |
 * | [有 HandlerThread 的 Looper 可以构造 Handler] | 证明修法可行 |
 * | [callbackThread 已启动且持有 Looper] | 证明项目里那条线程可以直接用来注册 |
 *
 * 最后一条同时守护一个回归风险：如果将来有人把 `callbackThread` 改成
 * 延迟启动（`apply { }` 去掉 `start()`），这条测试会立刻失败。
 *
 * ## 明确不测
 *
 * **不尝试建立真实的第三方播放器会话**。instrumented 环境下可靠地
 * 拉起一个真实播放器并让它持有 MediaSession，代价极高且不稳定；
 * 用假 TrackInfo 宣称"真实链路通过"是任务书第九部分明令禁止的。
 * 真实会话获取与 track 更新属于**真机验收**范围。
 */
@RunWith(AndroidJUnit4::class)
class MediaSessionWatcherThreadingTest {

    /**
     * ⭐ **回归根因的直接验证**：无 Looper 线程上构造 Handler 必抛。
     *
     * 这条测试不是在测我们的代码，而是在**证明根因成立** ——
     * 如果它不抛，说明我对 Android 行为的判断是错的，整个修复方向都要重新审视。
     *
     * 对应真实调用链：
     * `initExecutor`（无 Looper）→ `start()` →
     * `addOnActiveSessionsChangedListener(l, component)`（两参数）
     * → 内部 `new Handler()` → 这里抛出的同一个异常。
     */
    @Test
    fun noLooperThread_cannotCreateHandler() {
        var threw = false
        var message: String? = null

        val t = Thread({
            try {
                Handler()
            } catch (e: Throwable) {
                threw = true
                message = e.message
            }
        }, "test-no-looper")
        t.start()
        t.join(5_000)

        assertTrue(
            "无 Looper 线程构造 Handler 必须抛异常（这是本轮回归的根因环节）",
            threw,
        )
        assertTrue(
            "异常信息应提到 Looper，实际：$message",
            message?.contains("Looper", ignoreCase = true) == true,
        )
    }

    /** 修法可行性：HandlerThread 的 Looper 能正常构造 Handler。 */
    @Test
    fun handlerThread_looper_canCreateHandler() {
        val ht = HandlerThread("test-cb").apply { start() }
        try {
            val h = Handler(ht.looper)
            assertTrue("Handler 应绑定到该线程的 Looper", h.looper === ht.looper)
        } finally {
            ht.quitSafely()
        }
    }

    /**
     * ⭐ **守护 project 的 callbackThread**：它必须已启动且持有 Looper。
     *
     * 如果 `MediaSessionWatcher` 里那条线程被改成延迟启动，
     * 注册时传给它的 `callbackHandler` 就会绑定到一个还没跑起来的 Looper
     * —— 回调永远不会派发，症状是"注册成功但收不到会话变化"。
     */
    @Test
    fun watcherCallbackHandler_isUsable() {
        // 通过反射拿私有的 callbackHandler（我们是同一个 app 的测试，
        // 但字段是 private，没有为测试放宽可见性 —— 那会污染生产 API）。
        val cls = MediaSessionWatcher::class.java
        val threadField = cls.getDeclaredField("callbackThread").apply { isAccessible = true }
        val handlerField = cls.getDeclaredField("callbackHandler").apply { isAccessible = true }

        val ht = threadField.get(MediaSessionWatcher) as HandlerThread
        val h = handlerField.get(MediaSessionWatcher) as Handler

        assertTrue("callbackThread 必须已启动", ht.isAlive)
        assertTrue("callbackThread 必须持有 Looper", ht.looper != null)
        assertTrue("callbackHandler 必须绑定 callbackThread 的 Looper", h.looper === ht.looper)
        // 不能是主线程 —— 否则注册回调会把 Binder 结果丢回 UI 线程
        assertFalse(
            "callbackHandler 不应绑定主线程",
            h.looper === Looper.getMainLooper(),
        )
    }

    /**
     * 注册用的 Handler **不能**是主线程 —— 这是 v1.19.92 之前
     * "同步在主线程 start()" 的写法能侥幸工作的原因，也是必须显式
     * 指定 handler 的原因（不能依赖调用者线程）。
     */
    @Test
    fun mainLooper_isNotTheCallbackThread() {
        val cls = MediaSessionWatcher::class.java
        val ht = cls.getDeclaredField("callbackThread").apply { isAccessible = true }
            .get(MediaSessionWatcher) as HandlerThread
        assertFalse(
            "callbackThread 不能是主线程（否则失去后台派发的意义）",
            ht.looper === Looper.getMainLooper(),
        )
    }

    /**
     * `initExecutor` 必须是**单线程**：并发初始化会重复注册监听。
     *
     * 用两条任务验证串行执行（第二条不会与第一条重叠）。
     */
    @Test
    fun initExecutor_runsTasksSerially() {
        val cls = MediaSessionWatcher::class.java
        val execField = cls.getDeclaredField("initExecutor").apply { isAccessible = true }
        val exec = execField.get(MediaSessionWatcher) as java.util.concurrent.ExecutorService

        val inside = CountDownLatch(1)
        val overlapDetected = java.util.concurrent.atomic.AtomicBoolean(false)
        val done = CountDownLatch(2)

        val running = java.util.concurrent.atomic.AtomicBoolean(false)
        repeat(2) {
            exec.execute {
                if (!running.compareAndSet(false, true)) overlapDetected.set(true)
                Thread.sleep(80)
                running.set(false)
                done.countDown()
            }
        }

        assertTrue("两个任务应在合理时间内完成", done.await(5, TimeUnit.SECONDS))
        assertFalse("initExecutor 串行执行，不应有重叠", overlapDetected.get())
    }
}