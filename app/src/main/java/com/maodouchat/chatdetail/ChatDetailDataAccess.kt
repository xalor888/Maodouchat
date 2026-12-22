package com.maodouchat.chatdetail

import com.maodouchat.MaodouchatApp
import com.maodouchat.domain.conversation.AttachmentTransferObservation
import com.maodouchat.domain.messaging.OutboxGiveUpPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 会话详情的持久层访问口（U02 延伸）：DAO 直连与由此构造的仓库收进中立包，
 * ui 层（ChatDetailViewModel）不再直接触 `app.database`。
 */
object ChatDetailDataAccess {

    suspend fun markIncomingReadThrough(
        chatId: String,
        ownerUserId: String,
        throughTimestamp: Long,
        throughMessageId: String,
    ) = MaodouchatApp.instance.database.messageDao().markIncomingReadThrough(
        chatId = chatId,
        ownerUserId = ownerUserId,
        throughTimestamp = throughTimestamp,
        throughMessageId = throughMessageId,
    )

    suspend fun markAllRead(chatId: String) =
        MaodouchatApp.instance.database.chatDao().markAllRead(chatId)

    fun observeAllAttachmentTransfers() =
        MaodouchatApp.instance.database.attachmentTransferDao().observeAllAccounts()

    fun observeAttachmentTransferObservations(): Flow<List<AttachmentTransferObservation>> =
        observeAllAttachmentTransfers().map { transfers ->
            transfers.map {
                AttachmentTransferObservation(
                    messageId = it.messageId,
                    chatId = it.chatId,
                    ownerUserId = it.ownerUserId,
                    state = it.state,
                    uploadedBytes = it.uploadedBytes,
                    cipherSize = it.cipherSize,
                    lastErrorCode = it.lastErrorCode,
                )
            }
        }

    /** 当前会话中「收件人无可用设备」的 outbox messageId 集合（只读展示镜像）。 */
    fun observeWaitingDeviceMessageIds(ownerUserId: String, conversationId: String): Flow<List<String>> =
        MaodouchatApp.instance.database.messagingV2Dao()
            .observeWaitingDeviceMessageIds(
                ownerUserId = ownerUserId,
                conversationId = conversationId,
                // 会话级事实：任一 waiting 行 → 同会话所有本机 SENDING 消息都标等待。
                minAttempts = OutboxGiveUpPolicy.DEVICE_WAIT_DISPLAY_MIN_ATTEMPTS,
            )

    suspend fun chatUnreadCount(chatId: String): Int =
        MaodouchatApp.instance.database.chatDao().getChatById(chatId)?.unreadCount ?: 0

    fun attachmentTransferDao() =
        MaodouchatApp.instance.database.attachmentTransferDao()

    fun messageSearchRepository() =
        com.maodouchat.data.repository.MessageSearchRepository(MaodouchatApp.instance.database)

    // 2026-09-28：ChatDetailDeps 装配收口（棘轮 17 → 0）所需的其余 DAO/仓库

    fun messageRepo() = com.maodouchat.data.repository.LocalMessageStore(
        MaodouchatApp.instance.database.messageDao(),
        MaodouchatApp.instance.database,
    )

    fun chatLockRepo() =
        com.maodouchat.data.repository.ChatLockRepository(MaodouchatApp.instance.database.chatLockDao())

    fun secretTtlRepo() =
        com.maodouchat.data.repository.SecretChatRepository(MaodouchatApp.instance.database.secretChatDao())

    fun messageSearchDao() = MaodouchatApp.instance.database.messageSearchDao()

    fun aiSummaryRepo() =
        com.maodouchat.data.repository.AiSummaryRepository(MaodouchatApp.instance.database.aiSummaryCacheDao())

    fun aiTaskRepo() =
        com.maodouchat.data.repository.AiTaskRepository(MaodouchatApp.instance.database.aiTaskDao(), MaodouchatApp.instance)

