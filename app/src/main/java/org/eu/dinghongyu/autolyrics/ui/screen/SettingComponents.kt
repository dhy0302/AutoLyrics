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

package org.eu.dinghongyu.autolyrics.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Card as M3Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import org.eu.dinghongyu.autolyrics.data.UiStyle
import org.eu.dinghongyu.autolyrics.ui.theme.LocalUiStyle
import org.eu.dinghongyu.autolyrics.ui.theme.pressScale
import org.eu.dinghongyu.autolyrics.ui.theme.staggerIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.KeyboardType
import org.eu.dinghongyu.autolyrics.i18n.tr

/**
 * 设置页共用的小组件。
 *
 * ## 设计约定（v1.8.0）
 * 分组层级靠三样东西表达，从重到轻：
 *  1. [GroupHeader]  段标题：11sp 大写字距拉开，颜色最暗
 *  2. [SettingCard]  容器：`surfaceContainer` 底 + 22dp 大圆角，整块浮起来
 *  3. 行与行之间用 1px `outlineVariant` 细线分隔（[SettingDivider]），
 *     而不是给每行都套一层卡片 —— 后者正是「一屏五张彩色块」的来源
 *
 * 行内元素统一：标题 14sp / 副标题 11sp（次要色）/ 右侧控件。
 */

/** 段标题：极小字号 + 大字距 + 最暗的次要色，像手账本的分类标签。 */
@Composable
fun GroupHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        modifier = modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
    )
}

/**
 * 一组设置的容器：大圆角卡片，包住若干行。
 *
 * v1.19.49：MIUIX 下用 miuix Card（MIUI 大圆角 + 官方配色）。
 * insideMargin 归零：行组件自带 16dp 横向 padding，
 * 叠加 Card 默认内边距会挤出一圈双倍留白。
 * Card 需要 MiuixTheme 提供配色（SettingsShell 在 MIUIX 下已包）。
 */
@Composable
fun SettingCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    when (LocalUiStyle.current) {
        UiStyle.MIUIX -> Card(
            modifier = modifier.fillMaxWidth(),
            insideMargin = androidx.compose.foundation.layout.PaddingValues(0.dp),
        ) { content() }

        // v1.19.51：M3E —— M3 Card + 20dp 大圆角（M3E 的形状语言比默认 12dp 圆润一档）。
        // M3 Card 本身没有内边距，行组件自带的 padding 不会叠加。
        UiStyle.M3E -> M3Card(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
        ) { content() }

        else -> Column(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer),
        ) { content() }
    }
}

/**
 * 纯展示行：左侧标题 + 可选副标题，右侧可选尾随内容。
 *
 * 历史：v1.19.63 为「音乐触感」页（已于 v1.19.203 整体删除）抽出的组件 ——
 * 那页需要大量「只是展示状态」的行（采样率、BPM、设备能力…），
 * 它们既不需要开关也不需要点击。之前这类内容散落在各页里手写
 * Row + Text，样式容易走形。抽成一个组件后，字体、颜色、内边距、
 * 换行规则只维护一处。
 *
 * 组件本身是通用的，触感页删掉之后它仍被多处使用，因此保留。
 *
 * 与 [SwitchRow] / [NavigationRow] 的关系：那两者是「可交互行」，
 * 本组件是「只读行」，三者的左内边距与字号刻意保持一致，
 * 这样混在同一个 SettingCard 里不会参差。
 */
@Composable
fun SettingRow(
    label: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            subtitle?.let {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing?.let {
            Spacer(Modifier.width(8.dp))
            it()
        }
    }
}

/** 行间分隔线：只画线不画块，是让卡片内部「透气」的关键。 */
@Composable
fun SettingDivider(startIndent: androidx.compose.ui.unit.Dp = 16.dp) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = startIndent)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    )
}

/**
 * 开关行。副标题为 null 时不渲染（避免出现空的 11sp 行占位）。
 */
