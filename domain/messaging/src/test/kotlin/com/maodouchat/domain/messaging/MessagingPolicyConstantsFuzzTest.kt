// Fuzz / random-oracle tests for messaging policy constants (checklist
// line 931, 225th block). Test-only, zero production changes. Oracle is
// hand-written: plain logic read from the production files.
// AgentReadEmptyLinePolicy: the twelve empty-result lines;
// AttachmentTransferTiming / InboxSyncLimits / OutboxFlushLimits:
// sync and transfer timing/limit constants and their cross-file
// consistency; PlayReceiptTarget: existing-vs-lookup decision;
// MessagingV2EventAction / EnvelopeKind: wire vocabularies;
// RealtimeDisconnectPolicy: banner delay.
package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessagingV2EventAction
import com.maodouchat.core.realtime.RealtimeDisconnectPolicy
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val EMPTY_LINES_225C = listOf(
    AgentReadEmptyLinePolicy.NO_CHATS,
    AgentReadEmptyLinePolicy.NO_MESSAGES,
    AgentReadEmptyLinePolicy.NO_MATCHES,
    AgentReadEmptyLinePolicy.NO_STARRED_MESSAGES,
    AgentReadEmptyLinePolicy.NO_PINNED_MESSAGES,
    AgentReadEmptyLinePolicy.NO_CONTACTS,
    AgentReadEmptyLinePolicy.NO_FRIEND_REQUESTS,
    AgentReadEmptyLinePolicy.NO_FRIENDS,
    AgentReadEmptyLinePolicy.NO_USERS,
    AgentReadEmptyLinePolicy.NO_BLOCKED_USERS,
    AgentReadEmptyLinePolicy.NO_POSTS,
    AgentReadEmptyLinePolicy.NO_COMMENTS
)

private val EVENT_ACTIONS_225C = listOf(
    MessagingV2EventAction.EDIT,
    MessagingV2EventAction.REVOKE,
    MessagingV2EventAction.DELETE,
    MessagingV2EventAction.REACTION_SET,
    MessagingV2EventAction.REACTION_SNAPSHOT,
    MessagingV2EventAction.DELIVERY_RECEIPT,
    MessagingV2EventAction.READ_RECEIPT,
    MessagingV2EventAction.PLAY_RECEIPT
)

private val ID_POOL_225C = arrayOf(
    "", "a", "A", "m1", "m2", "msg-42", "MSG-42", "消息1", "😀",
    "a b", "a".repeat(64), "call_123", "0", "null"
)

private fun randomId225c(r: Random): String =
    if (r.nextInt(4) == 0) ID_POOL_225C[r.nextInt(ID_POOL_225C.size)]
    else ID_POOL_225C[r.nextInt(ID_POOL_225C.size)] + r.nextInt(0, 100).toString()

class MessagingPolicyConstantsFuzzTest {

    @Test
    fun randomReceiptTarget() {
        val r = Random(225501)
        repeat(300) {
            val existing = randomId225c(r)
            val target = if (r.nextInt(2) == 0) existing else randomId225c(r)
            val expected = if (existing == target) {
                PlayReceiptTarget.Decision.EXISTING
            } else {
                PlayReceiptTarget.Decision.LOOKUP
            }
            assertEquals(expected, PlayReceiptTarget.decide(existing, target))
        }
    }

    @Test
    fun pinnedEmptyLines() {
        assertEquals(
            listOf(
                "No chats.", "No messages.", "No matches.",
                "No starred messages.", "No pinned messages.",
                "No contacts.", "No friend requests.", "No friends.",
                "No users.", "No blocked users.", "No posts.", "No comments."
            ),
            EMPTY_LINES_225C
        )
        assertEquals(12, EMPTY_LINES_225C.toSet().size)
        for (line in EMPTY_LINES_225C) {
            assertTrue(line.isNotEmpty())
            assertTrue(line.endsWith("."))
            assertTrue(line[0] in 'A'..'Z')
        }
    }

