package com.maodouchat.messaging.v2

import androidx.room.withTransaction
import com.maodouchat.domain.messaging.ContentPayloadCodec
import com.maodouchat.domain.messaging.DecodedContentPayload
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.messaging.ConversationMessageStagingGateway
import com.maodouchat.domain.messaging.MessagingV2MessageGatewayOutcome
import com.maodouchat.watermark.OutboundTextWatermarkPolicy

/**
 * Application boundary for user-visible v2 messages.
 *
 * A message becomes durable locally before it is handed to the encrypted outbox. Screens may
 * still decide optimistic UI and error presentation, but do not reimplement persistence/enqueue
 * ordering. New callers use typed [DecodedContentPayload] and explicit [MessagingV2MessageGatewayOutcome].
 *
 * When [watermarkPolicy] is provided and enabled, the optional `mw/1` text watermark (and, on the
 * first message per `(chatId, kid)`, the `kw/1` key distribution frame) is applied **only to the
 * outbound outbox payload body**, never to the local [Message.content] written by
 * [LocalMessageStore.insertMessage] or indexed by [indexMessage]. This keeps local display, copy,
 * edit, and FTS search free of zero-width characters while stamping outbound wire text.
 */
class MessagingV2MessageGateway(
    private val database: AppDatabase,
    private val messageStore: LocalMessageStore,
    private val outbox: MessagingV2Outbox,
    private val indexMessage: suspend (Message) -> Unit = {},
    private val watermarkPolicy: OutboundTextWatermarkPolicy? = null,
) : ConversationMessageStagingGateway {
    override suspend fun stage(
        message: Message,
        payload: DecodedContentPayload,
        groupRevision: Long?,
    ): MessagingV2MessageGatewayOutcome {
        val normalized = ContentPayloadCodec.normalizeLocalMessage(message)
        val owner = outbox.currentOwnerUserId()
        val (outboundPayload, markDistributed) = applyOutboundWatermark(normalized, payload, owner)
        val staged = database.withTransaction {
            if (database.messagingV2Dao().isMessageTerminal(owner, normalized.id)) {
                false
            } else {
                messageStore.insertMessage(normalized)
                outbox.enqueueContentPayloadInCurrentTransaction(
                    conversationId = normalized.chatId,
                    payload = outboundPayload,
                    groupRevision = groupRevision,
                    messageId = normalized.id,
                )
                true
            }
        }
        if (!staged) return MessagingV2MessageGatewayOutcome.Rejected.TerminalTombstone(normalized.id)
        markDistributed()
        runCatching { indexMessage(normalized) }
        outbox.wakeAfterCommit()
        return MessagingV2MessageGatewayOutcome.Staged(normalized)
    }

    override suspend fun retry(
        message: Message,
        payload: DecodedContentPayload,
        groupRevision: Long?,
    ): MessagingV2MessageGatewayOutcome {
        val normalized = ContentPayloadCodec.normalizeLocalMessage(message)
        val owner = outbox.currentOwnerUserId()
        val (outboundPayload, markDistributed) = applyOutboundWatermark(normalized, payload, owner)
        val staged = database.withTransaction {
            if (database.messagingV2Dao().isMessageTerminal(owner, normalized.id)) {
                false
            } else {
                messageStore.insertMessage(normalized)
                outbox.retryContentPayloadInCurrentTransaction(
                    conversationId = normalized.chatId,
                    payload = outboundPayload,
                    groupRevision = groupRevision,
                    messageId = normalized.id,
                )
                true
            }
        }
        if (!staged) return MessagingV2MessageGatewayOutcome.Rejected.TerminalTombstone(normalized.id)
        markDistributed()
        outbox.wakeAfterCommit()
        return MessagingV2MessageGatewayOutcome.Staged(normalized)
    }

    private fun applyOutboundWatermark(
        normalized: Message,
        payload: DecodedContentPayload,
        owner: String,
    ): Pair<DecodedContentPayload, () -> Unit> {
        val policy = watermarkPolicy ?: return payload to {}
        val senderId = normalized.senderId.ifBlank { owner }
        val result = policy.embedDeferred(payload.body, payload.type, senderId, normalized.chatId)
        val outbound = if (result.body == payload.body) payload else payload.copy(body = result.body)
        return outbound to result.markDistributed
    }

    override suspend fun cancel(messageId: String): Boolean {
        val owner = outbox.currentOwnerUserId()
        return database.withTransaction {
            val cancelled = database.messagingV2Dao().cancelOutboxMessage(owner, messageId)
            if (cancelled > 0) {
                database.messageDao().updateMessageStatus(messageId, MessageStatus.FAILED.name)
                true
            } else {
                false
            }
        }
    }

    /** Explicit-outcome API for new callers. */
    suspend fun stageAndEnqueueOutcome(
        message: Message,
        groupRevision: Long? = null,
        body: String = message.content,
        type: MessageType = message.type,
    ): MessagingV2MessageGatewayOutcome = stage(
        message = message,
        payload = ContentPayloadCodec.fromLegacyMessage(message, body, type),
        groupRevision = groupRevision,
    )

    /** Compatibility adapter retained while existing callers migrate to [stageAndEnqueueOutcome]. */
    suspend fun stageAndEnqueue(
        message: Message,
        groupRevision: Long? = null,
        body: String = message.content,
        type: MessageType = message.type,
    ): Boolean = stageAndEnqueueOutcome(message, groupRevision, body, type) is MessagingV2MessageGatewayOutcome.Staged

    /** Explicit-outcome API for new callers. */
    suspend fun retryOutcome(
        message: Message,
        groupRevision: Long? = null,
        body: String = message.content,
        type: MessageType = message.type,
    ): MessagingV2MessageGatewayOutcome = retry(
        message = message,
        payload = ContentPayloadCodec.fromLegacyMessage(message, body, type),
        groupRevision = groupRevision,
    )

    /** Compatibility adapter retained while existing callers migrate to [retryOutcome]. */
    suspend fun retry(
        message: Message,
        groupRevision: Long? = null,
        body: String = message.content,
        type: MessageType = message.type,
    ): Boolean = retryOutcome(message, groupRevision, body, type) is MessagingV2MessageGatewayOutcome.Staged
}
