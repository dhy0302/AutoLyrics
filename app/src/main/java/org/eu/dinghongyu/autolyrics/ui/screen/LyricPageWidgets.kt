/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import org.eu.dinghongyu.autolyrics.i18n.tr

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import org.eu.dinghongyu.autolyrics.media.MediaSessionWatcher
import org.eu.dinghongyu.autolyrics.R
import org.eu.dinghongyu.autolyrics.data.PlayerTheme

/**
 * 歌词页上的小部件集合（v1.19.56 从 HomeScreen.kt 拆出）。
 *
 * ## 为什么拆
 *
 * HomeScreen.kt 原本 1617 行，混合了三类完全不同的东西：
 *  1. 页面骨架与状态编排（常亮、进度同步、滚动对齐、返回处理）；
 *  2. 歌词列表与逐行渲染（AppleLyricList / AppleLyricLine）；
 *  3. **本文件这些与页面状态无关的独立小部件**。
 *
 * 第 3 类最容易被安全外移：它们只吃入参（颜色、回调），不读任何页面
 * 内部状态，也不被页面之外的东西调用。搬出来之后 HomeScreen 的
 * 状态编排一眼能看完，改这些小组件也不必在千行文件里滚动。
 *
 * ⚠️ 全部保持 `internal` 而非 private：HomeScreen 仍需调用它们。
 */

/**
 * v1.12.9：歌曲信息行右上角的操作位 —— 「重取」或「开权限」。
 *
 * 这两个动作原本在 38dp 顶栏里（顶栏还有居中的「正在播放」小字和滑块设置入口）。
 * 顶栏移除后搬到这里，位置就是原设置入口所在的右上角。
 *
 * ## 为什么不用 TextButton
 *
 * 要让它与左侧歌名**同线**（它排在右侧竖列的第一位，列高由它和精简按钮撑起，
 * 左列随之垂直居中，于是歌名自然与它对齐），
 * 而 TextButton 在 Material3 下有 40dp 的默认最小高度，
 * 文字中心落在 20dp 处，比歌名行中心（约 12dp）低 8dp，肉眼能看出错位。
 *
 * 压到 32dp 后居中点在 16dp，与歌名只差 4dp。宽度交给内容决定
 * （`padding(horizontal = 8.dp)`），不会把「开权限」三个字挤断。
 */
@Composable
internal fun RightTopAction(
    listenerOk: Boolean,
    hasTrack: Boolean,
    color: Color,
    onRefresh: () -> Unit,
    onOpenListenerSettings: () -> Unit,
) {
    val label: String
    val action: () -> Unit
    when {
        // 权限没给时优先引导开权限——这时tr("重取", "Refetch", "重取")没有意义（根本没有播放信息可查）
        !listenerOk -> {
            label = tr("开权限", "Grant", "開權限")
            action = onOpenListenerSettings
        }
        hasTrack -> {
            label = tr("重取", "Refetch", "重取")
            action = onRefresh
        }
        // 没权限问题也没在播：这个位置留空，不要摆一个点了没反应的按钮
        else -> return
    }
    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = action)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            // 开权限是"需要用户动手"的引导，给足不透明度；重取是次要动作，压暗
            color = color.copy(alpha = if (listenerOk) 0.55f else 1f),
        )
    }
}

/**
 * 精简模式切换按钮。
 *
 * v1.8.0：以前这里是一行「轻触封面 → 只看歌词」的小字提示 + 一个
 * 「显示全部 ✕」文字按钮。两者不对称，而且指令式文案很生硬——
 * 用户看到封面就该知道它可点，不需要被告知。
 * 现在做成一个 32dp 的方块按钮（`expand=false` 为折叠成方块，`true` 为展开成横条），
 * 两种模式下的位置、尺寸、颜色完全对称。
 */
