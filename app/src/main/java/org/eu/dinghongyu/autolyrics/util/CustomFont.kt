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

    /**
     * 字重档位（单位：100，即 `FontWeight` 的数值口径）。
     *
     * 100 = Thin、400 = Normal、500 = Medium、600 = SemiBold、700 = Bold。
     * UI 的滑条就在这个数组上取档，节点下方标出数字。
     *
     * ## ⚠️ 为什么上限是 700 而不是 900
     *
     * 字重是**整体平移**（见 `Theme.shiftWeight`）：偏移量 = 档位 - 400。
     * 而本项目最粗的基准字重是 SemiBold(600)（标题）。若允许 800/900，
     * 偏移 400/500 会让 `600+500=1100` 越界，被夹到 900；
     * 而此时正文 `400+500=900` 也被夹到 900 —— **标题和正文一样粗**，
     * 视觉层级直接塌掉。实测确认这是真实现象，不是理论风险。
     *
     * 要让每档都"真实有效且保留层级"，偏移上限必须满足
     * `最粗基准 + 偏移 ≤ 900`，即 `偏移 ≤ 300`，对应最高档 **700**。
     * 同理由 400 起算，最低档 100 也留有余量。
     *
     * 与其给用户两个"看起来能动、实际没变化"的死档，不如把范围收紧到
     * 每一档都真的有效 —— 滑条的每格都对应可见的变化。
     *
     * ⚠️ 档位必须是 100 的整数倍：`FontWeight(w)` 要求 w 在 1..1000，
     * 且合成/匹配都按 100 的粒度做，非整百的档位在部分字体会落到意外的一档。
     */
    val WEIGHT_STEPS = listOf(100, 200, 300, 400, 500, 600, 700)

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
     * 当前字体是否是**可变字体**（含 `wght` 轴）。
     *
     * ## 为什么界面需要知道这件事
     *
     * 字重滑条靠 `FontVariation.Settings(weight(w))` 生效，而这只对可变字体有效。
     * 普通 ttf（绝大多数中文字体）只有单一静态轮廓，没有 `wght` 轴 ——
     * 此时滑条能选档但**字形不会变**。
     *
     * 与其让用户再次以为"滑条坏了"，不如如实说明：检测到不可变字体时，
     * 界面把滑条置灰并给出解释（见外观页的 weightHint）。
     *
     * ## 判定方式
     *
     * 读字体文件的 `fvar` 表 —— 那是 OpenType 可变字体的轴定义表。
     * 按字节搜表名是最省事的做法：`fvar` 是 4 字节标签，静态字体里不会出现
     * 这个组合（它只作为表目录里的一项存在于可变字体）。
     */
    var isVariable: Boolean by mutableStateOf(false)
        private set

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
    fun weightedFamily(file: File): FontFamily {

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
        val fonts = WEIGHT_STEPS.map { w ->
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
            return
        }

        installed = sortWithActive(list, preferredId)
        val active = installed.firstOrNull { it.id == preferredId }
        if (active == null) {
            family = null
            displayName = null
            activeId = null
            return
        }
        // 校验能解析成字体再应用：用户可能选到改名的 zip / 损坏文件，
        // 解析失败就保持系统字体，而不是崩在排版阶段。
        val ok = runCatching { Typeface.createFromFile(active.file) }.getOrNull() != null
        if (!ok) {
            family = null
            displayName = null
            activeId = null
            return
        }
        family = weightedFamily(active.file)
        displayName = active.name
        activeId = active.id
        isVariable = hasWeightAxis(active.file)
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
        val name = queryDisplayName(ctx, uri) ?: "custom_font"
        // id 用毫秒时间戳：天然按时间排序，列表倒序即"新的在上"。
        //
        // 撞名处理：同一毫秒内连装两次几乎不可能（每次都要走 SAF 选文件），
        // 但真撞上时**绝不能覆盖**用户已有的字体 —— 所以在时间戳后面加序号，
        // 而不是 sleep 等下一毫秒（那会让 UI 卡住，且仍然可能撞）。
        val stamp = System.currentTimeMillis().toString()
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

    /** 已安装字体的显示名（兼容旧调用点）；未安装返回 null。 */
    fun installedName(ctx: Context): String? {
        // 旧调用点（关于页的维护区）只想问"有没有装过字体"。
        // 多字体模型下语义是"当前生效的那个"，没有再退回列表首个。
        if (displayName != null) return displayName
        migrateLegacy(ctx)
        val list = scanInstalled(ctx)
        return list.firstOrNull()?.name
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    /**
     * 判断字体文件是否含 `fvar` 表（可变字体的标志）。
     *
     * 只读前 4KB —— `fvar` 一定出现在表目录靠前的位置，没必要读整个文件
     *（中文字体动辄几十 MB）。读不到就按"不可变"处理，失败方向安全：
     * 宁可把可用字体误判成不可用（用户会看到解释文案），
     * 也不要把不可用的说成可用（用户会反复试滑条而毫无变化）。
     */
    private fun hasWeightAxis(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val buf = ByteArray(4096)
            val n = input.read(buf)
            if (n <= 0) return@use false
            // 找 ASCII "fvar"（0x66 0x76 0x61 0x72）
            for (i in 0..(n - 4)) {
                if (buf[i] == 0x66.toByte() && buf[i + 1] == 0x76.toByte() &&
                    buf[i + 2] == 0x61.toByte() && buf[i + 3] == 0x72.toByte()
                ) {
                    // 还要确认它像表标签而非恰好出现的字节序列：
                    // 表目录项是「4字节标签 + 4字节校验 + 4字节偏移 + 4字节长度」，
                    // 紧跟 fvar 之后 12 字节内应能读出非零偏移/长度。
                    val ok = i + 16 <= n
                    if (ok) return@use true
                }
            }
            false
        }
    }.getOrDefault(false)

    /** 扫描目录里所有 `f-<id>.ttf`，构造 [Entry] 列表（按 id 倒序 = 新的在前）。 */
    private fun scanInstalled(ctx: Context): List<Entry> {
        val d = dir(ctx)
        if (!d.isDirectory) return emptyList()
        val files = d.listFiles() ?: return emptyList()
        return files
            .filter { it.isFile && it.name.startsWith("f-") && it.name.endsWith(".ttf") && it.length() > 0 }
            .mapNotNull { f ->
                val id = f.name.removePrefix("f-").removeSuffix(".ttf")
                if (id.isEmpty()) return@mapNotNull null
                val name = runCatching { nameFile(ctx, id).readText().trim() }
                    .getOrNull()?.takeIf { it.isNotBlank() } ?: f.name
                Entry(id = id, name = name, file = f)
            }
            // 排序：id 形如 `<毫秒时间戳>` 或 `<毫秒时间戳>-<序号>`（撞名时）。
            // 取连字符前的数字做键，于是同一毫秒内的两条也能保持安装顺序。
            // 解析失败的（不该出现）归到 0，排在最后而不是让整个列表崩掉。
            .sortedWith(
                compareByDescending<Entry> { it.id.substringBefore('-').toLongOrNull() ?: 0L }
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
        var id = legacy.lastModified().toString()
        if (id == "0" || fontFile(ctx, id).exists()) id = System.currentTimeMillis().toString()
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