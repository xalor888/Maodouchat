package com.maodouchat.ui.component

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.assertFalse
import kotlin.test.assertEquals

class SwipeableChatItemReleasePolicyTest {
    @Test
    fun `escape velocity at 3500 completes the release`() {
        assertTrue(SwipeableChatItemReleasePolicy.shouldComplete(offsetRatio = 0f, velocity = 3500f))
    }

    @Test
    fun `velocity below escape threshold completes only past the displacement threshold`() {
        assertFalse(SwipeableChatItemReleasePolicy.shouldComplete(offsetRatio = 0.4499f, velocity = 3499f))
        assertTrue(SwipeableChatItemReleasePolicy.shouldComplete(offsetRatio = 0.45f, velocity = 3499f))
    }

    @Test
    fun `velocity escape completes even when displacement has not reached the threshold`() {
        assertTrue(SwipeableChatItemReleasePolicy.shouldComplete(offsetRatio = 0.4499f, velocity = 3501f))
    }

    @Test
    fun `threshold and velocity constants match the existing behavior`() {
        assertEquals(0.45f, SwipeableChatItemReleasePolicy.THRESHOLD_RATIO)
        assertEquals(3500f, SwipeableChatItemReleasePolicy.ESCAPE_VELOCITY)
    }
}
