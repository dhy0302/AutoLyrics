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

package org.eu.dinghongyu.autolyrics.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Build
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import org.eu.dinghongyu.autolyrics.R
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import org.eu.dinghongyu.autolyrics.util.BitmapBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** 专辑封面相关的取图、取色与背景。 */
object AlbumArt {

    /**
     * 从 URI 加载封面。
     * 部分播放器（含某些版本的Spotify）只在 MediaMetadata 里给 `ART_URI` 而不给 Bitmap，
     * 这时需要用 Coil 拉一次。`allowHardware(false)` 是必须的：
     * 硬件位图不能被 Palette 读取，也不能做像素级模糊。
     *
     * v1.8.2 加了 `maxSize`：直接取全尺寸图是内存浪费——
     * 最大的用处（背景模糊）只用到 64px，小卡片也只有 56dp。
     * 限到 320px 后，1000×1000 的封面从 4MB 降到 410KB。
     *
     * ## v1.18.1 加`fresh` 参数 —— 观察占位图时必须置 true
     *
     * 音乐 App 在专辑图就绪前会先返回一张「唱片占位图」（用户实测截图确认）。
     * 那是一次**成功**的加载，Coil 会把它正常缓存 —— 于是后面即使
     * 音乐 App 换成真图，同一个 URI 也会直接命中缓存里的占位图。
     *
     * v1.18.0 的注释写「Coil 失败不缓存，所以不需要动缓存策略」，
     * 那只对 null 成立，**对占位图不成立**。
     *
     * `fresh = true` 时连内存缓存一起跳过，逼 Coil 真的重新去问一次
     * ContentProvider。只有观察阶段用；正常首次加载仍走缓存，
     * 免得同一首歌反复切进切出时重复读盘。
     */
    suspend fun fromUri(context: Context, uri: String, fresh: Boolean = false): Bitmap? =
        withContext(Dispatchers.IO) {
        runCatching {
            val request = ImageRequest.Builder(context)
                .data(uri)
                .allowHardware(false)
                .size(COVER_MAX_PX)
                .apply {
                    if (fresh) memoryCachePolicy(CachePolicy.DISABLED)
                }
                .build()
            // 复用 Coil 的全局单例，不要每次新建 ImageLoader
            val drawable = context.imageLoader.execute(request).drawable
            (drawable as? BitmapDrawable)?.bitmap
        }.getOrNull()
    }

    /**
     * 把 MediaSession 直接给的封面缩到合理尺寸。
     *
     * v1.8.2 新增。MediaSession 的 `METADATA_KEY_ALBUM_ART` 给的是**原始全尺寸**
     * 位图（Spotify 常见 1000×1000 甚至更高），一次 ARGB_8888 就是 4MB+，
     * 而且这份位图会被 StateFlow 长期持有 —— 切歌不释放就一路涨。
     * 但 App 实际最大用途只有 56dp 的封面卡与背景，320px 绰绰有余。
     *
     * 这里**不 recycle 原图**：调用方（MediaSession）可能仍持有它，
     * 且降采样已经把单张从 4MB 压到约 410KB，交给 GC 即可。
     */
    fun downsample(src: Bitmap, maxSize: Int = COVER_MAX_PX): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= maxSize) return src
        val ratio = maxSize.toFloat() / longest
        val w = (src.width * ratio).toInt().coerceAtLeast(1)
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return runCatching {
            Bitmap.createScaledBitmap(src, w, h, true)
        }.getOrDefault(src)
    }

    private const val COVER_MAX_PX = 320
}

