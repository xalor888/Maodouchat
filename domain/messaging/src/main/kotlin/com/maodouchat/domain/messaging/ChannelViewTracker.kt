package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChannelViewCountDto
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * 频道消息阅读数上报去重控制器：
 * - 按 `chatId:messageId` 在会话生命周期内最多 POST 一次；
 * - 忽略系统/密钥分发/撤回以及本地发送中/失败的消息；
 * - 网络异常静默忽略（返回 null），协程取消则回滚去重标记并原样抛出。
 */
class ChannelViewTracker(
    private val recordView: suspend (chatId: String, messageId: String) -> Result<ChannelViewCountDto>,
) {
    private val attemptedKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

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
        return try {
            recordView(chatId, messageId).getOrNull()?.count
        } catch (error: CancellationException) {
            attemptedKeys.remove(key)
            throw error
        } catch (_: Exception) {
            null
        }
    }

    fun clear() {
        attemptedKeys.clear()
    }

    private fun keyFor(chatId: String, messageId: String): String = "$chatId:$messageId"
}
