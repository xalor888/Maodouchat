package com.maodouchat.ui.component

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.ui.theme.BUBBLE_SHAPE_DEFAULT
import com.maodouchat.ui.theme.BUBBLE_SHAPE_ROUND
import com.maodouchat.ui.theme.BUBBLE_SHAPE_TG
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 表 1 B 节可量化几何的回归锚点：Telegram 口径是
 * `min(父宽, 屏高) − 80dp`、默认圆角 15dp、贴近角 3dp、输入栏 44dp 按钮 / 26dp 图标。
 */
class BubbleGeometryParityTest {

    private fun CornerSize.pxAtDensity1(): Float =
        toPx(Size(100f, 100f), Density(1f))

    @Test
    fun `bubble max width follows min of parent and screen height minus 80dp`() {
        assertEquals(280.dp, bubbleMaxWidthFor(parentWidth = 360.dp, screenHeight = 800.dp))
        assertEquals(331.dp, bubbleMaxWidthFor(parentWidth = 411.dp, screenHeight = 891.dp))
        assertEquals(350.dp, bubbleMaxWidthFor(parentWidth = 430.dp, screenHeight = 932.dp))
        // 横屏取高度，气泡收窄但仍可用。
        assertEquals(331.dp, bubbleMaxWidthFor(parentWidth = 891.dp, screenHeight = 411.dp))
        assertEquals(280.dp, bubbleMaxWidthFor(parentWidth = 800.dp, screenHeight = 360.dp))
        assertEquals(280.dp, bubbleMaxWidthFor(parentWidth = 640.dp, screenHeight = 360.dp))
        // 平板整窗与双栏右栏：父宽更窄时必须跟着父宽走。
        assertEquals(720.dp, bubbleMaxWidthFor(parentWidth = 1280.dp, screenHeight = 800.dp))
        assertEquals(420.dp, bubbleMaxWidthFor(parentWidth = 500.dp, screenHeight = 800.dp))
        assertEquals(200.dp, bubbleMaxWidthFor(parentWidth = 280.dp, screenHeight = 600.dp))
    }

    @Test
    fun `landscape and tablet bubbles never collapse below 200dp`() {
        val viewports = listOf(
            360.dp to 800.dp,
            411.dp to 891.dp,
            430.dp to 932.dp,
            891.dp to 411.dp,
            800.dp to 360.dp,
            640.dp to 360.dp,
            1280.dp to 800.dp,
            500.dp to 800.dp,
        )
        viewports.forEach { (width, height) ->
            val maxWidth = bubbleMaxWidthFor(parentWidth = width, screenHeight = height)
            assertTrue("${width.value}x${height.value} 下气泡上限 $maxWidth 小于 200dp", maxWidth >= 200.dp)
        }
    }

    @Test
    fun `default bubble radius is 15dp and theme overrides stay`() {
        val defaultSent = BUBBLE_SHAPE_DEFAULT.sent as RoundedCornerShape
        val defaultReceived = BUBBLE_SHAPE_DEFAULT.received as RoundedCornerShape
        assertEquals(15f, defaultSent.topStart.pxAtDensity1(), 0f)
        assertEquals(15f, defaultSent.bottomEnd.pxAtDensity1(), 0f)
        assertEquals(15f, defaultReceived.topStart.pxAtDensity1(), 0f)
        assertEquals(15f, defaultReceived.bottomEnd.pxAtDensity1(), 0f)

        val tg = BUBBLE_SHAPE_TG.sent as RoundedCornerShape
        val round = BUBBLE_SHAPE_ROUND.sent as RoundedCornerShape
        assertEquals(14f, tg.topStart.pxAtDensity1(), 0f)
        assertEquals(22f, round.topStart.pxAtDensity1(), 0f)
    }

