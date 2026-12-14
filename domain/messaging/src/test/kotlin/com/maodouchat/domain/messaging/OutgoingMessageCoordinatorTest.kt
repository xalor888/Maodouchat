package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OutgoingMessageCoordinatorTest {
    @Test
    fun `message is rebound to resolved conversation before durable staging`() = runTest {
        val staged = mutableListOf<Message>()
        val coordinator = coordinator(
            stage = { message, revision, body, type ->
                assertEquals(9L, revision)
                assertEquals("wire body", body)
                assertEquals(MessageType.TEXT, type)
                staged += message
            },
        )

        val result = coordinator.enqueue(command())

        val success = assertIs<OutgoingMessageResult.Staged>(result)
        assertEquals("c_resolved", success.message.chatId)
        assertEquals(listOf("c_resolved"), staged.map(Message::chatId))
    }

    @Test
    fun `stage failure persists failed projection and reports precommit failure`() = runTest {
        val persisted = mutableListOf<Message>()
        var failureCallbackCount = 0
        val coordinator = coordinator(
            stage = { _, _, _, _ -> error("outbox unavailable") },
            persistFailed = persisted::add,
        )

        val result = coordinator.enqueue(
            command(),
            onDurableFailure = { failureCallbackCount += 1 },
        )

        val failed = assertIs<OutgoingMessageResult.Failed>(result)
        assertEquals(MessageStatus.FAILED, failed.message.status)
        assertEquals("c_resolved", failed.message.chatId)
        assertEquals(false, failed.durableCommitCompleted)
        assertEquals(1, failureCallbackCount)
        assertEquals(listOf(MessageStatus.FAILED), persisted.map(Message::status))
    }

    @Test
    fun `session switch after durable commit cancels without marking message failed`() = runTest {
        val persisted = mutableListOf<Message>()
        var committed = false
        var failed = false
        var afterCommitEffects = 0
        val coordinator = coordinator(
            sessionCurrent = false,
            persistFailed = persisted::add,
        )

        assertFailsWith<CancellationException> {
            coordinator.enqueue(
                command(),
                onDurableCommit = { committed = true },
                onDurableFailure = { failed = true },
                afterDurableCommit = { _, _ -> afterCommitEffects += 1 },
            )
        }

        assertTrue(committed)
        assertEquals(false, failed)
        assertTrue(persisted.isEmpty())
        // 换号判断必须早于后置副作用：旧账号的 bot inbox 转发不能执行。
        assertEquals(0, afterCommitEffects)
    }

    @Test
    fun `retry uses retry operation and keeps the original message id`() = runTest {
        var staged = 0
        val retried = mutableListOf<Message>()
        val coordinator = OutgoingMessageCoordinator(
            resolveConversation = {
                OutgoingConversationContext("c_retry", 4L, isGroup = true, peerUserId = null)
            },
            stageDurableMessage = { _, _, _, _ -> staged += 1 },
            retryDurableMessage = { message, revision, _, _ ->
                assertEquals(4L, revision)
                retried += message
            },
            persistFailedMessage = {},
            isOwnerSessionCurrent = { true },
        )

        val result = coordinator.retry(command())

        assertIs<OutgoingMessageResult.Staged>(result)
        assertEquals(0, staged)
        assertEquals(listOf("m1"), retried.map(Message::id))
        assertEquals(listOf("c_retry"), retried.map(Message::chatId))
    }

    @Test
    fun `resolveConversation failure reports precommit failure without rebounding`() = runTest {
        val persisted = mutableListOf<Message>()
        var failureCallbackCount = 0
        val coordinator = OutgoingMessageCoordinator(
            resolveConversation = { error("conversation gone") },
            stageDurableMessage = { _, _, _, _ -> },
            persistFailedMessage = persisted::add,
            isOwnerSessionCurrent = { true },
        )

        val result = coordinator.enqueue(
            command(),
            onDurableFailure = { failureCallbackCount += 1 },
        )

        val failed = assertIs<OutgoingMessageResult.Failed>(result)
        assertEquals(MessageStatus.FAILED, failed.message.status)
        assertEquals(false, failed.durableCommitCompleted)
        assertEquals(1, failureCallbackCount)
        // 解析失败时消息未被绑定到会话：chatId 保持 optimistic 原值。
        assertEquals("temporary", failed.message.chatId)
        assertEquals(listOf("temporary"), persisted.map(Message::chatId))
    }

    @Test
    fun `failed staging of a message without a conversation skips persistence`() = runTest {
        val persisted = mutableListOf<Message>()
        val coordinator = OutgoingMessageCoordinator(
            resolveConversation = { error("conversation gone") },
            stageDurableMessage = { _, _, _, _ -> },
            persistFailedMessage = persisted::add,
            isOwnerSessionCurrent = { true },
        )
        val command = command().copy(
            optimisticMessage = command().optimisticMessage.copy(chatId = ""),
        )

        val result = coordinator.enqueue(command)

        val failed = assertIs<OutgoingMessageResult.Failed>(result)
        assertEquals(MessageStatus.FAILED, failed.message.status)
        assertEquals(false, failed.durableCommitCompleted)
        assertTrue(persisted.isEmpty())
    }

    @Test
    fun `post-commit projection failure keeps the sent message instead of failing it`() = runTest {
        val persisted = mutableListOf<Message>()
        val convergence = mutableListOf<Pair<String, Throwable>>()
        var committed = false
        var failed = false
        val coordinator = coordinator(
            persistFailed = persisted::add,
            convergence = convergence,
        )
        val sentCommand = command().copy(
            optimisticMessage = command().optimisticMessage.copy(status = MessageStatus.SENT),
        )

        val result = coordinator.enqueue(
            sentCommand,
            onDurableCommit = { committed = true },
            onDurableFailure = { failed = true },
            afterDurableCommit = { _, _ -> error("projection lost") },
        )

        val staged = assertIs<OutgoingMessageResult.Staged>(result)
        assertEquals(MessageStatus.SENT, staged.message.status)
        assertEquals("c_resolved", staged.conversation.conversationId)
        assertTrue(committed)
        // 落盘已完成：后置副作用异常只能记 convergence warning，不能把消息改回 FAILED。
        assertEquals(false, failed)
        assertTrue(persisted.isEmpty())
        assertEquals(1, convergence.size)
        assertTrue(convergence.single().first.contains("afterDurableCommit"))
    }

    @Test
    fun `cancellation while persisting a precommit failure propagates`() = runTest {
        val coordinator = coordinator(
            stage = { _, _, _, _ -> error("outbox unavailable") },
            persistFailed = { throw CancellationException("scope gone") },
        )

        assertFailsWith<CancellationException> {
            coordinator.enqueue(command())
        }
    }

    @Test
    fun `cancellation before commit propagates and skips failed persistence`() = runTest {
        val persisted = mutableListOf<Message>()
        var failureCallbackCount = 0
        val coordinator = coordinator(
            stage = { _, _, _, _ -> throw CancellationException("scope gone") },
            persistFailed = persisted::add,
        )

        assertFailsWith<CancellationException> {
            coordinator.enqueue(
                command(),
                onDurableFailure = { failureCallbackCount += 1 },
            )
        }

        assertEquals(1, failureCallbackCount)
        assertTrue(persisted.isEmpty())
    }

    @Test
    fun `a throwing commit callback is swallowed and the message still stages`() = runTest {
        val convergence = mutableListOf<Pair<String, Throwable>>()
        val coordinator = coordinator(convergence = convergence)

        val result = coordinator.enqueue(
            command(),
            onDurableCommit = { error("ui gone") },
        )

        val staged = assertIs<OutgoingMessageResult.Staged>(result)
        assertEquals("c_resolved", staged.message.chatId)
        assertEquals(1, convergence.size)
        assertTrue(convergence.single().first.contains("onDurableCommit"))
    }

    private fun coordinator(
        stage: suspend (Message, Long?, String, MessageType) -> Unit = { _, _, _, _ -> },
        persistFailed: suspend (Message) -> Unit = {},
        sessionCurrent: Boolean = true,
        convergence: MutableList<Pair<String, Throwable>> = mutableListOf(),
    ) = OutgoingMessageCoordinator(
        resolveConversation = {
            OutgoingConversationContext(
                conversationId = "c_resolved",
                groupRevision = 9L,
                isGroup = true,
                peerUserId = null,
            )
        },
        stageDurableMessage = stage,
        persistFailedMessage = persistFailed,
        isOwnerSessionCurrent = { sessionCurrent },
        onConvergenceWarning = { message, error -> convergence += message to error },
    )

    private fun command() = OutgoingMessageCommand(
        ownerUserId = "u1",
        optimisticMessage = Message(
            id = "m1",
            chatId = "temporary",
            senderId = "u1",
            content = "wire body",
            type = MessageType.TEXT,
            timestamp = 1L,
            status = MessageStatus.SENDING,
        ),
        body = "wire body",
        type = MessageType.TEXT,
    )
}