@Composable
internal fun MinimalToggle(
expand: Boolean,
color: Color,
    /** v1.19.32：玻璃片底色，跟随歌词页主题。 */
    glassColor: Color,
onClick: () -> Unit,
) {
Box(
    modifier = Modifier
        .then(if (expand) Modifier.width(64.dp).height(28.dp) else Modifier.size(32.dp))
        .clip(RoundedCornerShape(10.dp))
        .background(glassColor)
        .clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
) {
    Icon(
        painter = painterResource(if (expand) R.drawable.ic_expand else R.drawable.ic_collapse),
        contentDescription = if (expand) tr("显示全部", "Show all", "顯示全部") else tr("只看歌词", "Lyrics only", "只看歌詞"),
        tint = color.copy(alpha = 0.62f),
        modifier = Modifier.size(16.dp),
    )
}
}

/**
 * 权限提示卡。
 *
 * v1.8.0：原先用 `Color.White.copy(alpha=0.1f)` 当底 +纯白文字，
 * 在流体背景上会糊成一块脏灰。这里改成「黑色半透明 + 细描边」的
 * 玻璃片，所有文字走歌词主题色（[lyricColor]），与整页保持同一套配色。
 */
@Composable
internal fun PermissionCard(
listenerOk: Boolean,
overlayOk: Boolean,
notifyOk: Boolean,
lyricColor: Color,
    /** v1.19.32：玻璃片底色，跟随歌词页主题。 */
    glassColor: Color,
onGrantNotifications: () -> Unit,
onOpenListenerSettings: () -> Unit,
onOpenOverlaySettings: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(glassColor)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            tr("还需要以下权限", "Still needs these permissions", "還需要以下權限"),
            color = lyricColor,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(2.dp))
        if (!listenerOk) PermissionRow(tr("通知读取（抓取播放信息必需）", "Notification access (required to read playback)", "通知讀取（抓取播放資訊所需）"), lyricColor, onOpenListenerSettings)
        if (!overlayOk) PermissionRow(tr("悬浮窗（桌面歌词）", "Display over other apps (overlay)", "懸浮視窗（桌面歌詞）"), lyricColor, onOpenOverlaySettings)
        if (!notifyOk) PermissionRow(tr("发送通知（显示播放信息）", "Post notifications (show playback)", "傳送通知（顯示播放資訊）"), lyricColor, onGrantNotifications)
    }
}

@Composable
internal fun PermissionRow(text: String, lyricColor: Color, onClick: () -> Unit) {
Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .clickable(onClick = onClick)
        .padding(vertical = 6.dp),
) {
    Text(
        text,
        Modifier.weight(1f),
        fontSize = 12.sp,
        color = lyricColor.copy(alpha = 0.82f),
    )
    Text(
        tr("去开启 ›", "Enable ›", "前往開啟 ›"),
        fontSize = 11.sp,
        color = lyricColor.copy(alpha = 0.62f),
    )
}
}

/**
 * 已授予通知读取权限，但MediaSession 抓取链路仍未建立。
 * 「重试」先就地重建链路（多数情况这一步就能恢复，无需跳系统设置）；
 * 1.5s 后仍未成功，才提示去系统设置重新授权。
 */
