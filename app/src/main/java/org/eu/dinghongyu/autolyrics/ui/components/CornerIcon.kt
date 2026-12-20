/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/**
 * 首页四角的圆形玻璃片图标按钮（v1.19.70 从 HomeScreen 抽出）。
 *
 * ## 为什么抽这个
 *
 * 它不是"为了减少行数"——只有 37 行。抽它的理由是**验证拆分流程本身**：
 * 这是全文件里耦合最低的组件（**零**全局单例引用、全部靠参数），
 * 用它验证「抽出去不改行为、不改视觉」这条路走得通。
 *
 * 结论（见 `docs/HOMESCREEN_SPLIT_ASSESSMENT.md`）：
 * 流程本身没问题，但**收益极小**——37 行搬走对可维护性几乎无影响，
 * 却引入一个只有单一调用者的文件。所以本轮**只抽这一个**作为流程验证，
 * 其余组件不抽。
 *
 * ## 参数说明
 *
 * - [icon] 图标资源 id（`R.drawable.*`）
 * - [description] 无障碍描述，必须翻译
 * - [tint] 图标着色（跟随主题前景色）
 * - [glassColor] 玻璃片底色（跟随歌词页主题，半透明）
 */
@Composable
internal fun CornerIcon(
    icon: Int,
    description: String,
    tint: Color,
    /** v1.19.32：玻璃片底色，跟随歌词页主题。 */
    glassColor: Color,
    onClick: () -> Unit,
    /**
     * 测试用标记（v1.19.84）。
     *
     * 转场交互锁的回归测试必须精确定位这两个按钮 ——
     * 用 `description` 文本定位在切换语言时会失效，用坐标则随布局漂移。
     */
    testTag: String? = null,
) {
    Box(
        modifier = Modifier
            // ⭐ v1.19.197：**视觉 44dp，热区 48dp**。
            //
            // 44dp 是设计上想要的圆片直径（48 在歌词页右上角会显得笨重，
            // 挤占封面和标题的呼吸空间）。但点击区只有 44dp 就低于
            // Material 的无障碍下限 48dp —— 而项目里**没有任何地方**声明
            // `minimumInteractiveComponentSize`（已 grep 全仓库确认），
            // 所以这 4dp 的缺口是真实的。
            //
            // 顺序很重要：`minimumInteractiveComponentSize` 必须在外层，
            // `size(44.dp)` 在内层。反过来的话外框只有 44dp，
            // 最小尺寸约束无处生效（它只会把内层撑大，而内层是固定 size）。
            //
            // 加在外层**不改变任何视觉**：它只在测量时把可点击范围补到 48dp，
            // 绘制尺寸仍是 44dp，所以右上角的布局与之前完全一致。
            .minimumInteractiveComponentSize()
            .size(44.dp)
            .clip(CircleShape)
            // 半透明底：任何背景下都能撑住图标，同时不切断背景
            .background(glassColor)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            tint = tint.copy(alpha = 0.82f),
            modifier = Modifier.size(19.dp),
        )
    }
}