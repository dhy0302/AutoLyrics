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
import androidx.compose.runtime.remember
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
 */
val LocalUiStyle = staticCompositionLocalOf { UiStyle.SALT }

/**
 * v1.19.48：按压缩放反馈（Emil / Glass 风格）。
 *
 * 用法：与 [androidx.compose.foundation.clickable] 共享同一个
 * [MutableInteractionSource]——把按下状态收集出来驱动 scale，
 * 而不是像 ripple 那样另画一层。
 *
 *  - SALT：原样返回（不动行，保持现状零变化）；
 *  - EMIL：tween(150ms, EASE_OUT)，干脆利落；
 *  - GLASS：iOS 弹簧（dampingRatio 0.75），带一点回弹吸附感。
 *
 * 注意放在 `.clickable` **之前**：graphicsLayer 缩放的是含背景的整块行。
 */
@Composable
fun Modifier.pressScale(interactionSource: MutableInteractionSource): Modifier {
    val style = LocalUiStyle.current
    if (style == UiStyle.SALT) return this
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) StyleTokens.PRESS_SCALE else 1f,
        animationSpec = if (style == UiStyle.EMIL) {
            StyleTokens.emilTween(StyleTokens.PRESS_DURATION_MS)
        } else {
            StyleTokens.glassSpring()
        },
        label = "pressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * v1.19.48：列表行错峰入场（Emil 风格）。
 *
 * 挂在进入页面时希望「依次浮现」的行上：初始 alpha 0 / 下移 16dp，
 * 按 index 依次延迟（30ms 起，每项 +45ms，封顶 280ms）后弹起。
 * SALT 原样返回；GLASS 也启用（同样延迟，弹簧驱动）——iOS 列表
 * 原生就有这种入场节奏。
 *
 * 只对常驻组合的行使用（设置一级页的目录行就是）；
 * LazyColumn 的可回收 item 滚回视口会重放动画，若不希望那样
 * 请用 rememberSaveable 或避免在此场景使用。
 */
@Composable
fun Modifier.staggerIn(index: Int): Modifier {
    val style = LocalUiStyle.current
    if (style == UiStyle.SALT) return this
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val delayMs = minOf(
            StyleTokens.STAGGER_BASE_MS + index * StyleTokens.STAGGER_STEP_MS,
            StyleTokens.STAGGER_MAX_MS,
        ).toLong()
        delay(delayMs)
        shown = true
    }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (style == UiStyle.EMIL) {
            StyleTokens.emilTween(StyleTokens.PAGE_ENTER_MS)
        } else {
            StyleTokens.glassSpring()
        },
        label = "staggerIn",
    )
    return graphicsLayer {
        alpha = progress
        translationY = (1f - progress) * 16.dp.toPx()   // GraphicsLayerScope 继承 Density，可直接换算
    }
}
