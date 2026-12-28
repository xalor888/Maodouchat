package com.maodouchat.messaging.v2

import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.domain.messaging.MessagingV2Content
import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshot
import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshotProvider
import com.maodouchat.domain.messaging.MessagingV2DeviceTarget
import com.maodouchat.network.ApiService

class ApiMessagingV2ConversationSnapshotProvider(
    private val ownerUserId: () -> String,
) : MessagingV2ConversationSnapshotProvider {
    override suspend fun get(token: String, conversationId: String): MessagingV2ConversationSnapshot {
        val owner = ownerUserId().takeIf(String::isNotBlank)
            ?: error("messaging_v2_owner_missing")
        val snapshot = ApiService.getConversationSnapshotV2(token, conversationId).getOrThrow()
        return MessagingV2ConversationSnapshot(
            conversationId = snapshot.conversationId,
            ownerUserId = owner,
            isGroup = snapshot.isGroup,
            memberRevision = snapshot.memberRevision,
            participantUserIds = snapshot.participantUserIds,
            targets = snapshot.targets.mapTo(linkedSetOf()) {
                MessagingV2DeviceTarget(it.userId, it.deviceId)
            },
        )
    }
}

fun interface MessagingV2DomainSink {
    /** Must be an idempotent local transaction keyed by envelope.messageId. */
    suspend fun commit(envelope: MessagingV2InboxEntity, content: MessagingV2Content)
}