/**
 * 统一封面来源：优先 MediaSession直接给的 Bitmap，没有再用 URI 加载。
 *
 * ## v1.18.1：占位图会被后续上报的真图顶掉
 *
 * ### v1.18.0 修错了什么
 *
 * v1.18.0 以为是「取图失败 → null」，于是加了退避重试。**方向就错了**：
 * 用户截到的图证明我们**成功读到了一张 Bitmap**，只是那张图是音乐 App
 * 自己画的「唱片占位图」。于是
 *
 * ```
 * if (bmp != null) { loaded = bmp; return@LaunchedEffect }
 * ```
 *
 * 第一次就判定成功、协程立刻结束，**后面三次重试根本没机会跑**。
 * 这就是「加了重试却完全没用」的原因。
 *
 * 顺带两个 v1.18.0 自身的 bug：
 * 1. `COVER_RETRY_DELAYS_MS = [500, 2000, 5000]` 配 `if (i == lastIndex) break`，
 *    实际尝试时刻是 0s / 0.5s / 2.5s —— **最后一次等待被 break 掉了**，
 *    总覆盖只有 2.5 秒，与注释里写的「约 7.5 秒」不符。
 * 2. 占位图是一次**成功**的加载，Coil 会正常缓存它。
 *    v1.18.0 注释里「Coil 失败不缓存」只对 null 成立，对占位图不成立。
 *
 * ### 这版怎么修：不猜图像，观察「封面后来变了」
 *
 * 播放器补上真实专辑图时，`albumArt` 会从占位图变成**另一张不同的图**。
 * 所以只要取到图之后**继续观察一段时间**，发现同一首歌的封面变了就换过去。
 *
 * **为什么不用图像特征判别占位图**（走过弯路，别再走）：
 * 量过那张占位图 —— 平均饱和度 0.000、100% 纯灰阶，看着很好判别。
 * 但本项目自己的 logo 平均饱和度只有 0.048、93.8% 像素低饱和，
 * **会被误判成占位图**；而占位图的边缘能量反而比真实封面更高，
 * 与直觉相反。黑胶类真实封面会被这套判据杀掉。
 *
 * 观察法不依赖图像内容，只依赖「同一首歌封面变了」这个事实，
 * 因此对任何封面（含纯色、单色、小尺寸）都安全。
 *
 * ### 代价
 *
 * 取到图之后还留一个观察协程，20 秒内每 2 秒比一次。
 * 只在歌词页可见期间存在，切歌/ 离页立即取消，代价可忽略。
 */
@Composable
fun rememberAlbumCover(bitmap: Bitmap?, uri: String?): Bitmap? {
    val context = LocalContext.current
    var loaded: Bitmap? by remember(uri) { mutableStateOf(null) }

    // 观察窗口的起点 uri。`uri` 变了（切歌）时 remember 会重置它，
    // 于是观察协程自然作废，不会拿上一首的图去比下一首。
    LaunchedEffect(uri) {
        loaded = null
        if (uri.isNullOrBlank()) return@LaunchedEffect

        // ---- 阶段一：取到第一张图为止 ----
        //
        // 注意这里**不以「取到图」为终点**，那正是 v1.18.0 的错误。
        // 取到第一张就跳出重试循环，进入阶段二继续观察。
        // 取图阶段：先走快阶梯（300ms→5s），之后每 3 秒再试一次，
        // 直到 COVER_ACQUIRE_WINDOW_MS 用完。
        //
        // v1.19.1：旧实现走完 5 档就 `return`，一旦音乐 App 超过约 10 秒
        // 才上报封面、或那几次请求赶上网络抖动，封面就永久空白 ——
        // 用户实测「切到后台再回来」「切歌再切回」就能恢复，正是因为那会
        // 触发一次新的取图。也就是说**不是取不到，是放弃得太早**。
        var first: Bitmap? = null
        var acquireWait = 0L
        var attempt = 0
        while (acquireWait < COVER_ACQUIRE_WINDOW_MS) {
            val bmp = AlbumArt.fromUri(context, uri)
            if (bmp != null) {
                first = bmp
                break
            }
            val step = COVER_RETRY_DELAYS_MS.getOrNull(attempt) ?: COVER_SLOW_RETRY_MS
            attempt++
            delay(step)
            acquireWait += step
        }
        if (first == null) return@LaunchedEffect
        loaded = first

        // ---- 阶段二：观察「封面后来变了」----
        //
        // 比对不能直接用 `bmp == current`：Bitmap 的 equals() 在
        // Android 上是**逐像素**比较，320px 图每次比要走 10 万像素，
        // 20 秒内 10 次就是 100 万次像素读 —— 太浪费。
        //
        // 这里比的是**内容指纹**（宽高 + 采样点的 RGB），
        // 同样的图必然算出同样的指纹，不同的图几乎不可能撞上。
        // 采样而不是全图哈希，是为了避开逐像素开销。
        var seen = contentKey(first)
        var waited = 0L
        while (waited < COVER_WATCH_WINDOW_MS) {
            delay(COVER_WATCH_INTERVAL_MS)
            waited += COVER_WATCH_INTERVAL_MS
            // 切歌后 uri 会变，这个协程随之被取消；这里再确认一次
            // 是为了防住 uri 恰好又变回同一个值的情况。
            //
            // fresh = true：占位图被 Coil 缓存过，不跳过缓存就永远
            // 读到同一张占位图，观察就白做了。
            val again = AlbumArt.fromUri(context, uri, fresh = true) ?: continue
            val key = contentKey(again)
            if (key != seen) {
                // 真的换成别的图了 —— 大概率是占位图被真图顶掉
                loaded = again
                seen = key
            }
        }
    }

    return bitmap ?: loaded
}

