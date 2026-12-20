/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import java.io.File
import java.io.RandomAccessFile

/**
 * 自定义字体管理（v1.19.54 初版，v1.19.180 扩为**多字体 + 字重倍率**）。
 *
 * ## 为什么要把字体复制到私有目录
 *
 * 用 SAF 选中的字体只是拿到了一个 `content://` Uri 的**临时读权限**。
 * 用户一旦在原位置删除/移动该文件，或重启后权限过期，App 就会读不到字体
 * 而静默回退——用户会以为「设置没生效」。
 * 复制一份到 `filesDir/fonts/` 之后，字体成了 App 自己的资产，
 * 与源文件是否还存在无关（用户要求：以防用户删除字体）。
 *
 * ## 为什么不做字体子集化 / 不打包内置字体
 *
 * 中文字体动辄 5~20MB，子集化需要额外的字形处理链路（fonttools 之类），
 * 在纯 Kotlin/Android 上代价过高。这里只做「原样复制 + 运行时按需加载」，
 * 体积由用户选的字体决定，App 自身不增大。
 *
 * ## v1.19.180：从「单字体覆盖式」改为「多字体可管理」
 *
 * 改前的模型是**一个固定文件名** `custom_font`，再装一次直接覆盖。
 * 后果是用户没法保留多个字体、也没法知道装过哪些 —— 与「列出未删除的自定义文字 +
 * 逐个删除」的需求直接冲突。
 *
 * 现在的模型：
 *
 * ```
 * filesDir/fonts/
 *   f-<id>.ttf          ← 字体本体，id 是安装时生成的时间戳
 *   f-<id>.name         ← 原文件名（界面展示用）
 *   custom_font.name    ← 旧版遗留的单字体名（仅用于迁移）
 *   custom_font         ← 旧版遗留的单字体本体（仅用于迁移）
 * ```
 *
 * **当前生效的是哪个**由设置项 `customFontId` 决定（见 [SettingsStore]），
 * 而不是"目录里排第一的那个"。这样切换字体只改一个字符串，
 * 不必搬动文件，也不必重建 FontFamily 之外的任何东西。
 *
 * ## 字重倍率
 *
 * 用户要「分档滑条 + 档位下标出字重数字」。实现上不是改 Text 的
 * `fontWeight`（那会被各处的 `FontWeight.Bold` 覆盖），而是把
 * **整条 Typography 的字重整体平移**：见 [weightFor]。
 *
 * 为什么选平移而不是"只改正文"：本项目用 `MaterialTheme.typography.*`
 * 取字体样式的地方很多（标题/正文/按钮各不相同），逐处乘倍率既不现实也易漏。
 * 平移整条 typography 能保证「粗的仍然更粗，细的仍然更细」，观感一致。
 *
 * ## 线程
 *
 * [install] / [remove] / [restore] 会读写文件，必须放在 IO 线程调用。
 * 对外只暴露 Compose 状态（[family] / [displayName] / [installed]），由 UI 观察。
 */
object CustomFont {

    /** 目录名（与旧版一致，迁移时不必搬目录）。 */
    private const val DIR = "fonts"

    /** 旧版固定文件名 —— 只在 [migrateLegacy] 里读一次。 */
    private const val LEGACY_FILE = "custom_font"

    /*
     * v1.19.192：`WEIGHT_STEPS` 已删除。
     *
     * 它是一个固定的整百档表 `[100,200,...,700]`，v1.19.186 起被
     * [stepsFor] 动态生成取代。删除前的状态是：标了 `@Deprecated` +
     * `@Suppress("unused")`，全仓库零调用（含测试）。
     *
     * ## 为什么现在才删
     *
     * v1.19.186 的注释说"UI 的空状态判断要用档数是否够 2"，但那次改动
     * 已经把 UI 改成 `steps.size < 2`（用动态档位），旧说法就不成立了。
     * 注释没跟着改，于是一个零调用的字段披着"还有用"的外衣留了下来。
     *
     * 留着它的真实风险不是占几字节内存，而是**误导**：`@Deprecated` 说
     * "不要用它"，`@Suppress("unused")` 又说"保留着"，读者不知道该信哪个。
     * 而它正是 v1.19.184「无级字体被压回 7 档」那个缺陷的载体 ——
     * 一个已经造成过线上问题的常量，不该以"废弃但保留"的形式挂着。
     */

    /**
     * v1.19.186：**可用的正文档位范围** —— 给标题的层级偏移留出空间。
     *
     * ## 为什么正文不能直接用字体的完整范围
     *
     * 标题字重 = 正文档位 + [titleTier]。若正文能取到字体上限，标题就无处可去：
     *
     * ```
     * 字体 100..900，正文选 900 → 标题要 1100 → 夹到 900
     * ⇒ 标题与正文同粗，层级塌陷
     * ```
     *
     * 所以正文的上限必须是 `字体上限 - 层级偏移`。
     *
     * ## 窄字体怎么办
     *
     * 硬性预留 200 会让 300..400 这种字体只剩单档（滑条作废）。所以层级偏移
     * 本身**按可用范围自适应**：
     *
     * ```
     * 宽字体 100..900  → 偏移 200（标准视觉层级）
     * 窄字体 300..400  → 偏移  33（几乎无层级，但正文仍可调）
     * ```
     *
     * 宁可层级弱一些，也不能让"可调"这个主功能消失 —— 用户要的是调粗细，
     * 不是看标题比正文粗。
     */
    fun bodyRange(range: IntRange?): IntRange? {
        if (range == null) return null
        val lo = range.first
        val hi = range.last
        val tier = titleTier(range)
        val bodyHi = (hi - tier).coerceAtLeast(lo)
        return lo..bodyHi
    }