    @Test
    fun pinnedSyncLimits() {
        assertEquals(86_400_000L, AttachmentTransferTiming.ORPHAN_GRACE_MS)
        assertEquals(120_000L, AttachmentTransferTiming.STALE_SENDING_MS)
        assertEquals(200, InboxSyncLimits.PULL_LIMIT)
        assertEquals(200, InboxSyncLimits.ACK_LIMIT)
        assertEquals(20, InboxSyncLimits.MAX_PULL_PAGES)
        assertEquals(120_000L, InboxSyncLimits.STALE_PROCESSING_MS)
        assertEquals(30_000L, InboxSyncLimits.POLL_INTERVAL_MS)
        assertEquals(100, OutboxFlushLimits.MAX_MESSAGES_PER_RUN)
        assertEquals(120_000L, OutboxFlushLimits.STALE_CLAIM_MS)
        // The three staleness windows are one shared 2-minute convention.
        assertEquals(AttachmentTransferTiming.STALE_SENDING_MS, InboxSyncLimits.STALE_PROCESSING_MS)
        assertEquals(AttachmentTransferTiming.STALE_SENDING_MS, OutboxFlushLimits.STALE_CLAIM_MS)
        // Orphan grace is a full day: 720 staleness windows.
        assertEquals(
            720L * AttachmentTransferTiming.STALE_SENDING_MS,
            AttachmentTransferTiming.ORPHAN_GRACE_MS
        )
        // One sync run can pull at most 20 pages of 200.
        assertEquals(4000, InboxSyncLimits.MAX_PULL_PAGES * InboxSyncLimits.PULL_LIMIT)
        assertEquals(InboxSyncLimits.PULL_LIMIT, InboxSyncLimits.ACK_LIMIT)
        // Poll interval is a quarter of the staleness window.
        assertEquals(
            AttachmentTransferTiming.STALE_SENDING_MS / 4,
            InboxSyncLimits.POLL_INTERVAL_MS
        )
        assertTrue(OutboxFlushLimits.MAX_MESSAGES_PER_RUN > 0)
        assertTrue(InboxSyncLimits.POLL_INTERVAL_MS > 0)
    }

    @Test
    fun pinnedEventActionsAndEnvelope() {
        assertEquals(
            listOf(
                "EDIT", "REVOKE", "DELETE", "REACTION_SET", "REACTION_SNAPSHOT",
                "DELIVERY_RECEIPT", "READ_RECEIPT", "PLAY_RECEIPT"
            ),
            EVENT_ACTIONS_225C
        )
        assertEquals(8, EVENT_ACTIONS_225C.toSet().size)
        for (action in EVENT_ACTIONS_225C) {
            assertTrue(action.isNotEmpty())
            assertTrue(action.all { it in 'A'..'Z' || it == '_' })
        }
        assertEquals("SENDER_KEY", EnvelopeKind.SENDER_KEY)
        assertEquals("SERVICE", EnvelopeKind.SERVICE)
        assertTrue(EnvelopeKind.SENDER_KEY != EnvelopeKind.SERVICE)
        assertEquals(2_500L, RealtimeDisconnectPolicy.BANNER_DELAY_MS)
        assertTrue(RealtimeDisconnectPolicy.BANNER_DELAY_MS > 0)
        // The banner waits far less than a staleness window.
        assertTrue(
            RealtimeDisconnectPolicy.BANNER_DELAY_MS <
                AttachmentTransferTiming.STALE_SENDING_MS
        )
        // Receipt target pins: same id is existing, anything else is lookup.
        assertEquals(
            PlayReceiptTarget.Decision.EXISTING,
            PlayReceiptTarget.decide("m1", "m1")
        )
        assertEquals(
            PlayReceiptTarget.Decision.LOOKUP,
            PlayReceiptTarget.decide("m1", "m2")
        )
        assertEquals(
            PlayReceiptTarget.Decision.EXISTING,
            PlayReceiptTarget.decide("", "")
        )
        assertEquals(
            PlayReceiptTarget.Decision.LOOKUP,
            PlayReceiptTarget.decide("M1", "m1")
        )
    }
}