/**
 * v1.18.1：封面的内容指纹，用于判断「是不是同一张图」。
 *
 * 为什么不直接比Bitmap 的 `equals()`：Android 上 `Bitmap.equals()`
 * 是逐像素比较，320×320 的图一次要走 102400 个像素。
 * 观察窗口里要比十几次，负担不必要地大。
 *
 * 取「宽高 + 9 个采样点的 RGB」：同样的图必然得到同样的值，
 * 不同的图要撞上需要九个点同时巧合，概率极低。
 * 采样点取等距分布（中心 + 四边中点 + 四角附近），
 * 对「占位图 → 真图」这种整体替换足够敏感。
 */
private fun contentKey(bmp: Bitmap): Long {
    val w = bmp.width
    val h = bmp.height
    // FNV-1a，溢出是有意为之（Long 环绕运算）
    var acc = 1469598103934665603L          // FNV offset basis
    fun mix(v: Long) {
        acc = acc xor v
        acc *= 1099511628211L
    }
    mix(w.toLong())
    mix(h.toLong())

    // 5×5 均匀采样。取 25 点而不是 9 点：万一碰到大面积纯色的封面，
    // 采样点太少可能全落在同一处颜色上，漏掉「换图」这个事实。
    // 25 次 getPixel 依然很便宜（对比逐像素的 102400 次）。
    for (i in 0 until 5) {
        val yy = ((h - 1) * i / 4).coerceIn(0, h - 1)
        for (j in 0 until 5) {
            val xx = ((w - 1) * j / 4).coerceIn(0, w - 1)
            // ARGB 打包进Long。**每一步都显式加括号** ——
            // Kotlin 里 shl/or 同为中缀函数且同级，靠优先级推断很容易被后人改错。
            val c = bmp.getPixel(xx, yy)
            val alpha = ((c shr 24) and 0xFF).toLong()
            val red = ((c shr 16) and 0xFF).toLong()
            val green = ((c shr 8) and 0xFF).toLong()
            val blue = (c and 0xFF).toLong()
            mix(alpha)
            mix(red)
            mix(green)
            mix(blue)
        }
    }
    return acc
}

/**
 * v1.18.1：取图阶段的退避序列（毫秒）。
 *
 * **改法说明**：v1.18.0 写的是 `if (i == lastIndex) break`，
 * 导致最后一个等待根本没用上，实际只覆盖 2.5 秒。
 * 现在**直接遍历数组本身**（每个值都是「失败后等多久」），
 * 语义就是「失败就等这些时间」，不存在「最后一个被跳过」的问题。
 * 改数组长度就改了重试次数，不要另设次数常量。
 */
private val COVER_RETRY_DELAYS_MS = longArrayOf(300, 800, 1_500, 3_000, 5_000)

/** 快阶梯用尽后，每隔这么久再试一次（直到取图窗口结束）。 */
private const val COVER_SLOW_RETRY_MS = 3_000L

/**
 * 取图的总体窗口。
 *
 * 60 秒是有意放宽的：部分播放器要等自身解析完音频才补上专辑图，
 * 10 秒内拿不到很常见。超时后再放弃比「一上来就放弃」更符合实际。
 */
private const val COVER_ACQUIRE_WINDOW_MS = 60_000L

/**
 * v1.18.1：取到第一张图之后的观察窗口。
 *
 * 取到图不代表取对了 —— 可能只是占位图。播放器补上真图时
 * `albumArt` 会变成另一张图，在窗口内持续比对即可发现。
 *
 * 20 秒的依据：实测音乐 App 在切歌后一两秒就把专辑图写好了，
 * 20 秒是很宽裕的余量。到点就停，不长期占后台。
 */
private const val COVER_WATCH_WINDOW_MS = 20_000L

/** v1.18.1：观察窗口内的比对间隔。 */
private const val COVER_WATCH_INTERVAL_MS = 2_000L

