package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.DefaultOutgoingConversationResolver
import kotlinx.coroutines.CancellationException

data class ResolvedOutgoingChat(
    val chatId: String,
    val chat: Chat,
    val peerId: String?,
)

class ChatOutgoingFacade(
    getCachedConversation: suspend (String) -> Chat?,
    fetchConversations: suspend (String) -> List<Chat>,
    createDirectConversation: suspend (String, String, Boolean) -> Chat,
    cacheConversation: suspend (Chat) -> Unit,
    ensureLocalCryptoReady: suspend (String, String) -> Boolean,
    isBotUserId: (String) -> Boolean,
    private val isOwnerSessionCurrent: (String) -> Boolean,
    errors: OutgoingConversationErrors,
    private val currentRequest: () -> OutgoingConversationRequest,
    private val hydrateConversation: suspend (Chat, String, String?) -> ResolvedOutgoingChat,
    private val stageDurableMessage: suspend (Message, Long?, String, MessageType) -> Unit,
    private val retryDurableMessage: suspend (Message, Long?, String, MessageType) -> Unit,
    persistFailedMessage: suspend (Message) -> Unit,
    onConvergenceWarning: (String, Throwable) -> Unit = { _, _ -> },
    currentOwnerUserId: (() -> String)? = null,
    currentAuthToken: (() -> String)? = null,
    findCachedDirectConversation: (suspend (peerUserId: String) -> Chat?)? = null,
    createOfflineDirectConversation: (suspend (ownerUserId: String, peerUserId: String, isSecret: Boolean) -> Chat)? = null,
    val commandFacade: DefaultConversationCommandFacade? = null,
) {
    val resolver = DefaultOutgoingConversationResolver(
        getCachedConversation = getCachedConversation,
        fetchConversations = fetchConversations,
        createDirectConversation = createDirectConversation,
        cacheConversation = cacheConversation,
        ensureLocalCryptoReady = ensureLocalCryptoReady,
        isBotUserId = isBotUserId,
        isOwnerSessionCurrent = isOwnerSessionCurrent,
        errors = errors,
        currentOwnerUserId = currentOwnerUserId,
        currentAuthToken = currentAuthToken,
        findCachedDirectConversation = findCachedDirectConversation,
        createOfflineDirectConversation = createOfflineDirectConversation,
    )

    private val coordinator = OutgoingMessageCoordinator(
        resolveConversation = {
            val resolved = resolve().getOrThrow()
            OutgoingConversationContext(
                conversationId = resolved.chatId,
                groupRevision = resolved.chat.memberRevision.takeIf { resolved.chat.isGroup },
                isGroup = resolved.chat.isGroup,
                peerUserId = resolved.peerId,
            )
        },
        stageDurableMessage = { message, groupRevision, body, type ->
            stageDurable(message, groupRevision, body, type, retry = false)
        },
        retryDurableMessage = { message, groupRevision, body, type ->
            stageDurable(message, groupRevision, body, type, retry = true)
        },
        persistFailedMessage = persistFailedMessage,
        isOwnerSessionCurrent = isOwnerSessionCurrent,
        onConvergenceWarning = onConvergenceWarning,
    )

    private suspend fun stageDurable(
        message: Message,
        groupRevision: Long?,
        body: String,
        type: MessageType,
        retry: Boolean,
    ) {
        val facade = commandFacade
        if (facade == null) {
            if (retry) {
                retryDurableMessage(message, groupRevision, body, type)
            } else {
                stageDurableMessage(message, groupRevision, body, type)
            }
            return
        }
        val outcome = facade.stageMessage(
            message = message,
            payload = ContentPayloadCodec.fromLegacyMessage(message, body, type),
            groupRevision = groupRevision,
            // 首次发送以乐观消息 id 作为幂等键；重试沿用消息 id 本身，不能再被幂等台账短路。
            idempotencyKey = if (retry) "" else message.id,
            retry = retry,
        )
        if (outcome !is ConversationCommandOutcome.Staged) {
            throw IllegalStateException("outgoing_command_rejected")
        }
    }

    suspend fun resolve(): Result<ResolvedOutgoingChat> = try {
        val request = currentRequest()
        val resolved = resolver.resolve(request).getOrThrow()
        Result.success(hydrateConversation(resolved.conversation, request.ownerUserId, resolved.peerUserId))
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun resolveChatId(): Result<String> = resolve().map { it.chatId }

    suspend fun enqueue(
        command: OutgoingMessageCommand,
        onDurableCommit: () -> Unit = {},
        onDurableFailure: () -> Unit = {},
        afterDurableCommit: suspend (OutgoingConversationContext, Message) -> Unit = { _, _ -> },
    ): OutgoingMessageResult = coordinator.enqueue(
        command = command,
        onDurableCommit = onDurableCommit,
        onDurableFailure = onDurableFailure,
        afterDurableCommit = afterDurableCommit,
    )

    suspend fun retry(command: OutgoingMessageCommand): OutgoingMessageResult = coordinator.retry(command)
}