@Composable
fun SwitchRow(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    // v1.19.48：Emil/Glass 风格下整行按压缩放；SALT 保持默认 ripple。
    val pressSource = remember { MutableInteractionSource() }
    val style = LocalUiStyle.current
    // v1.21.0：整行可点，点击时给一次轻触觉（开关默认关，关时是空实现）。
    val haptic = org.eu.dinghongyu.autolyrics.ui.rememberUiHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .pressScale(pressSource)
            .clickable(
                interactionSource = pressSource,
                // 按压反馈用 scale 表达，ripple 会和缩放打架（所有风格统一）。
                indication = null,
            ) {
                haptic()
                onCheckedChange(!checked)
            }
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        // v1.19.49：MIUIX 用 miuix Switch（MIUI 开关观感 + 拖动手势 + 触感反馈）。
        // 其余风格保持 M3 Switch。
        //
        // ⚠️ v1.21.0：右侧 Switch 是**独立命中区**，它自己的 `onCheckedChange`
        // 不会冒泡到外层 Row 的 `clickable`。所以这里也要震一次，
        // 否则「点文字行会震、点开关本体不震」—— 同一个开关两种手感。
        //
        // 不会重复震：点 Switch 时外层 clickable 收不到事件（Switch 消费了）；
        // 点行内空白时 Switch 收不到。两者命中区互斥。
        //
        // 签名说明：`SwitchRow` 的 `onCheckedChange` 是 `(Boolean) -> Unit`，
        // 改前直接把它传给 `Switch(onCheckedChange = ...)` 即可编译 ——
        // 说明两个组件的回调签名一致，故这里包一层 lambda 同样类型安全。
        if (style == UiStyle.MIUIX) {
            MiuixSwitch(
                checked = checked,
                onCheckedChange = { v -> haptic(); onCheckedChange(v) },
            )
        } else {
            Switch(
                checked = checked,
                onCheckedChange = { v -> haptic(); onCheckedChange(v) },
                colors = ivorySwitchColors(),
            )
        }
    }
}

/**
 * v1.9.0 开关配色：跟随 SaltUI 官方钢蓝强调色。
 *
 * 旧版这里叫 `ivorySwitchColors`、选中态是象牙白 —— v1.8.0 为了"UI 层
 * 不出现彩色"把主色整个去掉了，结果整个设置页没有一个彩色像素，寡淡得
 * 像没做完。现在 primary 是 SaltUI 的 #1478C8，开关的选中态终于有了指向性。
 *
 * 未选中态的处理沿用 v1.8.x 的思路（轨道透明、只留细描边）——这个是对的，
 * SaltUI 自己也这么做（它深色 track 默认就是 subText 10% 的透明叠加）。
 */
@Composable
fun ivorySwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    checkedBorderColor = Color.Transparent,
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = Color.Transparent,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline,
)

/**
 * 可点击的「进入某项设置」行——一级目录用它。
 * 右侧一条细chevron，明确表示「点进去还有一层」。
 */
@Composable
fun NavigationRow(
    title: String,
    subtitle: String?,
    icon: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    staggerIndex: Int = -1,
    /**
     * v1.22.6：错峰入场的**稳定标识**（不随语言变化）。
     *
     * ⚠️ 不能用 [title]：切换语言后文案变了，会被当成"没播过"而重播。
     * 调用方应传枚举名 / 常量，例如 `page.name`。
     */
    staggerKey: String = title,
) {
    // staggerIndex ≥ 0 时启用错峰入场（M3E / MIUIX 风格下生效）。
    val staggerMod = if (staggerIndex >= 0) {
        Modifier.staggerIn(staggerIndex, rowKey = staggerKey)
    } else {
        Modifier
    }
    val pressSource = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .then(staggerMod)
            .fillMaxWidth()
            .pressScale(pressSource)
            .clickable(
                interactionSource = pressSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        if (icon != null) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.Icon(
                    painter = androidx.compose.ui.res.painterResource(icon),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = "›",
            fontSize = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        )
    }
}