/**
 * 封面主色（单个代表色），供歌词高亮与进度条使用。
 *
 * 与 [rememberAlbumColors] 共用同一份 Palette 结果 —— 见 [rememberAlbumPalette]。
 */
@Composable
fun rememberAlbumAccent(cover: Bitmap?, fallback: Color): Color {
    val palette = rememberAlbumPalette(cover, fallback)
    return palette.accent
}

/** 从专辑封面提取的流体渐变背景用色（双主色 + 衍生色）。 */
data class AlbumColors(
    val primary: Color,
    val secondary: Color,
    /** 主色相偏移 40° 得到的第三色；仅在没有封面时作兜底渐变 */
    val tertiary: Color,
)

/** 一次性从封面取到的全部颜色信息。 */
private data class AlbumPalette(
    val accent: Color,
    val colors: AlbumColors,
)

/**
 * 从封面提取颜色，**整页只跑一次 Palette**。
 *
 * ## v1.8.2 的性能修正
 * 旧版有 `rememberAlbumAccent` 与 `rememberAlbumColors` 两个独立的 Composable，
 * 各自 `Palette.from(cover).generate()` 跑一遍。Palette 要遍历所有像素做量化，
 * 对 1000×1000 的封面单次就要几十毫秒 —— **同一张封面的同一份结果被算了两次**，
 * 纯浪费。现在合并为 [rememberAlbumPalette]，一次生成、三处复用
 * （accent / primary / secondary / tertiary）。
 *
 * 防闪烁要点（沿用旧版实测结论）：颜色状态**不能**以 cover 为 remember 的 key。
 * 封面实例一变（会话切换、元数据重推都会发生），旧写法会先把颜色重置成fallback
 * 渲染一帧，下一帧 Palette 算完才恢复，肉眼看就是整页"一闪一闪"。
 */
@Composable
private fun rememberAlbumPalette(cover: Bitmap?, fallback: Color): AlbumPalette {
    var result by remember { mutableStateOf(AlbumPalette(fallback, AlbumColors(fallback, fallback, fallback))) }

    LaunchedEffect(cover) {
        if (cover == null) {
            result = AlbumPalette(fallback, AlbumColors(fallback, fallback, fallback))
            return@LaunchedEffect
        }
        val computed = withContext(Dispatchers.IO) {
            runCatching {
                val palette = androidx.palette.graphics.Palette.from(cover).generate()
                val primarySwatch = palette.vibrantSwatch
                    ?: palette.lightVibrantSwatch
                    ?: palette.darkVibrantSwatch
                    ?: palette.dominantSwatch
                val secondarySwatch = palette.lightMutedSwatch
                    ?: palette.mutedSwatch
                    ?: palette.darkMutedSwatch
                    ?: primarySwatch
                val accentSwatch = primarySwatch ?: palette.dominantSwatch

                val p = primarySwatch?.rgb?.let { saturate(Color(it)) } ?: fallback
                val s = secondarySwatch?.rgb?.let { saturate(Color(it), boost = 1.1f) } ?: p
                AlbumPalette(
                    accent = accentSwatch?.rgb?.let { Color(it) } ?: fallback,
                    colors = AlbumColors(p, s, shiftHue(p, 40f)),
                )
            }.getOrNull()
        }
        // computed 为 null（取色失败）时保留旧色，避免闪回兜底色
        if (computed != null) result = computed
    }

    // 切歌时颜色平滑过渡而不是硬切
    val accent by animateColorAsState(result.accent, tween(350), label = "albumAccent")
    val primary by animateColorAsState(result.colors.primary, tween(600), label = "fluidPrimary")
    val secondary by animateColorAsState(result.colors.secondary, tween(600), label = "fluidSecondary")
    val tertiary by animateColorAsState(result.colors.tertiary, tween(600), label = "fluidTertiary")
    return AlbumPalette(accent, AlbumColors(primary, secondary, tertiary))
}

/**
 * 取封面的双主色，专供流动背景。
 *
 * 保留旧函数名与签名以免调用方改动，但它现在只是 [rememberAlbumPalette] 的薄包装。
 */
@Composable
fun rememberAlbumColors(cover: Bitmap?, fallback: Color): AlbumColors =
    rememberAlbumPalette(cover, fallback).colors

