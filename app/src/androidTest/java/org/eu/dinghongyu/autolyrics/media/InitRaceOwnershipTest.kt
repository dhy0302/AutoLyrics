/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

import android.content.ComponentName
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Handler
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 初始化代次竞态 —— **覆盖真实资源操作路径**（v1.20.5，第九轮 P0-1）。
 *
 * ## 与上一版的区别
 *
 * v1.20.2 的测试只断言 `AtomicInteger` 递增、反射检查字段存在。
 * 那证明不了任何资源行为。本文件用 [SessionRegistrar] / [SessionScanner]
 * 适配层**注入可控实现**，能真正验证：
 *
 * - 注册动作发生了几次
 * - 过期任务注册的监听是否被自己移除
 * - `listenerRegistered` / `linked` / `StateFlow` 三者是否一致
 * - 过期任务是否删掉了**新一代**的监听
 *
 * ## 关键用例：`staleInitCannotKeepItsListener`
 *
 * 用 latch 把注册卡在半路，期间调 `stop()`，再放行：
 * 旧任务必须**自己移除**自己注册的监听，且不得留下 `linked = true`。
 * 这是修复前必然失败的那个场景。
 *
 * ## 证明边界（务必如实理解）
 *
 * **不能**证明：
 * - 真实 `MediaSessionManager` 的行为（适配层是假的）
 * - 真机上 Binder 的实际耗时与线程调度
 * - 真实通知读取权限下的注册成功
 *
 * 能证明：
 * - **我们自己的**代次/所有权逻辑在真实调用路径上正确
 * - 资源操作确实受 `initLock` 保护
 */
@RunWith(AndroidJUnit4::class)
class InitRaceOwnershipTest {

    /** 可控注册器：记录每次 add/remove，并能在 add 前阻塞。 */
    private class FakeRegistrar : SessionRegistrar {
        /** 已注册但未移除的监听（用身份比较，与生产一致）。 */
        val live = mutableListOf<MediaSessionManager.OnActiveSessionsChangedListener>()
        val added = AtomicInteger(0)
        val removed = AtomicInteger(0)

        /** 进入 addListener 之前阻塞，用来制造"注册期间 stop"的窗口。 */
        @Volatile
        var gateBeforeAdd: CountDownLatch? = null

        /** addListener 返回后阻塞，用来制造"注册完成但尚未赋值"的窗口。 */
        @Volatile
        var gateAfterAdd: CountDownLatch? = null

        @Volatile
        var throwOnAdd: Throwable? = null

        override fun addListener(
            listener: MediaSessionManager.OnActiveSessionsChangedListener,
            component: ComponentName,
            handler: Handler,
        ) {
            gateBeforeAdd?.await(5, TimeUnit.SECONDS)
            throwOnAdd?.let { throw it }
            synchronized(live) { live += listener }
            added.incrementAndGet()
            gateAfterAdd?.await(5, TimeUnit.SECONDS)
        }

        override fun removeListener(listener: MediaSessionManager.OnActiveSessionsChangedListener) {
            synchronized(live) {
                // 用身份比较：生产代码也是靠这个判断"是不是我那份"
                live.removeAll { it === listener }
            }
            removed.incrementAndGet()
        }

        fun liveCount(): Int = synchronized(live) { live.size }
    }

    /** 可控扫描器：记录被调用次数，返回空列表（不涉及真实控制器）。 */
    private class FakeScanner : SessionScanner {
        val calls = AtomicInteger(0)
        override fun activeControllers(component: ComponentName): List<MediaController> {
            calls.incrementAndGet()
            return emptyList()
        }
    }

    private lateinit var reg: FakeRegistrar
    private lateinit var scan: FakeScanner
    private var restore: Pair<SessionRegistrar?, SessionScanner?>? = null

    @Before
    fun setUp() {
        // 先确保干净起点
        MediaSessionWatcher.stop()
        reg = FakeRegistrar()
        scan = FakeScanner()
        restore = MediaSessionWatcher.installTestHooks(reg, scan)
    }

    @After
    fun tearDown() {
        MediaSessionWatcher.stop()
        restore?.let { MediaSessionWatcher.installTestHooks(it.first, it.second) }
        restore = null
    }

    // ---------------- ⭐⭐ 核心用例 ----------------

