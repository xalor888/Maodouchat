package com.maodouchat.messaging.v2

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.EncryptedDeviceEnvelopeRequestV2
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.SendMessageRequestV2
import com.maodouchat.core.model.SendMessageResponseV2
import com.maodouchat.data.local.dao.MessagingV2Dao
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxState
import com.maodouchat.domain.messaging.MessagingV2Content
import com.maodouchat.domain.messaging.OutboxKind
import com.maodouchat.domain.messaging.OutboxTerminalPort
import com.maodouchat.network.ApiService
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MessagingV2OutboxTopicSendTest {

    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
    private val sentinel = "TOPIC-PLAINTEXT-SENTINEL-8f31c2"

    @AfterTest
    fun tearDown() {
        unmockkObject(ApiService)
    }

    private fun outboxRow(kind: String = OutboxKind.DATA, topicId: String? = "topic_sync_1") =
        MessagingV2OutboxEntity(
            messageId = "m_topic_1",
            ownerUserId = "u1",
            conversationId = "grp_1",
            kind = kind,
            localPayload = json.encodeToString(
                MessagingV2Content.serializer(),
                MessagingV2Content(
                    version = 2,
                    type = if (kind == OutboxKind.DATA) "TEXT" else "EVENT",
                    body = sentinel,
                    metadata = MessageMeta(topicId = topicId),
                ),
            ),
            clientTimestamp = 100L,
            groupRevision = 3L,
            preparedEnvelopesJson = json.encodeToString(
                ListSerializer(EncryptedDeviceEnvelopeRequestV2.serializer()),
                listOf(EncryptedDeviceEnvelopeRequestV2("u2", 1, "SENDER_KEY", "CIPHERTEXT-OPAQUE")),
            ),
            state = MessagingV2OutboxState.SENDING,
        )

    @Test
    fun `data send forwards topicId without plaintext and confirms topic before completion`() = runTest {
        val dao = mockk<MessagingV2Dao>()
        val captured = slot<SendMessageRequestV2>()
        val order = mutableListOf<String>()
        coEvery { dao.recoverStaleOutboxClaims(any(), any(), any()) } returns 0
        coEvery { dao.claimNextOutbox("u1", any()) } returnsMany listOf(outboxRow(), null)
        coEvery { dao.completeOutbox("m_topic_1", "u1") } returns 1
        mockkObject(ApiService)
        coEvery { ApiService.sendMessageV2(any(), capture(captured)) } returns
            Result.success(SendMessageResponseV2("m_topic_1", 500L, 1, false, topicId = "topic_sync_1"))

        val coordinator = MessagingV2OutboxCoordinator(
            dao = dao,
            preparer = { _, _ -> error("unexpected prepare") },
            onTopicAssigned = { msg, topicId, serverTs ->
                order += "assigned:${msg.messageId}:$topicId:$serverTs"
            },
            onCompleted = { msg -> order += "completed:${msg.messageId}" },
        )
        coordinator.flush("tok", "u1")

        assertEquals("topic_sync_1", captured.captured.topicId)
        val wireJson = json.encodeToString(SendMessageRequestV2.serializer(), captured.captured)
        assertFalse(wireJson.contains(sentinel))
        assertEquals(listOf("assigned:m_topic_1:topic_sync_1:500", "completed:m_topic_1"), order)
    }

    @Test
    fun `non-data outbox row never attaches topicId on wire`() = runTest {
        val dao = mockk<MessagingV2Dao>()
        val captured = slot<SendMessageRequestV2>()
        coEvery { dao.recoverStaleOutboxClaims(any(), any(), any()) } returns 0
        coEvery { dao.claimNextOutbox("u1", any()) } returnsMany listOf(outboxRow(kind = OutboxKind.EVENT), null)
        coEvery { dao.completeOutbox("m_topic_1", "u1") } returns 1
        mockkObject(ApiService)
        coEvery { ApiService.sendMessageV2(any(), capture(captured)) } returns
            Result.success(SendMessageResponseV2("m_topic_1", 500L, 1, false))

        val coordinator = MessagingV2OutboxCoordinator(
            dao = dao,
            preparer = { _, _ -> error("unexpected prepare") },
        )
        coordinator.flush("tok", "u1")
        assertNull(captured.captured.topicId)
    }

    @Test
    fun `permanent topic rejection fails terminally and reports error code`() = runTest {
        val dao = mockk<MessagingV2Dao>()
        var failedEvent: Triple<String, Int?, String?>? = null
        coEvery { dao.recoverStaleOutboxClaims(any(), any(), any()) } returns 0
        coEvery { dao.claimNextOutbox("u1", any()) } returnsMany listOf(outboxRow(), null)
        mockkObject(ApiService)
        coEvery { ApiService.sendMessageV2(any(), any()) } returns Result.failure(
            ApiException(kind = ApiFailureKind.HTTP, statusCode = 403, serverCode = "TOPIC_CLOSED"),
        )

        val coordinator = MessagingV2OutboxCoordinator(
            dao = dao,
            preparer = { _, _ -> error("unexpected prepare") },
            terminalPort = OutboxTerminalPort { _, _, _ -> true },
            onTerminalFailure = { msg, statusCode, serverCode ->
                failedEvent = Triple(msg.messageId, statusCode, serverCode)
            },
        )
        coordinator.flush("tok", "u1")

        assertEquals(Triple("m_topic_1", 403, "TOPIC_CLOSED"), failedEvent)
    }

    @Test
    fun `transient failure keeps row in outbox with topicId intact for retry`() = runTest {
        val dao = mockk<MessagingV2Dao>()
        var terminalCalled = false
        var retriedState: String? = null
        coEvery { dao.recoverStaleOutboxClaims(any(), any(), any()) } returns 0
        coEvery { dao.claimNextOutbox("u1", any()) } returnsMany listOf(outboxRow(), null)
        coEvery {
            dao.markOutboxFailed(
                messageId = "m_topic_1",
                ownerUserId = "u1",
                expectedState = MessagingV2OutboxState.SENDING,
                retryState = any(),
                errorCode = any(),
                nextAttemptAt = any(),
                now = any(),
            )
        } answers {
            retriedState = arg<String>(3)
            1
        }
        mockkObject(ApiService)
        coEvery { ApiService.sendMessageV2(any(), any()) } returns Result.failure(
            ApiException(kind = ApiFailureKind.NETWORK),
        )

        val coordinator = MessagingV2OutboxCoordinator(
            dao = dao,
            preparer = { _, _ -> error("unexpected prepare") },
            terminalPort = OutboxTerminalPort { _, _, _ ->
                terminalCalled = true
                true
            },
            onTerminalFailure = { _, _, _ -> terminalCalled = true },
        )
        coordinator.flush("tok", "u1")

        assertFalse(terminalCalled)
        assertEquals(MessagingV2OutboxState.RETRY_SEND, retriedState)
        assertTrue(retriedState != null)
    }
}