/** 提饱和、压明度：背景色块要鲜艳但不能晃眼。 */
private fun saturate(color: Color, boost: Float = 1.3f): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgbInt(), hsv)
    hsv[1] = (hsv[1] * boost).coerceIn(0f, 1f)
    hsv[2] = hsv[2].coerceIn(0.35f, 0.85f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** 色相偏移（度），给同一封面衍生出第二、第三种颜色。 */
private fun shiftHue(color: Color, degrees: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgbInt(), hsv)
    hsv[0] = (hsv[0] + degrees + 360f) % 360f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

private fun Color.toArgbInt(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
)

/* ==================================================================== *
 *  流动背景
 * ==================================================================== */

/**
 * 流动背景：盐系「流光」做法。
 *
 * ## 为什么不用 AGSL 程序噪声
 * 旧版从封面取 3 个色再重建，取色阶段会把饱和度压到 0.30，观感是灰雾。
 * 这里改为**直接处理封面位图**：
 *   中心裁方 → 缩到 160px → 高斯模糊 → 网格扭曲 → 放大到 720px
 *   → 再扭曲 → 再模糊到 240px → 饱和度 1.65 → 按亮度补一层薄蒙层
 * 然后每帧只做平移/缩放（Ken Burns），颜色来自封面本身，不会丢色相。
 *
 * ## 暂停
 * [rememberFluidClock] 在暂停时停止累加；绘制仍用同一个 elapsed，
 * 所以画面停在原处，不会切到另一张平涂图。
 */
@Composable
fun FluidBackdrop(
    cover: Bitmap?,
    colors: AlbumColors,
    modifier: Modifier = Modifier,
    animationScale: Float = 1f,
) {
    var artwork by remember { mutableStateOf<Bitmap?>(null) }

    // 位图处理只做一次，放 IO；封面切换时保留旧图直到新图算完，避免闪白。
    LaunchedEffect(cover) {
        if (cover == null) {
            artwork = null
            return@LaunchedEffect
        }
        val processed = withContext(Dispatchers.Default) {
            runCatching { FlowingArtwork.process(cover) }.getOrNull()
        }
        if (processed != null) artwork = processed
    }

    val running = animationScale > 0.01f

    Box(modifier.fillMaxSize()) {
        val art = artwork
        if (art != null) {
            FlowingArtworkCanvas(art = art, running = running, accent = colors.tertiary)
        } else {
            // 没有封面时退回三色渐变；仍不做去饱和
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(colors.primary, colors.secondary, colors.tertiary)
                        )
                    )
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
        }
    }
}

/**
 * 连续圆轨道漂移 + 周期缩放。
 *
 * ## 为什么不用「随机目标 + 定时过渡」
 * 上一版每 2.2 秒换一组随机目标：新目标可能和当前方向相反，
 * 观感就是「在原地小幅打转」，下一个目标拉远时又像「突然复位」。
 * 随机采样本来就不产生持续方向，肉眼会觉得不流动。
 *
 * 现在用一条相位轴 p（0→2π，20 秒一圈），所有位置都是 p 的**周期函数**：
 *
 *   panX = 0.18·sin(p) + 0.04·sin(3p)   // 最大 ±22% 屏宽
 *   panY = 0.12·cos(p) + 0.03·cos(2p)   // 最大 ±15% 屏高
 *   scale = 1.72 + 0.20·sin(2p) + 0.05·cos(3p)  // 1.47~1.97
 *
 * 周期结束把相位减 2π 而不是归零：sin/cos 在 2π 与 0 处同值，画面连续。
 * 暂停时取消协程，相位冻结；恢复时从当前相位继续，不会跳回起点。
 */
@Composable
private fun FlowingArtworkCanvas(art: Bitmap, running: Boolean, accent: Color) {
    // 秒数单调累加，不做短周期回绕。
    // 旧版 20 秒一圈 + 非整数频率 ⇒ 每次回绕都会跳一下；而且视觉上 20 秒
    // 就能察觉重复。这里让时间一直走，shader 用互不成整数比的频率。
    val clock = remember(art) { mutableFloatStateOf(0f) }
    val seconds = clock.floatValue

    LaunchedEffect(art, running) {
        if (!running) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                clock.floatValue += (now - last) / 1_000_000_000f
                last = now
            }
        }
    }

    if (Build.VERSION.SDK_INT >= 33) {
        FlowingWarpCanvas(art = art, time = seconds, accent = accent)
    } else {
        FlowingPanFallback(art = art, time = seconds)
    }
}

