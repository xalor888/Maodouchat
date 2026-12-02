package com.maodouchat.domain.conversation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MessageNotificationAvatarPolicyTest {

    @Test
    fun `direct message uses the sender avatar`() {
        assertEquals(
            "https://cdn.example/alice.png",
            MessageNotificationAvatarPolicy.resolve(
                isGroup = false,
                groupAvatar = null,
                senderAvatar = "https://cdn.example/alice.png",
                hideDetails = false,
            ),
        )
    }

    @Test
    fun `group message uses the group avatar rather than the sender avatar`() {
        assertEquals(
            "https://cdn.example/group.png",
            MessageNotificationAvatarPolicy.resolve(
                isGroup = true,
                groupAvatar = "https://cdn.example/group.png",
                senderAvatar = "https://cdn.example/alice.png",
                hideDetails = false,
            ),
        )
    }

    @Test
    fun `hidden details never expose an avatar`() {
        assertNull(
            MessageNotificationAvatarPolicy.resolve(
                isGroup = false,
                groupAvatar = null,
                senderAvatar = "https://cdn.example/alice.png",
                hideDetails = true,
            ),
        )
    }

    @Test
    fun `blank avatar is treated as absent`() {
        assertNull(
            MessageNotificationAvatarPolicy.resolve(
                isGroup = true,
                groupAvatar = "   ",
                senderAvatar = "https://cdn.example/alice.png",
                hideDetails = false,
            ),
        )
    }
}
