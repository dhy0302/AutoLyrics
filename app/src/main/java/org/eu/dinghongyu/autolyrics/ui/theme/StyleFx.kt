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
 * @param index 同一页面内的行序，决定延迟长短
 * @param rowKey **稳定的行标识**（不随语言/状态变化），用于记录"播过了没"。
 *   不能用 `title` —— 切换语言就变了，会重播。
 *
 * ## ⚠️ v1.22.6：不要再依赖 `remember` / `rememberSaveable`
 *
 * 前两版分别用了 `remember` 和 `rememberSaveable`，都没解决问题 ——
 * 因为真正的失效机制不是"状态没保存"，而是**保存的读写在跨位置时反了**。
 *
 * 页面在转场中会从一个渲染位置搬到另一个（见
 * `ShellTransitionHost` 的结构说明）。Compose 一帧内的顺序是
 * "先 compose 新位置、后 dispose 旧位置"，所以：
 *
 * ```
 * 新位置读 holder['settings']  -> 旧位置还没 dispose，状态还没写回 -> 读不到
 * 新位置于是回到初值             -> 错峰入场从头播 -> 字刷新
 * ```
 *
 * `rememberSaveable` 只能保证"状态存在"，保证不了"读的时候已经到了"。
 *
 * ## 现在：进程级一次性标志
 *
 * 直接问一个**与组合树无关**的集合：这一行播过没有？
 *
 * - 播过 → `shown` 初值就是 true，`animateFloatAsState` 不播
 * - 没播过 → 正常延迟后播放，并记入集合
 *
 * 这符合错峰入场的本质：它是"页面首次出现时的欢迎动效"，
 * 天然应该**每页每进程一次**，而不是"每次重建一次"。
 *
 * 代价：进程重启前不会再播第二次。这正是期望行为 ——
 * 用户报的「字刷新」就是它被多播了。
 */
@Composable
fun Modifier.staggerIn(index: Int, rowKey: String): Modifier {
    val animKey = "stagger:$rowKey:$index"

    // 状态三档：
    //   没记过       -> 首次出现，排队播放入场（shown=false）
    //   记过（任意） -> 用户已经见过这个入场，直接显示，不再播
    //
    // 初值直接从播放记录里读，**不经过任何 Compose 状态恢复机制** ——
    // 所以不受"换位置重建"影响。
    var shown by remember(animKey) { mutableStateOf(StaggerPlayed.contains(animKey)) }

    LaunchedEffect(animKey) {
        if (shown) return@LaunchedEffect
        // ⚠️ **先记账，后延迟**。
        //
        // 反过来的话有个漏洞：延迟期间（最长 280ms）页面若被销毁重建
        // （转场换位置就会），新实例查记录仍"没播过" -> 又排一次队，
        // 延迟被重置、字迟迟不出现。
        StaggerPlayed.mark(animKey)
        val delayMs = minOf(
            StyleTokens.STAGGER_BASE_MS + index * StyleTokens.STAGGER_STEP_MS,
            StyleTokens.STAGGER_MAX_MS,
        ).toLong()
        delay(delayMs)
        shown = true
    }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (LocalUiStyle.current == UiStyle.M3E) {
            StyleTokens.m3eSpring()
        } else {
            StyleTokens.styleSpring()
        },
        label = "staggerIn",
    )
    return graphicsLayer {
        alpha = progress
        translationY = (1f - progress) * 16.dp.toPx()   // GraphicsLayerScope 继承 Density，可直接换算
    }
}

/**
 * 错峰入场的"已播放"记录（v1.22.6）。
 *
 * ## 为什么是全局对象而不是 Compose 状态
 *
 * 它必须**独立于组合树的生命周期**：
 *
 * | 机制 | 能否跨"换位置"保留 |
 * | --- | --- |
 * | `remember` | ✗ 换位置即重建 |
 * | `rememberSaveable` | ✗ 能存，但读的时机早于写 |
 * | 全局集合 | ✓ 与组合树无关 |
 *
 * ## 线程与内存
 *
 * 只在组合/应用线程访问（`LaunchedEffect` 与组合体），
 * 所以用普通 `mutableSetOf` 即可。
 *
 * 条目数上限 = 所有入口行数之和（当前约 20 条），可忽略。
 */
private object StaggerPlayed {
    private val played = mutableSetOf<String>()

    fun contains(key: String): Boolean = key in played

    fun mark(key: String) {
        played.add(key)
    }
}
