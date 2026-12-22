package com.maodouchat.messaging.v2

import androidx.room.withTransaction
import com.maodouchat.MaodouchatApp
import com.maodouchat.domain.messaging.MessagingV2ArrivalPolicy
import com.maodouchat.core.model.MessagingV2AuthoritativeMutation
import com.maodouchat.domain.messaging.ContentPayloadCodec
import com.maodouchat.domain.messaging.MessagingV2Content
import com.maodouchat.crypto.SessionCipherOccupancy
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.TextWatermarkKeyDistribution
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.messaging.ATTRIBUTE_REQUESTED_SENDER
import com.maodouchat.domain.messaging.TimelineProjectionRoute
import com.maodouchat.domain.messaging.isOwnSenderKeyRequest

/**
 * Commits decrypted v2 content into the local timeline and applies encrypted domain events.
 *
 * Security note for `kw/1` watermark key distribution:
 * This projector is invoked exclusively with **decrypted E2EE** payloads from
 * `SignalMessagingV2EnvelopeProcessor`. Only inside this post-decrypt boundary may `kw/1` frames
 * be extracted and handed to [onPeerWatermarkKey]; every `kw/1` frame is stripped before storing
 * or displaying message content while preserving `mw/1` frames for badge verification.
 */
internal class MessagingV2TimelineProjector(
    private val app: MaodouchatApp,
    private val messageStore: LocalMessageStore,
    private val ownerUserId: () -> String,
    private val notifier: MessagingV2ArrivalNotifier,
    private val sendDeliveryReceipt: suspend (MessagingV2InboxEntity) -> Unit,
    private val onAuthoritativeMutation: suspend (MessagingV2AuthoritativeMutation) -> Unit = {},
    private val onSenderKeyRequest: suspend (conversationId: String, epoch: Long, requesterUserId: String) -> Unit = { _, _, _ -> },
    private val onPeerWatermarkKey: suspend (kid: String, key: ByteArray) -> Unit = { _, _ -> },
    private val clock: () -> Long = System::currentTimeMillis,
    private val receiptProjector: MessageReceiptProjector = MessageReceiptProjector(app, messageStore, clock),
    private val eventProjector: MessageEventProjector = MessageEventProjector(app, messageStore, ownerUserId, receiptProjector, onAuthoritativeMutation),
) {
    suspend fun project(envelope: MessagingV2InboxEntity, content: MessagingV2Content) {
        when (TimelineProjectionRoute.decide(content.type, content.event != null)) {
            TimelineProjectionRoute.Route.SENDER_KEY_REQUEST -> {
                val owner = ownerUserId()
                val requestedSender = content.attributes[ATTRIBUTE_REQUESTED_SENDER]
                val epoch = envelope.groupRevision ?: 0L
                if (isOwnSenderKeyRequest(owner, requestedSender, envelope.senderUserId, epoch)) {
                    onSenderKeyRequest(envelope.conversationId, epoch, envelope.senderUserId)
                }
                return
            }
            TimelineProjectionRoute.Route.EVENT -> content.event?.let {
                eventProjector.projectEvent(envelope, it)
                return
            }
            TimelineProjectionRoute.Route.DATA -> Unit
        }

        val owner = ownerUserId()
        val payload = ContentPayloadCodec.decode(content)
        val rawContent = MessageContentProjector.projectContent(payload)
        val isWatermarkCandidate = payload.type == MessageType.TEXT || payload.type == MessageType.MARKDOWN
        val peerWatermarkKey = if (isWatermarkCandidate) {
            TextWatermarkKeyDistribution.extract(rawContent)
        } else {
            null
        }
        val cleanContent = if (isWatermarkCandidate) {
            TextWatermarkKeyDistribution.strip(rawContent)
        } else {
            rawContent
        }
        val projected = Message(
            id = envelope.messageId,
            chatId = envelope.conversationId,
            senderId = envelope.senderUserId,
            content = cleanContent,
            type = payload.type,
            timestamp = envelope.clientTimestamp,
            status = TimelineProjectionRoute.projectedStatus(envelope.senderUserId, owner),
            meta = MessageContentProjector.projectMetadata(payload),
        )
        val arrival = MessagingV2ArrivalPolicy.evaluate(
            isNew = true,
            ownerUserId = owner,
            senderUserId = projected.senderId,
            conversationId = projected.chatId,
            messageType = projected.type,
            envelopeKind = envelope.kind,
            isConversationOccupied = SessionCipherOccupancy.isChatOccupied(projected.chatId),
            appInForeground = MaodouchatApp.appInForeground,
            activeChatId = MaodouchatApp.activeChatId,
            openChatDetailId = MaodouchatApp.openChatDetailId,
            isGroup = envelope.groupRevision != null,
        )
        val inserted = app.database.withTransaction {
            val chatDao = app.database.chatDao()
            if (
                app.database.messagingV2Dao().isMessageTerminal(owner, projected.id) ||
                app.database.messageDao().getMessageById(projected.id) != null
            ) {
                false
            } else {
                chatDao.insertChatIfMissing(placeholderChat(envelope, projected, owner))
                messageStore.insertMessage(projected)
                chatDao.projectMessageArrival(
                    chatId = projected.chatId,
                    content = projected.content,
                    messageType = projected.type.name,
                    timestamp = projected.timestamp,
                    unreadDelta = arrival.unreadDelta,
                )
                true
            }
        }
        if (!inserted) return

        if (peerWatermarkKey != null) {
            runCatching { onPeerWatermarkKey(peerWatermarkKey.kid, peerWatermarkKey.key) }
        }
        MaodouchatApp.emitChatListPreviewRefresh(envelope.conversationId)
        if (arrival.shouldAttemptNotification) notifier.notify(projected)
        if (arrival.shouldSendDeliveryReceipt) sendDeliveryReceipt(envelope)
    }

    /**
     * 首条入站消息可能先于 /api/chats 到达本端。chats 行只是临时父行：INSERT OR IGNORE
     * 保证不覆盖已有的完整元数据，下一次会话列表同步会用服务端快照补齐参与者/群名。
     */
    private fun placeholderChat(
        envelope: MessagingV2InboxEntity,
        projected: Message,
        owner: String,
    ): ChatEntity {
        val chatType = when {
            envelope.conversationId.startsWith("s_") -> "SECRET"
            envelope.groupRevision != null -> "GROUP"
            else -> "DIRECT"
        }
        val participantIds = listOf(owner, projected.senderId)
            .filter(String::isNotBlank)
            .distinct()
            .joinToString(",")
        return ChatEntity(
            id = projected.chatId,
            isGroup = chatType != "DIRECT" && chatType != "SECRET",
            chatType = chatType,
            participantIds = participantIds,
            lastMessageTime = 0L,
        )
    }
}
