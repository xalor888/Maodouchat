package com.maodouchat.server.messaging.v2

import com.maodouchat.server.db.serverTransaction
import kotlinx.serialization.encodeToString

/**
 * Enqueues a service mutation event (`recordClass = EVENT`: EDIT/DELETE/REACTION_SET
 * or system DELETE) into V2 mailboxes.
 *
 * Intentionally does **not** write `user_events` (`MESSAGE` / `GROUP_MESSAGE`):
 * unified sync message pointers are reserved for newly inserted visible messages
 * (see `enqueueServiceMessageInTransaction`), so clients never receive a pointer
 * that resolves to missing or deleted content.
 */
suspend fun ServiceMessagePublisher.enqueueServiceEvent(
    id: String,
    conversationId: String,
    senderUserId: String,
    clientTimestamp: Long,
    event: ServiceMessagingV2Event,
    recipientUserIds: Set<String>,
): SendMessageV2Result {
    require(senderUserId.startsWith("bot_") || senderUserId == ServiceMessagePublisher.SYSTEM_SENDER_ID) {
        "service_sender_not_trusted"
    }
    require(event.targetMessageId.isNotBlank()) { "service_event_target_missing" }
    require(event.isValidServiceMutation()) { "service_event_invalid" }
    if (senderUserId == ServiceMessagePublisher.SYSTEM_SENDER_ID && event.action != ServiceMessagePublisher.ACTION_DELETE) {
        throw IllegalArgumentException("system_service_event_not_allowed")
    }
    val serviceContent = json.encodeToString(
        ServiceMessagingV2Content(
            type = ServiceMessagePublisher.TYPE_EVENT,
            event = event,
        ),
    )
    val requestDigest = digestServiceEvent(
        id = id,
        conversationId = conversationId,
        senderUserId = senderUserId,
        clientTimestamp = clientTimestamp,
        content = serviceContent,
    )
    return serverTransaction {
        enqueueServiceRecordInTx(
            id = id,
            conversationId = conversationId,
            senderUserId = senderUserId,
            clientTimestamp = clientTimestamp,
            recordClass = MessagingV2RecordClass.EVENT,
            serviceContent = serviceContent,
            requestDigest = requestDigest,
            recipientUserIds = recipientUserIds,
            allowSystemSender = true,
            recordSyncEvents = false,
        )
    }
}
