/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.eu.dinghongyu.autolyrics.data.UiStyle

/**
 * 当前界面风格。MainActivity 在根部提供；组件里直接读，
 * 不用层层传参——风格的受益方正是最深处的那些小控件。
 * v1.19.53：SALT 已删除，默认 M3E。
 */
val LocalUiStyle = staticCompositionLocalOf { UiStyle.M3E }

/**
 * 按压缩放反馈。
 *
 * 与 [androidx.compose.foundation.clickable] 共享同一个
 * [MutableInteractionSource]——把按下状态收集出来驱动 scale，
 * 而不是像 ripple 那样另画一层。
 *
 *  - M3E：官方 expressive 弹簧（0.8/380），bouncy 动效语言；
 *  - MIUIX：iOS/MIUI 弹簧（dampingRatio 0.75），回弹吸附感。
 *
 * 注意放在 `.clickable` **之前**：graphicsLayer 缩放的是含背景的整块行。
 */
@Composable
fun Modifier.pressScale(interactionSource: MutableInteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) StyleTokens.PRESS_SCALE else 1f,
        animationSpec = if (LocalUiStyle.current == UiStyle.M3E) StyleTokens.m3eSpring() else StyleTokens.styleSpring(),
        label = "pressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * 列表行错峰入场。
 *
 * 挂在进入页面时希望「依次浮现」的行上：初始 alpha 0 / 下移 16dp，
 * 按 index 依次延迟（30ms 起，每项 +45ms，封顶 280ms）后弹起。
 *
 * ## ⚠️ v1.22.3：`shown` 必须是 `rememberSaveable`
 *
 * 改前用的是 `remember`，它**不跨重建保留**。设置页在转场中会换槽位
 *（`displayed` ↔ `outgoing`），槽位变化会让页面被重建，于是：
 *
 * ```
 * 返回设置页 → 页面重建 → shown 回到 false
 *          → 整个目录的错峰入场**从头再播一遍**
 * ```
 *
 * 表现就是用户报的「设置页面的字重新刷新」：字从淡到实、从下往上浮，
 * 一行一行再来一次。
 *
 * 换成 `rememberSaveable` 后，重建时 `shown` 直接恢复为 true，
 * `animateFloatAsState` 的初始值就是目标值 —— 不播动画，也不再闪。
 *
 * 注意不能只靠"外层 key 稳定"来避免重建：即使 key 稳定，页面也可能
 * 因为被换到另一个槽位而重新组合。存档是唯一可靠的跨槽位手段。
 */
@Composable
fun Modifier.staggerIn(index: Int): Modifier {
    var shown by rememberSaveable { mutableStateOf(false) }
    // 已显示过就不再排队：否则重建后会白等 30~280ms 才"到齐"，
    // 期间 alpha 仍是 0（虽然 animateFloatAsState 不会播，但延迟期间
    // progress 的初值取决于 target，这里提前返回更干净）。
    LaunchedEffect(Unit) {
        if (shown) return@LaunchedEffect
        val delayMs = minOf(
            StyleTokens.STAGGER_BASE_MS + index * StyleTokens.STAGGER_STEP_MS,
            StyleTokens.STAGGER_MAX_MS,
        ).toLong()
        delay(delayMs)
        shown = true
    }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (LocalUiStyle.current == UiStyle.M3E) StyleTokens.m3eSpring() else StyleTokens.styleSpring(),
        label = "staggerIn",
    )
    return graphicsLayer {
        alpha = progress
        translationY = (1f - progress) * 16.dp.toPx()   // GraphicsLayerScope 继承 Density，可直接换算
    }
}
