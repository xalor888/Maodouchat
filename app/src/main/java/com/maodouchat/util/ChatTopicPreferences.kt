package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.conversation.ChatTopicJsonPolicy
import com.maodouchat.domain.conversation.ChatTopicStoreData

/**
 * 会话话题与消息归属的本地缓存：按账号与会话隔离，不向服务端上报明文话题元数据。
 */
object ChatTopicPreferences {
    private const val PREFS_NAME = "chat_topic_prefs"

    fun load(context: Context, chatId: String): ChatTopicStoreData {
        val cleanChatId = chatId.trim()
        if (cleanChatId.isEmpty()) return ChatTopicStoreData()
        val userId = currentUserId(context) ?: return ChatTopicStoreData()
        val raw = userScopedPrefs(context, PREFS_NAME)
            .getString(chatKey(userId, cleanChatId), null)
            ?: return ChatTopicStoreData()
        return ChatTopicJsonPolicy.decodeChatData(raw)
    }

    fun save(context: Context, chatId: String, data: ChatTopicStoreData) {
        val cleanChatId = chatId.trim()
        if (cleanChatId.isEmpty()) return
        val userId = currentUserId(context) ?: return
        val key = chatKey(userId, cleanChatId)
        userScopedPrefs(context, PREFS_NAME).edit {
            if (data.isEmpty) {
                remove(key)
            } else {
                putString(key, ChatTopicJsonPolicy.encodeChatData(data))
            }
        }
    }

    fun clearForUser(context: Context, userId: String) {
        if (userId.isBlank()) return
        val prefix = userPrefix(userId)
        val prefs = userScopedPrefs(context, PREFS_NAME)
        val keysToRemove = prefs.all.keys.filter { it.startsWith(prefix) }
        if (keysToRemove.isEmpty()) return
        prefs.edit {
            keysToRemove.forEach(::remove)
        }
    }

    private fun userPrefix(userId: String): String = "u_${userId.length}_${userId}_"

    private fun chatKey(userId: String, chatId: String): String = "${userPrefix(userId)}c_$chatId"
}
