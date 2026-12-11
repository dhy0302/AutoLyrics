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

package org.eu.dinghongyu.autolyrics.ui.notify

import org.eu.dinghongyu.autolyrics.i18n.tr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * 通知栏「开启/关闭桌面歌词」动作的接收器。
 *
 * ## v1.18.7：三个按钮只剩一个
 *
 * 原先有开启/关闭、透明、锁定三个。现在透明与锁定两个
 * 已迁进悬浮窗内部（见 [org.eu.dinghongyu.autolyrics.ui.overlay.OverlayContent]），
 * 通知栏只保留这个主开关。
 *
 * ## 打开时为什么强制解锁
 *
 * 用户从通知栏点「开启」，期望的是「马上能用」。
 * 如果恢复成锁定态（点不动、拖不了），他会以为按钮坏了。
 * 所以开启时顺手把 `overlayLocked` 与 `overlayTransparentBg` 归零——
 * 每次从通知栏开启都是干净的可拖动、不透明背景状态，
 * 不沿用上一次的样式。
 */
class OverlayActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val app = context ?: return
        when (intent?.action) {
            ACTION_TOGGLE_OVERLAY -> toggleOverlay(app)
            // v1.18.7 曾删掉透明与锁定两个通知按钮（迁进悬浮窗）。
            // v1.19.46：应用户要求，锁定/解锁以通知按钮回归 ——
            // 锁定后悬浮窗整体点击穿透（v1.18.8 起解锁小窗也已删除），
            // 此前解锁只能回设置页；通知按钮让解锁不用离开当前 App。
            ACTION_TOGGLE_LOCK -> toggleLock(app)
        }
    }

    private fun toggleOverlay(app: Context) {
        val wasOn = SettingsStore.current().overlayEnabled
        if (wasOn) {
            SettingsStore.update { it.copy(overlayEnabled = false) }
            Toast.makeText(app, tr("桌面歌词已关闭", "Overlay lyrics turned off", "桌面歌詞已關閉"), Toast.LENGTH_SHORT).show()
        } else {
            // v1.18.7：开启时把样式也归零——「锁定」与「透明背景」都恢复默认。
            //
            // 用户的要求是「每次开启都是解锁 + 不透明」。
            // 透明尤其要归零：透明模式下窗口没有底框，若上次残留为透明，
            // 这回点「开启」出来的却是个看不见背景的窗口，
            // 用户会以为没生效。
            SettingsStore.update {
                it.copy(
                    overlayEnabled = true,
                    overlayLocked = false,
                    overlayTransparentBg = false,
                )
            }
            Toast.makeText(app, tr("桌面歌词已打开", "Overlay lyrics turned on", "桌面歌詞已開啟"), Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * v1.19.46：锁定/解锁悬浮窗。
     *
     * 只翻 [SettingsStore.Settings.overlayLocked]，不动透明背景等其他样式 ——
     * 与悬浮窗工具栏里的锁定按钮（[org.eu.dinghongyu.autolyrics.ui.overlay.OverlayContent]
     * 的 `onToggleLock`）行为完全一致。悬浮窗关闭时按了也不报错：
     * 设置照样翻转，下次开启悬浮窗直接以对应状态出现
     * （但通知栏「开启桌面歌词」会把锁定归零，见 [toggleOverlay]）。
     */
    private fun toggleLock(app: Context) {
        val was = SettingsStore.current().overlayLocked
        SettingsStore.update { it.copy(overlayLocked = !was) }
        Toast.makeText(
            app,
            if (was) tr("桌面歌词已解锁", "Overlay lyrics unlocked", "桌面歌詞已解鎖") else tr("桌面歌词已锁定", "Overlay lyrics locked", "桌面歌詞已鎖定"),
            Toast.LENGTH_SHORT,
        ).show()
    }

    companion object {
        /**
         * 广播 action。用自定义字符串，避免与其他 Receiver 的隐式 intent 冲突。
         *
         * v1.18.7：透明（`TOGGLE_TRANSPARENT_BG`）action 已随按钮迁进悬浮窗。
         * v1.19.46：锁定以通知按钮回归（[ACTION_TOGGLE_LOCK]）。
         */
        const val ACTION_TOGGLE_OVERLAY = "org.eu.dinghongyu.autolyrics.action.TOGGLE_OVERLAY"
        const val ACTION_TOGGLE_LOCK = "org.eu.dinghongyu.autolyrics.action.TOGGLE_LOCK"
    }
}