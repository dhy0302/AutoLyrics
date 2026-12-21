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
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import org.eu.dinghongyu.autolyrics.data.FlowingMeshPresets
import org.eu.dinghongyu.autolyrics.data.PlayerTheme
import org.eu.dinghongyu.autolyrics.media.PlaybackMonitor
import org.eu.dinghongyu.autolyrics.media.TrackCover
import org.eu.dinghongyu.autolyrics.util.BitmapBlur
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.round
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
fun rememberAlbumCover(
    cover: TrackCover?,
    currentTrackKey: String?,
): Bitmap? {
    val context = LocalContext.current

    // ------------------------------------------------------------------
    // v1.19.35：三条修复，对应用户反馈的三个现象
    //
    // 【1】只认「归属当前歌曲」的封面
    //
    // 切歌那一瞬，新旧元数据**错位到达**：MediaSession 的 albumArt 可能
    // 还是上一首的，而 URI 已经是新的。旧实现拿到的是裸 Bitmap，无从判断
    // 它属于哪首歌 —— 于是要么显示迟一步的旧封面，要么等新封面到了才闪一下。
    // 现在封面带归属（TrackCover.trackKey），对不上就当没有。
    //
    // 【2】remember/LaunchedEffect 的 key 必须是**曲目**，不是 uri
    //
    // 旧实现的 key 是 uri。问题是**很多播放器切歌时沿用同一个 art URI**
    // （同一专辑、或常量占位 URI）。此时 uri 没变 → remember 不重置 →
    // LaunchedEffect 不重启 → **完全不重新取图**，封面就停在上一首。
    // 这正是「来不及获取、也不会自动更新」的根因。
    //
    // 【3】两条来源都要参与，不能让 MediaSession 的图把 URI 那条路挡死
    //
    // 旧写法 `bitmap ?: loaded`：MediaSession 只要给了**任何** Bitmap
    // （包括音乐 App 画的占位图），URI 那条路就完全用不上。
    // 于是占位图会一直显示，URI 加载到的真图永远出不来。
    // ------------------------------------------------------------------

    // 归属校验。
    //
    // `currentTrackKey` 为 null（歌曲信息还没到，例如刚启动或切歌瞬间）
    // 时**不能**丢弃封面 —— 那会让首屏完全空白。此时放宽为「接受」。
    //
    // 反过来，归属明确且不一致时（切歌了但封面还是上一首的）必须丢弃，
    // 否则会显示错的封面。
    val belongs = cover != null &&
        (currentTrackKey == null || cover.trackKey == currentTrackKey)
    val bitmap = if (belongs) cover?.bitmap else null
    val uri = if (belongs) cover?.uri else null

    // 取图结果。key 用**曲目**（切歌必变）+ uri（同一首歌换图源时变）。
    val fetchKey = currentTrackKey
    var loaded: Bitmap? by remember(fetchKey, uri) { mutableStateOf(null) }

    // uri 路径的图的内容指纹（判断「这张图换过没有」）。
    var loadedKey: Long? by remember(fetchKey, uri) { mutableStateOf(null) }
    // 上一次的 uri 指纹（用于判断 uri 这条路是否换过图）。
    val previousUriKey = rememberPreviousUriKey(loadedKey)

    // MediaSession 那条路的内容指纹。
    val mediaKey = bitmap?.let { contentKey(it) }

    LaunchedEffect(fetchKey, uri) {
        loaded = null
        loadedKey = null

        // v1.19.38：**两条来源都没拿到封面时**，主动让元数据缓存失效并重拉。
        //
        // 场景：播放器切歌分几步发 metadata，封面最后才到；
        // 而缓存会把「无封面」那份结果钉住 ⇒ 封面一直空白。
        // 用户实测「切到后台再进来才能拿到」（切后台会 metaCache.clear()）。
        //
        // 这里在后台重试几次，覆盖「封面迟到」的情况；
        // 拿到封面后本协程自然结束（下面的循环会 return）。
        if (bitmap == null && uri.isNullOrBlank()) {
            repeat(COVER_ARTWORK_RETRY_COUNT) {
                delay(COVER_ARTWORK_RETRY_DELAY_MS)
                if (bitmap != null) return@LaunchedEffect
                PlaybackMonitor.refreshArtwork()
            }
        }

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
        loadedKey = contentKey(first)

        // ---- 阶段二：观察「封面后来变了」----
        //
        // 比对不能直接用 `bmp == current`：Bitmap 的 equals() 在
        // Android 上是**逐像素**比较，320px 图每次比要走 10 万像素，
        // 20 秒内 10 次就是 100 万次像素读 —— 太浪费。
        //
        // 这里比的是**内容指纹**（宽高 + 采样点的 RGB），
        // 同样的图必然算出同样的指纹，不同的图几乎不可能撞上。
        // 采样而不是全图哈希，是为了避开逐像素开销。
        var seen = loadedKey ?: contentKey(first)
        var waited = 0L
        // v1.19.35：**首次比对提前**。
        //
        // 音乐 App 往往在切歌后几百毫秒就把真图写好。旧的固定 2 秒间隔
        // 让「占位图 → 真图」这一步最多延迟 2 秒，用户观感就是
        // 「封面半天不更新」。改成首查 400ms、之后回 2 秒：
        // 最快 0.4 秒就能换成真图，同时不会把拉取频率提得太高。
        var firstCheck = true
        while (waited < COVER_WATCH_WINDOW_MS) {
            val interval = if (firstCheck) COVER_WATCH_FIRST_INTERVAL_MS else COVER_WATCH_INTERVAL_MS
            firstCheck = false
            delay(interval)
            waited += interval
            // fresh = true：占位图被 Coil 缓存过，不跳过缓存就永远
            // 读到同一张占位图，观察就白做了。
            val again = AlbumArt.fromUri(context, uri, fresh = true) ?: continue
            val key = contentKey(again)
            if (key != seen) {
                // 真的换成别的图了 —— 大概率是占位图被真图顶掉
                loaded = again
                loadedKey = key
                seen = key
            }
        }
    }

    // ---- 两条来源合并 ----
    //
    // 判据（谁是更新的）：
    //   - 只有一条有 → 用它
    //   - 两条都有且指纹相同 → 同一张图，用 MediaSession 的（零延迟）
    //   - 两条都有且指纹不同 → 有一方是占位图。
    //     此时看 uri 路径是否**换过图**：换过说明 uri 这条拿到的是更新的
    //     （真图顶掉了占位图）→ 用它；没换过说明 uri 那条读到的是缓存里的
    //     旧图（占位图）→ 用 MediaSession 的。
    //
    // 「是否换过图」用 uri 路径自己的指纹变化来判断，而不是全局游标 ——
    // 全局游标在多实例/并发重组下会串味。
    val uriChanged = loadedKey != null && loadedKey != previousUriKey
    val picked = when {
        mediaKey == null -> loaded
        loadedKey == null -> bitmap
        mediaKey == loadedKey -> bitmap
        uriChanged -> loaded
        else -> bitmap
    }

    // v1.19.35：**切歌时保留旧封面**，不要闪空白。
    //
    // 归属不匹配（说明还在等新歌的封面）时若直接返回 null，背景会瞬间变空
    // 再变回 —— 用户体验是「切歌时背景闪一下」。这里把上一首歌的封面留住，
    // 等新封面到了再换；配合 FluidBackdrop 的交叉淡化，
    // 观感是「平滑过渡到新封面」。
    var retained: Bitmap? by remember { mutableStateOf<Bitmap?>(null) }
    // ⚠️ 不能在组合期直接写状态（会触发「state write during composition」）。
    // 用 LaunchedEffect 写：picked 变化时才更新保留的旧封面。
    LaunchedEffect(picked) {
        if (picked != null) retained = picked
    }
    return picked ?: retained
}

