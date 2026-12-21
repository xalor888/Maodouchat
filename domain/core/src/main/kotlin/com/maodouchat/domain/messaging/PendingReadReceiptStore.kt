package com.maodouchat.domain.messaging

/**
 * 待发送的已读回执水印。与本地消息的 READ 投影分开持久化：
 * 先把水印落库，再改消息状态；入队失败后下一次仍能按水印重试。
 */
data class PendingReadReceipt(
    val ownerUserId: String,
    val chatId: String,
    val watermarkMessageId: String,
    val watermarkTimestamp: Long,
    val groupRevision: Long?,
)

interface PendingReadReceiptStore {
    suspend fun load(ownerUserId: String, chatId: String): PendingReadReceipt?

    suspend fun save(receipt: PendingReadReceipt)

    /** 只删除仍指向同一水印的行，避免清掉期间写入的更新水印。 */
    suspend fun clear(ownerUserId: String, chatId: String, watermarkMessageId: String)
}
