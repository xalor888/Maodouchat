package com.maodouchat.messaging.v2

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessageMutationTombstoneEntity
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessagingV2OutboxRetryTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        runBlocking {
            database.chatDao().insertChats(
                listOf(
                    ChatEntity(id = CHAT_ID, participantIds = "$OWNER,peer"),
                    ChatEntity(id = "other-chat", participantIds = "$OWNER,peer"),
                ),
            )
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun outbox(
        owner: String = OWNER,
        deviceId: Int = 1,
        wake: () -> Unit = {},
        clock: () -> Long = { NOW },
    ) = MessagingV2Outbox(
        database = database,
        dao = database.messagingV2Dao(),
        ownerUserId = { owner },
        deviceId = { deviceId },
        wakeTransport = wake,
        clock = clock,
    )

    @Test
    fun `retryContent enqueues missing row once and skips terminal tombstones without waking`() = runTest {
        var wakes = 0
        val writer = outbox(wake = { wakes++ })

        writer.retryContent(
            conversationId = CHAT_ID,
            body = "hello",
            type = MessageType.TEXT,
            messageId = "m-missing",
        )
        assertEquals(1, wakes)
        assertNotNull(database.messagingV2Dao().getOutbox("m-missing", OWNER))

        database.messagingV2Dao().upsertMessageTombstone(
            MessageMutationTombstoneEntity(
                ownerUserId = OWNER,
                messageId = "m-terminal",
                conversationId = CHAT_ID,
                kind = "DELETE",
                terminalAt = NOW,
            ),
        )
        writer.retryContent(
            conversationId = CHAT_ID,
            body = "revive",
            type = MessageType.TEXT,
            messageId = "m-terminal",
        )
        assertEquals(1, wakes)
        assertNull(database.messagingV2Dao().getOutbox("m-terminal", OWNER))
    }

    @Test
    fun `retryContent resets failed row and rejects conversation or kind mismatches`() = runTest {
        var wakes = 0
        val writer = outbox(wake = { wakes++ })
        val dao = database.messagingV2Dao()

        writer.enqueueContent(CHAT_ID, "hello", MessageType.TEXT, messageId = "m1")
        assertEquals(1, wakes)
        val claimed = assertNotNull(dao.claimNextOutbox(OWNER, NOW))
        dao.markOutboxFailed(
            messageId = claimed.messageId,
            ownerUserId = OWNER,
            expectedState = claimed.state,
            retryState = MessagingV2OutboxState.RETRY_PREPARE,
            errorCode = "TIMEOUT",
            nextAttemptAt = NOW + 60_000L,
            now = NOW,
        )

        writer.retryContent(CHAT_ID, "hello", MessageType.TEXT, messageId = "m1")
        assertEquals(2, wakes)
        val retried = assertNotNull(dao.getOutbox("m1", OWNER))
        assertEquals(MessagingV2OutboxState.QUEUED, retried.state)
        assertEquals(0L, retried.nextAttemptAt)

        val conversationError = assertFailsWith<IllegalArgumentException> {
            writer.retryContent("other-chat", "hello", MessageType.TEXT, messageId = "m1")
        }
        assertEquals("messaging_v2_retry_conversation_mismatch", conversationError.message)

        val receiptId = writer.enqueueReadReceipt(CHAT_ID, "m-read")
        val kindError = assertFailsWith<IllegalArgumentException> {
            writer.retryContent(CHAT_ID, "hello", MessageType.TEXT, messageId = receiptId)
        }
        assertEquals("messaging_v2_retry_kind_mismatch", kindError.message)
    }

    @Test
    fun `receipts remain idempotent per device and distinct across devices`() = runTest {
        val writerDevice1 = outbox(deviceId = 1)
        val writerDevice2 = outbox(deviceId = 2)

        val read1 = writerDevice1.enqueueReadReceipt(CHAT_ID, "m-1")
        val read1Dup = writerDevice1.enqueueReadReceipt(CHAT_ID, "m-1")
        val read2 = writerDevice2.enqueueReadReceipt(CHAT_ID, "m-1")
        assertEquals(read1, read1Dup)
        assertNotEquals(read1, read2)

        val envelope = MessagingV2InboxEntity(
            envelopeId = "e-1",
            ownerUserId = OWNER,
            deviceId = 1,
            sequence = 1L,
            messageId = "m-2",
            conversationId = CHAT_ID,
            senderUserId = "peer",
            senderDeviceId = 3,
            kind = "DATA",
            clientTimestamp = NOW,
            serverTimestamp = NOW,
            ciphertextType = "TEXT",
            ciphertext = "cipher",
        )
        writerDevice1.enqueueDeliveryReceipt(envelope)
        writerDevice1.enqueueDeliveryReceipt(envelope)
        val dao = database.messagingV2Dao()
        assertNotNull(dao.getOutbox(read1, OWNER))
        assertNotNull(dao.getOutbox(read2, OWNER))
        assertEquals(3, dao.observePendingOutboxCount(OWNER).first())
    }

    private companion object {
        const val OWNER = "owner-1"
        const val CHAT_ID = "chat-1"
        const val NOW = 1_000_000L
    }
}
