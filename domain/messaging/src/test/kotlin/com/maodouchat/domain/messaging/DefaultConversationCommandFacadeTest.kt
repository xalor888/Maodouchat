package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.DecodedContentPayload
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DefaultConversationCommandFacadeTest {
    @Test
    fun `text send stages structured payload without legacy marker`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val result = facade.sendText(chat(), "owner-1", "hello", MessageMeta(forwardedFrom = "Alice"))

        assertTrue(result is ConversationCommandOutcome.Staged)
        assertEquals("hello", gateway.payloads.single().body)
        assertEquals("Alice", gateway.payloads.single().metadata.forwardedFrom)
        assertFalse(gateway.messages.single().content.contains(Message.META_TAG_PREFIX))
    }

    @Test
    fun `terminal retry becomes explicit command rejection`() = runTest {
        val gateway = FakeGateway(retryOutcome = MessagingV2MessageGatewayOutcome.Rejected.TerminalTombstone("m-1"))
        val facade = facade(gateway)

        val result = facade.retry(chat(), message())

        assertEquals(
            ConversationCommandRejection.TERMINAL_MESSAGE,
            (result as ConversationCommandOutcome.Rejected).reason,
        )
        assertEquals(1, gateway.retryCount)
    }

    @Test
    fun `quick reply and scheduled staging honor centralized privacy restrictions`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)
        val secret = chat().copy(chatType = "SECRET")

        val quickReply = facade.stageQuickReply(secret, "owner-1", "hello")
        val scheduled = facade.stageScheduledText(secret, "owner-1", "hello", "scheduled-1")

        assertEquals(
            ConversationCommandRejection.SECRET_CONVERSATION,
            (quickReply as ConversationCommandOutcome.Rejected).reason,
        )
        assertEquals(
            ConversationCommandRejection.SECRET_CONVERSATION,
            (scheduled as ConversationCommandOutcome.Rejected).reason,
        )
        assertTrue(gateway.messages.isEmpty())
    }

    @Test
    fun `locked conversation is rejected before forwarding stage`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val result = facade.forwardText(
            target = chat(),
            ownerUserId = "owner-1",
            source = message(),
            sourceName = "Alice",
            privacy = ConversationPrivacyContext(isLocked = true),
        )

        assertEquals(
            ConversationCommandRejection.LOCKED_CONVERSATION,
            (result as ConversationCommandOutcome.Rejected).reason,
        )
        assertTrue(gateway.messages.isEmpty())
    }

    @Test
    fun `send command with idempotencyKey deduplicates duplicate intents`() = runTest {
        val gateway = FakeGateway()
        var msgSeq = 0
        val facade = facade(
            gateway = gateway,
            resolveChat = { chat() },
            messageId = { "msg-${++msgSeq}" },
        )
        val command = SendMessageCommand(
            conversationId = "chat-1",
            content = ContentPayload.Text("Hello world"),
            idempotencyKey = "key-12345",
        )

        val first = facade.send(command)
        val second = facade.send(command)

        assertTrue(first is SendMessageResult.Success)
        assertTrue(second is SendMessageResult.Success)
        assertEquals((first as SendMessageResult.Success).localMessageId, (second as SendMessageResult.Success).localMessageId)
        assertEquals(1, gateway.messages.size)
    }

    @Test
    fun `concurrent sends with same idempotency key stage exactly once`() = runTest {
        val gateway = FakeGateway()
        var msgSeq = 0
        val facade = facade(
            gateway = gateway,
            resolveChat = { chat() },
            messageId = { "msg-${++msgSeq}" },
        )
        val command = SendMessageCommand(
            conversationId = "chat-1",
            content = ContentPayload.Text("Hello world"),
            idempotencyKey = "concurrent-key",
        )

        val results = coroutineScope {
            (1..8).map { async { facade.send(command) } }.awaitAll()
        }

        assertEquals(1, gateway.messages.size)
        assertEquals(1, results.map { (it as SendMessageResult.Success).localMessageId }.toSet().size)
    }

    @Test
    fun `idempotency key is scoped to owner account`() = runTest {
        val gateway = FakeGateway()
        var owner = "owner-1"
        var msgSeq = 0
        val facade = facade(
            gateway = gateway,
            resolveChat = { chat() },
            ownerUserId = { owner },
            messageId = { "msg-${++msgSeq}" },
        )
        val command = SendMessageCommand(
            conversationId = "chat-1",
            content = ContentPayload.Text("Hello world"),
            idempotencyKey = "same-key",
        )

        val first = facade.send(command) as SendMessageResult.Success
        owner = "owner-2"
        val second = facade.send(command) as SendMessageResult.Success

        assertNotEquals(first.localMessageId, second.localMessageId)
        assertEquals(2, gateway.messages.size)
    }

    @Test
    fun `in-memory idempotency store keeps a bounded window`() = runTest {
        val gateway = FakeGateway()
        var msgSeq = 0
        val facade = facade(
            gateway = gateway,
            resolveChat = { chat() },
            messageId = { "msg-${++msgSeq}" },
            idempotencyStore = InMemorySendIdempotencyStore(maxEntriesPerOwner = 2),
        )

        repeat(3) { index ->
            facade.send(
                SendMessageCommand(
                    conversationId = "chat-1",
                    content = ContentPayload.Text("hello-$index"),
                    idempotencyKey = "key-$index",
                ),
            )
        }
        val replayedOldest = facade.send(
            SendMessageCommand(
                conversationId = "chat-1",
                content = ContentPayload.Text("hello-0"),
                idempotencyKey = "key-0",
            ),
        )

        assertEquals(4, gateway.messages.size)
        assertTrue(replayedOldest is SendMessageResult.Success)
    }

    @Test
    fun `send command with empty text fails validation without hitting gateway`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)
        val command = SendMessageCommand(
            conversationId = "chat-1",
            content = ContentPayload.Text("   "),
            idempotencyKey = "key-empty",
        )

        val result = facade.send(command)

        assertTrue(result is SendMessageResult.Failure)
        assertEquals(SendFailureReason.VALIDATION, (result as SendMessageResult.Failure).reason)
        assertTrue(gateway.messages.isEmpty())
    }

    @Test
    fun `retry local message delegating by id succeeds or returns permanent on terminal`() = runTest {
        val message = message()
        val successGateway = FakeGateway()
        val facadeSuccess = facade(
            gateway = successGateway,
            resolveChat = { chat() },
            getMessage = { if (it == "m-1") message else null },
        )

        val successResult = facadeSuccess.retry("m-1")
        assertTrue(successResult is SendMessageResult.Success)
        assertEquals(1, successGateway.retryCount)

        val terminalGateway = FakeGateway(retryOutcome = MessagingV2MessageGatewayOutcome.Rejected.TerminalTombstone("m-1"))
        val facadeTerminal = facade(
            gateway = terminalGateway,
            resolveChat = { chat() },
            getMessage = { if (it == "m-1") message else null },
        )
        val terminalResult = facadeTerminal.retry("m-1")
        assertTrue(terminalResult is SendMessageResult.Failure)
        assertEquals(SendFailureReason.PERMANENT, (terminalResult as SendMessageResult.Failure).reason)

        val missingResult = facadeSuccess.retry("non-existent")
        assertTrue(missingResult is SendMessageResult.Failure)
        assertEquals(SendFailureReason.NOT_READY, (missingResult as SendMessageResult.Failure).reason)
    }

    @Test
    fun `cancel delegates to gateway and reports cancellation`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val cancelled = facade.cancel("m-to-cancel")

        assertTrue(cancelled)
        assertEquals(listOf("m-to-cancel"), gateway.cancelledIds)
    }

    @Test
    fun `sendInline stages sticker and deduplicates on idempotencyKey`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val first = facade.sendInline(
            chat = chat(),
            ownerUserId = "owner-1",
            content = "sticker:duck",
            type = MessageType.STICKER,
            idempotencyKey = "sticker-key-1",
        )
        val second = facade.sendInline(
            chat = chat(),
            ownerUserId = "owner-1",
            content = "sticker:duck",
            type = MessageType.STICKER,
            idempotencyKey = "sticker-key-1",
        )

        assertTrue(first is ConversationCommandOutcome.Staged)
        assertTrue(second is ConversationCommandOutcome.Staged)
        assertEquals((first as ConversationCommandOutcome.Staged).message.id, (second as ConversationCommandOutcome.Staged).message.id)
        assertEquals(1, gateway.messages.size)
        assertEquals(MessageType.STICKER, gateway.messages.single().type)
    }

    @Test
    fun `account switch changes sender of subsequent sends`() = runTest {
        // facade 的 owner 是每次发送时读的 lambda，不是构造时快照——账号切换后新消息必须归属新账号。
        val gateway = FakeGateway()
        var currentOwner = "owner-1"
        var msgSeq = 0
        val facade = facade(
            gateway = gateway,
            resolveChat = { chat() },
            ownerUserId = { currentOwner },
            messageId = { "msg-${++msgSeq}" },
        )
        fun command(key: String) = SendMessageCommand(
            conversationId = "chat-1",
            content = ContentPayload.Text("hi"),
            idempotencyKey = key,
        )

        val first = facade.send(command("key-a1"))
        currentOwner = "owner-2"
        val second = facade.send(command("key-a2"))

        assertTrue(first is SendMessageResult.Success)
        assertTrue(second is SendMessageResult.Success)
        assertEquals(listOf("owner-1", "owner-2"), gateway.messages.map { it.senderId })
        assertNotEquals(
            (first as SendMessageResult.Success).localMessageId,
            (second as SendMessageResult.Success).localMessageId,
        )
    }

    @Test
    fun `stageScheduledText pins the deterministic message id`() = runTest {
        // 定时任务靠 deterministicMessageId 做幂等：同一 id 每次 stage 必须落到同一条消息，
        // 进程死亡恢复后重建定时器才不会产生重复消息。
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val result = facade.stageScheduledText(chat(), "owner-1", "remind me", "scheduled-42")

        assertTrue(result is ConversationCommandOutcome.Staged)
        val staged = (result as ConversationCommandOutcome.Staged).message
        assertEquals("scheduled-42", staged.id)
        assertEquals("owner-1", staged.senderId)
        assertEquals("remind me", staged.content)
        assertEquals("scheduled-42", gateway.messages.single().id)
    }

    @Test
    fun `stageScheduledText rejects blank text without hitting gateway`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val result = facade.stageScheduledText(chat(), "owner-1", "   ", "scheduled-x")

        assertTrue(result is ConversationCommandOutcome.Rejected)
        assertEquals(
            ConversationCommandRejection.EMPTY_TEXT,
            (result as ConversationCommandOutcome.Rejected).reason,
        )
        assertTrue(gateway.messages.isEmpty())
    }

    @Test
    fun `forwardText keeps the original forwardedFrom on re-forward`() = runTest {
        // 二次转发不断链：已带 forwardedFrom 的消息再转发，来源保持最初转发者，不被覆盖。
        val gateway = FakeGateway()
        val facade = facade(gateway)
        val onceForwarded = message().copy(meta = MessageMeta(forwardedFrom = "Bob"))

        val first = facade.forwardText(chat(), "owner-1", message(), "Alice")
        val second = facade.forwardText(chat(), "owner-1", onceForwarded, "Alice")

        assertEquals("Alice", (first as ConversationCommandOutcome.Staged).message.meta.forwardedFrom)
        assertEquals("Bob", (second as ConversationCommandOutcome.Staged).message.meta.forwardedFrom)
        assertEquals(2, gateway.messages.size)
    }

    @Test
    fun `forwardText drops reply and mention ids from the source chat`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)
        val reply = message().copy(
            meta = MessageMeta(
                replyToId = "source-message",
                mentions = listOf("source-user"),
                forceReply = true,
            )
        )

        val staged = facade.forwardText(chat(), "owner-1", reply, "Alice")
            as ConversationCommandOutcome.Staged

        assertNull(staged.message.meta.replyToId)
        assertTrue(staged.message.meta.mentions.isEmpty())
        assertFalse(staged.message.meta.forceReply)
        assertEquals("Alice", staged.message.meta.forwardedFrom)
    }

    @Test
    fun `forwardText deduplicates repeated forward with same idempotency key`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)
        val expectedId = "m_" + UUID.nameUUIDFromBytes("forward-key-1".toByteArray(Charsets.UTF_8))
            .toString()
            .replace("-", "")

        val first = facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "forward-key-1")
        val second = facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "forward-key-1")

        val firstStaged = first as ConversationCommandOutcome.Staged
        val secondStaged = second as ConversationCommandOutcome.Staged
        assertEquals(expectedId, firstStaged.message.id)
        assertEquals(expectedId, secondStaged.message.id)
        assertEquals(firstStaged.message, secondStaged.message)
        assertEquals(1, gateway.messages.size)
        assertEquals("owner-1", gateway.messages.single().senderId)
        assertEquals("Alice", gateway.messages.single().meta.forwardedFrom)
    }

    @Test
    fun `forwardText idempotency is shared through the idempotency store across facade instances`() = runTest {
        val gateway = FakeGateway()
        val store = InMemorySendIdempotencyStore()
        val firstFacade = facade(gateway, messageId = { "first-generated" }, idempotencyStore = store)
        val secondFacade = facade(gateway, messageId = { "second-generated" }, idempotencyStore = store)
        val expectedId = "m_" + UUID.nameUUIDFromBytes("shared-key".toByteArray(Charsets.UTF_8))
            .toString()
            .replace("-", "")

        val first = firstFacade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "shared-key")
            as ConversationCommandOutcome.Staged
        val second = secondFacade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "shared-key")
            as ConversationCommandOutcome.Staged

        assertEquals(expectedId, first.message.id)
        assertEquals(first.message, second.message)
        assertEquals(1, gateway.messages.size)
    }

    @Test
    fun `concurrent forwardText calls with same idempotency key stage exactly once`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val results = coroutineScope {
            (1..8).map {
                async {
                    facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "concurrent-forward")
                }
            }.awaitAll()
        }

        assertEquals(1, gateway.messages.size)
        assertEquals(1, results.map { (it as ConversationCommandOutcome.Staged).message.id }.toSet().size)
    }

    @Test
    fun `forwardText releases claim when staging is rejected`() = runTest {
        val gateway = FakeGateway(stageOutcome = MessagingV2MessageGatewayOutcome.Rejected.TerminalTombstone("m-1"))
        val store = RecordingIdempotencyStore()
        val facade = facade(gateway, idempotencyStore = store)

        val rejected = facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "reject-key")

        assertEquals(
            ConversationCommandRejection.TERMINAL_MESSAGE,
            (rejected as ConversationCommandOutcome.Rejected).reason,
        )
        assertEquals(listOf("owner-1" to "reject-key"), store.released)

        gateway.stageOutcome = null
        val retried = facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "reject-key")
        val replay = facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "reject-key")

        assertEquals((retried as ConversationCommandOutcome.Staged).message, (replay as ConversationCommandOutcome.Staged).message)
        assertEquals(2, gateway.messages.size)
    }

    @Test
    fun `forwardText releases claim when staging throws`() = runTest {
        val gateway = FakeGateway()
        gateway.stageError = IllegalStateException("disk full")
        val store = RecordingIdempotencyStore()
        val facade = facade(gateway, idempotencyStore = store)

        val failure = runCatching {
            facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "throw-key")
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertEquals("disk full", failure?.message)
        assertEquals(listOf("owner-1" to "throw-key"), store.released)

        gateway.stageError = null
        val retried = facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "throw-key")

        assertTrue(retried is ConversationCommandOutcome.Staged)
        assertEquals(1, gateway.messages.size)
    }

    @Test
    fun `forwardText releases claim and rethrows cancellation`() = runTest {
        val gateway = FakeGateway()
        val cancelled = CancellationException("forward_cancelled")
        gateway.stageError = cancelled
        val store = RecordingIdempotencyStore()
        val facade = facade(gateway, idempotencyStore = store)

        val thrown = runCatching {
            facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "cancel-key")
        }.exceptionOrNull()

        assertSame(cancelled, thrown)
        assertEquals(listOf("owner-1" to "cancel-key"), store.released)

        gateway.stageError = null
        val retried = facade.forwardText(chat(), "owner-1", message(), "Alice", idempotencyKey = "cancel-key")

        assertTrue(retried is ConversationCommandOutcome.Staged)
        assertEquals(1, gateway.messages.size)
    }

    @Test
    fun `stageQuickReply stages plain text with generated message id`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val result = facade.stageQuickReply(chat(), "owner-1", "hello")

        val staged = result as ConversationCommandOutcome.Staged
        assertEquals("new-1", staged.message.id)
        assertEquals("owner-1", staged.message.senderId)
        assertEquals("hello", staged.message.content)
        assertEquals(MessageType.TEXT, staged.message.type)
        assertEquals("new-1", gateway.messages.single().id)
    }

    @Test
    fun `stageQuickReply rejects blank text without hitting gateway`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val result = facade.stageQuickReply(chat(), "owner-1", "   ")

        assertTrue(result is ConversationCommandOutcome.Rejected)
        assertEquals(
            ConversationCommandRejection.EMPTY_TEXT,
            (result as ConversationCommandOutcome.Rejected).reason,
        )
        assertTrue(gateway.messages.isEmpty())
    }

    @Test
    fun `stageQuickReply detects markdown and stages markdown message`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val result = facade.stageQuickReply(chat(), "owner-1", "hello **bold**")

        val staged = result as ConversationCommandOutcome.Staged
        assertEquals(MessageType.MARKDOWN, staged.message.type)
        assertTrue(staged.message.meta.markdown)
        assertEquals(MessageType.MARKDOWN, gateway.payloads.single().type)
    }

    @Test
    fun `blank idempotencyKey disables dedup and stages twice`() = runTest {
        val gateway = FakeGateway()
        var msgSeq = 0
        val facade = facade(
            gateway = gateway,
            resolveChat = { chat() },
            messageId = { "msg-${++msgSeq}" },
        )
        val command = SendMessageCommand(
            conversationId = "chat-1",
            content = ContentPayload.Text("hi"),
            idempotencyKey = "",
        )

        val first = facade.send(command)
        val second = facade.send(command)

        assertTrue(first is SendMessageResult.Success)
        assertTrue(second is SendMessageResult.Success)
        assertEquals(2, gateway.messages.size)
    }

    @Test
    fun `cancel reports failure when the gateway cannot cancel`() = runTest {
        val gateway = FakeGateway()
        gateway.cancelResult = false
        val facade = facade(gateway)

        val cancelled = facade.cancel("m-unknown")

        assertFalse(cancelled)
        assertEquals(listOf("m-unknown"), gateway.cancelledIds)
    }

    @Test
    fun `sendText deduplicates on idempotencyKey`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val first = facade.sendText(chat(), "owner-1", "hello", idempotencyKey = "text-key-1")
        val second = facade.sendText(chat(), "owner-1", "hello", idempotencyKey = "text-key-1")

        assertTrue(first is ConversationCommandOutcome.Staged)
        assertTrue(second is ConversationCommandOutcome.Staged)
        assertEquals(
            (first as ConversationCommandOutcome.Staged).message.id,
            (second as ConversationCommandOutcome.Staged).message.id,
        )
        assertEquals(1, gateway.messages.size)
    }

    @Test
    fun `retry on locked conversation is rejected before gateway`() = runTest {
        val gateway = FakeGateway()
        val facade = facade(gateway)

        val result = facade.retry(
            chat(),
            message(),
            privacy = ConversationPrivacyContext(isLocked = true),
        )

        assertEquals(
            ConversationCommandRejection.LOCKED_CONVERSATION,
            (result as ConversationCommandOutcome.Rejected).reason,
        )
        assertEquals(0, gateway.retryCount)
        assertTrue(gateway.messages.isEmpty())
    }

    private fun facade(
        gateway: FakeGateway,
        resolveChat: (suspend (String) -> Chat?)? = null,
        getMessage: (suspend (String) -> Message?)? = null,
        ownerUserId: () -> String = { "owner-1" },
        messageId: () -> String = { "new-1" },
        now: () -> Long = { 10L },
        idempotencyStore: SendIdempotencyStore = InMemorySendIdempotencyStore(),
    ) = DefaultConversationCommandFacade(
        gateway = gateway,
        resolveChat = resolveChat,
        getMessage = getMessage,
        ownerUserId = ownerUserId,
        messageId = messageId,
        now = now,
        idempotencyStore = idempotencyStore,
    )

    private fun chat() = Chat(id = "chat-1")

    private fun message() = Message(
        id = "m-1",
        chatId = "chat-1",
        senderId = "owner-1",
        content = "hello",
        type = MessageType.TEXT,
        meta = MessageMeta(),
    )

    private class RecordingIdempotencyStore(
        private val delegate: SendIdempotencyStore = InMemorySendIdempotencyStore(),
    ) : SendIdempotencyStore {
        val released = mutableListOf<Pair<String, String>>()

        override suspend fun claim(record: SendIdempotencyRecord): SendIdempotencyClaim = delegate.claim(record)

        override suspend fun release(ownerUserId: String, idempotencyKey: String) {
            released += ownerUserId to idempotencyKey
            delegate.release(ownerUserId, idempotencyKey)
        }

        override suspend fun prune(ownerUserId: String, keep: Int) = delegate.prune(ownerUserId, keep)
    }

    private class FakeGateway(
        var stageOutcome: MessagingV2MessageGatewayOutcome? = null,
        private val retryOutcome: MessagingV2MessageGatewayOutcome? = null,
    ) : ConversationMessageStagingGateway {
        val messages = mutableListOf<Message>()
        val payloads = mutableListOf<DecodedContentPayload>()
        val cancelledIds = mutableListOf<String>()
        var retryCount = 0
        var cancelResult = true
        var stageError: Throwable? = null

        override suspend fun stage(
            message: Message,
            payload: DecodedContentPayload,
            groupRevision: Long?,
        ): MessagingV2MessageGatewayOutcome {
            stageError?.let { throw it }
            messages += message
            payloads += payload
            return stageOutcome ?: MessagingV2MessageGatewayOutcome.Staged(message)
        }

        override suspend fun retry(
            message: Message,
            payload: DecodedContentPayload,
            groupRevision: Long?,
        ): MessagingV2MessageGatewayOutcome {
            retryCount += 1
            messages += message
            payloads += payload
            return retryOutcome ?: MessagingV2MessageGatewayOutcome.Staged(message)
        }

        override suspend fun cancel(messageId: String): Boolean {
            cancelledIds += messageId
            return cancelResult
        }
    }
}