    /**
     * 标题相对正文的层级偏移，按可用范围自适应。
     *
     * 上限 200（本项目标题原本是 SemiBold，比正文 Normal 高 200），
     * 但不超过可用范围的 1/3，保证正文仍有可调空间。
     */
    fun titleTier(range: IntRange?): Int {
        if (range == null) return 200
        val span = range.last - range.first
        return minOf(200, span / 3)
    }

    /**
     * v1.19.186：按字体**真实 wght 范围**生成档位（不再硬编码整百）。
     *
     * ## 旧实现（`listOf(100,200,...,700)` + `filter { it in range }`）的三个缺陷
     *
     * | 缺陷 | 症状 |
     * | --- | --- |
     * | 只有整百档 | 支持无级调节的字体只能选 7 个整百值，450 拿不到 |
     * | 窄带被误判成不可用 | 250..350 只滤出 `[300]` 一档 → 滑条禁用。但它实际有 100 个单位的可调宽度 |
     * | 非整百区间被压缩 | 250..850 只给 300..700，两端可用空间全丢 |
     *
     * ## 现在的生成规则
     *
     * 优先用**整百**步长（观感自然，也贴合 `wght` 的常规取值）；
     * 档数不足 3 时逐步细化到 50 / 25 / 10。
     *
     * ```
     * 100..900 → 9 档整百
     * 300..400 → 3 档 [300, 350, 400]
     * 400..450 → 3 档 [400, 425, 450]
     * 250..850 → 8 档（含两端 250 / 850）
     * 400..400 → 空（单值，不可调）
     * ```
     *
     * @return 升序档位；范围过窄（<20）时返回空列表。
     */
    fun stepsFor(range: IntRange?): List<Int> {
        if (range == null) return emptyList()
        val lo = range.first
        val hi = range.last
        val span = hi - lo
        // 20 是"至少能分出两档"的下限：步长最小 10，需要 2 段。
        if (span < 20) return emptyList()

        for (step in intArrayOf(100, 50, 25, 10)) {
            val cand = ArrayList<Int>()
            // 从 lo 之上最近的 step 整数倍开始
            var v = if (lo % step == 0) lo else (lo / step + 1) * step
            cand.add(lo)                      // 下端点总是可用
            while (v < hi) {
                if (v > lo) cand.add(v)
                v += step
            }
            if (hi > lo) cand.add(hi)         // 上端点总是可用
            if (cand.size >= 3) return cand.distinct().sorted()
        }
        // 所有步长都分不出 3 档（极窄区间）：退回 10 步长的均匀细分
        val fallback = ArrayList<Int>()
        fallback.add(lo)
        var v = lo + 10
        while (v < hi) { fallback.add(v); v += 10 }
        fallback.add(hi)
        return fallback.distinct().sorted()
    }

    /**
     * 家族登记的字重集合（对外可见，供 `Theme.tierOf` 把字重**对齐到已登记的档**）。
     *
     * ## 为什么必须对齐
     *
     * `tierOf` 会把「滑条档位 + 层级偏移」算出一个目标字重。若那个值不在
     * 家族登记集合里，Compose 会回退到最近档 —— 算出来的"标题更粗"
     * 就落空了（甚至可能与正文撞成同一档）。
     *
     * 所以 `tierOf` 的产物必须**吸附**到本函数返回的集合里。
     * 这条耦合是本文件与 Theme 之间唯一的强约束。
     *
     * ## v1.19.187：三处修正（对象都是"登记集合与滑条档位不匹配"）
     *
     * | 旧写法 | 症状（窄字体 300..400 实测） |
     * | --- | --- |
     * | 基准集取 `stepsFor(range)`（全范围） | 滑条档位来自 `bodyRange` = `[300, 350, 367]`，而全范围档是 `[300, 350, 400]`。用户选 367 → 不在集合里 → 吸附到 400，**选的档形同虚设** |
     * | 标题补充硬编码 `+200` | 层级偏移 `titleTier` 其实是自适应的（窄字体只有 33，见它的 KDoc）。登记 500/550/600 全部**超出字体能力**，系统夹回 400 → 标题与正文同粗 |
     * | 只登记 `+200` 一档 | `titleSmall` / `label*` 设计上只 +`tier/2`（Medium 偏移），却因没有中间档而落到更高的档，注释与实现不符 |
     *
     * ## 现在的规则
     *
     * ```
     * 基准集 = stepsFor(bodyRange(range))     ← 与滑条同一份，保证正文精确命中
     * 补充集 = 基准 + tier / 2                 ← titleSmall / label* 用这一级
     *         ∪ 基准 + tier                    ← titleLarge / titleMedium 用这一级
     * ```
     *
     * 因为 `bodyRange` 已经预留了 `tier`（见它的 KDoc），
     * 「基准 + tier」的每一项都必然 ≤ 字体上限 —— **不会再被夹紧**。
     *
     * ⚠️ `CustomFontWeightTest` 里有一份镜像实现，改这里必须同步改那里。
     * 历史上测试与生产脱节三次，每次都全绿而产品无效（见那个文件的类注释）。
     *
     * @param range 当前字体的真实 wght 范围；null 时退回整百全集
     */
    fun familyWeights(range: IntRange?): List<Int> {
        // 基准集必须与滑条完全一致：滑条出的是 bodyRange 的档位。
        // 若这里用全范围档位，窄字体的上端点（300..367 里的 367）就不在集合中，
        // 正文会被向上吸附到 400 —— 用户选 367 而屏幕上是 400。
        val steps = stepsFor(bodyRange(range))
        val base = if (steps.isEmpty()) (100..900 step 100).toList() else steps
        val tier = titleTier(range)
        // 两级偏移都要登记。只登记最大那级的话，Medium 角色（按钮文案、
        // 分组标题）会被吸附到 SemiBold，整块界面偏粗一档。
        val extra = (base.map { it + tier / 2 } + base.map { it + tier })
            .filter { it in 101..1000 }
        return (base + extra).distinct().sorted()
    }

