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
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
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

    private var artwork: Bitmap? = null
    private var paused = false
    private var attached = false
    private var accentColor = Color.WHITE

    private val meshPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val layerPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val layerMatrices = Array(3) { Matrix() }

    // SaltPlayer 里是 5×5 网格 + meshDelayCounter；这里用 12×12，
    // 每个顶点按 (x+y) 延迟，形成从左到右的波浪，而不是整块同步抖动。
    private val cols = 12
    private val rows = 12
    private val mesh = FloatArray((cols + 1) * (rows + 1) * 2)

    private val layerScale = floatArrayOf(1.12f, 1.32f, 1.52f)
    private val layerAlpha = intArrayOf(96, 64, 40)
    private val layerPhase = floatArrayOf(0f, 2.1f, 4.2f)

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 20_000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            invalidate()
        }
    }

    fun setArtwork(bitmap: Bitmap?) {
        if (artwork === bitmap) return
        artwork = bitmap
        invalidate()
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        if (value) {
            if (animator.isStarted) animator.pause()
        } else {
            if (attached) {
                if (animator.isStarted) animator.resume() else animator.start()
            }
        }
    }

    fun setAccent(color: Int) {
        accentColor = color
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        if (!paused) {
            if (animator.isStarted) animator.resume() else animator.start()
        }
    }

    override fun onDetachedFromWindow() {
        attached = false
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = artwork
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawColor(Color.BLACK)
        if (bmp == null || w <= 0f || h <= 0f) return

        val t = animator.animatedFraction * (2f * Math.PI.toFloat())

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
        for (i in 0..2) {
            val m = layerMatrices[i]
            m.reset()
            // 位图只有 240px，必须先按屏幕铺满，不能直接 setScale(1.x)
            val fill = max(w / bmp.width, h / bmp.height)
            val scale = fill * layerScale[i] * (1f + 0.04f * sin(t * 0.7f + layerPhase[i]))
            m.setScale(scale, scale, w * 0.5f, h * 0.5f)
            m.postRotate(
                sin(t * 0.55f + layerPhase[i]) * 3.2f,
                w * 0.5f,
                h * 0.5f,
            )
            m.postTranslate(
                sin(t * 0.45f + layerPhase[i]) * w * 0.035f,
                cos(t * 0.35f + layerPhase[i]) * h * 0.025f,
            )
            layerPaint.alpha = layerAlpha[i]
            canvas.drawBitmap(bmp, m, layerPaint)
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