/**
 * v1.19.35：上一次 uri 路径图的指纹。
 *
 * 用 `remember` 存而不是全局变量 —— 它必须与组件生命周期绑定，
 * 否则多实例或并发重组时会互相串味。
 */
@Composable
private fun rememberPreviousUriKey(current: Long?): Long? {
    var prev by remember { mutableStateOf<Long?>(null) }
    // current 变化时把「上一次」推给 prev，再把 current 记下来。
    // 用 LaunchedEffect 保证顺序：先更新 prev，再更新 current。
    LaunchedEffect(current) {
        prev = current
    }
    return prev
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
 * v1.19.43：20 秒 → 60 秒。实测依据原本是「音乐 App 切歌后一两秒就写好
 * 专辑图」，但 Spotify 在慢网下（封面要跨 CDN 拉）会明显更久 ——
 * 用户实测 20 秒不够，占位图一直挂着。60 秒 = 最多 30 次带图请求，
 * 单次 320px，代价仍可忽略。
 */
private const val COVER_WATCH_WINDOW_MS = 60_000L

/** v1.18.1：观察窗口内的比对间隔。 */
private const val COVER_WATCH_INTERVAL_MS = 2_000L

/**
 * v1.19.35：观察窗口的**首次**比对间隔。
 *
 * 音乐 App 常在切歌后几百毫秒写好真图。首查提前到 400ms，
 * 「占位图 → 真图」这一步就不再有 2 秒的迟滞。
 */
private const val COVER_WATCH_FIRST_INTERVAL_MS = 400L

/**
 * v1.19.38：两条来源都没封面时，主动重拉元数据的次数与间隔。
 *
 * 播放器切歌分几步发 metadata，封面最后才到；缓存会把「无封面」那份
 * 结果钉住。这里在几秒内主动重试几次，覆盖「封面迟到」的情况，
 * 不必用户切后台（切后台会 `metaCache.clear()`，那才拿得到）。
 */
private const val COVER_ARTWORK_RETRY_COUNT = 4
private const val COVER_ARTWORK_RETRY_DELAY_MS = 1_200L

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
 * ## 结构（v1.19.33，对齐 SaltPlayer c10.onDraw）
 *
 * 反编译 SaltPlayer 12.9.0 的流光类 `c10` 得到精确公式：
 *
 * ```
 * ࡨ = 20 (densityDpi<420) / 32 (>=420)      buffer 分母
 * bw = ceil(w/ࡨ + 58),  bh = ceil(h/ࡨ + 58)    buffer 很小（1080×2400@32 → 92×133）
 * side = round(max(bw,bh) * 1.3)               正方形边长
 * scale = side / coverHeight                   封面被缩到 side 高 → **比 buffer 大得多**
 * 三层：同 scale，各自 postRotate(角度, side/2) + postTranslate(对齐)
 *       再各自额外平移（buffer 尺寸倍数）：层2 (-0.95,-0.70)、层3 (-0.50,+0.70)
 * 整张 blur r=25 → BitmapShader 铺屏
 * ```
 *
 * **「流动感」的来源**：buffer 极小、封面被放大好几倍，屏幕上看到的是封面的
 * **放大局部**。旋转时色块在画面里大幅位移，而不是整张封面原地打转。
 * v1.19.28~32 用「160px 纹理 + Crop 铺满全屏」= 看到整张封面，只在原地转，
 * 所以用户始终觉得「没流动起来」。
 *
 * 探针 scripts/salt_buffer_probe.py 用同一张测试图对比两种结构：
 * Salt 公式的帧间差异 19.1（色块明显移动），全屏 Crop 只有 14.8（原地打转，
 * 且顶部/底部露出锯齿直角）。
 *
 * ## 为什么不用 Salt 的 Canvas 管线
 *
 * Salt 用离屏 Canvas + drawBitmapMesh + RenderScript 大模糊。本机 ROM 上
 * 软件 Canvas / mesh / RenderScript **全部产出纯黑**（见项目记忆），所以这里
 * 用 Compose 等价实现：小 buffer 里画三层 → 整块放大铺屏。放大前的模糊由
 * CPU 预烘焙进纹理（Salt 的 r=25 是在 buffer 尺度上的模糊，本实现改为在
 * 纹理上用大半径模糊，放大后等效）。
 *
 * ## 主题蒙层（v1.19.33）
 *
 * Salt 把 `flowingLightAdditionalColors` 画在**离屏 buffer 上、模糊之前**
 * （浅色主题 #95FFFFFF + #2AFFFFFF），所以最终并不显得那么白、颜色还在。
 * 本项目在屏幕上叠蒙层，等效浓度须重新定标，见 [PlayerTheme.overlayStrength]。
 *
 * ## 暂停
 * animationScale<=0 时合成循环冻结在当前帧，画面停在原处。
 */
@Composable
fun FluidBackdrop(
    cover: Bitmap?,
    colors: AlbumColors,
    theme: PlayerTheme,
    modifier: Modifier = Modifier,
    animationScale: Float = 1f,
    /**
     * v1.19.34：每帧上报「叠加蒙层后的背景平均色」。
     *
     * 歌词字色要按背景取色（对齐 Salt 的对比度二分机制），而背景在
     * 本组件内部合成，调用方拿不到 —— 用回调把色传出去。
     */
    onBackgroundColor: (Int) -> Unit = {},
) {
    var art by remember { mutableStateOf<FlowingArt?>(null) }

    // 纯 CPU 处理：模糊 + 饱和度提升 + 平均色。绝不用软件 Canvas。
    LaunchedEffect(cover) {
        art = if (cover == null) {
            null
        } else {
            withContext(Dispatchers.Default) {
                runCatching { FlowingArtwork.prepare(cover) }.getOrNull()
            }
        }
    }

    // v1.19.33：角度改由 [FlowingLightFrames] 自己按经过时间推进
    // （100/70/40 秒一圈，与 Salt 的三个 ValueAnimator 一致），
    // 不再走 Compose 的 Animatable —— 合成在 CPU 线程，角度由它算更准，
    // 暂停冻结也只需一个标志。
    val running = animationScale > 0.01f

    Box(modifier.fillMaxSize()) {
        val current = art
        if (current != null) {
            // Salt 的做法：底色用封面的平均色，旋转时露出的边角是同色，
            // 不会出现硬边斜带。
            Box(Modifier.fillMaxSize().background(Color(current.averageColor)))

            // v1.19.33：按 Salt 的真实管线重构 —— 每帧 CPU 合成到小 buffer。
            //
            // Salt 的做法（反编译 androidx.media3.c10.onDraw 实证）：
            //   小 buffer（宽/20 或 宽/32 + 58）→ 三层封面错位旋转合成
            //   → 整张 blur r=25 → 放大铺屏。
            // 屏幕上看到的是封面的**放大局部**，旋转时色块在画面里大幅位移
            // —— 这才是「流动感」的来源；v1.19.28~32 的「整张封面铺满全屏
            // 再旋转」只是原地打转（用户反馈「总觉得没流动起来」）。
            //
            // 为什么必须 CPU 合成而不能用三层 Compose Image 叠：
            // Salt 是「合成完才模糊」，层间边界被彻底糊掉；纯 Compose 叠图
            // 做不到，平移会让图层移出屏幕露出硬边直角
            // （探针 scripts/salt_layers_probe.py 复现：黑色三角）。
            //
            // buffer 只有一万多像素，每帧 CPU 重算完全来得及（PIL 参考 2ms）。
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val density = LocalDensity.current
                val screenW = with(density) { maxWidth.toPx() }
                val screenH = with(density) { maxHeight.toPx() }
                if (screenW > 0f && screenH > 0f) {
                    // ࡨ：densityDpi<420 → 20，否则 32（Salt 的 c10.ࡨ）
                    val div = if (LocalConfiguration.current.densityDpi < 420) 20f else 32f
                    val bw = ceil(screenW / div + 58f).toInt().coerceIn(32, 320)
                    val bh = ceil(screenH / div + 58f).toInt().coerceIn(32, 480)
                    val side = round(max(bw, bh) * 1.3f).toInt().coerceIn(48, 640)

                    // 每帧合成：角度变化 → 后台线程算 → 回主线程贴图
                    // mesh 预设按封面哈希挑选（Salt 也是换封面时换一个预设，
                    // 同一首歌保持稳定）。换封面 → 预设变 → 流光形状变。

                    // ⭐⭐⭐ v1.19.210（方案 A）：**key 里不能再有 `current` / `meshSeed`**。
                    //
                    // ## 修复前（这个 bug 让 500ms 交叉淡化从未生效）
                    //
                    // ```kotlin
                    // val frame = remember(current, bw, bh, side, theme, meshSeed) { ... }
                    // ```
                    //
                    // 换封面 ⇒ key 变 ⇒ **造一个全新的 FlowingLightFrames** ⇒ 于是：
                    //
                    // 1. `coverChangeSeen` 永远是 false，`onCoverChanged()` 一律
                    //    early return，`previous` / `crossFade` / `fadeRequested`
                    //    从未被写过 —— UI 侧那段淡出代码是纯死代码；
                    // 2. `loop()` 里的 `elapsed` 归零，三层流光角度瞬间跳回 0°
                    //    ⇒ 就算淡化成真，画面相位也会"跳一下"；
                    // 3. `lastFrame` 为 null，即使绕过第 1 条也没有旧图可淡出。
                    //
                    // ## 现在
                    //
                    // 对象**只建一次**（`bw`/`bh`/`side`/`theme` 变了才重建，
                    // 那是屏幕尺寸或主题变化，属于确实需要重来的情况）。
                    // 封面通过 [FlowingLightFrames.commitSource] 换素材，
                    // 上述三个状态全部延续。
                    val frame = remember(bw, bh, side, theme) {
                        FlowingLightFrames(
                            bw = bw, bh = bh, side = side,
                            initialTexture = current.texture,
                            initialBaseColor = current.averageColor,
                            theme = theme,
                            initialMeshVerts = FlowingMeshPresets.pick(
                                FlowingMeshPresets.seedOf(current.texture),
                            ),
                        )
                    }
                    // 上报背景色，供歌词按背景取色。
                    // 注意：frame.backgroundColor 本身已是 mutableStateOf 托管的属性，
                    // 直接读即可（Compose 会订阅），**不能再用 by 解包** ——
                    // 它是 Int 而不是 State<Int>，用 by 会编译失败。
                    val bgColor = frame.backgroundColor
                    LaunchedEffect(bgColor) {
                        onBackgroundColor(bgColor)
                    }
                    // running 变化不能重启循环（会丢角度进度），用
                    // rememberUpdatedState 让循环内部读到最新值。
                    val runningState = rememberUpdatedState(running)
                    LaunchedEffect(frame) {
                        frame.loop { runningState.value }
                    }

                    // ⭐⭐⭐ v1.19.212：淡化进度由 `Animatable` 驱动。
                    //
                    // ## 为什么不能用合成循环推进
                    //
                    // 合成是 24fps（`delay(42)`，Salt 同款）。700ms 的淡化
                    // 分摊下来只有 700/42 ≈ 17 步，**每步 alpha 跳 6%**。
                    // 整屏图像一次性跳 6% 亮度，人眼在大面积上能察觉
                    // 0.4~0.6%/255 的阶跃 —— 用户说的「还有点卡」正是这个，
                    // 不是掉帧，是**量化太粗**：画面每秒只变 17 次，
                    // 而屏幕在 60/120Hz 刷新。
                    //
                    // `Animatable` 由 Compose 的帧时钟（`withFrameNanos`）推进，
                    // 跟着**显示刷新率**走：60Hz ⇒ 42 步（每步 2.4%）、
                    // 120Hz ⇒ 84 步（每步 1.2%）。合成循环继续以 24fps 换内容，
                    // 两者本就是独立的 —— 一个是内容更新率，一个是透明度插值。
                    //
                    // ## 为什么用 LinearEasing
                    //
                    // Salt 用的其实是 `PathInterpolator(0,0,2.2,1.0)`
                    //（先慢后快再收）。但那个曲线在末尾有跳变风险，
                    // 而当前实现此前是纯线性推进，观感已被用户接受
                    //（反馈是"有点快"而不是"节奏不对"）。
                    // 这里只改推进频率、不改曲线，避免同时动两个变量。
                    // `remember(frame)` 而不是 `remember {}`：frame 重建意味着换了屏幕尺寸
                    // 或主题，此时旧的动画进度没有意义（previous 也是 null）。
                    // 绑定后两者生命周期一致，不会出现"动画停在半途但 previous 已空"。
                    val fadeAnim = remember(frame) { Animatable(1f) }
                    LaunchedEffect(frame.fadeGeneration) {
                        // 首次组合时 fadeGeneration == 0，不该播动画。
                        if (frame.fadeGeneration == 0) return@LaunchedEffect
                        fadeAnim.snapTo(0f)
                        fadeAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = FlowingLightFrames.FADE_DURATION_MS.toInt(),
                                easing = LinearEasing,
                            ),
                        )
                        // 动画结束 → 释放旧帧（v1.19.212）。
                        //
                        // 这一步必须放在 `animateTo` **之后**：它在挂起返回后才执行，
                        // 此时上层（新帧）的 alpha 已经到 1，画面完全由新帧构成，
                        // 底层换成新帧不会有任何视觉变化。
                        //
                        // 不释放的后果：旧帧（一张全屏 ImageBitmap）一直占着内存，
                        // 而且下次换封面时 `previous` 会被重新赋值 —— 那张更旧的图
                        // 就成了孤儿，只能等 GC。
                        frame.previous = null
                    }
                    // ⭐ 换封面 → 换素材 + 触发交叉淡化（时长见 FADE_DURATION_MS）。
                    //
                    // 这里用 `current` 当 key：**只在封面真的变了时**才做有意义的工作。
                    // `LaunchedEffect` 首次组合时也会跑一次，但那时
                    // `needsSourceUpdate` 返回 false（对象刚用同一封面构造），
                    // 所以什么都不会发生 —— 不需要额外的守卫。
                    //
                    // 执行顺序（很重要）：
                    //   1. `onCoverChanged()` 先把 `lastFrame`（当前封面的最后一帧）
                    //      存进 `previous`，并把 `fadeGeneration` +1（UI 侧据此重播淡化）；
                    //   2. `commitSource()` 再换素材。
                    //
                    // 反过来会让"淡出的旧画面"变成新封面 —— 淡化就看不出来了。
                    LaunchedEffect(current) {
                        if (frame.needsSourceUpdate(
                                texture = current.texture,
                                baseColor = current.averageColor,
                            )
                        ) {
                            // ⭐⭐ v1.19.211（方案乙）：缩放先离开主线程。
                            //
                            // 顺序不能改：
                            //   ① prepareSource  —— 挂起，后台缩放，**不碰状态**
                            //   ② onCoverChanged  —— 记旧画面、启动淡化（同步）
                            //   ③ commitSource    —— 换素材（同步）
                            //
                            // ② 与 ③ 之间没有挂起点，所以"淡化起点"与
                            // "素材切换"必然落在同一帧 —— 不会出现
                            // "旧封面在淡、淡到一半材质突变"。
                            //
                            // 反过来说：① 挂起的那几毫秒里画面仍是旧封面，
                            // 但那期间淡化还没启动，用户看不出差别。
                            val prepared = frame.prepareSource(
                                newTexture = current.texture,
                                newBaseColor = current.averageColor,
                                newMeshVerts = FlowingMeshPresets.pick(
                                    FlowingMeshPresets.seedOf(current.texture),
                                ),
                            )
                            frame.onCoverChanged()
                            frame.commitSource(prepared)
                        }
                    }
                    // 贴图：buffer 放大铺满屏幕（相当于 Salt 的 BitmapShader）
                    //
                    // ## ⭐⭐⭐ v1.19.212：合成顺序改了（这不是审美问题）
                    //
                    // 改前两层都乘 alpha：旧帧 `alpha = 1-fade`、新帧 `alpha = fade`。
                    // 两层都是半透明时，中段会漏出**底下的东西**：
                    //
                    // ```
                    // t=0.5：25% 旧帧 + 50% 新帧 + 25% 平均色底
                    // ```
                    //
                    // 也就是说中段不是 50/50 的交叉，而是被"新封面平均色"
                    // 掺了 25% —— 观感是「淡到一半颜色忽然偏一下，再回正」。
                    //
                    // 正确做法：**底层画满不透明**，只有上层乘 alpha。
                    // 这样任意 t 都满足 `(1-t) + t = 1`，严格交叉、不露底。
                    //
                    // 底层用哪帧：淡化过半后新帧才占优，所以底层固定放**旧帧**
                    // 更稳（前半段几乎全是它，后半段被新帧盖住）。
                    // 淡化结束后 `previous` 被释放，那时底层自然是新帧。
                    // ⚠️ 这里**不在组合作用域里读 `fadeAnim.value`**（v1.19.212）。
                    //
                    // `Animatable.value` 背后是 `mutableStateOf`。如果在这一层读它，
                    // 动画期间每一帧都会让整个 `Box` **重组** —— 而它里面是两张
                    // 全屏 `Image`，重组意味着每帧重新比较 Bitmap、重建绘制指令。
                    //
                    // 把读取放进 `graphicsLayer { }` 的 lambda：那是**延迟作用域**
                    //（绘制阶段才执行），只有图层的 alpha 会失效，跳过重组与布局。
                    // 这也是 Compose 官方推荐的"动画只改绘制属性"的做法。
                    //
                    // 代价：是否画第二层的判断必须能在组合期决定，而它依赖 fade。
                    // 折中 —— 用 `frame.previous != null` 作为"需要两层"的判据：
                    // 它是 State 驱动的、只在换封面与动画结束时变，
                    // 整个淡化期间保持为真。真正的 alpha 值仍然在绘制期读。
                    //
                    // 于是淡化端点会多画一层（那时 topAlpha 是 0 或 1，
                    // 视觉上无害），换来的是动画期间**零重组**。
                    val prev = frame.previous
                    if (prev != null) {
                        // 有旧帧 ⇒ 淡化进行中：底层旧帧（不透明）
                        // + 上层新帧（alpha 在绘制期读，不触发重组）
                        Image(
                            bitmap = prev,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Image(
                            bitmap = frame.current,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    // 在绘制阶段读 —— 每帧只失效图层，不重组。
                                    //
                                    // `coerceIn`：Animatable 的插值器或时钟抖动
                                    // 可能让值略微越界。直接传给 graphicsLayer 也会被
                                    // 静默 clamp，但那样就掩盖了调用方的问题。
                                    alpha = fadeAnim.value.coerceIn(0f, 1f)
                                },
                        )
                    } else {
                        // 无淡化：只有新帧
                        Image(
                            bitmap = frame.current,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        } else {
            // 无封面时的兜底底色：跟着主题走。浅色主题用浅底，深灰字才看得清；
            // 深色主题用深底。
            val fallback = if (theme.isDarkTheme) {
                listOf(colors.primary, colors.secondary, colors.tertiary)
            } else {
                listOf(
                    Color(0xFFF2F4F7),
                    Color(0xFFE8EBF0),
                    Color(0xFFDEE3EA),
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(fallback))
            )
        }

        // 主题蒙层（v1.19.33）。
        //
        // Salt 在 onDraw 里用 drawPaint 循环把 flowingLightAdditionalColors
        // 画在**离屏 buffer**上，然后才做 r=25 大模糊 —— 所以浅色主题的
        // #95FFFFFF（59% 白）最终并不显得那么白，颜色也还在。
        //
        // 本项目在屏幕上直接叠蒙层（没有离屏 buffer 可用），照搬同样的
        // 不透明度会把封面彻底洗白：探针实测蒙层 0.95 → 色相桶 12→4，
        // 表现就是「所有歌曲一个色」（用户实图反馈）。
        // 故按屏幕上的等效浓度定标：theme.overlayStrength（0.30/0.12）。
        //
        // 第一层：整体压暗/提亮。底色决定歌词能不能看清。
        // 第二层：轻量叠加，模拟 Salt 第二层蒙层（更淡）。
        val overlayBase = if (theme.isDarkTheme) Color.Black else Color.White
        Box(Modifier.fillMaxSize().background(overlayBase.copy(alpha = theme.overlayStrength)))
        Box(
            Modifier
                .fillMaxSize()
                .background(overlayBase.copy(alpha = theme.overlayStrength * 0.4f))
        )

        // 上下渐变：顶部接状态栏、底部接播放条。用主题同色系（深色主题压黑、
        // 浅色主题提白），否则浅色主题下会留下难看的黑色暗角。
        val edgeColor = if (theme.isDarkTheme) Color.Black else Color.White
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            edgeColor.copy(alpha = 0.35f),
                            Color.Transparent,
                            Color.Transparent,
                            edgeColor.copy(alpha = 0.55f),
                        )
                    )
                )
        )
    }
}

