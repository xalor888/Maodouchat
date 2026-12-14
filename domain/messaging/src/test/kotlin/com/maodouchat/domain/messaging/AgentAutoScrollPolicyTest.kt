package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 流式回复的自动滚动。
 *
 * 现场：`LaunchedEffect(messages.size, streamingText) { animateScrollToItem(total - 1) }`
 * 每来一个 token 就强制拉到底。用户往上翻看之前的回答，会一直被拽回来——
 * 长回复下根本无法阅读。
 */
class AgentAutoScrollPolicyTest {

    @Test
    fun `following continues while the user stays at the bottom`() {
        assertTrue(
            AgentAutoScrollPolicy.shouldFollow(
                lastVisibleIndex = 9,
                totalItems = 10,
                userScrollPaused = false
            )
        )
    }

    @Test
    fun `scrolling up pauses following`() {
        assertFalse(
            AgentAutoScrollPolicy.shouldFollow(
                lastVisibleIndex = 3,
                totalItems = 10,
                userScrollPaused = false
            )
        )
    }

    @Test
    fun `an explicit user pause wins even when parked at the bottom`() {
        assertFalse(
            AgentAutoScrollPolicy.shouldFollow(
                lastVisibleIndex = 9,
                totalItems = 10,
                userScrollPaused = true
            )
        )
    }

    @Test
    fun `returning to the bottom resumes following`() {
        assertTrue(
            AgentAutoScrollPolicy.shouldFollow(
                lastVisibleIndex = 24,
                totalItems = 25,
                userScrollPaused = false
            )
        )
    }

    @Test
    fun `an empty or short list never needs scrolling`() {
        assertFalse(AgentAutoScrollPolicy.shouldFollow(0, 0, false))
        assertTrue(AgentAutoScrollPolicy.shouldFollow(0, 1, false))
    }

    @Test
    fun `a one item gap counts as still at the bottom`() {
        assertTrue(AgentAutoScrollPolicy.shouldFollow(lastVisibleIndex = 8, totalItems = 10, userScrollPaused = false))
    }

    @Test
    fun `two or more items above the end pauses following`() {
        assertFalse(AgentAutoScrollPolicy.shouldFollow(lastVisibleIndex = 7, totalItems = 10, userScrollPaused = false))
    }
}
