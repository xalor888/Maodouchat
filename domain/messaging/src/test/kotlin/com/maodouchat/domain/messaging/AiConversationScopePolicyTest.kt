package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AiConversationScopePolicyTest {

    @Test
    fun `secret chats never enter derived AI features`() {
        assertEquals(
            AiConversationScopePolicy.BlockReason.SECRET_CHAT,
            AiConversationScopePolicy.blockReason(isSecret = true, isLocked = false, unlocked = true),
        )
    }

    @Test
    fun `pin-locked chats are blocked until unlocked`() {
        assertEquals(
            AiConversationScopePolicy.BlockReason.PIN_LOCKED,
            AiConversationScopePolicy.blockReason(isSecret = false, isLocked = true, unlocked = false),
        )
        assertNull(AiConversationScopePolicy.blockReason(isSecret = false, isLocked = true, unlocked = true))
    }

    @Test
    fun `ordinary chats are allowed`() {
        assertNull(AiConversationScopePolicy.blockReason(isSecret = false, isLocked = false, unlocked = false))
    }
}
