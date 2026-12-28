package com.maodouchat.server.messaging.v2

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.model.MessageResponse
import com.maodouchat.server.repository.recordServiceMessageSyncEventsInTx
import kotlinx.serialization.encodeToString
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID

suspend fun ServiceMessagePublisher.enqueueServiceMessage(
    message: MessageResponse,
    recipientUserIds: Set<String>,
): SendMessageV2Result = serverTransaction {
    enqueueServiceMessageInTransaction(message, recipientUserIds)
}

/**
 * Inserts the V2 transport record, device mailbox rows, and Phase 4 unified
 * sync event (`user_events`) in the caller's existing database transaction.
 * Service content publishers use this to make content visibility, mailbox
 * delivery, and `pts` event pointers one atomic commitment.
 *
 * Sync event rules:
 * - Only runs on initial insert of a new visible service message
 *   (`recordClass = MESSAGE`). Idempotent replays return early above with
 *   `idempotentReplay = true` and emit no duplicate event.
 * - Uses `deliveredRecipientUserIds` (derived from `eligibleRecipients`, which
 *   is already constrained to `participantIds - senderId` and the caller's
 *   block/exclusion-filtered `recipientUserIds`, and further matched to
 *   `CONFIRMED` Signal devices) — never raw `chat_participants` — so blocked
 *   or excluded users in direct chats never receive a pointer event, and zero
 *   rows are emitted if no recipient is deliverable.
 * - Groups and channels (`Chats.isGroup` or `chatType` in `GROUP`/`CHANNEL`)
 *   write one `GROUP_MESSAGE` sentinel row (`user_id = "*"`, O(1) fanout).
 * - Service mutation events (`EDIT`/`DELETE`/`REACTION_SET` and system
 *   `DELETE`) go through `enqueueServiceEvent` (`recordClass = EVENT`) or
 *   `ServiceMessageMutations` and intentionally do not write `user_events`.
 */
internal fun ServiceMessagePublisher.enqueueServiceMessageInTransaction(
    message: MessageResponse,
    recipientUserIds: Set<String>,
): SendMessageV2Result {
    require(message.senderId.startsWith("bot_")) { "service_sender_not_bot" }
    val serviceContent = json.encodeToString(
        ServiceMessagingV2Content(
            type = message.type,
            body = message.content,
        ),
    )
    val requestDigest = digestService(message, serviceContent)
    return enqueueServiceRecordInTx(
        id = message.id,
        conversationId = message.chatId,
        senderUserId = message.senderId,
        clientTimestamp = message.timestamp,
        recordClass = MessagingV2RecordClass.MESSAGE,
        serviceContent = serviceContent,
        requestDigest = requestDigest,
        recipientUserIds = recipientUserIds,
        allowSystemSender = false,
        recordSyncEvents = true,
    )
}

internal fun ServiceMessagePublisher.enqueueServiceRecordInTx(
    id: String,
    conversationId: String,
    senderUserId: String,
    clientTimestamp: Long,
    recordClass: String,
    serviceContent: String,
    requestDigest: String,
    recipientUserIds: Set<String>,
    allowSystemSender: Boolean,
    recordSyncEvents: Boolean,
): SendMessageV2Result {
    val now = clock()
    val chat = Chats.selectAll()
        .where { Chats.id eq conversationId }
        .forUpdate()
        .firstOrNull()
        ?: throw MessagingV2ConversationNotFoundException()
    val participantIds = ChatParticipants
        .select(ChatParticipants.userId)
        .where { ChatParticipants.chatId eq conversationId }
        .mapTo(linkedSetOf()) { it[ChatParticipants.userId] }
    val isAllowedSystem = allowSystemSender && senderUserId == ServiceMessagePublisher.SYSTEM_SENDER_ID
    if (!isAllowedSystem && senderUserId !in participantIds) throw MessagingV2NotParticipantException()

    val existing = MessagingV2Messages.selectAll()
        .where { MessagingV2Messages.id eq id }
        .forUpdate()
        .firstOrNull()
    if (existing != null) {
        if (
            existing[MessagingV2Messages.senderUserId] != senderUserId ||
            existing[MessagingV2Messages.conversationId] != conversationId ||
            existing[MessagingV2Messages.kind] != ServiceMessagePublisher.KIND_SERVICE ||
            existing[MessagingV2Messages.requestDigest] != requestDigest
        ) {
            throw MessagingV2DuplicateMessageException()
        }
        val envelopeRows = MessagingV2Envelopes.selectAll()
            .where { MessagingV2Envelopes.messageId eq id }
            .toList()
        return SendMessageV2Result(
            messageId = id,
            serverTimestamp = existing[MessagingV2Messages.serverTimestamp],
            envelopeCount = envelopeRows.size,
            idempotentReplay = true,
            recipientUserIds = envelopeRows.mapTo(linkedSetOf()) {
                it[MessagingV2Envelopes.recipientUserId]
            },
        )
    }

    val eligibleRecipients = participantIds
        .filterTo(linkedSetOf()) { it != senderUserId && it in recipientUserIds }
    val targets = if (eligibleRecipients.isEmpty()) {
        emptyList()
    } else {
        SignalDevices.selectAll().where {
            (SignalDevices.userId inList eligibleRecipients) and
                (SignalDevices.status eq "CONFIRMED")
        }.map {
            DeviceTarget(it[SignalDevices.userId], it[SignalDevices.deviceId])
        }
    }
    MessagingV2Messages.insert {
        it[MessagingV2Messages.id] = id
        it[MessagingV2Messages.conversationId] = conversationId
        it[MessagingV2Messages.senderUserId] = senderUserId
        it[senderDeviceId] = ServiceMessagePublisher.SERVICE_DEVICE_ID
        it[kind] = ServiceMessagePublisher.KIND_SERVICE
        it[MessagingV2Messages.recordClass] = recordClass
        it[groupRevision] = chat[Chats.memberRevision].takeIf { chat[Chats.isGroup] }
        it[MessagingV2Messages.clientTimestamp] = clientTimestamp
        it[serverTimestamp] = now
        it[MessagingV2Messages.requestDigest] = requestDigest
    }
    targets.forEach { target ->
        MessagingV2Envelopes.insert {
            it[MessagingV2Envelopes.id] = UUID.randomUUID().toString()
            it[messageId] = id
            it[recipientUserId] = target.userId
            it[recipientDeviceId] = target.deviceId
            it[ciphertextType] = ServiceMessagePublisher.CIPHERTEXT_SERVICE
            it[ciphertext] = serviceContent
            it[serverTimestamp] = now
            it[acknowledgedAt] = null
        }
    }
    val deliveredRecipientUserIds = targets.mapTo(linkedSetOf()) { it.userId }
    if (recordSyncEvents) {
        val isGroupOrChannel = chat[Chats.isGroup] ||
            chat[Chats.chatType] == ChatType.GROUP ||
            chat[Chats.chatType] == ChatType.CHANNEL
        recordServiceMessageSyncEventsInTx(
            isGroup = isGroupOrChannel,
            conversationId = conversationId,
            messageId = id,
            recipientUserIds = deliveredRecipientUserIds,
            nowMs = now,
        )
    }
    return SendMessageV2Result(
        messageId = id,
        serverTimestamp = now,
        envelopeCount = targets.size,
        idempotentReplay = false,
        recipientUserIds = deliveredRecipientUserIds,
    )
}
