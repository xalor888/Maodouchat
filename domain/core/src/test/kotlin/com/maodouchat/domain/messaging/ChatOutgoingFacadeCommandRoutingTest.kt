package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ChatOutgoingFacadeCommandRoutingTest {

    private val me = User(id = "owner-1", name = "Me")
    private val peer = User(id = "u2", name = "U2")
    private val chat = Chat(id = "c1", participants = listOf(me, peer))

    @Test
    fun `enqueue stages through the shared command facade`() = runTest {
        val gateway = RecordingGateway()
        var legacyStages = 0
        val facade = ChatOutgoingFacade(
            getCachedConversation = { chat },
            fetchConversations = { listOf(chat) },
            createDirectConversation = { _, _, _ -> chat },
            cacheConversation = {},
            ensureLocalCryptoReady = { _, _ -> true },
            isBotUserId = { false },
            isOwnerSessionCurrent = { true },
            errors = OutgoingConversationErrors(
                notLoggedIn = { "not logged in" },
                recipientNotReady = { "not ready" },
                cannotSendToSelf = { "self" },
            ),
            currentRequest = {
                OutgoingConversationRequest(
                    ownerUserId = "owner-1",
                    authToken = "tok",
                    activeConversationId = "c1",
                    constructorConversationId = "",
                    paintedConversation = null,
                    activeContactId = "u2",
                    createSecretConversation = false,
                )
            },
            hydrateConversation = { resolved, _, peerId -> ResolvedOutgoingChat(resolved.id, resolved, peerId) },
            stageDurableMessage = { _, _, _, _ -> legacyStages++ },
            retryDurableMessage = { _, _, _, _ -> legacyStages++ },
            persistFailedMessage = {},
            commandFacade = DefaultConversationCommandFacade(
                gateway = gateway,
                resolveChat = { chat },
                ownerUserId = { "owner-1" },
                messageId = { "m-1" },
            ),
        )

        val result = facade.enqueue(
            OutgoingMessageCommand(
                ownerUserId = "owner-1",
                optimisticMessage = Message(
                    id = "m-1",
                    chatId = "c1",
                    senderId = "owner-1",
                    content = "hello",
                    type = MessageType.TEXT,
                    timestamp = 1L,
                    status = MessageStatus.SENDING,
                ),
                body = "hello",
                type = MessageType.TEXT,
            ),
        )

        assertTrue(result is OutgoingMessageResult.Staged)
        assertEquals(1, gateway.messages.size)
        assertEquals(0, legacyStages)
    }

    private class RecordingGateway : ConversationMessageStagingGateway {
        val messages = mutableListOf<Message>()

        override suspend fun stage(
            message: Message,
            payload: DecodedContentPayload,
            groupRevision: Long?,
        ): MessagingV2MessageGatewayOutcome {
            messages += message
            return MessagingV2MessageGatewayOutcome.Staged(message)
        }

        override suspend fun retry(
            message: Message,
            payload: DecodedContentPayload,
            groupRevision: Long?,
        ): MessagingV2MessageGatewayOutcome = stage(message, payload, groupRevision)
    }
}
