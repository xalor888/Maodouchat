package com.maodouchat.messaging.v2

import com.maodouchat.core.network.SyncApi
import com.maodouchat.core.realtime.SyncAckResponse
import com.maodouchat.core.realtime.SyncCoordinator
import com.maodouchat.core.realtime.SyncCursorStore
import com.maodouchat.core.realtime.SyncEvent
import com.maodouchat.core.realtime.SyncEventKind
import com.maodouchat.core.realtime.SyncPage
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MessagingV2UserEventSyncHostTest {

    private class InMemoryCursorStore : SyncCursorStore {
        private var cursor = 0L
        override fun read(): Long = cursor
        override fun write(pts: Long) {
            if (pts > cursor) cursor = pts
        }
    }

    @Test
    fun `syncOnce returns wake flag per run and clears it after failure or subsequent empty page`() = runTest {
        var nextResult: Result<SyncPage> = Result.success(
            SyncPage(
                events = listOf(
                    SyncEvent(pts = 1L, kind = SyncEventKind.MESSAGE, conversationId = "c1", createdAt = 1L),
                    SyncEvent(pts = 2L, kind = SyncEventKind.CHANNEL_COMMENT, conversationId = "ch1", createdAt = 2L),
                    SyncEvent(
                        pts = 3L,
                        kind = SyncEventKind.CHANNEL_PUBLISHER_SETTINGS,
                        conversationId = "ch2",
                        payloadRef = "9",
                        createdAt = 3L,
                    ),
                ),
                nextPts = 3L,
                hasMore = false,
            ),
        )
        val api = object : SyncApi {
            override suspend fun fetchSync(token: String, since: Long, limit: Int, conversationId: String?) = nextResult
            override suspend fun ackSync(token: String, pts: Long) = Result.success(SyncAckResponse(pts))
        }
        val invalidations = mutableListOf<Pair<String, String>>()
        val comments = mutableListOf<String>()
        val publisherSettings = mutableListOf<Triple<String, String, Long?>>()
        val createdCoordinators = mutableListOf<Pair<String, SyncCoordinator>>()
        val host = MessagingV2UserEventSyncHost(
            coordinatorFactory = { owner, listener ->
                SyncCoordinator(api, InMemoryCursorStore(), listener).also {
                    createdCoordinators += owner to it
                }
            },
            onInvalidateConversationSnapshot = { owner, convId -> invalidations += owner to convId },
            onChannelComment = { comments += it },
            onChannelPublisherSettings = { owner, channelId, version ->
                publisherSettings += Triple(owner, channelId, version)
            },
            logDebug = {},
            logWarn = { _, _ -> },
        )

        assertTrue(host.syncOnce("u1", "t1"))
        assertEquals(listOf("u1" to "ch1"), invalidations)
        assertEquals(listOf("ch1"), comments)
        assertEquals(listOf(Triple<String, String, Long?>("u1", "ch2", 9L)), publisherSettings)

        nextResult = Result.success(SyncPage(events = emptyList(), nextPts = 3L, hasMore = false))
        assertFalse(host.syncOnce("u1", "t1"))

        nextResult = Result.failure(IOException("transient"))
        assertFailsWith<IOException> { host.syncOnce("u1", "t1") }

        nextResult = Result.success(SyncPage(events = emptyList(), nextPts = 3L, hasMore = false))
        assertFalse(host.syncOnce("u1", "t1"))
        assertEquals(1, createdCoordinators.size)
    }

    @Test
    fun `switching owners or resetting isolates coordinators and pts hints`() = runTest {
        val api = object : SyncApi {
            override suspend fun fetchSync(token: String, since: Long, limit: Int, conversationId: String?) =
                Result.success(SyncPage(emptyList(), since, false))
            override suspend fun ackSync(token: String, pts: Long) = Result.success(SyncAckResponse(pts))
        }
        val created = mutableListOf<Pair<String, SyncCoordinator>>()
        val host = MessagingV2UserEventSyncHost(
            coordinatorFactory = { owner, listener ->
                SyncCoordinator(api, InMemoryCursorStore(), listener).also {
                    created += owner to it
                }
            },
            onInvalidateConversationSnapshot = { _, _ -> },
            onChannelComment = {},
            onChannelPublisherSettings = { _, _, _ -> },
            logDebug = {},
            logWarn = { _, _ -> },
        )

        host.recordServerPtsHint(" ", 10L)
        assertTrue(created.isEmpty())

        host.recordServerPtsHint("u1", 10L)
        host.recordServerPtsHint("u2", 3L)
        assertEquals(listOf("u1", "u2"), created.map { it.first })
        assertEquals(10L, created[0].second.latestKnownServerPts())
        assertEquals(3L, created[1].second.latestKnownServerPts())

        host.reset()
        host.recordServerPtsHint("u2", 1L)
        assertEquals(3, created.size)
        assertEquals(1L, created[2].second.latestKnownServerPts())
    }
}