/**
 * Android 13+：AGSL 对封面纹理做 UV 形变。画面内部在流，整体不平移。
 */
@Composable
private fun FlowingWarpCanvas(art: Bitmap, time: Float, accent: Color) {
    val context = LocalContext.current
    val shader = remember(context) {
        runCatching {
            android.graphics.RuntimeShader(
                context.resources.openRawResource(R.raw.fluid_warp)
                    .bufferedReader().use { it.readText() }
            )
        }.getOrNull()
    }
    val artShader = remember(art) {
        BitmapShader(art, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            }
        }
    }

    // 64px 灰度噪声：均值 128、±40。softLight 用它给平滑色块加颗粒。
    val noiseShader = remember {
        val side = 64
        val rnd = Random(0x5EED)
        val pixels = IntArray(side * side) {
            val v = (128 + rnd.nextInt(81) - 40).coerceIn(0, 255)
            android.graphics.Color.rgb(v, v, v)
        }
        val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, side, 0, 0, side, side)
        BitmapShader(bmp, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            }
        }
    }

    if (shader == null) {
        // 个别 ROM 解析不了 AGSL：退回整体漂移，至少不是静态
        FlowingPanFallback(art = art, time = time)
        return
    }

    val brush = remember(shader) { ShaderBrush(shader) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Canvas(Modifier.fillMaxSize()) {
            shader.setInputShader("uArt", artShader)
            shader.setInputShader("uNoise", noiseShader)
            shader.setFloatUniform("uResolution", size.width, size.height)
            shader.setFloatUniform("uArtSize", art.width.toFloat())
            shader.setFloatUniform("uTime", time)
            // 每首歌一个相位种子：同一套波形不会在每首歌上完全重复
            shader.setFloatUniform("uSeed", (art.hashCode() and 0xFFFF) / 65535f * 6.2831853f)
            shader.setFloatUniform("uNoiseAlpha", 0.35f)
            shader.setFloatUniform("uColorC", accent.red, accent.green, accent.blue)
            drawRect(brush = brush, size = size)
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.35f),
                            Color.Transparent,
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.55f),
                        )
                    )
                )
        )
    }
}

/** 低版本/AGSL 失败时的降级：整体漂移，幅度比 v1.19.12 收敛。 */
@Composable
private fun FlowingPanFallback(art: Bitmap, time: Float) {
    val image = remember(art) { art.asImageBitmap() }
    // 互不成整数比的慢频率，避免短周期重复
    val scaleValue = 1.58f + 0.10f * sin(time * 0.21f) + 0.03f * cos(time * 0.13f)
    val panXValue = 0.08f * sin(time * 0.17f) + 0.02f * sin(time * 0.31f)
    val panYValue = 0.06f * cos(time * 0.19f) + 0.015f * cos(time * 0.27f)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scaleValue
                    scaleY = scaleValue
                    translationX = panXValue * size.width
                    translationY = panYValue * size.height
                },
        )
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.30f)))
    }
}

/**
 * 封面位图预处理（模仿 SaltPlayer 的 FlowingLightView 思路，独立 Kotlin 实现）。
 *
 * 参数不是照抄：网格偏移用固定相位的正弦场生成，避免复制别人的 mesh 数组。
 */
private object FlowingArtwork {

    fun process(src: Bitmap): Bitmap {
        val square = centerCropSquare(src)
        // 1) 缩小 + 高斯模糊：小图模糊后放大，才有「大色块」而不是细节噪点
        val small = Bitmap.createScaledBitmap(square, 160, 160, true)
        val soft = BitmapBlur.blur(small, downSize = 160, radius = 6)
        // 2) 网格扭曲：打散重复感
        val warped = meshWarp(soft, phase = 0.0f, amplitude = 0.055f)
        // 3) 放大后再扭曲一次，避免拉伸后的规则波纹
        val big = Bitmap.createScaledBitmap(warped, 720, 720, true)
        val warped2 = meshWarp(big, phase = 1.7f, amplitude = 0.035f)
        // 4) 再模糊到 240px：最终由 Compose 双线性放大，形成柔和的大模糊
        val blurred = BitmapBlur.blur(warped2, downSize = 240, radius = 3)
        // 5) 饱和度提升：颜色来自封面，但避免被模糊洗灰
        val colored = saturate(blurred, 1.65f)
        return overlayByLuma(colored)
    }

