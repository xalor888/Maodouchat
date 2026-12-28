package com.maodouchat.sync

import com.maodouchat.core.network.SyncApi
import com.maodouchat.core.realtime.SyncAckResponse
import com.maodouchat.core.realtime.SyncCoordinator
import com.maodouchat.core.realtime.SyncCursorStore
import com.maodouchat.core.realtime.SyncEvent
import com.maodouchat.core.realtime.SyncEventKind
import com.maodouchat.core.realtime.SyncPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSyncEventListenerTest {

    private class FakeCursorStore(initial: Long = 0L) : SyncCursorStore {
        var current: Long = initial
        val writes = mutableListOf<Long>()

        override fun read(): Long = current

        override fun write(pts: Long) {
            writes += pts
            if (pts > current) current = pts
        }
    }

    private fun event(
        pts: Long,
        kind: String,
        conversationId: String? = "conv_1",
        payloadRef: String? = "msg_$pts",
    ) = SyncEvent(
        pts = pts,
        kind = kind,
        conversationId = conversationId,
        payloadRef = payloadRef,
        createdAt = pts * 100L,
    )

    @Test
    fun `MESSAGE and GROUP_MESSAGE trigger inbox wake without presence or conversation callbacks`() = runTest {
        var wakeCount = 0
        val presenceEvents = mutableListOf<SyncEvent>()
        val conversationEvents = mutableListOf<SyncEvent>()
        val listener = AppSyncEventListener(
            onWakeInbox = { wakeCount++ },
            onPresenceEvent = { presenceEvents += it },
            onConversationEvent = { conversationEvents += it },
            logDebug = {},
            logWarn = { _, _ -> },
        )

        listener.onEvent(event(1L, SyncEventKind.MESSAGE))
        listener.onEvent(event(2L, SyncEventKind.GROUP_MESSAGE))

        assertEquals(2, wakeCount)
        assertTrue(presenceEvents.isEmpty())
        assertTrue(conversationEvents.isEmpty())
    }

    @Test
    fun `PRESENCE and CONVERSATION do not trigger inbox wake`() = runTest {
        var wakeCount = 0
        val presenceEvents = mutableListOf<SyncEvent>()
        val conversationEvents = mutableListOf<SyncEvent>()
        val listener = AppSyncEventListener(
            onWakeInbox = { wakeCount++ },
            onPresenceEvent = { presenceEvents += it },
            onConversationEvent = { conversationEvents += it },
            logDebug = {},
            logWarn = { _, _ -> },
        )

        val presence = event(3L, SyncEventKind.PRESENCE, conversationId = null, payloadRef = "u_9")
        val conversation = event(4L, SyncEventKind.CONVERSATION, conversationId = "grp_2", payloadRef = "rev_5")
        val unknown = event(5L, "UNKNOWN_KIND")

        listener.onEvent(presence)
        listener.onEvent(conversation)
        listener.onEvent(unknown)

        assertEquals(0, wakeCount)
        assertEquals(listOf(presence), presenceEvents)
        assertEquals(listOf(conversation), conversationEvents)
    }

    @Test
    fun `swallows recoverable exceptions and allows SyncCoordinator to ack and advance cursor`() = runTest {
        val warnings = mutableListOf<Pair<String, Throwable>>()
        val cursorStore = FakeCursorStore(initial = 10L)
        val acked = mutableListOf<Long>()
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> = Result.success(
                SyncPage(
                    events = listOf(
                        event(11L, SyncEventKind.MESSAGE),
                        event(12L, SyncEventKind.PRESENCE, conversationId = null),
                        event(13L, SyncEventKind.CONVERSATION),
                    ),
                    nextPts = 13L,
                    hasMore = false,
                ),
            )

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> {
                acked += pts
                return Result.success(SyncAckResponse(pts = pts))
            }
        }
        val listener = AppSyncEventListener(
            onWakeInbox = { throw IllegalStateException("wake failed") },
            onPresenceEvent = { throw IllegalArgumentException("presence failed") },
            onConversationEvent = { throw RuntimeException("conversation failed") },
            logDebug = {},
            logWarn = { message, error -> warnings += message to error },
        )
        val coordinator = SyncCoordinator(
            api = api,
            cursorStore = cursorStore,
            listener = listener,
        )

        val result = coordinator.syncOnce("jwt-token")

        assertTrue(result.isSuccess)
        assertEquals(3, result.getOrThrow().eventsProcessed)
        assertEquals(13L, result.getOrThrow().finalPts)
        assertEquals(listOf(13L), acked)
        assertEquals(listOf(13L), cursorStore.writes)
        assertEquals(13L, cursorStore.current)
        assertEquals(3, warnings.size)
        assertTrue(warnings[0].second is IllegalStateException)
        assertTrue(warnings[1].second is IllegalArgumentException)
        assertTrue(warnings[2].second is RuntimeException)
    }

    @Test(expected = CancellationException::class)
    fun `rethrows CancellationException from callback`() = runTest {
        val listener = AppSyncEventListener(
            onWakeInbox = { throw CancellationException("cancelled") },
            logDebug = {},
            logWarn = { _, _ -> },
        )

        listener.onEvent(event(1L, SyncEventKind.MESSAGE))
    }

    @Test(expected = AssertionError::class)
    fun `rethrows unrecoverable Error from callback`() = runTest {
        val listener = AppSyncEventListener(
            onWakeInbox = { throw AssertionError("fatal error") },
            logDebug = {},
            logWarn = { _, _ -> },
        )

        listener.onEvent(event(1L, SyncEventKind.GROUP_MESSAGE))
    }
    @Test
    fun `channel comment event triggers its own callback and never wakes inbox`() = runTest {
        val inbox = mutableListOf<Long>()
        val comments = mutableListOf<SyncEvent>()
        val listener = AppSyncEventListener(
            onWakeInbox = { inbox += 1L },
            onChannelCommentEvent = { comments += it },
            logDebug = {},
            logWarn = { _, _ -> },
        )

        listener.onEvent(event(21L, SyncEventKind.CHANNEL_COMMENT))

        assertEquals(listOf(21L), comments.map { it.pts })
        assertTrue("频道评论事件不应触发 inbox 唤醒", inbox.isEmpty())
    }

    @Test
    fun `channel publisher settings event triggers its own callback and never wakes inbox`() = runTest {
        val inbox = mutableListOf<Long>()
        val settingsEvents = mutableListOf<SyncEvent>()
        val listener = AppSyncEventListener(
            onWakeInbox = { inbox += 1L },
            onChannelPublisherSettingsEvent = { settingsEvents += it },
            logDebug = {},
            logWarn = { _, _ -> },
        )

        listener.onEvent(
            SyncEvent(
                pts = 22L,
                kind = SyncEventKind.CHANNEL_PUBLISHER_SETTINGS,
                conversationId = "ch_1",
                payloadRef = "3",
                createdAt = 1L,
            ),
        )

        assertEquals(listOf(22L), settingsEvents.map { it.pts })
        assertEquals(listOf("3"), settingsEvents.map { it.payloadRef })
        assertTrue("channel publisher settings event must not wake inbox", inbox.isEmpty())
    }

    @Test
    fun `conversation subtype maps known payloadRefs and flags unknown ones`() {
        assertEquals("membership_changed", AppSyncEventListener.conversationSubtype("membership_changed"))
        assertEquals("metadata_changed", AppSyncEventListener.conversationSubtype("metadata_changed"))
        assertEquals("created", AppSyncEventListener.conversationSubtype("created"))
        assertEquals("none", AppSyncEventListener.conversationSubtype(null))
        assertEquals("unknown", AppSyncEventListener.conversationSubtype("something_new"))
    }

    @Test
    fun `conversation event logs the payloadRef subtype`() = runTest {
        val logs = mutableListOf<String>()
        val listener = AppSyncEventListener(
            onWakeInbox = {},
            logDebug = { logs += it },
            logWarn = { _, _ -> },
        )

        listener.onEvent(
            SyncEvent(
                pts = 7L,
                kind = SyncEventKind.CONVERSATION,
                conversationId = "c-1",
                payloadRef = "created",
                createdAt = 1L,
            ),
        )

        assertTrue("日志应含子类型：${logs.single()}", logs.single().contains("subtype=created"))
    }

}
