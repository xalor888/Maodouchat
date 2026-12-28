package com.maodouchat.messaging.v2

import androidx.room.withTransaction
import com.maodouchat.domain.messaging.ContentPayloadCodec
import com.maodouchat.domain.messaging.DecodedContentPayload
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.dao.MessagingV2Dao
import com.maodouchat.data.local.entity.MessageMutationTombstoneEntity
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxState
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MessagingV2Content
import com.maodouchat.core.model.MessagingV2Event
import com.maodouchat.core.model.MessagingV2EventAction
import com.maodouchat.domain.messaging.OutboxIdempotencyPolicy
import com.maodouchat.domain.messaging.OutboxKind
import com.maodouchat.domain.messaging.OutboxRetryGuard
import com.maodouchat.domain.messaging.SenderKeyRequestValidation
import com.maodouchat.domain.messaging.decodeEncryptedAttachmentReference
import com.maodouchat.domain.messaging.deliveryReceiptEvent
import com.maodouchat.domain.messaging.isAttachmentMessageType
import com.maodouchat.domain.messaging.playReceiptEvent
import com.maodouchat.domain.messaging.readReceiptEvent
import com.maodouchat.domain.messaging.receiptMessageId
import com.maodouchat.domain.messaging.senderKeyRequestContent
import com.maodouchat.domain.messaging.senderKeyRequestMessageId
import com.maodouchat.domain.messaging.terminalTombstone
import kotlinx.serialization.json.Json
import java.util.UUID

