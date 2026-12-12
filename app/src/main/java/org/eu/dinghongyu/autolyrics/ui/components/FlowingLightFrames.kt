/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.components

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.data.FlowingMeshPresets
import org.eu.dinghongyu.autolyrics.data.PlayerTheme
import org.eu.dinghongyu.autolyrics.util.BitmapBlur
import org.eu.dinghongyu.autolyrics.util.MeshWarp
import org.eu.dinghongyu.autolyrics.util.FlowingLightSynthesizer

/**
 * 流动背景的逐帧合成器（v1.19.33）。
 *
 * ## 它做什么
 *
 * 复刻 SaltPlayer 流光类 `c10.onDraw` 的真实管线：
 *
 * ```
 * 小 buffer（宽/20 或 宽/32 + 58）
 *   → 三层封面按 100/70/40 秒错位旋转合成
 *   → 整张大模糊
 *   → 放大铺满屏幕
 * ```
 *
 * 屏幕上看到的是封面的**放大局部**，所以旋转时色块在画面里大幅位移，
 * 这才是 Salt 那种「流动」的观感；把整张封面铺满屏幕再旋转只会原地打转。
 *
 * ## 为什么用 CPU 而不用 Compose 图层
 *
 * Salt 是「三层合成完才模糊」，层间边界被彻底糊掉。纯 Compose 叠三层 Image
 * 做不到：平移会让图层移出屏幕、露出硬边直角（探针
 * scripts/salt_layers_probe.py 复现出黑色三角）。
 * 而本机软件 Canvas / drawBitmapMesh / RenderScript 全部产出纯黑，
 * 只能自己用 CPU 逐像素合成。
 *
 * buffer 很小（1080×2400@32 → 92×133 = 1.2 万像素），每帧重算完全来得及。
 */
