package com.maodouchat.ui.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeableChatItemReleasePolicyTest {
    @Test
    fun `velocity at 3500 escapes`() {
        assertTrue(SwipeableChatItemReleasePolicy.escapes(velocity = 3500f))
        assertTrue(SwipeableChatItemReleasePolicy.escapes(velocity = -3500f))
    }

    @Test
    fun `velocity below 3500 does not escape`() {
        assertFalse(SwipeableChatItemReleasePolicy.escapes(velocity = 3499f))
        assertFalse(SwipeableChatItemReleasePolicy.escapes(velocity = -3499f))
    }
}
