package org.eu.dinghongyu.autolyrics.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.Choreographer
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * SaltPlayer 式流动背景。
 *
 * 结构对照 APK 里的 `androidx.media3.c10`（FlowingLightView）：
 *  - 一张预处理封面 + [drawBitmapMesh] 网格变形
 *  - 3 个独立图层，各自 Matrix 做 scale / rotate / translate
 *  - ValueAnimator 驱动相位；暂停/恢复控制动画
 *  - 底部渐变遮罩，保证白歌词可读
 *
 * 不做 AGSL：这个 View 在 API 26+ 都能跑，且行为与 SaltPlayer 的
 * “3 层 + mesh” 结构一致。
 */
class FlowingLightView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0,
) : View(context, attrs, defStyle) {

    private var layers: Array<Bitmap>? = null
    private var paused = false
    private var attached = false
    private var accentColor = Color.WHITE
    private var reducedEffects = false
    private var lastDrawNanos = 0L

    private val meshPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val layerPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val layerMatrices = Array(3) { Matrix() }

    // SaltPlayer 里是 5×5 网格 + meshDelayCounter；这里用 12×12，
    // 每个顶点按 (x+y) 延迟，形成从左到右的波浪，而不是整块同步抖动。
    private val cols = 12
    private val rows = 12
    private val mesh = FloatArray((cols + 1) * (rows + 1) * 2)

    private val layerScale = floatArrayOf(1.20f, 1.50f, 1.80f)
    private val layerAlpha = intArrayOf(120, 80, 48)
    private val layerPhase = floatArrayOf(0f, 2.1f, 4.2f)
    private val layerSpeed = floatArrayOf(1.0f, -0.83f, 0.67f)

    private var phaseSeconds = 0f
    private var lastFrameNanos = 0L
    private var framePosted = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            framePosted = false
            if (paused || !attached) return
            if (lastFrameNanos != 0L) {
                phaseSeconds += (frameTimeNanos - lastFrameNanos) / 1_000_000_000f
            }
            lastFrameNanos = frameTimeNanos
            // 普通 60fps；省电/减弱模式 30fps
            val minInterval = if (reducedEffects) 33_000_000L else 0L
            if (frameTimeNanos - lastDrawNanos >= minInterval) {
                lastDrawNanos = frameTimeNanos
                invalidate()
            }
            postFrame()
        }
    }

    private fun postFrame() {
        if (framePosted || paused || !attached) return
        framePosted = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun setArtwork(bitmaps: Array<Bitmap>?) {
        if (layers === bitmaps) return
        layers = bitmaps
        invalidate()
    }

    /** 省电模式/低端机：30fps，并只画底层。 */
    fun setReducedEffects(value: Boolean) {
        if (reducedEffects == value) return
        reducedEffects = value
        lastDrawNanos = 0L
        invalidate()
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        if (value) {
            lastFrameNanos = 0L
        } else {
            lastFrameNanos = 0L
            if (attached) postFrame()
        }
    }

    fun setAccent(color: Int) {
        accentColor = color
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        lastFrameNanos = 0L
        if (!paused) postFrame()
    }

    override fun onDetachedFromWindow() {
        attached = false
        framePosted = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = layers?.getOrNull(0)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawColor(Color.BLACK)
        if (bmp == null || w <= 0f || h <= 0f) return

        val t = phaseSeconds

        // ---- 网格层：内部形变，不是整图平移 ----
        val cw = w / cols
        val ch = h / rows
        var idx = 0
        for (y in 0..rows) {
            for (x in 0..cols) {
                val nx = x / cols.toFloat()
                val ny = y / rows.toFloat()
                // 边缘留 6% overscan，形变后不露黑边
                val bx = 0.5f + (nx - 0.5f) * 1.12f
                val by = 0.5f + (ny - 0.5f) * 1.12f
                val delay = (x + y) * 0.16f
                val wave = sin(t * 1.3f - delay) * 0.025f
                val wave2 = cos(t * 0.9f + delay * 1.7f) * 0.018f
                mesh[idx++] = (bx + wave) * w
                mesh[idx++] = (by + wave2) * h
            }
        }
        canvas.drawBitmapMesh(bmp, cols, rows, mesh, 0, null, 0, meshPaint)

        // ---- 3 个独立层：scale / rotate / translate 各自不同 ----
        val layerCount = if (reducedEffects) 1 else 3
        for (i in 0 until layerCount) {
            val layer = layers?.getOrNull(i) ?: bmp
            val m = layerMatrices[i]
            m.reset()
            // 位图只有 240px，必须先按屏幕铺满，不能直接 setScale(1.x)
            val fill = max(w / layer.width, h / layer.height)
            val tl = t * layerSpeed[i] + layerPhase[i]
            val scale = fill * layerScale[i] * (1f + 0.05f * sin(tl * 0.7f))
            m.setScale(scale, scale, w * 0.5f, h * 0.5f)
            m.postRotate(
                sin(tl * 0.55f) * 4.5f,
                w * 0.5f,
                h * 0.5f,
            )
            m.postTranslate(
                sin(tl * 0.45f) * w * 0.045f,
                cos(tl * 0.35f) * h * 0.032f,
            )
            layerPaint.alpha = layerAlpha[i]
            canvas.drawBitmap(layer, m, layerPaint)
        }

        // 补充色：极低透明度，给画面一点封面衍生色
        meshPaint.color = accentColor
        meshPaint.alpha = 10
        canvas.drawRect(0f, 0f, w, h, meshPaint)
        meshPaint.alpha = 255

        // 可读性遮罩：顶部/底部渐变压暗
        val shade = Paint(Paint.ANTI_ALIAS_FLAG)
        shade.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                Color.argb(90, 0, 0, 0),
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                Color.argb(140, 0, 0, 0),
            ),
            floatArrayOf(0f, 0.18f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, shade)
    }
}
