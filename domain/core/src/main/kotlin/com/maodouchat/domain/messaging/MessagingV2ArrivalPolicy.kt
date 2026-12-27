package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageType

/** Pure policy for effects caused by one decrypted inbox message. */
object MessagingV2ArrivalPolicy {
    fun evaluate(
        isNew: Boolean,
        ownerUserId: String,
        senderUserId: String,
        conversationId: String,
        messageType: MessageType,
        envelopeKind: String,
        isConversationOccupied: Boolean,
        appInForeground: Boolean,
        activeChatId: String?,
        openChatDetailId: String?,
        isGroup: Boolean,
    ): MessagingV2ArrivalDecision {
        val isVisibleIncoming = isNew &&
            ownerUserId.isNotBlank() &&
            senderUserId != ownerUserId &&
            messageType != MessageType.SK_DIST
        return MessagingV2ArrivalDecision(
            unreadDelta = if (isVisibleIncoming && !isConversationOccupied) 1 else 0,
            shouldAttemptNotification = isVisibleIncoming &&
                !appInForeground &&
                activeChatId != conversationId &&
                openChatDetailId != conversationId,
            // 群聊不回发全群 DELIVERY_RECEIPT，避免 O(N^2) 回执风暴（1:1 保持送达回执）。
            shouldSendDeliveryReceipt = isVisibleIncoming && envelopeKind != EnvelopeKind.SERVICE && !isGroup,
        )
    }
}