    @Test
    fun `near corner is 3dp for text and media bubbles on the grouped side`() {
        val base = RoundedCornerShape(15.dp)

        val own = bubbleShapeFor(base, isOwnMessage = true, isGroupEdge = true) as RoundedCornerShape
        assertEquals(3f, own.bottomEnd.pxAtDensity1(), 0f)
        assertEquals(15f, own.topEnd.pxAtDensity1(), 0f)

        val ownGroupTop = bubbleShapeFor(base, isOwnMessage = true, isGroupEdge = false) as RoundedCornerShape
        assertEquals(3f, ownGroupTop.topEnd.pxAtDensity1(), 0f)
        assertEquals(15f, ownGroupTop.bottomEnd.pxAtDensity1(), 0f)

        val received = bubbleShapeFor(base, isOwnMessage = false, isGroupEdge = true) as RoundedCornerShape
        assertEquals(3f, received.bottomStart.pxAtDensity1(), 0f)
        assertEquals(15f, received.topStart.pxAtDensity1(), 0f)

        val receivedGroupTop = bubbleShapeFor(base, isOwnMessage = false, isGroupEdge = false) as RoundedCornerShape
        assertEquals(3f, receivedGroupTop.topStart.pxAtDensity1(), 0f)
        assertEquals(15f, receivedGroupTop.bottomStart.pxAtDensity1(), 0f)
    }

    @Test
    fun `composer button and icon keep telegram sizes without overflowing the bar`() {
        assertEquals(44.dp, MaodouDesign.Size.composerButton)
        assertEquals(26.dp, MaodouDesign.Size.composerIcon)

        // 单行 = max(44dp 按钮, 42dp 输入胶囊) + 上下各 6dp 行内边距 = 56dp。
        val mainRowHeight = maxOf(MaodouDesign.Size.composerButton, MaodouDesign.Size.capsuleHeight) +
            MaodouDesign.Spacing.tight + MaodouDesign.Spacing.tight
        assertEquals(56.dp, mainRowHeight)
        assertTrue("单行输入栏 $mainRowHeight 超出 64dp 底部栏预算", mainRowHeight <= MaodouDesign.Size.bottomBarHeight)
    }

    @Test
    fun `inline bubble timestamp is 12sp`() {
        assertEquals(12.sp, bubbleInlineTimeFontSize)
    }

    @Test
    fun `bubble text inset follows telegram radius and group position`() {
        // TG ChatMessageCell.java:13856-13860：本人 11、对方组中 11、对方组尾 17；
        // :12313-12324 按圆角再 +2（>=15）/ +1（>=11）。
        assertEquals(13.dp, bubbleTextHorizontalPadding(isOwnMessage = true, isGroupEdge = true, bubbleRadius = 15.dp))
        assertEquals(13.dp, bubbleTextHorizontalPadding(isOwnMessage = true, isGroupEdge = false, bubbleRadius = 15.dp))
        assertEquals(13.dp, bubbleTextHorizontalPadding(isOwnMessage = false, isGroupEdge = false, bubbleRadius = 15.dp))
        assertEquals(19.dp, bubbleTextHorizontalPadding(isOwnMessage = false, isGroupEdge = true, bubbleRadius = 15.dp))

        // TG 主题档：绘制圆角 14 → 只加 1dp
        assertEquals(12.dp, bubbleTextHorizontalPadding(isOwnMessage = true, isGroupEdge = true, bubbleRadius = 14.dp))
        assertEquals(18.dp, bubbleTextHorizontalPadding(isOwnMessage = false, isGroupEdge = true, bubbleRadius = 14.dp))

        // 低于 11 的圆角不加内边距
        assertEquals(11.dp, bubbleTextHorizontalPadding(isOwnMessage = true, isGroupEdge = true, bubbleRadius = 10.dp))

        // 三档主题的派生输入
        assertEquals(15.dp, BUBBLE_SHAPE_DEFAULT.radius)
        assertEquals(14.dp, BUBBLE_SHAPE_TG.radius)
        assertEquals(22.dp, BUBBLE_SHAPE_ROUND.radius)
    }
}