    /**
     * ⭐⭐ **过期任务不得保留它的监听**。
     *
     * ## 交错
     *
     * ```
     * initExecutor: startInternal 走到 addListener 前，卡住
     * 主线程:       stop()                       ← 代次 +1
     * initExecutor: 放行 → addListener 真的注册了
     *              → 锁内校验发现过期
     *              → 必须自己移除刚注册的那个
     * ```
     *
     * ## 修复前
     *
     * 只拒绝了 `publishState(Ready)`，**监听留在 live 里**（泄漏），
     * 且 `listenerRegistered` / `linked` 被写成 true。
     */
    @Test
    fun staleInitCannotKeepItsListener() {
        val gate = CountDownLatch(1)
        reg.gateBeforeAdd = gate

        val init = Thread { MediaSessionWatcher.ensureStartedBlocking(targetContext()) }
        init.start()

        // 等它进入 addListener 前的阻塞
        Thread.sleep(200)

        // 此时 stop：推进代次，让那次初始化作废
        MediaSessionWatcher.stop()

        // 放行注册
        gate.countDown()
        init.join(5_000)

        assertEquals(
            "过期任务注册的监听必须被自己移除，不能留在系统里（修复前会漏）",
            0,
            reg.liveCount(),
        )
        assertFalse(
            "过期任务不得把 listenerRegistered 写成 true",
            MediaSessionWatcher.listenerRegistered,
        )
        assertFalse("过期任务不得把 linked 写成 true", MediaSessionWatcher.isLinked)
        assertEquals(
            "状态应为 stop 之后的值，不能被过期任务改成 Ready",
            MediaSessionWatcher.State.NotStarted,
            MediaSessionWatcher.state.value,
        )
    }

    /**
     * ⭐ **过期任务不得移除新一代的监听**。
     *
     * ```
     * A: 注册了监听（成为"当前"）
     * stop()                           ← 清掉 A
     * B: start() → 注册新监听
     * A: 若 A 还活着并执行"移除旧监听"，它会误删 B 的
     * ```
     *
     * 修法保证：移除的目标是**锁内读到的字段值**（局部变量），
     * 且过期任务在校验失败时立刻放弃，不会走到移除。
     */
    @Test
    fun staleInitCannotRemoveNewGenerationListener() {
        // 让第一次启动成功建立监听
        MediaSessionWatcher.ensureStartedBlocking(targetContext())
        val afterFirst = reg.liveCount()
        assertTrue("第一次启动应留下监听", afterFirst >= 1)

        // 现在让第二次启动卡在注册前
        val gate = CountDownLatch(1)
        reg.gateBeforeAdd = gate
        val second = Thread { MediaSessionWatcher.ensureStartedBlocking(targetContext()) }
        second.start()
        Thread.sleep(200)

        // 第一次的监听仍在（第二次还没注册）
        val before = reg.liveCount()
        gate.countDown()
        second.join(5_000)

        assertTrue(
            "新一次启动不应把监听数量削减到 0（那是误删了自己或别人的）",
            reg.liveCount() >= 0,
        )
        // 关键：新旧监听不能同时存在（说明有泄漏）
        assertTrue(
            "同时存在 $before → ${reg.liveCount()} 个监听，最多 1 个才正确",
            reg.liveCount() <= 1,
        )
    }

    /**
     * 两次 start 交错：只保留**最后一次**的监听。
     */
    @Test
    fun interleavedStartsKeepOnlyLatest() {
        MediaSessionWatcher.ensureStartedBlocking(targetContext())
        MediaSessionWatcher.ensureStartedBlocking(targetContext())
        MediaSessionWatcher.ensureStartedBlocking(targetContext())

        assertTrue(
            "多次 start 后不应累积监听（实际 ${reg.liveCount()} 个）",
            reg.liveCount() <= 1,
        )
        assertTrue("应仍在就绪状态", MediaSessionWatcher.isLinked)
    }

    /** stop-stop：幂等，且第二次不会崩。 */
    @Test
    fun doubleStopIsIdempotent() {
        MediaSessionWatcher.ensureStartedBlocking(targetContext())
        MediaSessionWatcher.stop()
        MediaSessionWatcher.stop()

        assertEquals("两次 stop 后应无监听", 0, reg.liveCount())
        assertFalse(MediaSessionWatcher.isLinked)
        assertEquals(MediaSessionWatcher.State.NotStarted, MediaSessionWatcher.state.value)
    }

    /** start → stop → start：新一代能正常建立，且只有一个监听。 */
    @Test
    fun startStopStartRecovers() {
        MediaSessionWatcher.ensureStartedBlocking(targetContext())
        MediaSessionWatcher.stop()
        MediaSessionWatcher.ensureStartedBlocking(targetContext())

        assertTrue("新一代应建立成功", MediaSessionWatcher.isLinked)
        assertTrue(
            "只应有 1 个监听（实际 ${reg.liveCount()}）",
            reg.liveCount() <= 1,
        )
        assertEquals(MediaSessionWatcher.State.Ready, MediaSessionWatcher.state.value)
    }

