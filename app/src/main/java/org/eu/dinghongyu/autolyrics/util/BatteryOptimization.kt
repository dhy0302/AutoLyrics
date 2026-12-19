/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * 电池优化白名单（2026-12-19 新增）。
 *
 * # 为什么需要这个
 *
 * 用户报：App 在后台时切歌，**第一首会让通知栏更新，之后通知栏与桌面歌词
 * 一起停住**，切回 App 才恢复（并重新取词）。
 *
 * 我先后在通知去重键、曲目写入判据、刷新代号三处修了五版，全部无效。
 * 最后用户自己关掉系统电池优化，问题**立刻消失**。
 *
 * ⇒ 真正的根因不在代码里：**系统把整个进程冻结了**。
 * 进程不执行，任何协程、任何 StateFlow、任何通知都不会更新 ——
 * 那些"某个字段没刷新"的解释全都是下游症状。
 *
 * ## 为什么前台服务没能阻止冻结
 *
 * 本服务当时声明为 `dataSync` 类型。Android 14+ 把它定位成
 * 「短时可中断的同步任务」，并且有累计时长上限；不少 OEM ROM 更激进，
 * 直接把这类型的后台进程当作可回收对象。已在 v1.19.171 改为
 * `specialUse`（无时长上限）—— 但**仍不够**，因为国内 ROM 普遍还有
 * 独立于 AOSP 的省电策略，只看"是否在白名单里"。
 *
 * 所以这个白名单入口是必要的一环，不是可选的优化。
 *
 * ## 为什么要引导而不是静默申请
 *
 * `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 直接弹系统对话框最省事，
 * 但 Google Play 对该权限的用途审核很严（只允许少数场景）。
 * 本 App 靠 GitHub Releases 分发、不上 Play，技术上可以用；
 * 不过用 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` 打开**列表页**
 * 让用户自己选，更透明、也不依赖任何特殊权限。
 */
object BatteryOptimization {

    /**
     * 本应用是否已被排除在电池优化之外。
     *
     * `isIgnoringBatteryOptimizations` 在 API 23+ 才有；本 App minSdk 26，
     * 无需版本判断。
     */
    fun isIgnoring(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * 打开系统界面，让用户把本应用加入白名单。
     *
     * 按优先级尝试两个入口：
     *  1. `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` —— 电池优化列表页，
     *     **不需要任何权限**，用户在那里找到本应用并选「不限制」
     *  2. 应用详情页 —— 部分 ROM（以及 Android 15 的部分机型）没有上面那个
     *     页面的直达入口，退到这里让用户手动找「耗电管理 / 后台运行」
     *
     * @return `true` 表示成功打开了某个系统页面；`false` 表示都失败
     *（极少数 ROM 会把两者都裁掉，此时调用方应提示用户手动去设置里找）
     */
    fun openSettings(context: Context): Boolean {
        // 1) 电池优化列表
        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(listIntent) }.isSuccess) return true

        // 2) 应用详情页（兜底）
        val detail = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(detail) }.isSuccess) return true

        // 3) 系统设置首页（最后兜底，至少别什么都不发生）
        val root = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(root) }.isSuccess
    }
}