/**
 * 流动背景素材：模糊纹理 + 封面平均色 + 封面原始边长。
 *
 * [coverSidePx] 是中心裁方后的边长（像素），渲染时用来算 Salt 的
 * `scale = side / coverHeight`（封面被放大到 side 高）。
 */
data class FlowingArt(
    val texture: Bitmap,
    val averageColor: Int,
    val coverSidePx: Float,
)

private object FlowingArtwork {

    /**
     * 流动背景素材：模糊后的封面纹理 + 封面平均色。
     *
     * v1.19.28：撤掉 SaltMesh.warp。那 5 组预设顶点是 drawBitmapMesh 的
     * **绝对顶点坐标**（含负值/大于 1），不是相对规则网格的偏移；当成偏移
     * 做反采样会把采样点拉出边界、coerceIn 后撕成大片三角形色块（用户截图
     * 「鬼样子」）。且 Salt 每帧由 ValueAnimator 角度重算顶点，不是静态扭一次。
     * 回归先止损：回到 v1.19.26 的规则模糊图，只保留平均色底与三层旋转。
     *
     * v1.19.33：**加饱和度提升**。反编译 Salt 的流光类 `c10` 发现它在
     * drawBitmap 时用 `ColorMatrix.setSaturation(2.5)`（`c10.ֈ` 初值 2.5f）
     * 处理封面 —— 这是 Salt 流光色彩浓烈、且**每首歌色相明显不同**的根本
     * 原因。之前完全没做这一步，所以画面发灰、看着像"所有歌同色"。
     * 探针 scripts/salt_sat_probe.py 量化：2.5x → 色相桶 9→12、饱和度均值
     * 0.685→0.816，与 Salt 观感一致。
     */
    fun prepare(src: Bitmap): FlowingArt {
        val square = centerCropSquare(src)
        // 1) CPU 模糊（大色块）。半径 14 让画面足够柔，接近 Salt 的大模糊观感。
        val soft = BitmapBlur.blur(square, downSize = 160, radius = 14)
        // 2) 饱和度 ×2.5（Salt 用 ColorMatrix.setSaturation(2.5)）
        val vivid = boostSaturation(soft, 2.5f)
        // 3) 封面平均色：旋转露边时作为底色，避免硬边
        val avg = averageColor(vivid)
        return FlowingArt(vivid, avg, square.width.toFloat())
    }

