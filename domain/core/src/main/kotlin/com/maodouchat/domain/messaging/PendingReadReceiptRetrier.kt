package com.maodouchat.domain.messaging

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 按持久化的待发水印重试已读回执入队。
 *
 * 入队失败时保留水印并返回 false；成功后才按水印删除，
 * 重复重试复用发件箱的确定性回执 messageId，不会产生重复回执。
 */
class PendingReadReceiptRetrier(
    private val store: PendingReadReceiptStore,
    private val sessionMayContinue: (String) -> Boolean,
    private val enqueueReadReceipt: suspend (String, String, Long?) -> Unit,
    private val logWarning: (String, Throwable?) -> Unit,
) {
    /** @return true 表示没有待发水印或本次已成功入队。 */
    suspend fun retry(ownerUserId: String, chatId: String): Boolean {
        val pending = try {
            store.load(ownerUserId, chatId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logWarning("v2 read receipt watermark load failed: " + error.message, error)
            return false
        } ?: return true
        if (!sessionMayContinue(ownerUserId)) return true
        return try {
            withContext(Dispatchers.IO) {
                enqueueReadReceipt(
                    pending.chatId,
                    pending.watermarkMessageId,
                    pending.groupRevision,
                )
            }
            store.clear(ownerUserId, chatId, pending.watermarkMessageId)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logWarning("v2 read receipt enqueue failed: " + error.message, error)
            false
        }
    }
}