    fun aiOperationRepo() =
        com.maodouchat.data.repository.AiOperationRepository(MaodouchatApp.instance.database.aiOperationDao())

    fun userRepo() =
        com.maodouchat.data.repository.UserRepository(MaodouchatApp.instance.database.userDao())

    fun chatRepo() = com.maodouchat.data.repository.ChatRepository(
        MaodouchatApp.instance.database.chatDao(),
        MaodouchatApp.instance.database.userDao(),
    )

    fun chatDraftDao() = MaodouchatApp.instance.database.chatDraftDao()

    // 2026-12-05：ChatDetailDeps 里 7 处原始 AppDatabase 句柄的装配收口
    //
    // 此前这里暴露了 `appDatabase` 属性，让 ui 层的 ChatDetailDeps 直接拿库去 new 仓库。
    // 那个属性名刻意避开 `database`，于是三份棘轮（`database.` / `secretChatDao` /
    // `MaodouchatApp`）一个都看不见它，等于给「UI 层直连持久层」开了一条静默通道。
    // 现在改成在这里一次性装配好仓库/端口，ui 只拿现成对象，不再接触 AppDatabase。
    fun aiConversationProfileSource(context: android.content.Context): com.maodouchat.domain.messaging.AiConversationProfileSource =
        com.maodouchat.data.local.RoomAiConversationProfileSource(context, MaodouchatApp.instance.database)

    fun aiChatClassificationSource(context: android.content.Context): com.maodouchat.domain.messaging.AiChatClassificationSource =
        com.maodouchat.data.local.RoomAiChatClassificationSource(context, MaodouchatApp.instance.database)

    fun aiEmotionReplySource(context: android.content.Context): com.maodouchat.domain.messaging.AiEmotionReplySource =
        com.maodouchat.data.local.RoomAiEmotionReplySource(context, MaodouchatApp.instance.database)

    fun aiWeeklyReportSource(context: android.content.Context): com.maodouchat.domain.messaging.AiWeeklyReportSource =
        com.maodouchat.data.local.RoomAiWeeklyReportSource(context, MaodouchatApp.instance.database)

    fun messageGateway(
        messageStore: com.maodouchat.data.repository.LocalMessageStore,
        outbox: com.maodouchat.messaging.v2.MessagingV2Outbox,
        indexMessage: suspend (com.maodouchat.core.model.Message) -> Unit,
    ) = com.maodouchat.messaging.v2.MessagingV2MessageGateway(
        database = MaodouchatApp.instance.database,
        messageStore = messageStore,
        outbox = outbox,
        indexMessage = indexMessage,
        watermarkPolicy = com.maodouchat.watermark.TextWatermarkPolicyFactory.create(MaodouchatApp.instance),
    )

    fun attachmentTransferRepository(context: android.content.Context) =
        com.maodouchat.attachment.RoomTransferRepository(context, MaodouchatApp.instance.database.attachmentTransferDao())

    fun aiMessageResultStore() =
        com.maodouchat.data.repository.AiMessageResultStore(MaodouchatApp.instance.database)

    internal fun readReceiptSource() =
        com.maodouchat.data.local.RoomReadReceiptSource(MaodouchatApp.instance.database.messagingV2Dao())

    internal fun pendingReadReceiptStore() =
        com.maodouchat.data.local.RoomPendingReadReceiptStore(
            MaodouchatApp.instance.database.pendingReadReceiptDao(),
        )

    suspend fun applyRealtimeVisibility(
        userId: String,
        isOnline: Boolean,
        onlineRevoked: Boolean,
        statusRevoked: Boolean,
        updatedAt: Long,
    ) = MaodouchatApp.instance.database.userDao().applyRealtimeVisibility(
        userId = userId,
        isOnline = isOnline,
        onlineRevoked = onlineRevoked,
        statusRevoked = statusRevoked,
        updatedAt = updatedAt,
    )
}
