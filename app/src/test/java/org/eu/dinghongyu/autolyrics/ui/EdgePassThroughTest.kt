/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 交互锁「边缘穿透」判定的纯逻辑测试（v1.21.3）。
 *
 * ## 这段逻辑为什么必须单独测
 *
 * 屏蔽层挡的是 v1.19.84 那个真实串页 bug：转场期间新旧两页同时在组合树里，
 * 用户点右下角圆钮会点到**旧页那一行**。
 *
 * 现在为了「可打断」放行了「从屏幕边缘起始的滑动」。**放行错误 = 串页复活**，
 * 所以"什么算边缘手势"这个判定不能靠肉眼验，必须用测试钉住。
 *
 * ## 为什么不再是「镜像实现」
 *
 * 第一版把判定公式抄在测试里，那是**测测试自己** —— 生产代码改了、
 * 测试忘了改，测试照样绿。现在判定抽成了
 * [ShellEdgePass.isEdgeStart]（生产代码），测试直接调它。
 */
class EdgePassThroughTest {

    /**
     * 直接调用**生产代码**的判据（不是抄一份公式）。
     *
     * 第一版在测试里重写了判定表达式，那是「测测试自己」——
     * 生产代码改了、测试忘了改，测试照样绿。
     */
    private fun isEdgeStart(
        x: Float,
        screenWidth: Float,
    ): Boolean = ShellEdgePass.isEdgeStart(x, screenWidth)

    private val screenWidth = 1080f

    // ---------- 应该放行 ----------

    @Test
    fun leftEdgeStart_passesThrough() {
        assertTrue("左边缘 0px 应放行", isEdgeStart(0f, screenWidth))
        assertTrue("左边缘 40px 应放行", isEdgeStart(40f, screenWidth))
        assertTrue("左边缘刚好处在带宽边界应放行", isEdgeStart(ShellEdgePass.EDGE_WIDTH_PX, screenWidth))
    }

    @Test
    fun rightEdgeStart_passesThrough() {
        assertTrue("右边缘最外侧应放行", isEdgeStart(screenWidth, screenWidth))
        assertTrue("右边缘内侧应放行", isEdgeStart(screenWidth - 40f, screenWidth))
        assertTrue(
            "右边缘带宽边界应放行",
            isEdgeStart(screenWidth - ShellEdgePass.EDGE_WIDTH_PX, screenWidth),
        )
    }

    // ---------- 必须拦截（否则串页复活） ----------

    /**
     * ⭐ 屏幕中央的按下**绝不能**放行。
     *
     * 右下角两个圆钮（歌词源 / 设置）就在这个区域附近。
     * 若这里放行，转场中途点它们会打到旧页那一行 —— 串页 bug 原样回来。
     */
    @Test
    fun centerPress_isBlocked() {
        assertFalse("正中央必须拦截", isEdgeStart(screenWidth / 2f, screenWidth))
        assertFalse("偏左但不属边缘必须拦截", isEdgeStart(200f, screenWidth))
        assertFalse("偏右但不属边缘必须拦截", isEdgeStart(screenWidth - 200f, screenWidth))
    }

    /** 刚越过带宽 1px 就应转为拦截，边界不能松。 */
    @Test
    fun justOutsideEdge_isBlocked() {
        assertFalse("左边缘外 1px 必须拦截", isEdgeStart(ShellEdgePass.EDGE_WIDTH_PX + 1f, screenWidth))
        assertFalse(
            "右边缘外 1px 必须拦截",
            isEdgeStart(screenWidth - ShellEdgePass.EDGE_WIDTH_PX - 1f, screenWidth),
        )
    }

    /**
     * ⭐ 右下角圆钮的实际位置必须落在**拦截区**。
     *
     * 这是把「串页 bug」直接转成一条断言的写法：圆钮在右下角，
     * 距右边缘约 16dp(48px) 起、距底边也有距离。
     * 若将来有人把 `EDGE_WIDTH_PX` 调大到 100+，这条会红。
     */
    @Test
    fun cornerButtonsAreInBlockedZone() {
        // 右下角按钮中心大致在 "距右边缘 60px" 处（44dp 圆钮 + 16dp padding）
        val buttonCenterX = screenWidth - 60f
        assertFalse(
            "右下角圆钮必须位于拦截区（否则转场中点击会串页）",
            isEdgeStart(buttonCenterX, screenWidth),
        )
        // 顺带钉住常量本身：一旦有人把它调到 60 以上，这条会先红
        assertTrue(
            "边缘带宽不应大到吃掉右下角按钮区（当前 ${ShellEdgePass.EDGE_WIDTH_PX}px）",
            ShellEdgePass.EDGE_WIDTH_PX < 60f,
        )
    }

    // ---------- 不同屏幕宽度 ----------

    @Test
    fun worksOnDifferentWidths() {
        val narrow = 720f
        assertTrue("窄屏左边缘", isEdgeStart(0f, narrow))
        assertTrue("窄屏右边缘", isEdgeStart(narrow, narrow))
        assertFalse("窄屏中央", isEdgeStart(narrow / 2f, narrow))

        val wide = 1440f
        assertTrue("宽屏左边缘", isEdgeStart(0f, wide))
        assertTrue("宽屏右边缘", isEdgeStart(wide, wide))
        assertFalse("宽屏中央", isEdgeStart(wide / 2f, wide))
    }
}