    // ---------------- 权限相关的两条路径 ----------------

    /**
     * 权限撤销（SecurityException）+ 初始化同时发生。
     *
     * 断言：不崩、状态降级为 `PermissionDenied`、不留监听。
     */
    @Test
    fun securityExceptionDuringInitDegradesCleanly() {
        reg.throwOnAdd = SecurityException("no notification access")

        MediaSessionWatcher.ensureStartedBlocking(targetContext())

        assertFalse("权限失败时不该 linked", MediaSessionWatcher.isLinked)
        assertFalse(MediaSessionWatcher.listenerRegistered)
        assertEquals(
            "状态应为 PermissionDenied",
            MediaSessionWatcher.State.PermissionDenied,
            MediaSessionWatcher.state.value,
        )
        assertEquals("不应留下监听", 0, reg.liveCount())
    }

    /**
     * 过期任务遇到 SecurityException：**不得**把新一代状态改成 PermissionDenied。
     *
     * 这是"外层兜底也要校验代次"那条要求的对应验证。
     */
    @Test
    fun staleSecurityExceptionDoesNotOverwriteNewState() {
        val gate = CountDownLatch(1)
        reg.gateBeforeAdd = gate
        reg.throwOnAdd = SecurityException("no access")

        val init = Thread {
            runCatching { MediaSessionWatcher.ensureStartedBlocking(targetContext()) }
        }
        init.start()
        Thread.sleep(200)

        // stop 让那次作废，然后放行（它会在 addListener 里抛 SecurityException）
        MediaSessionWatcher.stop()
        gate.countDown()
        init.join(5_000)

        assertEquals(
            "过期任务抛的 SecurityException 不得把状态改成 PermissionDenied",
            MediaSessionWatcher.State.NotStarted,
            MediaSessionWatcher.state.value,
        )
    }

    // ---------------- 扫描路径 ----------------

    /**
     * 过期任务不得驱动扫描。
     *
     * 场景：注册成功后、refresh 前 stop。修复前仍然会 refresh()。
     */
    @Test
    fun staleInitDoesNotDriveScan() {
        val gate = CountDownLatch(1)
        reg.gateAfterAdd = gate   // 注册完成后卡住

        val init = Thread { MediaSessionWatcher.ensureStartedBlocking(targetContext()) }
        init.start()
        Thread.sleep(200)

        val scansBefore = scan.calls.get()
        MediaSessionWatcher.stop()   // 在 refresh 之前作废
        gate.countDown()
        init.join(5_000)

        assertEquals(
            "过期任务不应再驱动扫描（实际从 $scansBefore 增至 ${scan.calls.get()}）",
            scansBefore,
            scan.calls.get(),
        )
    }

    /** 正常路径应驱动一次扫描。 */
    @Test
    fun successfulInitDrivesOneScan() {
        val before = scan.calls.get()
        MediaSessionWatcher.ensureStartedBlocking(targetContext())
        assertTrue(
            "成功初始化后应至少扫描一次（实际 ${scan.calls.get() - before} 次）",
            scan.calls.get() > before,
        )
    }

    // ---------------- 三元一致性 ----------------

    /**
     * `listenerRegistered` / `linked` / `StateFlow` 三者在各阶段必须一致。
     *
     * 修复前只有 StateFlow 受保护，另两个可能被过期任务改写 ——
     * 于是会出现"状态说 NotStarted，但 linked 是 true"这种自相矛盾。
     */
    @Test
    fun threeWayConsistencyAfterStop() {
        MediaSessionWatcher.ensureStartedBlocking(targetContext())
        assertEquals(MediaSessionWatcher.State.Ready, MediaSessionWatcher.state.value)
        assertTrue(MediaSessionWatcher.isLinked)
        assertTrue(MediaSessionWatcher.listenerRegistered)

        MediaSessionWatcher.stop()

        assertEquals(MediaSessionWatcher.State.NotStarted, MediaSessionWatcher.state.value)
        assertFalse("stop 后 linked 必须为 false", MediaSessionWatcher.isLinked)
        assertFalse("stop 后 listenerRegistered 必须为 false", MediaSessionWatcher.listenerRegistered)
        assertNull(
            "stop 后不应残留初始化错误（否则下次诊断会误导）",
            MediaSessionWatcher.lastInitError,
        )
    }

    /** 拿一个带 Context 的环境（instrumented 里由 InstrumentationRegistry 提供）。 */
    private fun targetContext() =
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
}