/** The only application API allowed to create or retry durable v2 outbound commands. */
class MessagingV2Outbox(
    private val database: AppDatabase,
    private val dao: MessagingV2Dao,
    private val ownerUserId: () -> String,
    private val deviceId: () -> Int,
    private val wakeTransport: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }

    suspend fun enqueueText(
        conversationId: String,
        body: String,
        type: String = "TEXT",
        groupRevision: Long? = null,
        messageId: String = UUID.randomUUID().toString(),
    ): String = enqueueContentPayload(
        conversationId = conversationId,
        content = MessagingV2Content(type = type, body = body),
        groupRevision = groupRevision,
        kind = OutboxKind.DATA,
        messageId = messageId,
    )

    suspend fun enqueueContent(
        conversationId: String,
        body: String,
        type: MessageType,
        groupRevision: Long? = null,
        messageId: String = UUID.randomUUID().toString(),
    ): String = enqueueContentPayload(
        conversationId = conversationId,
        content = MessagingV2Content(type = type.name, body = body),
        groupRevision = groupRevision,
        kind = OutboxKind.DATA,
        messageId = messageId,
    )

    suspend fun retryContent(
        conversationId: String,
        body: String,
        type: MessageType,
        groupRevision: Long? = null,
        messageId: String,
    ) {
        val owner = requireOwner()
        val shouldWake = database.withTransaction {
            if (dao.isMessageTerminal(owner, messageId)) {
                false
            } else {
                retryInCurrentTransaction(
                    owner = owner,
                    conversationId = conversationId,
                    messageId = messageId,
                ) {
                    enqueueContentInCurrentTransaction(
                        conversationId = conversationId,
                        body = body,
                        type = type,
                        groupRevision = groupRevision,
                        messageId = messageId,
                    )
                }
                true
            }
        }
        if (shouldWake) wakeTransport()
    }

    internal suspend fun retryContentInCurrentTransaction(
        conversationId: String,
        body: String,
        type: MessageType,
        groupRevision: Long?,
        messageId: String,
    ) {
        retryInCurrentTransaction(
            owner = requireOwner(),
            conversationId = conversationId,
            messageId = messageId,
        ) {
            enqueueContentInCurrentTransaction(conversationId, body, type, groupRevision, messageId)
        }
    }

    suspend fun enqueueEvent(
        conversationId: String,
        event: MessagingV2Event,
        groupRevision: Long? = null,
        messageId: String = UUID.randomUUID().toString(),
        kind: String = OutboxKind.EVENT,
    ): String {
        val tombstone = terminalTombstone(event.action, event.targetMessageId)
        return enqueueContentPayload(
            conversationId = conversationId,
            content = MessagingV2Content(type = "EVENT", event = event),
            groupRevision = groupRevision,
            kind = kind,
            messageId = messageId,
            terminalTargetMessageId = tombstone?.targetMessageId,
            terminalKind = tombstone?.kind,
        )
    }

    suspend fun enqueueReadReceipt(
        conversationId: String,
        throughMessageId: String,
        groupRevision: Long? = null,
    ): String = enqueueReceipt(
        owner = requireOwner(),
        conversationId = conversationId,
        action = MessagingV2EventAction.READ_RECEIPT,
        targetMessageId = throughMessageId,
        event = readReceiptEvent(throughMessageId),
        groupRevision = groupRevision,
    )

    suspend fun enqueuePlayReceipt(
        conversationId: String,
        messageId: String,
        groupRevision: Long? = null,
    ): String = enqueueReceipt(
        owner = requireOwner(),
        conversationId = conversationId,
        action = MessagingV2EventAction.PLAY_RECEIPT,
        targetMessageId = messageId,
        event = playReceiptEvent(messageId),
        groupRevision = groupRevision,
    )

    suspend fun enqueueAttachmentReference(
        conversationId: String,
        type: MessageType,
        referencePayload: String,
        groupRevision: Long? = null,
        messageId: String = UUID.randomUUID().toString(),
    ): String {
        require(isAttachmentMessageType(type)) { "messaging_v2_attachment_type_invalid" }
        return enqueueContentPayload(
            conversationId = conversationId,
            content = MessagingV2Content(
                type = type.name,
                body = referencePayload,
                attachmentIds = listOfNotNull(
                    decodeEncryptedAttachmentReference(referencePayload)?.attachmentId,
                ),
            ),
            groupRevision = groupRevision,
            kind = OutboxKind.DATA,
            messageId = messageId,
        )
    }

    suspend fun enqueueSenderKeyDistribution(
        conversationId: String,
        distributionEnvelope: String,
        groupRevision: Long,
        messageId: String = UUID.randomUUID().toString(),
    ): String = enqueueContentPayload(
        conversationId = conversationId,
        content = MessagingV2Content(type = MessageType.SK_DIST.name, body = distributionEnvelope),
        groupRevision = groupRevision,
        kind = OutboxKind.SENDER_KEY,
        messageId = messageId,
    )

    suspend fun enqueueSenderKeyRequest(
        conversationId: String,
        requestedSenderUserId: String,
        groupRevision: Long,
        failedMessageId: String,
    ): String {
        val problem = SenderKeyRequestValidation.validate(
            requestedSenderUserId = requestedSenderUserId,
            groupRevision = groupRevision,
            failedMessageId = failedMessageId,
        )
        require(problem != SenderKeyRequestValidation.Problem.SENDER_MISSING) { "messaging_v2_key_request_sender_missing" }
        require(problem != SenderKeyRequestValidation.Problem.REVISION_MISSING) { "messaging_v2_key_request_revision_missing" }
        require(problem != SenderKeyRequestValidation.Problem.MESSAGE_MISSING) { "messaging_v2_key_request_message_missing" }
        val owner = requireOwner()
        return enqueuePayload(
            owner = owner,
            conversationId = conversationId,
            payload = encodeContent(
                senderKeyRequestContent(
                    requestedSenderUserId = requestedSenderUserId,
                    failedMessageId = failedMessageId,
                ),
            ),
            clientTimestamp = clock(),
            groupRevision = groupRevision,
            kind = OutboxKind.KEY_REQUEST,
            messageId = senderKeyRequestMessageId(
                conversationId = conversationId,
                requestedSenderUserId = requestedSenderUserId,
                groupRevision = groupRevision,
                failedMessageId = failedMessageId,
                owner = owner,
                deviceId = deviceId(),
            ),
        )
    }

    internal suspend fun enqueueDeliveryReceipt(envelope: MessagingV2InboxEntity) {
        val owner = ownerUserId().takeIf(String::isNotBlank) ?: return
        enqueueReceipt(
            owner = owner,
            conversationId = envelope.conversationId,
            action = MessagingV2EventAction.DELIVERY_RECEIPT,
            targetMessageId = envelope.messageId,
            event = deliveryReceiptEvent(envelope.messageId),
            groupRevision = envelope.groupRevision,
        )
    }

    private suspend fun enqueueReceipt(
        owner: String,
        conversationId: String,
        action: String,
        targetMessageId: String,
        event: MessagingV2Event,
        groupRevision: Long?,
    ): String = enqueueEvent(
        conversationId = conversationId,
        event = event,
        groupRevision = groupRevision,
        messageId = receiptMessageId(
            action = action,
            targetMessageId = targetMessageId,
            owner = owner,
            deviceId = deviceId(),
        ),
        kind = OutboxKind.RECEIPT,
    )

    private suspend fun enqueueContentPayload(
        conversationId: String,
        content: MessagingV2Content,
        groupRevision: Long?,
        kind: String,
        messageId: String,
        terminalTargetMessageId: String? = null,
        terminalKind: String? = null,
    ): String {
        val owner = requireOwner()
        val payload = encodeContent(content)
        val timestamp = clock()
        val result = database.withTransaction {
            terminalTargetMessageId?.let { targetMessageId ->
                dao.upsertMessageTombstone(
                    MessageMutationTombstoneEntity(
                        ownerUserId = owner,
                        messageId = targetMessageId,
                        conversationId = conversationId,
                        kind = requireNotNull(terminalKind),
                        terminalAt = timestamp,
                    ),
                )
            }
            enqueuePayloadInCurrentTransaction(
                owner = owner,
                conversationId = conversationId,
                payload = payload,
                clientTimestamp = timestamp,
                groupRevision = groupRevision,
                kind = kind,
                messageId = messageId,
            )
        }
        wakeTransport()
        return result
    }

    internal suspend fun retryContentPayloadInCurrentTransaction(
        conversationId: String,
        payload: DecodedContentPayload,
        groupRevision: Long?,
        messageId: String,
    ) {
        retryInCurrentTransaction(
            owner = requireOwner(),
            conversationId = conversationId,
            messageId = messageId,
        ) {
            enqueueContentPayloadInCurrentTransaction(conversationId, payload, groupRevision, messageId)
        }
    }

    internal suspend fun enqueueContentInCurrentTransaction(
        conversationId: String,
        body: String,
        type: MessageType,
        groupRevision: Long?,
        messageId: String,
    ): String = enqueueSerializedContentInCurrentTransaction(
        conversationId = conversationId,
        content = MessagingV2Content(type = type.name, body = body),
        groupRevision = groupRevision,
        messageId = messageId,
    )

    internal suspend fun enqueueContentPayloadInCurrentTransaction(
        conversationId: String,
        payload: DecodedContentPayload,
        groupRevision: Long?,
        messageId: String,
    ): String = enqueueSerializedContentInCurrentTransaction(
        conversationId = conversationId,
        content = ContentPayloadCodec.encode(payload),
        groupRevision = groupRevision,
        messageId = messageId,
    )

    internal fun wakeAfterCommit() = wakeTransport()

    private suspend fun retryInCurrentTransaction(
        owner: String,
        conversationId: String,
        messageId: String,
        enqueueIfMissing: suspend () -> Unit,
    ) {
        val existing = dao.getOutbox(messageId, owner)
        val decision = OutboxRetryGuard.decide(existing?.conversationId, existing?.kind, conversationId)
        require(decision != OutboxRetryGuard.Decision.CONVERSATION_MISMATCH) { "messaging_v2_retry_conversation_mismatch" }
        require(decision != OutboxRetryGuard.Decision.KIND_MISMATCH) { "messaging_v2_retry_kind_mismatch" }
        if (decision == OutboxRetryGuard.Decision.ENQUEUE) {
            enqueueIfMissing()
            return
        }
        dao.retryOutbox(messageId, owner, clock())
    }

    private suspend fun enqueueSerializedContentInCurrentTransaction(
        conversationId: String,
        content: MessagingV2Content,
        groupRevision: Long?,
        messageId: String,
    ): String = enqueuePayloadInCurrentTransaction(
        owner = requireOwner(),
        conversationId = conversationId,
        payload = encodeContent(content),
        clientTimestamp = clock(),
        groupRevision = groupRevision,
        kind = OutboxKind.DATA,
        messageId = messageId,
    )

    private fun encodeContent(content: MessagingV2Content): String =
        json.encodeToString(MessagingV2Content.serializer(), content)

    private suspend fun enqueuePayload(
        owner: String,
        conversationId: String,
        payload: String,
        clientTimestamp: Long,
        groupRevision: Long?,
        kind: String,
        messageId: String,
    ): String {
        val result = database.withTransaction {
            enqueuePayloadInCurrentTransaction(
                owner = owner,
                conversationId = conversationId,
                payload = payload,
                clientTimestamp = clientTimestamp,
                groupRevision = groupRevision,
                kind = kind,
                messageId = messageId,
            )
        }
        wakeTransport()
        return result
    }

    private suspend fun enqueuePayloadInCurrentTransaction(
        owner: String,
        conversationId: String,
        payload: String,
        clientTimestamp: Long,
        groupRevision: Long?,
        kind: String,
        messageId: String,
    ): String {
        dao.getOutbox(messageId, owner)?.let { existing ->
            require(
                OutboxIdempotencyPolicy.isSameOutbox(
                    existingConversationId = existing.conversationId,
                    existingKind = existing.kind,
                    existingPayload = existing.localPayload,
                    conversationId = conversationId,
                    kind = kind,
                    payload = payload,
                ),
            ) { "messaging_v2_outbox_id_conflict" }
            return messageId
        }
        dao.enqueueOutbox(
            MessagingV2OutboxEntity(
                messageId = messageId,
                ownerUserId = owner,
                conversationId = conversationId,
                kind = kind,
                localPayload = payload,
                clientTimestamp = clientTimestamp,
                groupRevision = groupRevision,
                state = MessagingV2OutboxState.QUEUED,
            ),
        )
        return messageId
    }

    internal fun currentOwnerUserId(): String = requireOwner()

    private fun requireOwner(): String =
        ownerUserId().takeIf(String::isNotBlank) ?: error("messaging_v2_owner_missing")

}
