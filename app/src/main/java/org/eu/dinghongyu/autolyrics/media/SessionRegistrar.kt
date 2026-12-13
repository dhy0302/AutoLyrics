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

/**
 * 活跃会话监听器的注册/注销接口（v1.20.5，第九轮 P0-1）。
 *
 * ## 为什么需要这层
 *
 * 竞态修复必须能**被验证**。而 `MediaSessionManager` 是 final 的
 * Android 系统类、拿不到真实实例（需要通知读取权限 + 真机）、
 * 也无法控制它"注册到一半被 stop 打断"。
 *
 * 于是上一轮我能写的测试只有两种：
 * - 断言 `AtomicInteger` 递增（没碰真实逻辑）
 * - 反射检查字段存在（更弱）
 *
 * 任务书明确要求"测试必须覆盖生产资源操作路径，不得只测试
 * AtomicInteger 或反射字段"。所以把**注册/注销**这两个动作
 * 抽象成一个两方法的接口，生产实现直接转调 `MediaSessionManager`，
 * 测试实现记录调用并可以阻塞在任意点。
 *
 * ## 刻意做成最小接口
 *
 * 只有两个方法，没有 `getActiveSessions`、没有 controller 管理 ——
 * 那些留在真实实现里。抽象范围刚好覆盖本轮要修的竞态，
 * 不再扩大（任务书禁止"为了测试增加无意义的复杂抽象"）。
 */
internal interface SessionRegistrar {

    /**
     * 注册活跃会话监听。
     *
     * @throws SecurityException 通知读取权限未授予（生产实现会透传）
     */
    fun addListener(
        listener: MediaSessionManager.OnActiveSessionsChangedListener,
        component: ComponentName,
        handler: Handler,
    )

    /** 注销监听。实现应吞掉"从未注册过"这类无害异常。 */
    fun removeListener(listener: MediaSessionManager.OnActiveSessionsChangedListener)

    /**
     * 生产实现：直接转调 [MediaSessionManager]。
     *
     * 三参数 `addOnActiveSessionsChangedListener` 显式指定回调线程 ——
     * 两参数版本会用**调用者线程**构造默认 Handler，而初始化线程没有 Looper
     *（v1.20.1 的 P0 根因）。
     */
    class Real(private val msm: MediaSessionManager) : SessionRegistrar {
        override fun addListener(
            listener: MediaSessionManager.OnActiveSessionsChangedListener,
            component: ComponentName,
            handler: Handler,
        ) {
            msm.addOnActiveSessionsChangedListener(listener, component, handler)
        }

        override fun removeListener(listener: MediaSessionManager.OnActiveSessionsChangedListener) {
            runCatching { msm.removeOnActiveSessionsChangedListener(listener) }
        }
    }
}

/**
 * 会话扫描接口（v1.20.5）。
 *
 * 只抽 `getActiveSessions` 一个方法：`refresh()` 用它，而竞态测试
 * 需要确认"过期任务没有驱动扫描"。
 */
internal interface SessionScanner {
    fun activeControllers(component: ComponentName): List<MediaController>
}

/** 生产实现。 */
internal class RealScanner(private val msm: MediaSessionManager) : SessionScanner {
    override fun activeControllers(component: ComponentName): List<MediaController> =
        msm.getActiveSessions(component)
}