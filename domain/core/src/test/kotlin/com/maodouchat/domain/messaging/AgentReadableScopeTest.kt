package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentReadableScopeTest {

    @Test
    fun `secret and locked chats are blocked until unlocked`() {
        val scope = AgentReadableScope.fromFacts(
            secretChatIds = listOf("c-secret"),
            lockedChatIds = listOf("c-locked", "c-unlocked"),
            unlockChecker = { it == "c-unlocked" },
            secretPeerIds = listOf("u-secret"),
        )

        assertTrue(scope.blocksChat("c-secret"))
        assertTrue(scope.blocksChat("c-locked"))
        assertFalse(scope.blocksChat("c-unlocked"))
        assertFalse(scope.blocksChat("c-open"))
        assertTrue(scope.blocksPeer("u-secret"))
        assertFalse(scope.blocksPeer("u-open"))
    }

    @Test
    fun `blank chat ids are never readable`() {
        assertTrue(AgentReadableScope().blocksChat(""))
        assertTrue(AgentReadableScope().blocksChat("   "))
    }

    @Test
    fun `degraded scope blocks everything`() {
        val scope = AgentReadableScope.denyAll()

        assertTrue(scope.degraded)
        assertTrue(scope.blocksChat("c-open"))
        assertTrue(scope.blocksPeer("u-open"))
        assertEquals(emptySet(), scope.blockedChatIds())
    }
}