    /** 默认字重档位（400 = Normal，即"不做任何平移"）。 */
    const val DEFAULT_WEIGHT = 400

    /**
     * 当前生效的字体家族；null = 用系统默认字体。
     *
     * 它是 [activeId] 与 [installed] 的派生值，但**单独持有为 State**：
     * UI 直接读它，改动时立刻重组，不必等重新读盘。
     */
    var family: FontFamily? by mutableStateOf(null)
        private set

    /** 当前生效字体的显示名（原文件名）；null = 未应用任何自定义字体。 */
    var displayName: String? by mutableStateOf(null)
        private set

    /** 当前生效字体的 id；null = 用系统默认。由 [SettingsStore] 持久化。 */
    var activeId: String? by mutableStateOf(null)
        private set

    /**
     * 当前字体的 **`wght` 轴可用范围**；null = 没有 wght 轴（静态字体）。
     *
     * ## 为什么必须读真实范围，而不只是"有没有轴"
     *
     * 实测发现：即便是可变字体，`wght` 范围也可能极窄 ——
     *
     * | 字体 | wght 范围 |
     * | --- | --- |
     * | SegUIVar.ttf | 300..400 |
     * | bahnschrift.ttf | 300..400 |
     * | NotoSansSC-VF.ttf | 100..100（单值！） |
     *
     * OpenType 规范要求**超范围的轴值被夹到 min/max**。所以若滑条允许
     * 100..700 而字体只支持 300..400，用户从 400 拖到 700 时字**一点不变**
     *（700 被夹成 400）—— 又是"滑条能动但没效果"，同一类问题第三次出现。
     *
     * ⇒ 滑条的档位必须按这个范围裁剪，只展示真正有效的档位。
     */
    var weightRange: IntRange? by mutableStateOf(null)
        private set

    /** 当前字体能否真正调节字重（有 wght 轴且范围不止一个值）。 */
    val canAdjustWeight: Boolean
        get() = weightRange?.let { it.first < it.last } ?: false

    /**
     * 已安装但**未删除**的字体列表（界面用它渲染列表 + 删除按钮）。
     *
     * 排序：当前生效的排最前，其余按安装时间倒序（新的在上）。
     */
    var installed: List<Entry> by mutableStateOf(emptyList())
        private set

    /** 一条已安装字体的记录。 */
    data class Entry(
        val id: String,
        /** 展示名（原文件名）。 */
        val name: String,
        /** 字体本体文件。 */
        val file: File,
    )

    private fun dir(ctx: Context): File = File(ctx.filesDir, DIR)

    private fun fontFile(ctx: Context, id: String): File = File(dir(ctx), "f-$id.ttf")

    private fun nameFile(ctx: Context, id: String): File = File(dir(ctx), "f-$id.name")

    /**
     * 构造字体家族。
     *
     * ## 为什么要把同一个文件登记到**全部**档位
     *
     * `FontFamily(typeface)` 那个重载只登记一个字重（默认 400/W400）。
     * 而本项目大量使用 `FontWeight.Bold`（当前歌词行、悬浮窗标题、工具栏文案…），
     * Compose 在家族里找不到 W700 字型时只能做**合成加粗**
     * （在字形轮廓外描一层），效果比真 Bold 弱 ——
     * 用户反馈的「字体有点细」正是这个观感。
     *
     * 把同一个文件登记到 9 档之后，任何 `FontWeight` 都能匹配到**真实字型**，
     * 不再走合成路径。再配合 [weightFor] 的整条 typography 平移，
     * 就能让用户用滑条把整体观感往粗或往细推。
     *
     * ## 为什么传 `File` 而不是已解析的 `Typeface`
     *
     * 当前 Compose 版本的 `Font` 只有 `File` / `String+AssetManager` /
     * `ParcelFileDescriptor` 等重载，**没有 `Typeface` 重载**
     * （CI 编译报 "None of the following candidates is applicable" 时列出了
     * 全部候选，可以确认）。传 `File` 反而更合适：懒加载、按需解码。
     *
     * ⚠️ 这不会让单字重字体凭空多出真 Bold 字形 —— 字体文件里没有 W700 时，
     * 各档拿到的仍是同一份轮廓。它消除的是**合成加粗带来的畸变**
     * （笔画被描边后边缘变糊，反而显得更细）。
     */
    /**
     * v1.19.184：把用户在设置里存的档位**收敛到当前字体真实支持的范围**。
     *
     * ## 为什么必须收敛
     *
     * 设置里的 `customFontWeight` 是"用户上次选的档位"，它可能超出**新换的**字体
     * 的能力范围（比如从支持 100..900 的可变字体，换到只支持 300..400 的）。
     *
     * 若直接把它当 `fontWeight` 用：
     *
     * ```
     * 正文 fontWeight = 700 → 挑中家族里的 W700 Font
     *                       → 它的 wght=700，但字体只支持到 400
     *                       → 系统夹回 400
     * 标题 fontWeight = 900 → W900 的 wght 也被夹回 400
     * ⇒ 全文一样粗，层级完全消失
     * ```
     *
     * 收敛之后，超出范围的值被压到边界，层级偏移仍能在一个合理区间内体现。
     *
     * 无 wght 轴（`weightRange == null`）时返回 400 —— 那是"不做任何调节"，
     * 与静态字体配合得到本来的字形。
     */
    fun clampWeight(requested: Int, range: IntRange?): Int {
        if (range == null) return DEFAULT_WEIGHT
        return requested.coerceIn(range.first, range.last)
    }