    /**
     * 饱和度提升（等价 Android 的 ColorMatrix.setSaturation）。
     *
     * Android 的 ColorMatrix.setSaturation 是**保留亮度的线性拉伸**：
     * `out = lum + (c - lum) * factor`，lum 为 RGB 的亮度感知加权。
     * 这里用同一公式手写，避免依赖 Compose 的 ColorMatrix（minSdk 26 可用，
     * 但 Compose 版不支持该 API）。
     */
    private fun boostSaturation(src: Bitmap, factor: Float): Bitmap {
        if (factor <= 1.001f) return src
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            val a = (c ushr 24) and 0xFF
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            // ColorMatrix.setSaturation 用的亮度权重
            val lum = 0.213f * r + 0.715f * g + 0.072f * b
            val nr = (lum + (r - lum) * factor).toInt().coerceIn(0, 255)
            val ng = (lum + (g - lum) * factor).toInt().coerceIn(0, 255)
            val nb = (lum + (b - lum) * factor).toInt().coerceIn(0, 255)
            px[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        dst.setPixels(px, 0, w, 0, 0, w, h)
        return dst
    }

    /** Salt 在 setArtwork 里同样会采样封面求平均色。 */
    private fun averageColor(src: Bitmap): Int {
        val probe = Bitmap.createScaledBitmap(src, 8, 8, false)
        val pixels = IntArray(64)
        probe.getPixels(pixels, 0, 8, 0, 0, 8, 8)
        var r = 0L
        var g = 0L
        var b = 0L
        for (p in pixels) {
            r += (p shr 16) and 0xFF
            g += (p shr 8) and 0xFF
            b += p and 0xFF
        }
        return android.graphics.Color.rgb(
            (r / 64).toInt().coerceIn(0, 255),
            (g / 64).toInt().coerceIn(0, 255),
            (b / 64).toInt().coerceIn(0, 255),
        )
    }

    private fun centerCropSquare(src: Bitmap): Bitmap {
        val side = minOf(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        return if (side == src.width && side == src.height) src
        else Bitmap.createBitmap(src, x, y, side, side)
    }

    /** 亮封面补一层薄黑，暗封面补一点白，避免整屏过曝/死黑。 */
}

/**
 * Apple Music 风格背景：静态磨砂专辑封面 + 暗色压暗 + 上下渐变。
 *
 * 保留它作为「流体渐变背景」开关关闭时的静态选项。
 *
 * v1.19.32：压暗层与上下渐变改为跟随 [theme]（深色主题压黑、浅色主题提白），
 * 与流动背景的蒙层语义保持一致。
 */
@Composable
fun AlbumBackdrop(
    cover: Bitmap?,
    theme: PlayerTheme,
    modifier: Modifier = Modifier,
    /**
     * v1.19.34：上报背景平均色（叠蒙层后），供歌词按背景取色。
     * 静态背景不逐帧变，所以只在封面/主题变化时上报一次。
     */
    onBackgroundColor: (Int) -> Unit = {},
) {
    // 64px 小图做两趟盒式模糊，再靠 Compose 放大插值得到柔和的大模糊
    val blurred = remember(cover) { cover?.let { BitmapBlur.blur(it, downSize = 64, radius = 4) } }

    // 背景色上报（静态背景：封面/主题变化时算一次）。
    // 蒙层与 FluidBackdrop 一致（压黑/提白，浓度取 overlayStrength），
    // 保证两条路径下歌词取色结果相同。
    LaunchedEffect(blurred, theme) {
        val src = blurred ?: return@LaunchedEffect
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val overlayColor = if (theme.isDarkTheme) 0 else 0xFFFFFF
        val a1 = theme.overlayStrength
        val a2 = theme.overlayStrength * 0.4f
        var r = 0L
        var g = 0L
        var b = 0L
        for (p in px) {
            var cr = ((p shr 16) and 0xFF).toFloat()
            var cg = ((p shr 8) and 0xFF).toFloat()
            var cb = (p and 0xFF).toFloat()
            cr += (overlayColor - cr) * a1
            cg += (overlayColor - cg) * a1
            cb += (overlayColor - cb) * a1
            cr += (overlayColor - cr) * a2
            cg += (overlayColor - cg) * a2
            cb += (overlayColor - cb) * a2
            r += cr.toInt()
            g += cg.toInt()
            b += cb.toInt()
        }
        val n = px.size.coerceAtLeast(1)
        onBackgroundColor(
            (0xFF shl 24) or
                ((r / n).toInt().coerceIn(0, 255) shl 16) or
                ((g / n).toInt().coerceIn(0, 255) shl 8) or
                (b / n).toInt().coerceIn(0, 255)
        )
    }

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
                            listOf(
                                if (theme.isDarkTheme) Color(0xFF16213E) else Color(0xFFF2F4F7),
                                if (theme.isDarkTheme) Color(0xFF0F3460) else Color(0xFFE8EBF0),
                                if (theme.isDarkTheme) Color(0xFF0B1020) else Color(0xFFDEE3EA),
                            )
                        )
                    )
            )
        }

        // 整体压暗/提亮，保证亮色封面也不会晃眼、歌词可读
        val edgeColor = if (theme.isDarkTheme) Color.Black else Color.White
        Box(Modifier.fillMaxSize().background(edgeColor.copy(alpha = 0.5f)))
        // 上下渐变：顶部接状态栏、底部接播放条，过渡更自然
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        edgeColor.copy(alpha = 0.55f),
                        Color.Transparent,
                        Color.Transparent,
                        edgeColor.copy(alpha = 0.82f),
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
 *
 * ## v1.19.188：[cornerRadius] 是圆角的**唯一出口**
 *
 * 曾经小缩略图的调用点这样写：
 *
 * ```
 * Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
 * ```
 *
 * 看起来设了 8dp，实际渲染是 20dp。原因在裁剪顺序：
 * `Surface` 会先按**自己的** `shape`（这里的 `cornerRadius`）裁剪内容并绘制，
 * 外层的 `.clip()` 再作用于**已经画完的方块**——此时四角早已是 20dp 的圆弧，
 * 8dp 的裁剪落在圆角之外的空白处，什么都不切。
 *
 * 判据：按截图比例（封面 224px ≈ 56dp，即 4x）拟合深色方块的左上角圆弧，
 * 半径稳定落在 19.4–19.7dp，即 20dp 而非 8dp。
 *
 * ⚠️ 所以改圆角请用本组件的 `cornerRadius` 参数，**不要**在调用点加 `.clip()`。
 * 那会静默失效，且看起来完全合理 —— 这个坑已经踩过一次。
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
