package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.MarkdownDetectionPolicy
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.DecodedContentPayload
import java.util.UUID


/**
 * Injectable message command API for conversation entry points.
 *
 * It owns content normalization, terminal tombstone handling, and privacy admission. Existing UI
 * adapters may retain their direct gateway use while they migrate to this API.
 */
class DefaultConversationCommandFacade(
    private val gateway: ConversationMessageStagingGateway,
    private val privacyPolicy: ConversationCommandPrivacyPolicy = ConversationCommandPrivacyPolicy(),
    private val resolveChat: (suspend (conversationId: String) -> Chat?)? = null,
    private val getMessage: (suspend (messageId: String) -> Message?)? = null,
    private val ownerUserId: () -> String = { "" },
    private val messageId: () -> String = { "m_${UUID.randomUUID()}" },
    private val now: () -> Long = System::currentTimeMillis,
    private val idempotencyStore: SendIdempotencyStore = InMemorySendIdempotencyStore(),
) : ConversationCommandFacade {
    override suspend fun send(command: SendMessageCommand): SendMessageResult {
        val (body, type, meta) = mapContentPayload(command.content)
        if (body.isBlank() && type != MessageType.STICKER) {
            return SendMessageResult.Failure(SendFailureReason.VALIDATION)
        }
        val chat = resolveChat?.invoke(command.conversationId)
            ?: Chat(id = command.conversationId)
        val owner = ownerUserId()
        val claim = claimSend(
            ownerUserId = owner,
            idempotencyKey = command.idempotencyKey,
            conversationId = chat.id,
            body = body,
            type = type,
        )
        if (claim is SendIdempotencyClaim.Existing) {
            return SendMessageResult.Success(claim.record.localMessageId, durableCommitted = true)
        }
        val id = (claim as? SendIdempotencyClaim.Owned)?.record?.localMessageId ?: messageId()
        val outcome = try {
            stage(
                capability = ConversationCapability.SEND_TEXT,
                privacy = ConversationPrivacyContext(isSecret = chat.isSecret),
                message = Message(
                    id = id,
                    chatId = chat.id,
                    senderId = owner,
                    content = body,
                    type = type,
                    timestamp = now(),
                    status = MessageStatus.SENDING,
                    meta = meta,
                ),
                payload = DecodedContentPayload(type = type, body = body, metadata = meta),
                groupRevision = chat.memberRevision.takeIf { chat.isGroup && it > 0L },
            )
        } catch (error: Exception) {
            releaseIfKey(owner, command.idempotencyKey)
            throw error
        }
        return when (outcome) {
            is ConversationCommandOutcome.Staged -> {
                SendMessageResult.Success(outcome.message.id, durableCommitted = true)
            }
            is ConversationCommandOutcome.Rejected -> {
                releaseIfKey(owner, command.idempotencyKey)
                when (outcome.reason) {
                    ConversationCommandRejection.EMPTY_TEXT -> SendMessageResult.Failure(SendFailureReason.VALIDATION)
                    ConversationCommandRejection.TERMINAL_MESSAGE -> SendMessageResult.Failure(SendFailureReason.PERMANENT)
                    else -> SendMessageResult.Failure(SendFailureReason.NOT_READY)
                }
            }
        }
    }

    override suspend fun retry(localMessageId: String): SendMessageResult {
        val message = getMessage?.invoke(localMessageId)
            ?: return SendMessageResult.Failure(SendFailureReason.NOT_READY)
        val chat = resolveChat?.invoke(message.chatId)
            ?: Chat(id = message.chatId)
        return when (val outcome = retry(chat, message)) {
            is ConversationCommandOutcome.Staged -> SendMessageResult.Success(outcome.message.id, durableCommitted = true)
            is ConversationCommandOutcome.Rejected -> when (outcome.reason) {
                ConversationCommandRejection.TERMINAL_MESSAGE -> SendMessageResult.Failure(SendFailureReason.PERMANENT)
                else -> SendMessageResult.Failure(SendFailureReason.NOT_READY)
            }
        }
    }

    override suspend fun cancel(localMessageId: String): Boolean {
        return gateway.cancel(localMessageId)
    }

    suspend fun sendText(
        chat: Chat,
        ownerUserId: String,
        text: String,
        metadata: MessageMeta = MessageMeta(),
        privacy: ConversationPrivacyContext = ConversationPrivacyContext(isSecret = chat.isSecret),
        idempotencyKey: String = "",
    ): ConversationCommandOutcome {
        val normalized = text.trim()
        if (normalized.isBlank()) return ConversationCommandOutcome.Rejected(ConversationCommandRejection.EMPTY_TEXT)
        val type = if (MarkdownDetectionPolicy.looksLikeMarkdown(normalized)) {
            MessageType.MARKDOWN
        } else {
            MessageType.TEXT
        }
        val messageMeta = metadata.copy(markdown = type == MessageType.MARKDOWN)
        val claim = claimSend(
            ownerUserId = ownerUserId,
            idempotencyKey = idempotencyKey,
            conversationId = chat.id,
            body = normalized,
            type = type,
        )
        if (claim is SendIdempotencyClaim.Existing) {
            return ConversationCommandOutcome.Staged(claim.record.toMessage(ownerUserId, messageMeta))
        }
        val id = (claim as? SendIdempotencyClaim.Owned)?.record?.localMessageId ?: messageId()
        return try {
            stage(
                capability = ConversationCapability.SEND_TEXT,
                privacy = privacy,
                message = Message(
                    id = id,
                    chatId = chat.id,
                    senderId = ownerUserId,
                    content = normalized,
                    type = type,
                    timestamp = now(),
                    status = MessageStatus.SENDING,
                    meta = messageMeta,
                ),
                payload = DecodedContentPayload(
                    type = type,
                    body = normalized,
                    metadata = messageMeta,
                ),
                groupRevision = chat.memberRevision.takeIf { chat.isGroup && it > 0L },
            ).also { outcome ->
                if (outcome is ConversationCommandOutcome.Rejected) {
                    releaseIfKey(ownerUserId, idempotencyKey)
                }
            }
        } catch (error: Exception) {
            releaseIfKey(ownerUserId, idempotencyKey)
            throw error
        }
    }

    suspend fun sendInline(
        chat: Chat,
        ownerUserId: String,
        content: String,
        type: MessageType,
        metadata: MessageMeta = MessageMeta(),
        privacy: ConversationPrivacyContext = ConversationPrivacyContext(isSecret = chat.isSecret),
        idempotencyKey: String = "",
    ): ConversationCommandOutcome {
        val claim = claimSend(
            ownerUserId = ownerUserId,
            idempotencyKey = idempotencyKey,
            conversationId = chat.id,
            body = content,
            type = type,
        )
        if (claim is SendIdempotencyClaim.Existing) {
            return ConversationCommandOutcome.Staged(claim.record.toMessage(ownerUserId, metadata))
        }
        val id = (claim as? SendIdempotencyClaim.Owned)?.record?.localMessageId ?: messageId()
        return try {
            stage(
                capability = ConversationCapability.SEND_TEXT,
                privacy = privacy,
                message = Message(
                    id = id,
                    chatId = chat.id,
                    senderId = ownerUserId,
                    content = content,
                    type = type,
                    timestamp = now(),
                    status = MessageStatus.SENDING,
                    meta = metadata,
                ),
                payload = DecodedContentPayload(
                    type = type,
                    body = content,
                    metadata = metadata,
                ),
                groupRevision = chat.memberRevision.takeIf { chat.isGroup && it > 0L },
            ).also { outcome ->
                if (outcome is ConversationCommandOutcome.Rejected) {
                    releaseIfKey(ownerUserId, idempotencyKey)
                }
            }
        } catch (error: Exception) {
            releaseIfKey(ownerUserId, idempotencyKey)
            throw error
        }
    }

    /**
     * 主聊天 `ChatOutgoingFacade` 的统一落库入口：保留乐观消息 id，
     * 但全部经过同一套隐私准入与持久化幂等台账。
     */
    suspend fun stageMessage(
        message: Message,
        payload: DecodedContentPayload,
        groupRevision: Long?,
        idempotencyKey: String,
        retry: Boolean = false,
        privacy: ConversationPrivacyContext? = null,
    ): ConversationCommandOutcome {
        val claim = claimSend(
            ownerUserId = message.senderId,
            idempotencyKey = idempotencyKey,
            conversationId = message.chatId,
            body = payload.body,
            type = payload.type,
        )
        if (claim is SendIdempotencyClaim.Existing) {
            return ConversationCommandOutcome.Staged(
                claim.record.toMessage(message.senderId, message.parsedMeta()),
            )
        }
        val stagedMessage = (claim as? SendIdempotencyClaim.Owned)
            ?.let { message.copy(id = it.record.localMessageId) }
            ?: message
        val effectivePrivacy = privacy ?: ConversationPrivacyContext(
            isSecret = resolveChat?.invoke(stagedMessage.chatId)?.isSecret == true,
        )
        return try {
            stage(
                capability = if (retry) ConversationCapability.RETRY_MESSAGE else ConversationCapability.SEND_TEXT,
                privacy = effectivePrivacy,
                message = stagedMessage,
                payload = payload,
                groupRevision = groupRevision,
                retry = retry,
            ).also { outcome ->
                if (outcome is ConversationCommandOutcome.Rejected) {
                    releaseIfKey(message.senderId, idempotencyKey)
                }
            }
        } catch (error: Exception) {
            releaseIfKey(message.senderId, idempotencyKey)
            throw error
        }
    }

    private suspend fun claimSend(
        ownerUserId: String,
        idempotencyKey: String,
        conversationId: String,
        body: String,
        type: MessageType,
        localMessageId: String? = null,
    ): SendIdempotencyClaim? {
        if (idempotencyKey.isBlank()) return null
        val record = SendIdempotencyRecord(
            ownerUserId = ownerUserId,
            idempotencyKey = idempotencyKey,
            localMessageId = localMessageId ?: messageId(),
            conversationId = conversationId,
            body = body,
            type = type,
            createdAt = now(),
        )
        val claim = idempotencyStore.claim(record)
        if (claim is SendIdempotencyClaim.Owned) {
            idempotencyStore.prune(ownerUserId, MAX_IDEMPOTENCY_ROWS)
        }
        return claim
    }

    private suspend fun releaseIfKey(ownerUserId: String, idempotencyKey: String) {
        if (idempotencyKey.isNotBlank()) {
            idempotencyStore.release(ownerUserId, idempotencyKey)
        }
    }

    private fun SendIdempotencyRecord.toMessage(senderId: String, metadata: MessageMeta): Message =
        Message(
            id = localMessageId,
            chatId = conversationId,
            senderId = senderId,
            content = body,
            type = type,
            timestamp = createdAt,
            status = MessageStatus.SENDING,
            meta = metadata.copy(markdown = type == MessageType.MARKDOWN),
        )

    private fun mapContentPayload(content: ContentPayload): Triple<String, MessageType, MessageMeta> = when (content) {
        is ContentPayload.Text -> {
            val trimmed = content.text.trim()
            val isMd = MarkdownDetectionPolicy.looksLikeMarkdown(trimmed)
            val msgType = if (isMd) MessageType.MARKDOWN else MessageType.TEXT
            val meta = MessageMeta(
                mentions = content.mentions.map { it.userId },
                markdown = isMd,
            )
            Triple(trimmed, msgType, meta)
        }
        is ContentPayload.Reply -> {
            val (innerBody, innerType, innerMeta) = mapContentPayload(content.content)
            Triple(innerBody, innerType, innerMeta.copy(replyToId = content.replyToMessageId))
        }
        is ContentPayload.Attachment -> {
            val msgType = when (content.kind) {
                AttachmentKind.IMAGE -> MessageType.IMAGE
                AttachmentKind.VIDEO -> MessageType.VIDEO
                AttachmentKind.VOICE -> MessageType.VOICE
                AttachmentKind.FILE -> MessageType.FILE
                AttachmentKind.STICKER -> MessageType.STICKER
                AttachmentKind.GIF -> MessageType.GIF
                AttachmentKind.LOCATION -> MessageType.LOCATION
                AttachmentKind.CONTACT -> MessageType.TEXT
            }
            val meta = MessageMeta(
                attachmentId = content.attachmentId,
                fileName = content.fileName,
                fileSizeBytes = content.sizeBytes,
                fileMimeType = content.mimeType,
                voiceDurationMs = content.durationMs,
            )
            Triple(content.attachmentId, msgType, meta)
        }
        is ContentPayload.Location -> {
            Triple("${content.latitude},${content.longitude}", MessageType.LOCATION, MessageMeta())
        }
        is ContentPayload.Contact -> {
            Triple(content.userId, MessageType.TEXT, MessageMeta())
        }
        is ContentPayload.Poll -> {
            Triple(content.pollId, MessageType.TEXT, MessageMeta())
        }
        is ContentPayload.SystemEvent -> {
            Triple(content.data ?: content.eventType, MessageType.SYSTEM, MessageMeta())
        }
        is ContentPayload.Unknown -> {
            Triple(content.rawPayload, MessageType.TEXT, MessageMeta())
        }
    }


    suspend fun retry(
        chat: Chat,
        message: Message,
        privacy: ConversationPrivacyContext = ConversationPrivacyContext(isSecret = chat.isSecret),
    ): ConversationCommandOutcome = stage(
        capability = ConversationCapability.RETRY_MESSAGE,
        privacy = privacy,
        message = message,
        payload = DecodedContentPayload(
            type = message.type,
            body = message.parsedContent(),
            metadata = message.parsedMeta(),
        ),
        groupRevision = chat.memberRevision.takeIf { chat.isGroup && it > 0L },
        retry = true,
    )

    suspend fun forwardText(
        target: Chat,
        ownerUserId: String,
        source: Message,
        sourceName: String?,
        idempotencyKey: String = "",
        privacy: ConversationPrivacyContext = ConversationPrivacyContext(isSecret = target.isSecret),
    ): ConversationCommandOutcome {
        val body = source.parsedContent()
        val sourceMeta = source.parsedMeta()
        val metadata = ForwardMetaPolicy.scrub(sourceMeta, sourceName)
        val requestedId = if (idempotencyKey.isBlank()) {
            messageId()
        } else {
            "m_" + UUID.nameUUIDFromBytes(idempotencyKey.toByteArray(Charsets.UTF_8))
                .toString()
                .replace("-", "")
        }
        val claim = claimSend(
            ownerUserId = ownerUserId,
            idempotencyKey = idempotencyKey,
            conversationId = target.id,
            body = body,
            type = source.type,
            localMessageId = requestedId,
        )
        if (claim is SendIdempotencyClaim.Existing) {
            return ConversationCommandOutcome.Staged(claim.record.toMessage(ownerUserId, metadata))
        }
        val id = (claim as? SendIdempotencyClaim.Owned)?.record?.localMessageId ?: requestedId
        return try {
            stage(
                capability = ConversationCapability.FORWARD,
                privacy = privacy,
                message = Message(
                    id = id,
                    chatId = target.id,
                    senderId = ownerUserId,
                    content = body,
                    type = source.type,
                    timestamp = now(),
                    status = MessageStatus.SENDING,
                    meta = metadata,
                ),
                payload = DecodedContentPayload(
                    type = source.type,
                    body = body,
                    metadata = metadata,
                ),
                groupRevision = target.memberRevision.takeIf { target.isGroup && it > 0L },
            ).also { outcome ->
                if (outcome is ConversationCommandOutcome.Rejected) {
                    releaseIfKey(ownerUserId, idempotencyKey)
                }
            }
        } catch (error: Exception) {
            releaseIfKey(ownerUserId, idempotencyKey)
            throw error
        }
    }

    suspend fun stageScheduledText(
        chat: Chat,
        ownerUserId: String,
        text: String,
        deterministicMessageId: String,
        privacy: ConversationPrivacyContext = ConversationPrivacyContext(isSecret = chat.isSecret),
    ): ConversationCommandOutcome = stageTextWithId(
        capability = ConversationCapability.SCHEDULE,
        chat = chat,
        ownerUserId = ownerUserId,
        text = text,
        deterministicMessageId = deterministicMessageId,
        privacy = privacy,
    )

    suspend fun stageQuickReply(
        chat: Chat,
        ownerUserId: String,
        text: String,
        privacy: ConversationPrivacyContext = ConversationPrivacyContext(isSecret = chat.isSecret),
    ): ConversationCommandOutcome = stageTextWithId(
        capability = ConversationCapability.QUICK_REPLY,
        chat = chat,
        ownerUserId = ownerUserId,
        text = text,
        deterministicMessageId = messageId(),
        privacy = privacy,
    )

    private suspend fun stageTextWithId(
        capability: ConversationCapability,
        chat: Chat,
        ownerUserId: String,
        text: String,
        deterministicMessageId: String,
        privacy: ConversationPrivacyContext,
    ): ConversationCommandOutcome {
        val normalized = text.trim()
        if (normalized.isBlank()) return ConversationCommandOutcome.Rejected(ConversationCommandRejection.EMPTY_TEXT)
        val type = if (MarkdownDetectionPolicy.looksLikeMarkdown(normalized)) {
            MessageType.MARKDOWN
        } else {
            MessageType.TEXT
        }
        val metadata = MessageMeta(markdown = type == MessageType.MARKDOWN)
        return stage(
            capability = capability,
            privacy = privacy,
            message = Message(
                id = deterministicMessageId,
                chatId = chat.id,
                senderId = ownerUserId,
                content = normalized,
                type = type,
                timestamp = now(),
                status = MessageStatus.SENDING,
                meta = metadata,
            ),
            payload = DecodedContentPayload(type = type, body = normalized, metadata = metadata),
            groupRevision = chat.memberRevision.takeIf { chat.isGroup && it > 0L },
        )
    }

    private suspend fun stage(
        capability: ConversationCapability,
        privacy: ConversationPrivacyContext,
        message: Message,
        payload: DecodedContentPayload,
        groupRevision: Long?,
        retry: Boolean = false,
    ): ConversationCommandOutcome {
        when (val decision = privacyPolicy.evaluate(capability, privacy)) {
            ConversationPrivacyDecision.Allowed -> Unit
            is ConversationPrivacyDecision.Rejected -> return ConversationCommandOutcome.Rejected(
                decision.reason.toCommandRejection(),
            )
        }
        return when (
            val staged = if (retry) gateway.retry(message, payload, groupRevision)
            else gateway.stage(message, payload, groupRevision)
        ) {
            is MessagingV2MessageGatewayOutcome.Staged -> ConversationCommandOutcome.Staged(staged.message)
            is MessagingV2MessageGatewayOutcome.Rejected.TerminalTombstone -> {
                ConversationCommandOutcome.Rejected(ConversationCommandRejection.TERMINAL_MESSAGE)
            }
        }
    }

    private fun ConversationPrivacyRejection.toCommandRejection(): ConversationCommandRejection = when (this) {
        ConversationPrivacyRejection.SECRET_CONVERSATION -> ConversationCommandRejection.SECRET_CONVERSATION
        ConversationPrivacyRejection.LOCKED_CONVERSATION -> ConversationCommandRejection.LOCKED_CONVERSATION
    }

    private companion object {
        const val MAX_IDEMPOTENCY_ROWS = 512
    }
}