    private fun centerCropSquare(src: Bitmap): Bitmap {
        val side = minOf(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        return if (side == src.width && side == src.height) src
        else Bitmap.createBitmap(src, x, y, side, side)
    }

    /** 5×5 网格扭曲：边界点不动，内部按正弦场偏移，避免撕边。 */
    private fun meshWarp(src: Bitmap, phase: Float, amplitude: Float): Bitmap {
        val cols = 5
        val rows = 5
        val verts = FloatArray((cols + 1) * (rows + 1) * 2)
        for (y in 0..rows) {
            for (x in 0..cols) {
                val nx = x / cols.toFloat()
                val ny = y / rows.toFloat()
                val edge = x == 0 || x == cols || y == 0 || y == rows
                val p = nx * 2.7f + ny * 3.9f + phase
                val dx = if (edge) 0f else sin(p) * amplitude
                val dy = if (edge) 0f else cos(p * 1.3f) * amplitude
                val i = (y * (cols + 1) + x) * 2
                verts[i] = (nx + dx) * src.width
                verts[i + 1] = (ny + dy) * src.height
            }
        }
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        AndroidCanvas(out).drawBitmapMesh(
            src, cols, rows, verts, 0, null, 0,
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        return out
    }

    private fun saturate(src: Bitmap, factor: Float): Bitmap {
        val matrix = ColorMatrix().apply { setSaturation(factor) }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        AndroidCanvas(out).drawBitmap(src, 0f, 0f, paint)
        return out
    }

    /** 亮封面补一层薄黑，暗封面补一点白，避免整屏过曝/死黑。 */
    private fun overlayByLuma(src: Bitmap): Bitmap {
        val probe = Bitmap.createScaledBitmap(src, 8, 8, false)
        val pixels = IntArray(64)
        probe.getPixels(pixels, 0, 8, 0, 0, 8, 8)
        var sum = 0.0
        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        val luma = sum / 64.0 / 255.0
        val overlay = when {
            luma > 0.78 -> android.graphics.Color.argb(64, 0, 0, 0)
            luma < 0.18 -> android.graphics.Color.argb(48, 255, 255, 255)
            else -> null
        } ?: return src

        val out = src.copy(Bitmap.Config.ARGB_8888, true) ?: return src
        AndroidCanvas(out).drawColor(overlay)
        return out
    }
}

/**
 * Apple Music 风格背景：静态磨砂专辑封面 + 暗色压暗 + 上下渐变。
 *
 * 保留它作为「流体渐变背景」开关关闭时的静态选项。
 */
@Composable
fun AlbumBackdrop(
    cover: Bitmap?,
    modifier: Modifier = Modifier,
) {
    // 64px 小图做两趟盒式模糊，再靠 Compose 放大插值得到柔和的大模糊
    val blurred = remember(cover) { cover?.let { BitmapBlur.blur(it, downSize = 64, radius = 4) } }

    Box(modifier.fillMaxSize()) {
        if (blurred != null) {
            Image(
                bitmap = blurred.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF16213E), Color(0xFF0F3460), Color(0xFF0B1020))
                        )
                    )
            )
        }

        // 整体压暗，保证亮色封面也不会晃眼、歌词可读
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
        // 上下渐变：顶部接状态栏、底部接播放条，过渡更自然
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        Color.Black.copy(alpha = 0.55f),
                        Color.Transparent,
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.82f),
                    )
                )
            )
        )
    }
}

/* ==================================================================== *
 *  封面卡片
 * ==================================================================== */

/**
 * Apple Music 风格封面卡：清晰、圆角、带投影，**不做任何旋转/缩放动画**。
 *
 * v1.8.2：新增 [thumb] 参数。列表与调试页用小尺寸封面时传小图，
 * 避免为了画一个 40dp 的缩略图而持有整张 320px 位图。
 */
@Composable
fun AlbumArtCard(
    cover: Bitmap?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    thumbnailPx: Int = 0,
) {
    val bitmap = remember(cover, thumbnailPx) {
        if (cover == null || thumbnailPx <= 0) cover
        else AlbumArt.downsample(cover, thumbnailPx)
    }

    androidx.compose.material3.Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        shadowElevation = 18.dp,
        color = Color(0xFF101010),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(cornerRadius))
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(Color(0xFF22304A), Color(0xFF101826)))
                    )
                )
            }
        }
    }
}
