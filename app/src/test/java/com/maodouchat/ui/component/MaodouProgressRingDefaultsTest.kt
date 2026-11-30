package com.maodouchat.ui.component

import com.maodouchat.ui.component.mochi.MaodouProgressRingDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 钉死 [MaodouProgressRingDefaults.FullSweepDegrees] 的单位是**角度**，不是比例。
 *
 * 背景：封装层默认值曾写成 `0.72f`（「72% 的圈」），而 Mochi 内部把这个值直接喂给
 * `drawArc(startAngle, sweepAngle, ...)`——单位是度。0.72 度在 24–32dp 的圈上就是一个点，
 * 设置页「举报记录」「被屏蔽用户」两个加载圈因此看起来像没画。这类 bug 截图和语义树都抓不到
 * （节点在、进度信息也在，只是弧短得看不见），所以用常量 + 断言把它钉在编译期附近。
 */
class MaodouProgressRingDefaultsTest {

    @Test
    fun defaultSweepIsFullCircleInDegrees() {
        assertEquals(
            "默认 sweep 必须是整圈 360 度（Mochi 按角度解释这个值）",
            360f,
            MaodouProgressRingDefaults.FullSweepDegrees,
            0.001f,
        )
    }

    @Test
    fun defaultSweepIsNotAProportion() {
        assertTrue(
            "默认 sweep 落在 0..1 区间说明又被写成比例了——Mochi 会按 0.x 度绘制，圈会缩成一个点",
            MaodouProgressRingDefaults.FullSweepDegrees > 1f,
        )
    }
}
