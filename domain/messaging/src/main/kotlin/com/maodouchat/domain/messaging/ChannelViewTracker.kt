package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChannelViewCountDto
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * 频道消息阅读数上报去重控制器：
 * - 按 `chatId:messageId` 在会话生命周期内最多 POST 一次；
 * - 忽略系统/密钥分发/撤回以及本地发送中/失败的消息；
 * - 网络异常静默忽略（返回 null），协程取消则回滚去重标记并原样抛出。
 */
class ChannelViewTracker(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val recordView: suspend (chatId: String, messageId: String) -> Result<ChannelViewCountDto>,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }
    private val attemptedKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val insertionOrder = ConcurrentLinkedQueue<String>()

    fun shouldRecord(message: Message, isChannel: Boolean): Boolean {
        if (!isChannel) return false
        if (message.id.isBlank()) return false
        if (message.type == MessageType.SYSTEM ||
            message.type == MessageType.SK_DIST ||
            message.type == MessageType.REVOKED
        ) {
            return false
        }
        if (message.status == MessageStatus.SENDING || message.status == MessageStatus.FAILED) {
            return false
        }
        return true
    }

    fun hasAttempted(chatId: String, messageId: String): Boolean =
        attemptedKeys.contains(keyFor(chatId, messageId))

    suspend fun recordIfNeeded(chatId: String, messageId: String): Long? {
        if (chatId.isBlank() || messageId.isBlank()) return null
        val key = keyFor(chatId, messageId)
        if (!attemptedKeys.add(key)) return null
        insertionOrder.add(key)
        trimToMaxEntries()
        return try {
            recordView(chatId, messageId).getOrNull()?.count
        } catch (error: CancellationException) {
            attemptedKeys.remove(key)
            insertionOrder.remove(key)
            throw error
        } catch (_: Exception) {
            null
        }
    }

    fun clear() {
        attemptedKeys.clear()
        insertionOrder.clear()
    }

    /** 去重集合按 FIFO 封顶（默认 4096），长期停留超大频道不会无限增长。 */
    private fun trimToMaxEntries() {
        while (attemptedKeys.size > maxEntries) {
            val oldest = insertionOrder.poll() ?: break
            attemptedKeys.remove(oldest)
        }
    }

    private fun keyFor(chatId: String, messageId: String): String = "$chatId:$messageId"

    private companion object {
        const val DEFAULT_MAX_ENTRIES = 4096
    }
}
