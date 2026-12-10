package org.eu.dinghongyu.autolyrics.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import org.eu.dinghongyu.autolyrics.util.BitmapBlur
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import kotlin.math.max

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
    private var dynamic = true
    private var allowDynamicRunning = true
    private var visibilityPaused = false

    private val meshPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val layerPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val layerMatrices = Array(3) { Matrix() }

    // SaltPlayer 的 5 组预设顶点数组（6×6 顶点，5×5 网格）。
    // 从 APK 的 ju3 枚举里解出来的真实数据，归一化到 0..1。
    private val meshPresets = arrayOf(
        floatArrayOf(
            0f,0f, 0.2f,0f, 0.4f,0f, 0.6f,0f, 0.8f,0f, 1f,0f,
            0f,0.2f, -0.0933f,0.4f, 0.4f,0.2f, 0.6f,0.2f, 0.3653f,0.1335f, 1f,0.2f,
            0f,0.4f, 0.4232f,0.359f, 0.3429f,0.5349f, 0.6f,0.4f, 0.832f,0.4148f, 1f,0.4f,
            0f,0.6f, 0.2f,0.6f, 0.2293f,0.7775f, 0.7829f,0.5595f, 0.6514f,0.7302f, 1f,0.6f,
            0f,0.8f, 0.2f,0.8f, 0.28f,0.9195f, 0.4773f,0.8f, 0.8f,0.8f, 1f,0.8f,
            0f,1f, 0.6514f,1.1073f, 0.4f,1f, 1.0317f,1f, 1.1302f,1f, 1f,1f,
        ),
        floatArrayOf(
            0f,0f, 0.2f,0f, 0.4f,0f, 0.6f,0f, 0.8f,0f, 1f,0f,
            0f,0.2f, 0.3265f,0.3839f, 0.4f,0.2f, 0.462f,0.3424f, 0.683f,0.2797f, 1f,0.2f,
            0f,0.4f, 0.2f,0.4f, 0.4f,0.4f, 0.6f,0.4903f, 0.6574f,0.4903f, 1f,0.4f,
            0f,0.6f, -0.1173f,0.4597f, 0.3771f,0.4384f, 0.6415f,0.5947f, 0.8254f,0.6935f, 1f,0.6f,
            0f,0.8f, -0.0437f,0.6533f, 0.2f,0.6618f, 0.683f,0.7362f, 0.8139f,0.833f, 1f,0.8f,
            0f,1f, 0.2f,1f, 0.4f,1f, 0.6f,1f, 0.8f,1f, 1f,1f,
        ),
        floatArrayOf(
            0f,0f, 0.2f,0f, 0.4f,0f, 0.7465f,-0.0935f, 0.9702f,-0.0872f, 1.5935f,-0.0308f,
            -0.1675f,0.2878f, 0.7185f,0.3087f, 0.5952f,0.0728f, 0.7823f,0.0815f, 0.9318f,0.301f, 1.1369f,0.3756f,
            0f,0.4f, 0.3295f,0.4607f, 0.7823f,0.3087f, 0.7465f,0.365f, 0.9514f,0.4305f, 1.1514f,0.4424f,
            0f,0.6f, 0.2f,0.6f, 0.3295f,0.4424f, 0.5703f,0.5f, 0.7887f,0.4847f, 1f,0.6f,
            0f,0.8f, 0.2414f,0.7926f, 0.0418f,0.7303f, 0.5952f,0.4688f, 0.9433f,0.6929f, 1f,0.8f,
            0f,1f, 0.2f,1f, 0.4f,1f, 0.6f,1f, 0.8f,1f, 1f,1f,
        ),
        floatArrayOf(
            -0.1739f,-0.0461f, 0.0712f,-0.0699f, 0.4773f,-0.0551f, 0.5871f,-0.0342f, 0.8f,0f, 1f,0f,
            -0.1192f,0.0943f, 0.1034f,0.0661f, 0.3712f,0.1801f, 0.6161f,0.2997f, 0.8f,0.2f, 1f,0.2f,
            -0.2158f,0.2997f, 0.1034f,0.1515f, 0.3712f,0.2244f, 0.6676f,0.3435f, 0.8f,0.3911f, 1.2928f,0.4824f,
            0f,0.6f, 0.4225f,0.5539f, 0.8283f,0.5345f, 0.6676f,0.4601f, 0.9739f,0.4542f, 1.4767f,0.5345f,
            0f,0.8f, 0.2f,0.8f, 0.6512f,0.8179f, 0.6f,0.8f, 1.2928f,0.7271f, 1.6892f,0.9235f,
            0f,1f, 0.2f,1f, 0.4f,1f, 0.6f,1f, 0.8f,1f, 1f,1f,
        ),
        floatArrayOf(
            -0.2351f,-0.0967f, 0.2135f,-0.1414f, 0.9221f,-0.0908f, 0.9221f,-0.0685f, 1.3027f,0.0253f, 1.2351f,0.1786f,
            -0.3768f,0.1851f, 0.2f,0.2f, 0.6615f,0.3146f, 0.9543f,0f, 0.6969f,0.1911f, 1f,0.2f,
            0f,0.4f, 0.2f,0.4f, 0.0776f,0.2318f, 0.6f,0.4f, 0.6615f,0.3851f, 1f,0.4f,
            0f,0.6f, 0.1291f,0.6f, 0.4f,0.6f, 0.4f,0.4304f, 0.4264f,0.5792f, 1.2029f,0.8188f,
            -0.1192f,1f, 0.6f,0.8f, 0.4264f,0.8104f, 0.6f,0.8f, 0.8f,0.8f, 1f,0.8f,
            0f,1f, 0.0776f,1.0283f, 0.4f,1f, 0.6f,1f, 0.8f,1f, 1.1868f,1.0283f,
        ),
    )

    private var meshIndex = 0
    private var meshPx = FloatArray(0)
    private var meshW = -1
    private var meshH = -1

    // 每帧合成缓冲：三层 → mesh → 模糊（SaltPlayer 的 onDraw 顺序）
    private var scene: Bitmap? = null
    private var sceneCanvas: Canvas? = null
    private var meshed: Bitmap? = null
    private var meshCanvas: Canvas? = null
    private val blurPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val sharpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
        alpha = 64
    }
    private var dstRect = Rect()

    private val layerScale = floatArrayOf(1.0f, 1.14f, 1.28f)
    private val layerAlpha = intArrayOf(255, 96, 64)
    private var angle1 = 0f
    private var angle2 = 0f
    private var angle3 = 0f
    private var lastDrawNanos = 0L

    // SaltPlayer 的真实参数：三个 ValueAnimator，100s / 70s / 40s，
    // 线性、无限循环。0→360 / 0→-360 / 0→-360。
    private val animator1 = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 100_000L
        interpolator = LinearInterpolator()
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            angle1 = it.animatedValue as Float
            if (shouldDrawNow()) invalidate()
        }
    }
    private val animator2 = ValueAnimator.ofFloat(0f, -360f).apply {
        duration = 70_000L
        interpolator = LinearInterpolator()
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            angle2 = it.animatedValue as Float
            if (shouldDrawNow()) invalidate()
        }
    }
    private val animator3 = ValueAnimator.ofFloat(0f, -360f).apply {
        duration = 40_000L
        interpolator = LinearInterpolator()
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            angle3 = it.animatedValue as Float
            if (shouldDrawNow()) invalidate()
        }
    }

    private fun shouldDrawNow(): Boolean {
        if (!reducedEffects) return true
        val now = android.os.SystemClock.uptimeMillis() * 1_000_000L
        if (now - lastDrawNanos < 33_000_000L) return false
        lastDrawNanos = now
        return true
    }

    fun setArtwork(bitmaps: Array<Bitmap>?) {
        if (layers === bitmaps) return
        layers = bitmaps
        meshIndex = ((bitmaps?.firstOrNull()?.hashCode() ?: 0) and Int.MAX_VALUE) % meshPresets.size
        meshPx = FloatArray(0)
        updateAnimatorState()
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
        updateAnimatorState()
    }

    fun setDynamic(value: Boolean) {
        if (dynamic == value) return
        dynamic = value
        updateAnimatorState()
    }

    fun setAllowDynamicRunning(value: Boolean) {
        if (allowDynamicRunning == value) return
        allowDynamicRunning = value
        updateAnimatorState()
    }

    /**
     * 与 SaltPlayer 的 `Ϳ()` 等价：
     * 只有「可见 + 未暂停 + allowDynamicRunning + dynamic」同时成立才跑，
     * 否则暂停；状态变化后必须重新调用。
     */
    private fun updateAnimatorState() {
        // 与 SaltPlayer 的 Ϳ() 一致：可见性用 paused/visibilityPaused 表达，
        // 不要再额外加 visible 条件（初次 onVisibilityChanged 会把动画锁死）。
        val shouldRun = attached && !paused && !visibilityPaused && allowDynamicRunning && dynamic
        if (shouldRun) {
            if (!animator1.isStarted) {
                animator1.start(); animator2.start(); animator3.start()
            } else {
                if (animator1.isPaused) animator1.resume()
                if (animator2.isPaused) animator2.resume()
                if (animator3.isPaused) animator3.resume()
            }
        } else {
            if (animator1.isStarted && !animator1.isPaused) animator1.pause()
            if (animator2.isStarted && !animator2.isPaused) animator2.pause()
            if (animator3.isStarted && !animator3.isPaused) animator3.pause()
        }
        invalidate()
    }

    fun setAccent(color: Int) {
        accentColor = color
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        visibilityPaused = false
        updateAnimatorState()
    }

    override fun onDetachedFromWindow() {
        attached = false
        visibilityPaused = false
        animator1.cancel()
        animator2.cancel()
        animator3.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        visibilityPaused = visibility != VISIBLE
        updateAnimatorState()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        canvas.drawColor(Color.BLACK)
        if (w <= 0 || h <= 0) return
        val base = layers?.getOrNull(0) ?: return

        // 1) 每帧把 3 个旋转层合成到 512×512 scene（与 Salt 的 buffer 等价）
        val sceneBmp = ensureScene()
        val sc = sceneCanvas ?: return
        sc.drawColor(Color.BLACK)
        val angles = floatArrayOf(angle1, angle2, angle3)
        val layerCount = if (reducedEffects) 1 else 3
        for (i in 0 until layerCount) {
            val layer = layers?.getOrNull(i) ?: base
            val m = layerMatrices[i]
            m.reset()
            val fill = max(sceneBmp.width / layer.width, sceneBmp.height / layer.height)
            val scale = fill * layerScale[i]
            m.setScale(scale, scale, sceneBmp.width * 0.5f, sceneBmp.height * 0.5f)
            m.postRotate(angles[i], sceneBmp.width * 0.5f, sceneBmp.height * 0.5f)
            layerPaint.alpha = layerAlpha[i]
            sc.drawBitmap(layer, m, layerPaint)
        }

        // 2) 静态预设 mesh（5×5），作用在合成后的 scene 上
        val meshBmp = ensureMeshed()
        val mc = meshCanvas ?: return
        mc.drawColor(Color.BLACK)
        val preset = meshPresets[meshIndex]
        if (meshPx.size != preset.size || meshW != sceneBmp.width || meshH != sceneBmp.height) {
            meshPx = FloatArray(preset.size)
            var i = 0
            while (i < preset.size) {
                meshPx[i] = preset[i] * sceneBmp.width
                meshPx[i + 1] = preset[i + 1] * sceneBmp.height
                i += 2
            }
            meshW = sceneBmp.width
            meshH = sceneBmp.height
        }
        mc.drawBitmapMesh(sceneBmp, 5, 5, meshPx, 0, null, 0, meshPaint)

        // 3) 对合成+mesh 后的结果做模糊（每帧），再铺满屏幕。
        // 逐级兜底：某些 ROM 上某一级可能输出纯黑，不能直接铺黑。
        val blurred = BitmapBlur.blur(meshBmp, downSize = 160, radius = 5)
        dstRect.set(0, 0, w, h)
        val source = when {
            !isMostlyBlack(blurred) -> blurred
            !isMostlyBlack(meshBmp) -> meshBmp
            !isMostlyBlack(sceneBmp) -> sceneBmp
            else -> null
        }
        if (source != null) {
            canvas.drawBitmap(source, null, dstRect, blurPaint)
            if (source === blurred) {
                // 只有模糊成功时才叠清晰层；否则会把黑图又叠出来
                canvas.drawBitmap(meshBmp, null, dstRect, sharpPaint)
            }
        } else {
            canvas.drawColor(Color.BLACK)
        }

        // 5) 可读性遮罩
        val shade = Paint(Paint.ANTI_ALIAS_FLAG)
        shade.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                Color.argb(90, 0, 0, 0),
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                Color.argb(140, 0, 0, 0),
            ),
            floatArrayOf(0f, 0.18f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), shade)
    }

    private fun isMostlyBlack(bitmap: Bitmap): Boolean {
        val n = 8
        var sum = 0L
        for (y in 0 until n) {
            for (x in 0 until n) {
                val p = bitmap.getPixel(bitmap.width * x / n, bitmap.height * y / n)
                sum += (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)) / 3
            }
        }
        return sum / (n * n) < 8
    }

    private fun ensureScene(): Bitmap {
        val side = 512
        val existing = scene
        if (existing != null && !existing.isRecycled && existing.width == side && existing.height == side) {
            return existing
        }
        existing?.recycle()
        val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        scene = bmp
        sceneCanvas = Canvas(bmp)
        meshPx = FloatArray(0)
        return bmp
    }

    private fun ensureMeshed(): Bitmap {
        val existing = meshed
        if (existing != null && !existing.isRecycled && existing.width == 512 && existing.height == 512) {
            return existing
        }
        existing?.recycle()
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        meshed = bmp
        meshCanvas = Canvas(bmp)
        return bmp
    }
}
