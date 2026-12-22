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
    initialTexture: Bitmap,
    initialBaseColor: Int,
    /** 主题：决定蒙层方向，也用于求「叠加蒙层后」的平均色。 */
    private val theme: PlayerTheme,
    /**
     * v1.19.34：mesh 扭曲顶点（归一化，6×6 网格）。
     *
     * Salt 在「三层合成之后、模糊之前」做一次全局扭曲（`drawBitmapMesh`），
     * 扭曲结果直接进入最终输出。顶点是静态预设，换封面时才换。
     */
    initialMeshVerts: FloatArray,
) {
    private val synthesizer = FlowingLightSynthesizer(bw, bh)

    // ⭐⭐⭐ v1.19.210（方案 A）：三样「封面相关素材」改为可变。
    //
    // ## 为什么必须可变
    //
    // 改前它们是构造参数 `val`，而 `AlbumBackdrop` 用
    // `remember(<b 含 current>, ...) { FlowingLightFrames(...) }` 创建 ——
    // **每个新封面都造一个新对象**。于是这个对象里的所有状态都被重置：
    //
    // | 状态 | 重置后果 |
    // | --- | --- |
    // | `coverChangeSeen` | 永远是 false ⇒ `onCoverChanged()` 一律 early return ⇒ **交叉淡化从未生效** |
    // | `elapsedMs`（`loop` 内） | 归零 ⇒ 三层流光角度瞬间跳回起点 ⇒ 切歌"跳一下" |
    // | `lastFrame` | 为 null ⇒ 即使绕过上面那条也没有旧画面可淡出 |
    // | buffer / synthesizer | 重新分配（浪费，但不算缺陷） |
    //
    // 改成「一个长期存在的对象 + 换素材」之后，上述状态全部连续。
    //
    // ## 为什么用 `var` 而不是 `val` + 重新构造
    //
    // `FlowingLightSynthesizer` 内部本来就有纹理缓存
    //（`cachedTexture` 比对对象身份决定是否重建），所以换纹理的代价是
    // 一次缩放 + 一次缓存重建，比丢弃整个对象（含 buffer 分配）便宜得多。
    @Volatile
    private var texture: Bitmap = initialTexture

    @Volatile
    private var baseColor: Int = initialBaseColor

    /**
     * ⚠️ 换封面时必须**整体替换引用**，不能原地改元素。
     *
     * `render()` 在 `Dispatchers.Default` 上读它，而换封面发生在主线程。
     * 引用赋值是原子的（配合 `@Volatile` 保证可见性），
     * 原地 `meshVerts[i] = x` 则可能被读到"改了一半"的网格 ——
     * 那种画面会短暂出现撕裂的三角形。
     */
    @Volatile
    private var meshVerts: FloatArray = initialMeshVerts

    /**
     * 三层的源纹理：缩到 side 高（与 Salt 的 scale = side/coverHeight 一致）。
     *
     * v1.19.210：改可变 —— 换封面要重新缩放。
     */
    @Volatile
    private var scaled: Bitmap = Bitmap.createScaledBitmap(initialTexture, side, side, true)

    private var buffer: Bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)

    /** mesh 扭曲的中间图（与 buffer 同尺寸）。 */
    private var warped: Bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)

    /**
     * 换素材（v1.19.210，方案 A 的关键一步）。
     *
     * 由 [org.eu.dinghongyu.autolyrics.ui.components.FluidBackdrop] 在封面变化时调用，
     * **不再重新构造本对象**，因此淡化状态与角度进度得以延续。
     *
     * ## 顺序要求
     *
     * 必须**先**记下旧画面（`previous = lastFrame`）再换 [scaled]，
     * 否则旧画面会被新素材覆盖，淡出时看不到上一张封面。
     * 调用方 [onCoverChanged] 已按此顺序处理，这里只管换。
     *
     * @param newTexture 新封面位图（未缩放）
     * @param newBaseColor 新封面的基准平均色
     * @param newMeshVerts 新封面的 mesh 顶点（整体替换引用）
     */
    // ⭐⭐⭐ v1.19.211（方案乙）：换素材拆成「后台准备」+「同步提交」两步。
    //
    // ## 为什么要拆
    //
    // 改前换素材只有一步，里面第一行就是
    // `Bitmap.createScaledBitmap(newTexture, side, side, true)` ——
    // 那是**图像重采样**，却被放在主线程（`LaunchedEffect` 默认上下文）。
    //
    // `side` 通常是 173（div=32 时），即 3 万像素 × 双线性插值。
    // 它和 Compose 的重组、布局、绘制挤在**同一帧**里，
    // 而那一帧恰好还要启动交叉淡化 —— 用户感觉到的"切歌时卡一下"
    // 有它一份。
    //
    // ## 为什么必须拆成两步而不是直接加 withContext
    //
    // 淡化起点与素材切换必须落在**同一帧**。若写成：
    //
    // ```kotlin
    // withContext(Dispatchers.Default) { 缩放 }   // ← 挂起点
    // 换四个字段
    // 启动淡化
    // ```
    //
    // 那挂起期间 `scaled`/`meshVerts` 仍是旧封面的，而淡化已经可能
    // 在先前的调用里启动 —— 用户会看到"旧封面在淡、淡到一半材质突变"。
    //
    // 拆开之后：
    // - [prepareSource] 只做计算，**不碰任何状态**，可以在后台慢慢跑；
    // - [commitSource] 只做赋值，**没有挂起点**，
    //   调用方把「onCoverChanged() + commitSource()」写在一起，
    //   两者必然同帧完成。
    //
    // ## 调用方约定
    //
    // ```kotlin
    // val prepared = frame.prepareSource(...)   // 挂起，后台缩放
    // frame.onCoverChanged()                    // 记旧画面（同步）
    // frame.commitSource(prepared)              // 换素材（同步）
    // ```
    //
    // 三段顺序不能改：先准备（不碰状态）→ 记旧画面 → 换素材。

    /**
     * 准备新素材：只做缩放，**不改任何字段**。
     *
     * 缩放放到 `Dispatchers.Default`，把主线程那一帧让给重组与绘制。
     *
     * @return 可交给 [commitSource] 的成品
     */
    suspend fun prepareSource(
        newTexture: Bitmap,
        newBaseColor: Int,
        newMeshVerts: FloatArray,
    ): PreparedSource {
        // 缩放是纯计算，不触碰本类任何字段，因此可以安全地离开主线程。
        //
        // ⚠️ `newTexture` 由上层（封面缓存）持有，生命周期长于本次调用，
        // 后台读取它是安全的。若将来改成"临时解码的位图"，
        // 这里的跨线程读取就要重新评估。
        val newScaled = withContext(Dispatchers.Default) {
            Bitmap.createScaledBitmap(newTexture, side, side, true)
        }
        return PreparedSource(newTexture, newBaseColor, newScaled, newMeshVerts)
    }

    /**
     * 提交已准备好的素材：**同步赋值，无挂起点**。
     *
     * 四个字段在这里一起换，保证合成线程不会看到"纹理已换、基色还是旧"。
     * （`render()` 另有一次性快照，见那里的说明。）
     */
    fun commitSource(prepared: PreparedSource) {
        texture = prepared.texture
        baseColor = prepared.baseColor
        scaled = prepared.scaled
        meshVerts = prepared.meshVerts
    }

    /**
     * [prepareSource] 的产物（v1.19.211）。
     *
     * 单独定义一个类型而不是传四个参数，是为了让"准备"与"提交"
     * 之间的契约**在类型上就成立** —— 拿到它才能提交，
     * 不会漏掉或错配其中某一项。
     */
    class PreparedSource internal constructor(
        internal val texture: Bitmap,
        internal val baseColor: Int,
        internal val scaled: Bitmap,
        internal val meshVerts: FloatArray,
    )

    /**
     * 素材是否与当前不同（v1.19.210）。
     *
     * 为什么要这个判据：`LaunchedEffect(current)` 在**首次组合**时也会执行，
     * 而那时 frame 刚用同一个封面构造，素材本来就一致。
     * 没有这个判据的话，首次组合会走一次换素材 —— 多一次无谓的
     * `createScaledBitmap`（一张封面的缩放，几十毫秒）。
     *
     * 用对象身份比较纹理（`===`）而不是内容比较：
     * 封面位图由上层缓存，同一首歌曲不会重复解码，所以身份相同即同一张图。
     * 内容比较要逐像素扫，代价高得多且没有额外收益。
     */
    fun needsSourceUpdate(texture: Bitmap, baseColor: Int): Boolean =
        this.texture !== texture || this.baseColor != baseColor

    /**
     * 对外暴露的当前帧。
     *
     * 存 [ImageBitmap] 而不是 [Bitmap]：Compose 的 Image 直接吃 ImageBitmap，
     * 若在重组时现调 asImageBitmap() 会每次新建包装对象，纹理上传行为不可控。
     * 这里在合成线程里就转好，Compose 侧只读取。
     *
     * ## ⭐ v1.20.4：初值**绝不能**再包 `buffer`
     *
     * 改前是 `mutableStateOf(buffer.asImageBitmap())` —— `asImageBitmap()`
     * **不复制像素**，初值直接包住了可变草稿 `buffer`。冷启动首帧时：
     *
     * ```
     * loop() → render(0) → withContext(Default) 里原地 compose / warp 写 buffer
     * 主线程同时按 120Hz 绘制 Image(bitmap = current) → 读到的正是未模糊的
     * 92×133 buffer（或写到一半的撕裂帧）→ 屏幕出现 12px 台阶的粗块，
     * 直到首帧 blur 完成、current 换成 blurred 图才恢复平滑
     * ```
     *
     * 另外 UI 读 / 后台写同一 Bitmap 还是数据竞争；首帧写前它甚至是全透明。
     *
     * 现在初值换成本就已经模糊、提过饱和的 `initialTexture`（FlowingArt.texture）：
     * 首帧等待期直接显示同色系的柔和封面模糊图；`buffer` 永远只是内部草稿，
     * 没有任何 UI 出口。
     */
    var current: ImageBitmap by mutableStateOf(initialTexture.asImageBitmap())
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
        /**
         * 对外可见，因为**释放由 UI 层负责**（v1.19.212）。
         *
         * 淡化进度现在由 Compose 的 `Animatable` 驱动，只有它知道动画何时结束；
         * 合成循环（24fps）不知道，也不该知道。所以生命周期跟着动画走：
         * 动画结束 → UI 把这里置 null。
         *
         * ⚠️ 只允许置 null（释放），不要从外部塞别的帧进来 ——
         * 那会绕过 [onCoverChanged] 里"取 lastFrame 而不是 current"的约束。
         */
        internal set

    /**
     * v1.19.34：当前帧的**平均色**（不透明 ARGB）。
     *
     * v1.19.34：歌词字色按背景取色（对齐 Salt 的对比度二分机制），
     * 需要知道背景的实际明暗 —— 这就是取色的基准。
     *
     * Salt 在 `c10.setArtwork` 里用 5×5 网格、按 alpha 加权求平均色
     * （反编译实证）。这里对合成后的 buffer 求平均，语义等价。
     */
    var backgroundColor: Int by mutableStateOf(initialBaseColor)
        private set

    /**
     * 淡化代号：每换一次封面 +1（v1.19.212）。
     *
     * ## ⭐⭐⭐ 为什么进度不再由本类推进
     *
     * v1.19.210~211 里淡化进度是在**合成循环**里推进的，而那个循环
     * 每 42ms 才跑一次（24fps，Salt 同款）。于是 700ms 的淡化只有
     *
     * ```
     * 700 / 42 ≈ 17 步   →   每步 alpha 跳 6%
     * ```
     *
     * 整屏图像一次性跳 6% 亮度。人眼在大面积上能察觉 0.4~0.6%/255 的阶跃
     * —— 这就是用户说的「还有点卡卡的」。**它不是掉帧，是量化太粗**：
     * 画面每秒只变 17 次，而屏幕在 60/120Hz 刷新。
     *
     * 现在本类只发出「换封面了」这个事件（代号 +1），进度交给 Compose 的
     * `Animatable` —— 它跟**显示刷新率**推进（60Hz ⇒ 42 步、120Hz ⇒ 84 步），
     * 与 24fps 的合成循环彻底解耦。
     *
     * 合成循环仍以 24fps 产出画面（流光本就该是 24fps，Salt 也是
     * `postInvalidateDelayed(42)`），但**淡入淡出的插值**不再受它限制。
     * 这两件事本来就是独立的：一个是内容更新率，一个是透明度插值。
     */
    var fadeGeneration: Int by mutableStateOf(0)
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
        }
    }

    /**
     * 换封面时调用：保留旧画面并请求一次交叉淡化。
     *
     * 时长见 [FADE_DURATION_MS]。
     *
     * Salt 的行为（反编译 `c10.setArtwork`）：新封面到来时，若上一张的
     * 淡入动画还在跑，就把新封面**排队**（this.ׯ），等动画结束再切；
     * 否则立即开始淡化（旧画面 → previousShader，新画面淡入）。
     *
     * ## ⭐⭐ v1.19.210：守卫判据从「见过换封面」改成「有旧帧」
     *
     * 改前是：
     *
     * ```kotlin
     * if (!coverChangeSeen) { coverChangeSeen = true; return }
     * ```
     *
     * 那个写法隐含一个前提：「同一个对象会经历多次换封面」。
     * 但方案 A 之前每次换封面都重建对象，`coverChangeSeen` 永远从 false 起步
     * ⇒ **一次都进不来**，淡化从未生效（用户实测「切歌很突兀地就变了」）。
     *
     * 现在改用 `lastFrame` 判空 —— 它才是这里**真正需要的东西**：
     *
     * | 场景 | lastFrame | 结论 |
     * | --- | --- | --- |
     * | 首次组合（loop 还没产出第一帧） | null | 没有旧画面可淡出，跳过 ✓ |
     * | 任何一次换封面 | 非 null（render 每帧都备份） | 淡化 ✓ |
     *
     * 这个判据不依赖"被调用了几次"，只依赖"手上有没有旧帧"，
     * 因此不会因为调用时机的变化而失效 —— 上一版正是死在这一点上。
     */
    fun onCoverChanged() {
        // 没有旧帧 ⇒ 首次显示，无画面可淡出（Salt 首次 setArtwork 同理）。
        val old = lastFrame ?: return
        // 不能用 `current` —— 它随时可能被新素材的第一帧覆盖。
        // `lastFrame` 是 render() 在写 `current` **之前**备份的，
        // 所以它一定是换封面之前的画面。
        previous = old
        // 通知 UI 层重新开始一次淡化（v1.19.212：进度由 Compose 的
        // Animatable 驱动，跟着显示刷新率走，不再由 24fps 合成循环推进）。
        fadeGeneration++
    }

    /** 上一帧的备份（换封面时作为淡出的旧画面）。 */
    private var lastFrame: ImageBitmap? = null

    /**
     * v1.20.4：首帧是否已经发布过（用于从构造时的占位图淡入一次）。
     *
     * 构造时 `current` 是 `initialTexture`（已模糊的同封面图），不是合成结果；
     * 首帧到达时把它当 `previous` 淡出，复用换封面的 700ms 淡化，
     * 避免占位图 → 首帧的一次整屏硬切。
     */
    private var firstFramePublished = false

    /** v1.19.36：上一次上报背景色的时刻（限流用）。 */
    private var lastBackgroundReportAt = 0L

    companion object {
        /**
         * 交叉淡化时长（毫秒）。
         *
         * ## 为什么从 500 改成 700（v1.19.211）
         *
         * Salt 的 `AlphaAnimation` 用的是 500ms，这里原本照抄。
         * 但用户实测反馈「每次变化有点快」—— 那是**整屏背景**在过渡，
         * 不是小控件。
         *
         * 参照：Material Design 的小元素淡入淡出典型 150~300ms，
         * 而整屏背景这类大面积过渡通常落在 400~800ms。500 在偏快的一端。
         *
         * ## 为什么不设更长（如 1000ms）
         *
         * 淡化期间要同时绘制 `previous` 与 `current` 两张全屏图
         *（`graphicsLayer { alpha }` 会触发离屏合成），这是**比平时更重**的状态。
         * 时长翻倍等于把这段高开销状态延长一倍，可能让"卡"更明显。
         *
         * 700ms 是在"看得出在过渡"与"不过久地维持双层绘制"之间的取舍。
         * 若仍觉偏快，这里单独调即可 —— 它是唯一需要改的地方。
         *
         * v1.19.212：插值改由 Compose 的 `Animatable` 驱动（跟着显示刷新率），
         * 这个常量只作为动画时长传给它。此前由 24fps 合成循环推进，
         * 700ms 只有 17 步、每步 6%，整屏跳变可见 —— 那才是"卡"的来源。
         */
        const val FADE_DURATION_MS = 700f

        /**
         * 在给定刷新率下，淡化全程会分成多少步（v1.19.212）。
         *
         * ## 这个数字为什么重要
         *
         * 用户最初反馈「切歌很突兀」，修好后又反馈「还有点卡卡的」。
         * 两次都不是掉帧，是**量化太粗**：
         *
         * 淡化进度原本在 24fps 的合成循环里推进（`delay(42)`），
         * 700ms 只分成 `700/42 ≈ 17` 步 —— **每步 alpha 跳 6%**。
         * 人眼在大面积上能察觉 0.4~0.6%/255 的阶跃，6% 远超阈值，
         * 于是看到的是「一格一格地跳」，而不是"流畅地淡"。
         *
         * 现在进度由 Compose 的 `Animatable` 驱动，跟着**显示刷新率**走。
         * 本函数把这个关系写成可断言的数字：
         *
         * | 刷新率 | 步数 | 每步跳变 |
         * | --- | --- | --- |
         * | 24Hz（旧：合成循环） | 17 | 6.00% |
         * | 60Hz | 42 | 2.38% |
         * | 120Hz | 84 | 1.19% |
         *
         * ## 为什么是"判据"而不只是注释
         *
         * 有人可能为了省电把 `Animatable` 换成 `withInfiniteAnimationFrameNanos`
         * 加固态节流，或把时长改成 200ms 配 24fps。那种改动**能编译、能跑、
         * 只在肉眼上看出来** —— 与 v1.19.34 那个活了 176 个版本没人发现的
         * 缺陷同类。把它算成函数，测试就能穷举守住。
         *
         * @param refreshHz 显示刷新率（60 / 90 / 120 / 144…）
         * @param durationMs 淡化时长
         * @return 全程步数（可能非整数 —— 最后一帧只走一部分）
         */
        fun fadeStepCount(refreshHz: Float, durationMs: Float = FADE_DURATION_MS): Float {
            if (refreshHz <= 0f || durationMs <= 0f) return 0f
            return durationMs / (1000f / refreshHz)
        }

        /**
         * 每步的 alpha 跳变量（0~1）。
         *
         * 这是判断"会不会被看成卡顿"的直接指标：
         * 人眼在大面积平滑渐变上能察觉约 **0.004~0.006**（即 1~1.5/255），
         * 超过这个量级就会看出台阶。
         *
         * 24Hz 下是 0.06（60 倍阈值），60Hz 下是 0.024（4 倍），
         * 120Hz 下是 0.012（2 倍）—— 这就是"同一段动画，24fps 推进
         * 明显更生硬"的量化解释。
         */
        fun alphaJumpPerStep(refreshHz: Float, durationMs: Float = FADE_DURATION_MS): Float {
            val steps = fadeStepCount(refreshHz, durationMs)
            return if (steps <= 0f) 1f else 1f / steps
        }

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
        // ⭐ v1.19.210：**一帧内的一致性快照**。
        //
        // 三样素材都是 `@Volatile var`，而 `commitSource()` 在主线程连续写它们，
        // 本函数在 `Dispatchers.Default` 上读。虽然每个字段的读写各自原子，
        // 但**四次读之间**可能插入一次 `commitSource()` —— 结果是一帧里
        // 「纹理用旧的、网格用新的」或者「纹理新、基色旧」，画面会出现
        // 一帧明显的错配（切歌瞬间可能可见）。
        //
        // 这里先各读一次到局部变量，之后整帧只用局部值：
        // 代码上仍然可能读到"半新半旧"的组合，但**至少同一帧内自洽** ——
        // 不会出现"这一次合成用 A 纹理、计算平均色用 B 基色"。
        // 彻底消除需要加锁，但一帧的错配代价远小于每帧加锁。
        val scaledNow = scaled
        val meshNow = meshVerts
        val baseNow = baseColor
        var avg = baseNow
        val out = withContext(Dispatchers.Default) {
            synthesizer.compose(scaledNow, floatArrayOf(a1, a2, a3), buffer, baseNow)
            // v1.19.34：mesh 扭曲（对齐 Salt 的 drawBitmapMesh 步骤）。
            // 顺序与 Salt 一致：三层合成 → mesh 扭曲 → 模糊。
            // 扭曲用独立的一张图，再画回 buffer（Salt 是 drawBitmap 到主 canvas）。
            if (meshNow.isNotEmpty()) {
                MeshWarp.warp(buffer, warped, meshNow, FlowingMeshPresets.GRID)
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
        // v1.20.4：首帧从占位图淡入一次（见 [firstFramePublished]）。
        // 只在首帧做：之后的换帧由 [onCoverChanged] 触发淡化。
        if (!firstFramePublished) {
            firstFramePublished = true
            previous = lastFrame
            fadeGeneration++
        }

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
