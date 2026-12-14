package com.maodouchat.ui.component

import com.maodouchat.util.ChatListLeftSwipeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 左滑动作条几何守卫：默认三动作条不变；TG 单动作模式只露 1 块（76dp），
 * 且开合阈值不得超过该块宽度，否则永远打不开。
 */
class SwipeableChatItemLeftSwipePolicyTest {

    @Test
    fun `default mode keeps three action blocks`() {
        assertEquals(600f, SwipeableChatItemLeftSwipePolicy.revealWidthPx(200f, ChatListLeftSwipeAction.DEFAULT), 0.01f)
    }

    @Test
    fun `single action mode reveals exactly one block`() {
        ChatListLeftSwipeAction.telegramOptions.forEach { action ->
            assertEquals(
                "单动作模式应为 1 块：$action",
                200f,
                SwipeableChatItemLeftSwipePolicy.revealWidthPx(200f, action),
                0.01f,
            )
        }
    }

    @Test
    fun `default mode threshold stays 45 percent of row width`() {
        assertEquals(
            450f,
            SwipeableChatItemLeftSwipePolicy.settleThresholdPx(
                rowWidthPx = 1000f,
                actionWidthPx = 200f,
                action = ChatListLeftSwipeAction.DEFAULT,
            ),
            0.01f,
        )
    }

    @Test
    fun `single action threshold is capped at half of the revealed block`() {
        // 行宽 45% = 450px 大于动作块，必须被压到 100px，否则露出宽度（200px）永远达不到开合阈值。
        val threshold = SwipeableChatItemLeftSwipePolicy.settleThresholdPx(
            rowWidthPx = 1000f,
            actionWidthPx = 200f,
            action = ChatListLeftSwipeAction.ARCHIVE,
        )
        assertEquals(100f, threshold, 0.01f)
        assertTrue(threshold < SwipeableChatItemLeftSwipePolicy.revealWidthPx(200f, ChatListLeftSwipeAction.ARCHIVE))
    }

    @Test
    fun `single action threshold never exceeds row based threshold on narrow rows`() {
        val threshold = SwipeableChatItemLeftSwipePolicy.settleThresholdPx(
            rowWidthPx = 120f,
            actionWidthPx = 200f,
            action = ChatListLeftSwipeAction.PIN,
        )
        assertEquals(54f, threshold, 0.01f)
    }

    @Test
    fun `only the default action opts out of single block mode`() {
        assertFalse(ChatListLeftSwipeAction.DEFAULT.isSingleAction)
        ChatListLeftSwipeAction.telegramOptions.forEach { assertTrue(it.isSingleAction) }
    }
}