    /**
     * 按字重档位构造字体家族 —— 字重滑条的实际落点。
     *
     * ## 为什么旧实现（`FontFamily` 里登记 7 个同文件 `Font`）没有效果
     *
     * ```
     * FontFamily(Font(file, W100), Font(file, W200), ..., Font(file, W700))
     *                  ↑ 七项指向同一个文件的**同一份字形轮廓**
     * ```
     *
     * Compose 的 FontFamily 只负责"按 weight 挑哪一项"，**不会**因为挑中的项
     * 声称了更重的 weight 就把字形加粗 —— weight 是标签，不是指令。
     * 于是七档渲染逐像素相同：数字变了，字没变。用户一问就露馅。
     *
     * ## 现在的做法
     *
     * `Font(file, weight, style, variationSettings)` 四个参数各司其职：
     *
     * - `weight` 给 FontFamily 用来**选中**这一项（否则七项无法区分）
     * - `variationSettings` 给**可变字体**指定真实的字重轴 `wght`
     *
     * 对可变字体，`wght` 轴会让字形**真的**变粗变细 —— 这是既能在档位间区分、
     * 又真的改变形状的官方入口。
     *
     * ## ⚠️ 对普通（非可变）字体，粗细不会改变
     *
     * 绝大多数 ttf/otf 只含单一字重的静态轮廓，没有 `wght` 轴，
     * `variationSettings` 会被系统忽略。此时滑条只能"选中不同项"，
     * 但七项的字形相同 ⇒ **画面不变**。
     *
     * 这是字体文件的物理限制，代码无法绕过（除非对字形做轮廓加粗，
     * 那会破坏字形结构、且需要自己实现渲染管线）。
     *
     * **所以 UI 必须如实告知**这一点，否则用户会再次认为"滑条坏了"。
     * 文案由外观页的 `weightHint` 承担，会根据当前字体是否可变来措辞。
     */
    fun weightedFamily(file: File, range: IntRange? = null): FontFamily {

        // ── 方案：Font(file, weight, style, variationSettings) ──
        //
        // ## 为什么不用 AndroidFont
        //
        // 它的构造是 `AndroidFont(loadingStrategy, typefaceLoader)`，
        // **没有 weight / style 参数** —— 无法让 FontFamily 按 weight 区分不同项。
        // 曾按猜的签名写过一版，CI 立刻列出了真实候选（这项目没 JDK，
        // API 签名只能靠 CI 验证）。
        //
        // ## 现在这条路
        //
        // `Font(file, weight, ...)` 的三个参数各司其职：
        //  · weight：给 FontFamily 用来**选中**这一项
        //  · variationSettings：给**可变字体**指定真实的字重轴（wght）
        //
        // 对可变字体（variable font），`wght` 轴会让字形真的变粗变细 ——
        // 这是唯一能既按档位区分、又真的改变形状的官方入口。
        //
        // ## 对非可变字体（绝大多数 ttf）
        //
        // 文件里没有 wght 轴，variationSettings 会被忽略。此时
        // 各档仍能"被选中"，但字形相同 —— 这是字体文件的物理限制，
        // 不是代码能绕过的。**这一点必须在 UI 上如实说明**，
        // 否则用户会再次认为"滑条没生效"（见 weightStepsHint）。
        val fonts = familyWeights(range).map { w ->
            Font(
                file = file,
                weight = FontWeight(w),
                style = androidx.compose.ui.text.font.FontStyle.Normal,
                // 可变字体的 wght 轴：让字形真的按档位变粗变细。
                // 静态字体没有这个轴，系统会忽略它（见方法 KDoc 的说明）。
                variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(
                    androidx.compose.ui.text.font.FontVariation.Setting("wght", w.toFloat()),
                ),
            )
        }
        return FontFamily(fonts)
    }

    /**
     * 刷新 [installed] 列表与当前生效项。必须在 IO 线程调用。
     *
     * @param preferredId 希望生效的 id。
     *   **null = 明确使用系统字体**（用户在界面上点了"恢复系统默认"）。
     *
     *   ⚠️ 不要把 null 当作"没指定，随便挑一个"：那样用户恢复默认后，
     *   下一次启动会因为目录里还有字体而**自动套用第一个**，
     *   表现就是"我明明恢复默认了，重启又变回自定义字体"。
     *   这是 v1.19.180 开发时差点留下的缺陷。
     *
     *   id 失效（字体被删 / 数据被清）时退回系统字体，而不是静默挑一个 ——
     *   用户没选过的字体不该被自动应用。
     */
    fun refresh(ctx: Context, preferredId: String?) {
        migrateLegacy(ctx)
        val list = scanInstalled(ctx)

        if (preferredId == null) {
            // 系统字体：列表照常展示（用户还能再选回来），但不应用任何字体。
            installed = sortWithActive(list, null)
            family = null
            displayName = null
            activeId = null
            weightRange = null
            return
        }

        installed = sortWithActive(list, preferredId)
        val active = installed.firstOrNull { it.id == preferredId }
        if (active == null) {
            family = null
            displayName = null
            activeId = null
            weightRange = null
            return
        }
        // 校验能解析成字体再应用：用户可能选到改名的 zip / 损坏文件，
        // 解析失败就保持系统字体，而不是崩在排版阶段。
        val ok = runCatching { Typeface.createFromFile(active.file) }.getOrNull() != null
        if (!ok) {
            family = null
            displayName = null
            activeId = null
            weightRange = null
            return
        }
        // ⚠️ 顺序：必须先读出真实范围，再据此构造家族。
        // 反过来的话家族用的是"上一次的 range"（首次是 null ⇒ 整百全集），
        // 无级字体拿到的档位就会比应有的粗。
        val rng = readWeightRange(active.file)
        family = weightedFamily(active.file, rng)
        displayName = active.name
        activeId = active.id
        weightRange = rng
    }