internal class FlowingLightFrames(
    private val bw: Int,
    private val bh: Int,
    /** 正方形边长：封面被缩到这个高度（Salt 的 side）。 */
    private val side: Int,
    private val texture: Bitmap,
    private val baseColor: Int,
    /** 主题：决定蒙层方向，也用于求「叠加蒙层后」的平均色。 */
    private val theme: PlayerTheme,
    /**
     * v1.19.34：mesh 扭曲顶点（归一化，6×6 网格）。
     *
     * Salt 在「三层合成之后、模糊之前」做一次全局扭曲（`drawBitmapMesh`），
     * 扭曲结果直接进入最终输出。顶点是静态预设，换封面时才换。
     */
    private val meshVerts: FloatArray,
) {
    private val synthesizer = FlowingLightSynthesizer(bw, bh)

    /** 三层的源纹理：缩到 side 高（与 Salt 的 scale = side/coverHeight 一致）。 */
    private val scaled: Bitmap = Bitmap.createScaledBitmap(texture, side, side, true)

    private var buffer: Bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)

    /** mesh 扭曲的中间图（与 buffer 同尺寸）。 */
    private var warped: Bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)

    /**
     * 对外暴露的当前帧。
     *
     * 存 [ImageBitmap] 而不是 [Bitmap]：Compose 的 Image 直接吃 ImageBitmap，
     * 若在重组时现调 asImageBitmap() 会每次新建包装对象，纹理上传行为不可控。
     * 这里在合成线程里就转好，Compose 侧只读取。
     */
    var current: ImageBitmap by mutableStateOf(buffer.asImageBitmap())
        private set

    /**
     * v1.19.34：**上一帧**（换封面交叉淡化时用）。
     *
     * Salt 的做法（反编译 `c10.setArtwork` + `onDraw`）：
     * 换封面时把旧画面存进 previousShader，新画面用 currentPaint 画，
     * 由 `AlphaAnimation(1.0f → 0.0f)`（500ms）驱动「旧图淡出 + 新图淡入」，
     * 动画结束 setPreviousShader(0) 释放旧图。
     *
     * 本类只负责产出两帧；淡入淡出的插值在 Compose 侧做。
     */
    var previous: ImageBitmap? by mutableStateOf(null)
        private set

    /**
     * v1.19.34：当前帧的**平均色**（不透明 ARGB）。
     *
     * v1.19.34：歌词字色按背景取色（对齐 Salt 的对比度二分机制），
     * 需要知道背景的实际明暗 —— 这就是取色的基准。
     *
     * Salt 在 `c10.setArtwork` 里用 5×5 网格、按 alpha 加权求平均色
     * （反编译实证）。这里对合成后的 buffer 求平均，语义等价。
     */
    var backgroundColor: Int by mutableStateOf(baseColor)
        private set

    /**
     * v1.19.34：交叉淡化进度（0f = 全是旧画面，1f = 全是新画面）。
     *
     * 新封面到来时归零，用 [FADE_DURATION_MS] 毫秒线性推进到 1f。
     * Salt 用的是 `AlphaAnimation(1.0f → 0.0f)` + `PathInterpolator(0,0,2.2,1.0)`，
     * 这里用同样的时长（500ms）与缓动。
     */
    var crossFade: Float by mutableStateOf(1f)
        private set

    /**
     * 合成循环。角度按 Salt 的三个 ValueAnimator 线性推进：
     * 0→360/100s、0→-360/70s、0→-360/40s。
     *
     * 角度**自己按经过时间算**，不从 Compose 状态读 —— 这样合成循环不受
     * 重组节奏影响，暂停/恢复也能精确接上（记 elapsed）。
     *
     * @param runningProvider 返回当前是否该继续推进。传 lambda 而不是 Boolean，
     *   这样调用方的开关变化能被循环读到，而不必重启循环（重启会丢角度进度）。
     */
    suspend fun loop(runningProvider: () -> Boolean) {
        // ⭐ v1.19.95（第七轮 9）：**时间基准改用单调时钟**。
        //
        // 修复前用 `System.currentTimeMillis()`（墙钟）计算 elapsed 与帧节流。
        // 墙钟会被外部改变：
        //  · 自动校时 / 用户手改时间 / 时区调整 → now - last 突然变成巨大正数
        //    → elapsed 一步跳几小时 → 流光角度瞬间跳变
        //  · 时间往回调 → now - last 变成负数 → elapsed 减少 → 动画倒退
        //  · 帧节流判据（`now - lastXxx >= interval`）同理失效
        //
        // 这里每一处时间读取都只用于**测量间隔**，不用于显示绝对时间，
        // 所以 `elapsedRealtime()` 是正确语义：单调、不受墙钟影响、
        // 包含深睡时间（本动画在息屏时本来就被 runningProvider 冻住）。
        //
        // 第一帧立刻出一张，避免首屏空白
        var elapsed = 0L
        render(elapsed)
        var last = android.os.SystemClock.elapsedRealtime()
        // 交叉淡化的计时（v1.19.34）
        var fadeStart = 0L
        var fading = false
        while (true) {
            if (!runningProvider()) {
                // 冻结：把基准时间往后挪，恢复时角度从冻结处继续
                delay(120)
                last = android.os.SystemClock.elapsedRealtime()
                continue
            }
            delay(42)  // 目标 ~24fps。Salt 自己也是 postInvalidateDelayed(42)
            val now = android.os.SystemClock.elapsedRealtime()
            elapsed += now - last
            last = now
            render(elapsed)
            // 交叉淡化推进：500ms 内从 0 走到 1（Salt 的 AlphaAnimation 时长）
            if (fadeRequested) {
                fadeRequested = false
                fadeStart = now
                fading = true
            }
            if (fading) {
                val t = (now - fadeStart).toFloat() / FADE_DURATION_MS
                if (t >= 1f) {
                    crossFade = 1f
                    previous = null
                    fading = false
                } else {
                    crossFade = t
                }
            }
        }
    }

    /**
     * 换封面时调用：保留旧画面并启动 500ms 交叉淡化。
     *
     * Salt 的行为（反编译 `c10.setArtwork`）：新封面到来时，若上一张的
     * 淡入动画还在跑，就把新封面**排队**（this.ׯ），等动画结束再切；
     * 否则立即开始淡化（旧画面 → previousShader，新画面淡入）。
     */
    fun onCoverChanged() {
        if (!coverChangeSeen) {
            // 首次：直接显示，不做淡化（Salt 首次 setArtwork 也没有旧图可淡出）
            coverChangeSeen = true
            return
        }
        // lastFrame 是**换封面之前**那一帧（render 每次都先备份），
        // 不能用 current —— 它已经是新封面的第一帧了。
        previous = lastFrame
        crossFade = 0f
        fadeRequested = true
    }

    /** 上一帧的备份（换封面时作为淡出的旧画面）。 */
    private var lastFrame: ImageBitmap? = null

    /** 是否已经经历过一次「换封面」事件（用于区分首帧与真正的换封面）。 */
    private var coverChangeSeen = false

    /** 内部：循环每帧检查这个标志并启动计时。 */
    private var fadeRequested = false

    /** v1.19.36：上一次上报背景色的时刻（限流用）。 */
    private var lastBackgroundReportAt = 0L

    companion object {
        /** 交叉淡化时长（毫秒）—— Salt 的 AlphaAnimation duration=500。 */
        const val FADE_DURATION_MS = 500f

        /**
         * v1.19.36：背景色上报的最小间隔（毫秒）。
         *
         * 合成是 24fps，但取色只需 2fps —— 背景明暗变化很慢，
         * 而每帧上报会让整页每秒重组 24 次。
         */
        const val BACKGROUND_REPORT_INTERVAL_MS = 500L
    }

    private suspend fun render(elapsedMs: Long) {
        val t = elapsedMs / 1000f
        val a1 = (t * 360f / 100f) % 360f
        val a2 = (-t * 360f / 70f) % 360f
        val a3 = (-t * 360f / 40f) % 360f
        var avg = baseColor
        val out = withContext(Dispatchers.Default) {
            synthesizer.compose(scaled, floatArrayOf(a1, a2, a3), buffer, baseColor)
            // v1.19.34：mesh 扭曲（对齐 Salt 的 drawBitmapMesh 步骤）。
            // 顺序与 Salt 一致：三层合成 → mesh 扭曲 → 模糊。
            // 扭曲用独立的一张图，再画回 buffer（Salt 是 drawBitmap 到主 canvas）。
            if (meshVerts.isNotEmpty()) {
                MeshWarp.warp(buffer, warped, meshVerts, FlowingMeshPresets.GRID)
                // 画回 buffer（覆盖），未覆盖处保留平均色底 —— 与 Salt 的
                // eraseColor(平均色) + drawBitmapMesh 语义一致。
                val w = buffer.width
                val h = buffer.height
                val wp = IntArray(w * h)
                warped.getPixels(wp, 0, w, 0, 0, w, h)
                val bp = IntArray(w * h)
                buffer.getPixels(bp, 0, w, 0, 0, w, h)
                for (i in wp.indices) {
                    if (wp[i] != 0) bp[i] = wp[i]
                }
                buffer.setPixels(bp, 0, w, 0, 0, w, h)
            }
            // 整张大模糊：把层与层之间的斜向边界彻底糊掉（Salt 是「合成完才模糊」，
            // 这是它没有硬边的原因）。
            //
            // 半径按 buffer 尺度给：探针 scripts/ 测得 r=4 起层间斜线的边缘占比
            // 已降到 0%，这里取 6 留余量。maxSize 取 bw 的一半让降采样也参与
            // （Salt 的 r=25 大模糊本质就是「降采样 + 模糊」）。
            // 必须用 blurKeepAspect：buffer 是非正方形，普通 blur 会拉成正方形。
            val blurred = BitmapBlur.blurKeepAspect(buffer, maxSize = (bw / 2).coerceAtLeast(16), radius = 6)
            // v1.19.34：求合成结果的平均色，供歌词「按背景取色」用。
            // 取的是**叠加主题蒙层之后**的明暗 —— 蒙层在 Compose 层才叠，
            // 这里按同样的浓度预先算进去，取色才准。
            avg = averageWithOverlay(blurred)
            blurred
        }
        // ⚠️ 状态必须在主线程写：mutableStateOf 的写入发生在后台线程会导致
        // Compose 快照并发异常（运行时崩溃）。withContext 回到调用方上下文
        // （LaunchedEffect 默认在主线程），此处即主线程。
        // 备份上一帧，供换封面时做交叉淡化的「旧画面」。
        lastFrame = current
        current = out.asImageBitmap()

        // v1.19.36：背景色**降频**上报。
        //
        // 取色只需要「背景大致是明是暗」，不需要逐帧精确。之前每帧上报，
        // 会让 HomeScreen 每秒重组 24 次（流光背景 + 歌词列表 + 播放条
        // 全被拖着重算），逐字动画也跟着掉帧。
        //
        // 这里限流到约 2 次/秒：取色结果依旧跟得上背景变化（背景明暗是
        // 缓慢变化的），但重组压力降到原来的 1/12。
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastBackgroundReportAt >= BACKGROUND_REPORT_INTERVAL_MS) {
            lastBackgroundReportAt = now
            backgroundColor = avg
        }
    }

    /**
     * 求「叠加主题蒙层之后」的平均色。
     *
     * 蒙层在 Compose 层叠加（FluidBackdrop 里），但歌词取色必须知道
     * 用户**实际看到的**背景明暗 —— 所以这里按同样的浓度预先把蒙层算进去。
     *
     * @param blurred 合成并模糊后的 buffer
     */
    private fun averageWithOverlay(blurred: Bitmap): Int {
        val w = blurred.width
        val h = blurred.height
        val px = IntArray(w * h)
        blurred.getPixels(px, 0, w, 0, 0, w, h)

        // v1.19.37：只统计**歌词所在区域**（画面中部偏上），
        // 而不是整张图。
        //
        // 流光背景是有渐变的：上方压着歌曲信息、下方是控制条，
        // 整张图的平均色和歌词那一块的实际明暗可能差不少。
        // 用全局平均色会导致「明明歌词那块很亮，字却按暗色取」。
        //
        // 歌词高亮行固定在屏幕 7/16 处（HomeScreen.ANCHOR_FRACTION），
        // 歌词块大致覆盖 1/4 ~ 3/4 高度，这里取中间那一段。
        val top = (h * 0.25f).toInt().coerceIn(0, h - 1)
        val bottom = (h * 0.75f).toInt().coerceIn(top, h - 1)
        val rowStart = top * w

        // 蒙层：两层纯色（深色主题压黑、浅色主题提白），浓度与
        // PlayerTheme.overlayStrength 一致。合成时用 SRC_OVER 的公式。
        val overlayColor = if (theme.isDarkTheme) 0 else 0xFFFFFF
        val a1 = theme.overlayStrength
        val a2 = theme.overlayStrength * 0.4f

        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0L
        var i = rowStart
        val regionEnd = (bottom + 1) * w
        while (i < regionEnd && i < px.size) {
            val p = px[i]
            var cr = ((p shr 16) and 0xFF).toFloat()
            var cg = ((p shr 8) and 0xFF).toFloat()
            var cb = (p and 0xFF).toFloat()
            // 第一层
            cr = cr + (overlayColor - cr) * a1
            cg = cg + (overlayColor - cg) * a1
            cb = cb + (overlayColor - cb) * a1
            // 第二层
            cr = cr + (overlayColor - cr) * a2
            cg = cg + (overlayColor - cg) * a2
            cb = cb + (overlayColor - cb) * a2
            r += cr.toInt()
            g += cg.toInt()
            b += cb.toInt()
            n++
            i++
        }
        return (0xFF shl 24) or
            ((r / n).toInt().coerceIn(0, 255) shl 16) or
            ((g / n).toInt().coerceIn(0, 255) shl 8) or
            (b / n).toInt().coerceIn(0, 255)
    }
}