/** 滑块行：标题在左、当前值在右，滑块独占下一行（比挤在一行更好读）。 */
@Composable
fun SliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    /**
     * v1.19.58：可选副说明。
     *
     * 高级页的缓存滑条需要解释「这个数字到底管什么」，而原来的 SliderRow
     * 只有 label + 值。加成可选参数而不是再写一个组件：两套 UI 风格
     * （M3E / Miuix）的滑条实现已经在这里，复制一份必然日后分叉。
     */
    subtitle: String? = null,
    /**
     * v1.19.59：值可点开手动输入。
     *
     * 给出 [editableValue] 时，右侧数值变成可点区域，点开变成输入框；
     * 提交后回调 [onValueChange]，滑条随之跳到对应位置。
     *
     * 为什么不直接用 [valueLabel] 反解析：它已经被加了单位后缀
     * （「30 天」「20 MB」「无限」），反解析要处理单位、全角数字、
     * 「无限」这种非数字文本，容易出错。单独传一个纯数字和单位更可靠。
     *
     * 为 null（默认）时行为与之前完全一致 —— 其他页面的滑条不受影响。
     */
    editableValue: Float? = null,
    /** 输入框右侧显示的单位（如 "天" / "MB"）。 */
    valueUnit: String = "",
    /** 允许输入的范围（通常与 [valueRange] 一致）。 */
    editableRange: ClosedFloatingPointRange<Float>? = null,
    onValueChange: (Float) -> Unit,
) {
    // 编辑态：null 表示未在编辑
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    /**
     * v1.19.61：是否曾经拿到过焦点。
     *
     * 之前直接写 `onFocusChanged { if (!it.isFocused) commit() }`，
     * 输入框刚进入 composition、焦点还没建立时会先收到一次 isFocused=false，
     * 于是立刻 commit 把自己关掉 —— 输入框一闪就没，输入法根本来不及弹出。
     * 只有「拿到过焦点之后又失去」才算用户真的点走了。
     */
    var hadFocus by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // v1.21.0：滑条跨过一档时给一次轻触觉。
    //
    // ## 为什么只在"跨档"时震，而不是每次 onValueChange
    //
    // 拖动一次会连续触发几十上百次 `onValueChange`。每次都震 =
    // 手指一路麻，且完全无法从中判断"我到底移动了几档"。
    // 只在**档位编号变化**时震，震动次数就等于用户实际拖过的档数，
    // 触觉本身成了刻度的信息载体。
    //
    // ## steps = 0（连续滑条）怎么办
    //
    // 那种滑条没有离散刻度，逐帧震同样会麻。这里按"值跨越 5% 量程"算一档，
    // 保证连续滑条也有可感知但不密集的节拍。
    val haptic = org.eu.dinghongyu.autolyrics.ui.rememberUiHaptics()
    var lastNotch by remember { mutableStateOf(Int.MIN_VALUE) }

    // 纯函数：只读入参与稳定参数，不捕获任何 State，所以在组合体内声明是安全的
    //（写成局部 fun 而非 composable lambda，不参与重组作用域）。
    val rangeSpan = valueRange.endInclusive - valueRange.start
    val notchCount = if (steps > 0) steps + 1 else 20
    val notchOf: (Float) -> Int = { v ->
        if (rangeSpan <= 0f) 0
        else (((v - valueRange.start) / rangeSpan) * notchCount).toInt()
    }

    // 把输入框里的文本提交成数值。非法输入直接放弃（保持原值），
    // 不弹错误提示——滑条旁边输入一个数字，输错时「没有反应」
    // 比弹一个对话框更少打扰。
    fun commit() {
        val v = draft.trim().toFloatOrNull()
        if (v != null) {
            val r = editableRange ?: valueRange
            onValueChange(v.coerceIn(r.start, r.endInclusive))
        }
        editing = false
        keyboard?.hide()
    }

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (editableValue != null && editing) {
                // 输入框：宽度收窄，不把标题挤走
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it.filter { c -> c.isDigit() || c == '.' } },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.End,
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    keyboardActions = KeyboardActions(onDone = { commit() }),
                    modifier = Modifier
                        .width(72.dp)
                        .focusRequester(focusRequester)
                        .onFocusChanged {
                            if (it.isFocused) {
                                hadFocus = true
                            } else if (hadFocus && editing) {
                                commit()
                            }
                        }
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerHighest,
                            RoundedCornerShape(6.dp),
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Text(
                    text = valueUnit,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
                // 键盘收起后「完成」不一定触发 onDone（部分输入法不发），
                // 所以点输入框外的任意处也要提交：这里用一个确定按钮兜底。
                Text(
                    text = tr("确定", "OK", "確定"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clickable { commit() }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            } else {
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    // 可编辑时给出点击反馈：下划线暗示「这里能改」
                    textDecoration = if (editableValue != null) TextDecoration.Underline else null,
                    modifier = if (editableValue != null) {
                        Modifier
                            .clickable {
                                draft = editableValue.toInt().toString()
                                hadFocus = false
                                editing = true
                                // 不在这里 requestFocus：此刻 BasicTextField 还没进 composition，
                                // 焦点请求会丢。交给下面的 LaunchedEffect(editing)。
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    } else {
                        Modifier
                    },
                )
            }
        }
        // 进入编辑态后请求焦点（放在 composition 之后，否则会报
        // "FocusRequester is not initialized"）
        LaunchedEffect(editing) {
            if (editing) {
                // 等一帧，确保 BasicTextField 已进 composition 并附加了 focusRequester
                kotlinx.coroutines.yield()
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }
        subtitle?.let {
            Spacer(Modifier.height(2.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
        }
        Spacer(Modifier.height(2.dp))
        androidx.compose.material3.Slider(
            value = value,
            onValueChange = { v ->
                // v1.21.0：跨档才震（详见上面 notchOf 的说明）。
                val n = notchOf(v)
                if (n != lastNotch) {
                    lastNotch = n
                    haptic()
                }
                onValueChange(v)
            },
            valueRange = valueRange,
            steps = steps,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant,
            ),
        )
    }
}

/**
 * 一组互斥选项（替代 AssistChip 行）。
 *
 * AssistChip 是 M3 默认那套带描边+圆角胶囊的样式，在深色底上会碎成一地小圆角；
 * 这里改成整行可点、选中行左侧一条 3dp 竖线的高亮，信息更集中。
 */
@Composable
fun OptionGroup(
    options: List<Pair<String, String>>, // label to value
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // v1.21.0：选中某项给一次轻触觉。只在该项**状态真的改变**时触发 ——
    // 重复点已选中的项不再震，否则"点了个没变化的东西还震"会显得莫名其妙。
    val haptic = org.eu.dinghongyu.autolyrics.ui.rememberUiHaptics()
    Column(modifier.fillMaxWidth()) {
        options.forEach { (label, value) ->
            val active = value == selected
            val pressSource = remember { MutableInteractionSource() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .pressScale(pressSource)
                    .clickable(
                        interactionSource = pressSource,
                        indication = null,
                    ) {
                        if (!active) haptic()
                        onSelect(value)
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(if (active) 18.dp else 0.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent),
                )
                Spacer(Modifier.width(if (active) 12.dp else 15.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    color = if (active) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 一个只读的说明文本块，用于解释某项设置在做什么。 */
@Composable
fun HintText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        modifier = modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    )
}

/**
 * v1.19.180：**分档滑条**，每个节点下方标出该档的数值。
 *
 * ## 为什么不复用 [SliderRow]
 *
 * `SliderRow` 只在右侧显示**当前值**，看不到其它档位是什么。而字重是个
 * 抽象概念（400 到底是多粗？），用户需要看到"可选范围"才能判断往哪边调。
 * 所以这条滑条把每档的数字都标在节点下方。
 *
 * ## 实现要点
 *
 * - `steps = 档数 - 2`：M3 的 `steps` 是**中间**的档位数，
 *   首尾由 `valueRange` 端点表示。9 档 ⇒ steps = 7。
 * - 数值只画在节点上，不画刻度线：刻度线在这里没有信息量，
 *   而数字本身就是刻度。
 * - 当前档位高亮，其余淡化 —— 扫一眼就知道停在哪。
 *
 * @param steps 可选档位（升序）。滑条在这些值之间吸附。
 * @param value 当前档位值（必须 ∈ [steps]）。
 */
@Composable
fun TickSliderRow(
    label: String,
    subtitle: String? = null,
    steps: List<Int>,
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 为 false 时滑条不可拖动、节点淡化。
     *
     * 用于"当前字体不支持该调节"的场合 —— 让控件**看起来不可用**，
     * 而不是让用户拖了没反应（后者会被当成 bug）。
     */
    enabled: Boolean = true,
) {
    if (steps.size < 2) return
    // 滑条内部用下标而不是原值：档位值不必连续（将来加 850 这类也不会坏），
    // 而 Slider 需要等距分布。
    // 当前值的下标；若传入的 value 不在 steps 里（配置被手改过），
    // 就近取一档 —— 不让 UI 因为一个非法值整块消失。
    val idx = steps.indexOf(value).takeIf { it >= 0 }
        ?: steps.indices.minByOrNull { abs(steps[it] - value) } ?: 0

    Column(modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (subtitle != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
        }
        Spacer(Modifier.height(4.dp))
        Slider(
            value = idx.toFloat(),
            enabled = enabled,
            onValueChange = { v ->
                // 四舍五入到最近档位：拖动过程中会产生小数，必须吸附。
                val i = v.roundToInt().coerceIn(0, steps.size - 1)
                if (steps[i] != value) onValueChange(steps[i])
            },
            valueRange = 0f..(steps.size - 1).toFloat(),
            steps = (steps.size - 2).coerceAtLeast(0),
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.onSurface,
                activeTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
        )
        // 节点数字：与滑条同宽、等分排布，才能与滑块位置一一对应。
        Row(Modifier.fillMaxWidth()) {
            steps.forEachIndexed { i, v ->
                Text(
                    text = v.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    color = when {
                        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        i == idx -> MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 颜色快选的一枚色块：选中时外圈加粗描边；[enabled] = false 时变暗且不可点（v1.19.52）。 */
@Composable
fun ColorDot(
    argb: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val alpha = if (enabled) 1f else 0.35f
    Box(
        modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Color(argb).copy(alpha = alpha))
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (!enabled) MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                else if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            )
            .clickable(enabled = enabled, onClick = onClick),
    )
}

/** 通用色板（象牙白 / 黑 / 六种预设），歌词页与悬浮窗共用。 */
val QUICK_COLORS: List<Int> = listOf(
    0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFE8E4DC.toInt(),
    0xFFFF8A80.toInt(), 0xFFFFC46B.toInt(), 0xFF7FD1B0.toInt(), 0xFF8AB4F8.toInt(),
)

/** 一行颜色快选。 */
@Composable
fun QuickColorRow(
    current: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        QUICK_COLORS.forEach { argb ->
            ColorDot(argb = argb, selected = argb == current, onClick = { onPick(argb) })
        }
    }
}