    /** 进程启动时调用一次：恢复上次生效的字体。 */
    fun restore(ctx: Context) = refresh(ctx, SettingsStore.current().customFontId)

    /**
     * 从 SAF Uri 安装一个新字体（**不覆盖**已有字体，而是新增一条）。
     *
     * @return 安装后的显示名；失败返回 null（调用方负责提示）。
     */
    fun install(ctx: Context, uri: Uri): String? {
        dir(ctx).mkdirs()
        // ⭐ v1.19.196：先迁移老字体，再分配 id。
        //
        // 顺序很重要。老用户（v1.19.179 及以前）目录里只有 `custom_font`，
        // 它的 id 由 `migrateLegacy` 用 mtime 生成。若先分配新 id 再迁移，
        // 那个老字体在分配时还不存在 → 不计入 existingMax → 迁完可能拿到
        // 比新字体更大的 id，于是「老字体排在刚装的字体前面」。
        //
        // 迁移本身幂等（没有 legacy 文件就直接 return），install 末尾的
        // `refresh` 还会再调一次，那里是 no-op。
        migrateLegacy(ctx)
        val name = queryDisplayName(ctx, uri) ?: "custom_font"
        // id 用毫秒时间戳：天然按时间排序，列表倒序即"新的在上"。
        //
        // ⭐ v1.19.196：时间戳**不再直接取墙钟**，改由 [FontIdAllocator] 分配。
        //
        // 原实现 `System.currentTimeMillis().toString()` 在时钟回拨时会给出
        // 比现存 id 更小的值，新装的字体于是排到列表末尾 —— 用户刚装完却
        // 在最下面看到它，像是没装上。文件不会互相覆盖（下面是全新文件名），
        // 所以这是纯粹的顺序错乱，也正因如此一直没人报。
        //
        // 分配器保证新 id 严格大于现存最大 id：时钟正常时仍用真实时间，
        // 时钟落后时才退化成「最大 +1」。
        //
        // ⚠️ 不能只比较 `fontFile(ctx, id).exists()` 那个循环来做这件事 ——
        // 它只处理"同一毫秒撞车"，无法感知"时钟整体落后"。
        val stamp = FontIdAllocator.next(
            now = System.currentTimeMillis(),
            existingMax = FontIdAllocator.maxStamp(installedIds(ctx)),
        ).toString()
        // 撞名处理：同一毫秒内连装两次几乎不可能（每次都要走 SAF 选文件），
        // 但真撞上时**绝不能覆盖**用户已有的字体 —— 所以在时间戳后面加序号，
        // 而不是 sleep 等下一毫秒（那会让 UI 卡住，且仍然可能撞）。
        var id = stamp
        var seq = 0
        while (fontFile(ctx, id).exists() || nameFile(ctx, id).exists()) {
            seq++
            id = "$stamp-$seq"
            if (seq > 1000) return null   // 目录被塞满异常文件；放弃而不是死循环
        }
        val target = fontFile(ctx, id)

        // ⭐ 安全写入：先写临时文件，全部校验通过才就位。
        //
        // 自定义字体属于**用户数据**，装新的失败不该留下半截文件，
        // 更不该影响用户已有的字体（多字体模型下这一点更简单：
        // 新字体写的是**全新文件名**，天然不会碰到别人）。
        val tmp = File(dir(ctx), "f-$id.tmp")
        runCatching { tmp.delete() }

        val copied = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
                true
            } ?: false
        }.getOrDefault(false)
        if (!copied || !tmp.exists() || tmp.length() == 0L) {
            runCatching { tmp.delete() }
            return null
        }

        // 校验：能解析成 Typeface 才算合法字体文件（用户可能选到改名的 zip）。
        val typeface = runCatching { Typeface.createFromFile(tmp) }.getOrNull()
        if (typeface == null) {
            runCatching { tmp.delete() }
            return null
        }

        if (!tmp.renameTo(target)) {
            runCatching { tmp.delete() }
            return null
        }

        runCatching { nameFile(ctx, id).writeText(name) }
        // 装完即生效（用户刚选的字体，期望立刻看到效果）。
        refresh(ctx, id)
        runCatching { SettingsStore.update { it.copy(customFontId = id) } }
        return name
    }

    /**
     * 删除某一个已安装字体。
     *
     * 若删的正是当前生效的那个，自动切到列表里下一个（没有就回到系统字体），
     * 并把新的生效 id 写回设置 —— 否则会出现「设置里记着一个已不存在的 id」，
     * 下次启动时 [refresh] 找不到它、静默退回系统字体，用户会以为删除没生效。
     */
    fun remove(ctx: Context, id: String) {
        fontFile(ctx, id).delete()
        nameFile(ctx, id).delete()
        val wasActive = activeId == id
        if (!wasActive) {
            // 删的不是当前生效的那个：列表变了，但生效项不变。
            refresh(ctx, activeId)
            return
        }
        // 删的正是当前生效的：切到剩下的**第一个**（列表已按新→旧排序）。
        //
        // 为什么不是直接退回系统字体：用户的意图通常是"清理这个字体"，
        // 而不是"取消自定义字体"。若他装了 3 个、删掉正在用的那个，
        // 突然变回系统字体更像是"操作失误的后果"。切到下一个更符合预期；
        // 一个都不剩时才真正回到系统字体 —— 那时也没有别的选择。
        val next = scanInstalled(ctx).firstOrNull()
        refresh(ctx, next?.id)
        runCatching { SettingsStore.update { it.copy(customFontId = next?.id) } }
    }

    /**
     * 恢复系统默认字体：不删任何文件，只把生效项清空。
     *
     * 走 [refresh] 而不是自己拼状态：`refresh(null)` 的语义已经是
     * "明确使用系统字体"（见它的 KDoc），两条路径共用一份实现，
     * 避免将来只改一处导致"界面恢复了、重启又变回去"。
     */
    fun resetToSystem(ctx: Context) {
        runCatching { SettingsStore.update { it.copy(customFontId = null) } }
        refresh(ctx, null)
    }

    /** 切换生效字体（只改设置，不搬文件）。 */
    fun select(ctx: Context, id: String) {
        refresh(ctx, id)
        if (activeId == id) {
            runCatching { SettingsStore.update { it.copy(customFontId = id) } }
        }
    }

    /*
     * v1.19.192：`installedName(ctx)` 已删除。
     *
     * 它返回"当前生效字体的显示名，没有就退回列表首个"，全仓库零调用。
     *
     * ## 为什么它被误认为"还在用"
     *
     * 注释写着「兼容旧调用点（关于页的维护区）」，读起来像是有外部依赖
     * 必须保留。但关于页早已改用 `CustomFont.displayName`（Compose 状态），
     * 这个"兼容包装"没有任何消费者。
     *
     * ## 它与 displayName 的区别（也正是删掉它的理由之一）
     *
     * | 属性 | 语义 |
     * | --- | --- |
     * | [displayName] | **正在生效**的字体名；用系统字体时为 null |
     * | installedName | 生效的，或列表首个 —— 即使当前用的是系统字体 |
     *
     * 后者会让"恢复了系统字体"的用户在界面上仍看到一个字体名。
     * 两个名字不同、语义不同、其中一个没人用 —— 留着只会让人选错。
     */

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    /**
     * 解析字体 `fvar` 表里 `wght` 轴的真实范围（设计单位 → 100 口径）。
     *
     * ## 为什么需要解析而不是"看一下有没有 fvar"
     *
     * 实测：可变字体的 wght 范围差异极大（SegUIVar 只有 300..400，
     * NotoSansSC-VF 干脆是 100..100）。超范围的轴值会被系统夹住，
     * 于是滑条超出那一段就完全没效果 —— 用户会再次认为滑条坏了。
     *
     * ## 解析步骤（OpenType 规范）
     *
     * ```
     * 文件头: sfntVersion(4) numTables(2) ...
     * 表目录: 每个 16 字节 = tag(4) checksum(4) offset(4) length(4)
     * fvar 表: majorVersion(2) minorVersion(2) axesArrayOffset(2) reserved(2)
     *          axisCount(2) axisSize(2) instanceCount(2) instanceSize(2)
     * 轴记录:  tag(4) minValue(4) defaultValue(4) maxValue(4) flags(2) nameId(2)
     *          ↑ 16.16 定点数，转成实数需除以 65536
     * ```
     *
     * ## 失败方向
     *
     * 任何异常或解析不出 → 返回 null（当作"不可调"）。宁可把可用字体误判成
     * 不可用（用户看到解释文案），也不要把不可用的说成可用
     * （用户反复拖滑条而毫无变化，那是更糟的体验）。
     */
    /**
     * 解析字体 `fvar` 表里 `wght` 轴的真实范围（设计单位 → 100 口径）。
     *
     * v1.19.192：改为按偏移量读取，并放开为 `internal` 供测试直接调用。
     * 放开可见性的理由是显而易见的 —— 这是一个**可以完全用合成字体文件驱动**的
     * 纯解析函数，没有理由只靠"镜像一份偏移计算"来测。
     */
    internal fun readWeightRange(file: File): IntRange? = runCatching {
        // ⭐ v1.19.192：**只读需要的那几百字节，不再把整个字体读进内存**。
        //
        // ## 改前的问题
        //
        // 旧实现第一行是 `val data = file.readBytes()` —— 一次性把整个字体
        // 文件读成一个 ByteArray。实测中文可变字体 16~19MB，而这里真正
        // 需要的只有两小段：
        //
        // ```
        // 表目录     12 + numTables*16  ≈ 最多 300 字节
        // fvar 表头 10 字节 + 轴记录    ≈ 每个轴 16 字节
        // ```
        //
        // 也就是说**为了读 300 字节，分配了 19MB**。而这个函数在
        // `App.onCreate` 的恢复路径上被调用（字体设置页也会调）——
        // 主线程上 19MB 的分配 + 一次完整文件读，是冷启动卡顿的实打实来源。
        //
        // ## 现在的做法
        //
        // 用 `RandomAccessFile` 按偏移量读。硬件层面上分两次 seek，
        // 每次几十到几百字节 —— 与文件总大小无关。
        //
        // ## 为什么不改成"异步后再读"
        //
        // 那样只是把 19MB 的读取挪到别的线程，浪费还在。先把它降到
        // 300 字节，同步读的代价可以忽略，才谈得上"要不要异步"。
        // 两件事分开做，各自都能独立成立。
        //
        // ## v1.19.193：支持 TTC 集合字体
        //
        // 旧实现（以及 v1.19.192 那版）都假定**偏移 0 处就是表目录**。
        // 但 TTC（TrueType Collection）不是：它的文件头是 `ttcf`，
        // 后面跟着各字体的表目录偏移表。
        //
        // ```
        // TTC:  "ttcf"(4) version(4) numFonts(4) offset[numFonts](4×N)
        //       各 offset 各自指向一个完整的 sfnt 表目录
        // ```
        //
        // 把 `ttcf` 当 `numTables` 读，会得到一个几万的大数，
        // 然后 `readAt(12, numTables*16)` 直接越界返回 null ——
        // 于是**整个 TTC 都被判成"没有可变字重"**。
        //
        // 实测本机 15 个 TTC（微软雅黑、宋体、微软正黑、游 Gothic、
        // Cambria、Nirmala 等）全是静态集合，所以此前没有用户察觉。
        // 但 Noto Sans CJK 的可变版本、Apple SF 系列都是可变 TTC ——
        // 装上它们会看到"字重滑条不可用"，而字体其实支持。
        //
        // 现在：检测到 `ttcf` 就取**第一个字体**的表目录。
        // 用户装 TTC 时意图通常是"用这个字体"，取首个是合理默认。
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            if (len < 12) return@use null

            fun readAt(off: Long, n: Int): ByteArray? {
                if (off < 0 || off + n > len) return null
                val buf = ByteArray(n)
                raf.seek(off)
                var got = 0
                while (got < n) {
                    val r = raf.read(buf, got, n - got)
                    if (r <= 0) return null
                    got += r
                }
                return buf
            }

            fun u16(b: ByteArray, o: Int): Int =
                ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
            fun i32(b: ByteArray, o: Int): Int =
                ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
                    ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
            fun u32(b: ByteArray, o: Int): Long = i32(b, o).toLong() and 0xFFFFFFFFL

            // 判断是否 TTC，并定位表目录起点。
            val magic = readAt(0, 4) ?: return@use null
            val sfntBase: Long = if (magic.contentEquals("ttcf".toByteArray(Charsets.US_ASCII))) {
                // ttcf 头：tag(4) version(4) numFonts(4) offsets...
                val tcHead = readAt(0, 12) ?: return@use null
                val numFonts = u32(tcHead, 8)
                if (numFonts <= 0L) return@use null
                // 只取第一个字体的表目录偏移
                val first = readAt(12, 4) ?: return@use null
                u32(first, 0)
            } else {
                0L
            }

            val head = readAt(sfntBase, 12) ?: return@use null
            val numTables = u16(head, 4)
            // 防御：非 TTC 文件里若出现荒谬的 numTables，说明文件损坏。
            // 256 张表已远超任何真实字体（常见 10~20 张）。
            if (numTables == 0 || numTables > 256) return@use null

            // 表目录：每项 16 字节。只读目录本身（最多 4KB）。
            val dirSize = numTables * 16
            val dir = readAt(sfntBase + 12, dirSize) ?: return@use null

            var fvarOff = -1L
            for (i in 0 until numTables) {
                val rec = i * 16
                if (rec + 16 > dir.size) break
                // 表标签是 4 个 ASCII 字节，直接比对
                if (dir[rec] == 0x66.toByte() && dir[rec + 1] == 0x76.toByte() &&
                    dir[rec + 2] == 0x61.toByte() && dir[rec + 3] == 0x72.toByte()
                ) {
                    fvarOff = u32(dir, rec + 8)
                    break
                }
            }
            if (fvarOff < 0) return@use null

            // fvar 表头 12 字节，够拿到 axesArrayOffset / axisCount / axisSize。
            val fh = readAt(fvarOff, 12) ?: return@use null
            val axesArrayOffset = u16(fh, 4)
            val axisCount = u16(fh, 8)
            val axisSize = u16(fh, 10)
            if (axisSize == 0 || axisCount == 0) return@use null

            // 轴记录：直接 seek 到 axes 数组，**只读轴记录本身**。
            val axesBytes = readAt(fvarOff + axesArrayOffset, axisCount * axisSize)
                ?: return@use null

            for (a in 0 until axisCount) {
                val p = a * axisSize
                if (p + 12 > axesBytes.size) break
                // tag == "wght"
                if (axesBytes[p] == 0x77.toByte() && axesBytes[p + 1] == 0x67.toByte() &&
                    axesBytes[p + 2] == 0x68.toByte() && axesBytes[p + 3] == 0x74.toByte()
                ) {
                    // 16.16 定点数：右移 16 位即整数部分。
                    //
                    // ⚠️ 这里**保留字体的真实范围**，不再夹到 100..900。
                    // 有些字体声明 50..1000 这类更宽的范围，夹掉会让滑条
                    // 少掉可用档位（用户明确问过"无级调节怎么办"）。
                    // 真正需要收窄的地方在 `stepsFor`（只取能分出档位的区间）
                    // 与 `Theme.tierOf`（FontWeight 合法区间是 1..1000）。
                    val min = i32(axesBytes, p + 4) shr 16
                    val max = i32(axesBytes, p + 12) shr 16
                    val lo = min.coerceIn(1, 1000)
                    val hi = max.coerceIn(1, 1000)
                    return@use if (lo <= hi) lo..hi else hi..lo
                }
            }
            null
        }
    }.getOrNull()

    /**
     * 目录里所有已安装字体的 id，**只读文件名**。
     *
     * 与 [scanInstalled] 的区别：后者为了拿展示名会为每个字体多读一个
     * `.name` 文件。[FontIdAllocator] 只需要 id 来算最大值，在安装路径上
     * 没必要把每个名字都读一遍（装 N 个字体就是 N 次额外 IO）。
     */
    private fun installedIds(ctx: Context): List<String> {
        val files = dir(ctx).listFiles() ?: return emptyList()
        return files.filter { isFontEntry(it) }
            .map { it.name.removePrefix("f-").removeSuffix(".ttf") }
            .filter { it.isNotEmpty() }
    }

    /**
     * 「这个文件算不算一条已安装字体」。
     *
     * 抽出来的唯一理由是**两个扫描点必须用同一个判据**：`installedIds`
     * 决定下一个 id 分配多大，`scanInstalled` 决定列表里显示什么。
     * 若两处判据分叉，会出现「分配时看不见它、列表里却有它」——
     * 新字体可能领到与它冲突的 id。判据只有一份就不会有这个问题。
     */
    private fun isFontEntry(f: File): Boolean =
        f.isFile && f.name.startsWith("f-") && f.name.endsWith(".ttf") && f.length() > 0

    /** 扫描目录里所有 `f-<id>.ttf`，构造 [Entry] 列表（按 id 倒序 = 新的在前）。 */
    private fun scanInstalled(ctx: Context): List<Entry> {
        val d = dir(ctx)
        if (!d.isDirectory) return emptyList()
        val files = d.listFiles() ?: return emptyList()
        return files
            .filter { isFontEntry(it) }
            .mapNotNull { f ->
                val id = f.name.removePrefix("f-").removeSuffix(".ttf")
                if (id.isEmpty()) return@mapNotNull null
                val name = runCatching { nameFile(ctx, id).readText().trim() }
                    .getOrNull()?.takeIf { it.isNotBlank() } ?: f.name
                Entry(id = id, name = name, file = f)
            }
            // 排序：id 形如 `<毫秒时间戳>` 或 `<毫秒时间戳>-<序号>`（撞名时）。
            // 取连字符前的数字做键，于是同一毫秒内的两条也能保持安装顺序。
            //
            // v1.19.196：改用 [FontIdAllocator.stampOf]，与安装路径的分配规则
            // **共用同一个解析器** —— 否则"分配时按规则 A、排序时按规则 B"
            // 那种分叉迟早会让排序与分配对不上。
            // 解析失败的（不该出现）归到 0，排在最后而不是让整个列表崩掉。
            .sortedWith(
                compareByDescending<Entry> { FontIdAllocator.stampOf(it.id) ?: 0L }
                    .thenByDescending { it.id },
            )
    }

    /**
     * 把"当前生效的那条"排到最前，其余保持传入顺序。
     *
     * 列表里第一条会被高亮为"当前使用"，所以它必须就是生效项；
     * 否则用户看到的勾选位置和实际渲染用的字体不一致。
     */
    private fun sortWithActive(list: List<Entry>, activeId: String?): List<Entry> {
        if (activeId == null) return list
        val hit = list.firstOrNull { it.id == activeId } ?: return list
        return listOf(hit) + list.filter { it.id != activeId }
    }

    /**
     * 旧版单字体迁移：把 `custom_font` + `custom_font.name` 变成一个带 id 的条目。
     *
     * ## 为什么需要迁移
     *
     * v1.19.179 及以前只有一个固定文件名。若直接改成 `f-<id>.ttf` 的扫描规则，
     * **老用户升级后会发现字体"消失"了**（文件还在，但列表扫不到、也不再生效）。
     * 这不是可接受的观感。
     *
     * 迁移用旧文件的 mtime 作为 id（它是"安装时间"的最佳近似），
     * 搬完之后删掉旧文件，所以只会执行一次。
     */
    private fun migrateLegacy(ctx: Context) {
        val d = dir(ctx)
        val legacy = File(d, LEGACY_FILE)
        if (!legacy.exists()) return
        val legacyNameFile = File(d, "$LEGACY_FILE.name")
        val name = runCatching { legacyNameFile.readText().trim() }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: legacy.name
        // 用修改时间当 id：多数字体安装后就再没被写过，mtime 即安装时刻。
        //
        // v1.19.196：兜底分支同样走 [FontIdAllocator]。原来这里是裸的
        // `System.currentTimeMillis()` —— mtime 缺失（0）或撞名时会落到它，
        // 同样可能在时钟回拨下拿到比现存更小的 id。
        val existingMax = FontIdAllocator.maxStamp(installedIds(ctx))
        var id = legacy.lastModified().let { mt ->
            if (mt <= 0L) FontIdAllocator.next(System.currentTimeMillis(), existingMax).toString()
            else mt.toString()
        }
        if (fontFile(ctx, id).exists()) {
            id = FontIdAllocator.next(System.currentTimeMillis(), existingMax).toString()
        }
        val target = fontFile(ctx, id)
        if (!legacy.renameTo(target)) return   // 搬不动就留着，下次再试
        runCatching { nameFile(ctx, id).writeText(name) }
        runCatching { legacyNameFile.delete() }
    }

    /** 查 SAF Uri 的文件名（用户看到的原始名字）。 */
    private fun queryDisplayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()
}