@Composable
internal fun RebindHint(
    /**
     * 链路真实状态（v1.20.1 新增）。
     *
     * ## 为什么必须传状态而不是一个"是否显示"的布尔量
     *
     * 修复前的提示文案靠 `delay(1500)` 之后把 `waited` 置 true 来切换：
     * 前 1.5 秒说"正在恢复"，之后说"没就绪，先点重试"。
     * 那是**用时间伪造状态** —— 它不知道后台到底在做什么，
     * 只是假设"1.5 秒应该够了"。
     *
     * 现在的文案完全由状态决定：
     *
     * | 状态 | 文案 |
     * | --- | --- |
     * | [MediaSessionWatcher.State.Initializing] | 正在建立播放检测… |
     * | [MediaSessionWatcher.State.Failed] | 播放检测初始化失败 |
     * | [MediaSessionWatcher.State.PermissionDenied] | 需要通知读取权限 |
     *
     * Ready 不会走到这里（调用方已经过滤），所以不需要为它准备文案。
     */
    state: MediaSessionWatcher.State,
    lyricColor: Color,
    /** v1.19.32：玻璃片底色，跟随歌词页主题。 */
    glassColor: Color,
    /** v1.19.32：主题，用于「重试」按钮的反色底。 */
    theme: PlayerTheme,
    onRetry: () -> Unit,
    onOpenListenerSettings: () -> Unit,
) {
    // 修复前这里有一个 `delay(1500)` + `waited` 标志，用来"假装"初始化进度。
    // 现在不需要了：状态是真实推送过来的。
    val initializing = state == MediaSessionWatcher.State.Initializing

    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(glassColor)
            // 测试标识（v1.20.1）：供 instrumentation 断言它何时真的消失。
            .testTag("rebind_hint")
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = when (state) {
                MediaSessionWatcher.State.Initializing ->
                    tr(
                        "正在建立播放检测…",
                        "Setting up playback detection…",
                        "正在建立播放偵測…",
                    )
                MediaSessionWatcher.State.PermissionDenied ->
                    tr(
                        "需要「通知读取」权限才能检测正在播放的歌曲",
                        "Notification access is required to detect the current track",
                        "需要「通知讀取」權限才能偵測目前播放的歌曲",
                    )
                MediaSessionWatcher.State.Failed ->
                    tr(
                        "播放检测初始化失败，可点「重试」再试一次",
                        "Playback detection failed to start; tap Retry to try again",
                        "播放偵測初始化失敗，可點「重試」再試一次",
                    )
                // Ready / NotStarted 理论上不会渲染本组件
                //（Ready 时调用方不显示；NotStarted 时上游尚未请求初始化）。
                else -> tr(
                    "播放检测未就绪",
                    "Playback detection not ready",
                    "播放偵測尚未就緒",
                )
            },
            color = lyricColor,
            fontSize = 13.sp,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 权限缺失时才强引导去系统设置 —— 初始化失败给"重试"就够了，
            // 把用户推去系统设置反而让他以为是自己没开权限。
            if (state == MediaSessionWatcher.State.PermissionDenied) {
                Text(
                    tr("去设置 ›", "Settings ›", "前往設定 ›"),
                    fontSize = 11.sp,
                    color = lyricColor.copy(alpha = 0.62f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(onClick = onOpenListenerSettings)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            if (!initializing) {
                Text(
                    tr("重试", "Retry", "重試"),
                    fontSize = 11.sp,
                    color = lyricColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        // v1.19.32：按钮底与卡片底要反色，否则浅色主题下白底压白底看不见。
                        .background(
                            if (theme.isDarkTheme) {
                                Color.White.copy(alpha = 0.12f)
                            } else {
                                Color.Black.copy(alpha = 0.10f)
                            }
                        )
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

internal fun appLabel(pkg: String): String = when (pkg) {
"com.spotify.music" -> "Spotify"
"com.apple.android.music" -> "Apple Music"
"com.google.android.apps.youtube.music" -> "YouTube Music"
"com.netease.cloudmusic" -> tr("网易云", "NetEase", "網易雲")
"com.tencent.qqmusic" -> tr("QQ音乐", "QQ Music", "QQ音樂")
"com.kugou.android", "com.kugou.android.lite" -> tr("酷狗", "Kugou", "酷狗")
"cn.kuwo.player" -> tr("酷我", "Kuwo", "酷我")
else -> pkg.substringAfterLast('.')
}

/**
 * 从 [Context] 一层层剥到 [Activity]。
 *
 * 常亮要改的是 `window.addFlags`，而 Compose 给的 `LocalContext` 通常是
 * `ContextWrapper`（甚至不是 Activity），直接取会崩。
 *
 * 注意本项目是单 Activity，`MainActivity` 外面套了几层 ContextWrapper
 * （Compose 的 AndroidComposeView 会包一层），所以必须循环剥而不是只判一次。
 * 剥不到就返回 null，调用方按「拿不到窗口就不动」处理 —— 常亮只是锦上添花，
 * 不值得为此让整个歌词页崩掉。
 */
internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
