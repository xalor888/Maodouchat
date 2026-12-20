package com.maodouchat.messaging.v2

import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshot
import com.maodouchat.domain.messaging.MessagingV2DeviceTarget
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MessagingV2ConversationSnapshotCacheTest {

    private fun snapshot(
        ownerUserId: String = "u1",
        conversationId: String = "c1",
        memberRevision: Long = 1L,
        targets: Set<MessagingV2DeviceTarget> = setOf(MessagingV2DeviceTarget("u2", 1)),
    ) = MessagingV2ConversationSnapshot(
        conversationId = conversationId,
        ownerUserId = ownerUserId,
        isGroup = false,
        memberRevision = memberRevision,
        participantUserIds = listOf(ownerUserId, "u2"),
        targets = targets,
    )

    @Test
    fun `cache hit within TTL and miss after expiration`() {
        var now = 1_000L
        val cache = MessagingV2ConversationSnapshotCache(ttlMs = 10_000L, clock = { now })

        cache.put(snapshot())
        now = 10_999L
        assertNotNull(cache.get("u1", "c1"))

        now = 11_000L
        assertNull(cache.get("u1", "c1"))
        assertEquals(0, cache.size())
    }

    @Test
    fun `cache isolates entries by owner and conversation`() {
        val cache = MessagingV2ConversationSnapshotCache()
        cache.put(snapshot(ownerUserId = "u1", conversationId = "c1", memberRevision = 1L))
        cache.put(snapshot(ownerUserId = "u2", conversationId = "c1", memberRevision = 2L))
        cache.put(snapshot(ownerUserId = "u1", conversationId = "c2", memberRevision = 3L))

        assertEquals(1L, cache.get("u1", "c1")?.memberRevision)
        assertEquals(2L, cache.get("u2", "c1")?.memberRevision)
        assertEquals(3L, cache.get("u1", "c2")?.memberRevision)

        cache.invalidate("u1", "c1")
        assertNull(cache.get("u1", "c1"))
        assertNotNull(cache.get("u2", "c1"))
        assertNotNull(cache.get("u1", "c2"))

        cache.invalidateConversation("c1")
        assertNull(cache.get("u2", "c1"))
        assertNotNull(cache.get("u1", "c2"))

        cache.clear()
        assertEquals(0, cache.size())
    }

    @Test
    fun `LRU evicts least recently used entry beyond maxEntries`() {
        val cache = MessagingV2ConversationSnapshotCache(maxEntries = 2)
        cache.put(snapshot(conversationId = "c1"))
        cache.put(snapshot(conversationId = "c2"))
        // Touch c1 so c2 becomes eldest.
        assertNotNull(cache.get("u1", "c1"))
        cache.put(snapshot(conversationId = "c3"))

        assertNotNull(cache.get("u1", "c1"))
        assertNull(cache.get("u1", "c2"))
        assertNotNull(cache.get("u1", "c3"))
    }

    @Test
    fun `blank owner or conversationId is never cached`() {
        val cache = MessagingV2ConversationSnapshotCache()
        cache.put(snapshot(ownerUserId = "", conversationId = "c1"))
        cache.put(snapshot(ownerUserId = "u1", conversationId = ""))

        assertEquals(0, cache.size())
        assertNull(cache.get("", "c1"))
        assertNull(cache.get("u1", ""))
    }

    @Test
    fun `provider caches valid snapshots and does not cache mismatched ones`() = runTest {
        var fetchCount = 0
        val provider = CachingMessagingV2ConversationSnapshotProvider(
            delegate = { _, conversationId ->
                fetchCount++
                when (fetchCount) {
                    1 -> snapshot(ownerUserId = "other", conversationId = conversationId)
                    2 -> snapshot(ownerUserId = "u1", conversationId = "wrong")
                    else -> snapshot(ownerUserId = "u1", conversationId = conversationId)
                }
            },
            ownerUserId = { "u1" },
        )

        val ownerMismatch = provider.getWithOrigin("t", "u1", "c1")
        assertFalse(ownerMismatch.fromCache)
        assertEquals(0, provider.cache.size())

        val convMismatch = provider.getWithOrigin("t", "u1", "c1")
        assertFalse(convMismatch.fromCache)
        assertEquals(0, provider.cache.size())

        val fresh = provider.getWithOrigin("t", "u1", "c1")
        assertFalse(fresh.fromCache)
        assertEquals(1, provider.cache.size())

        val cached = provider.getWithOrigin("t", "u1", "c1")
        assertTrue(cached.fromCache)
        assertEquals(3, fetchCount)

        val refreshed = provider.getWithOrigin("t", "u1", "c1", forceRefresh = true)
        assertFalse(refreshed.fromCache)
        assertEquals(4, fetchCount)
    }
}
