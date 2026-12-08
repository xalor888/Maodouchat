package com.maodouchat.ai.agent

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.messaging.AgentToolNamePolicy
import com.maodouchat.domain.messaging.AgentUnreadDigestPolicy
import com.maodouchat.domain.messaging.AiContextMessage
import com.maodouchat.domain.messaging.AiPromptSafetyPolicy
import com.maodouchat.domain.messaging.UnreadDigest
import com.maodouchat.domain.messaging.UnreadDigestChat
import com.maodouchat.domain.messaging.aiSummaryContextText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 未读摘要取数：只经 `AgentReadableScopes` 的会话集合，密聊 / 未解锁 PIN 会话
 * 在取消息前就被排除；只取收到的消息，按 12k 字符预算截断并如实标记。
 *
 * 审计：每读一个会话就落一条 `get_chat_history` 元数据（会话 id + 条数），
 * 正文不进入审计。
 */
internal object AgentUnreadDigestReads {

    sealed interface Result {
        data class Ready(val digest: UnreadDigest) : Result

        /** 读范围事实取不到（DAO 失败等）；调用方必须报错，不能当成「没有未读」。 */
        data object Unavailable : Result
    }

    suspend fun collect(database: AppDatabase, ownerUserId: String): Result = withContext(Dispatchers.IO) {
        val snapshot = AgentReadableScopes.snapshot(database)
        if (snapshot.scope.degraded) return@withContext Result.Unavailable
        if (ownerUserId.isBlank()) return@withContext Result.Ready(emptyDigest())

        val unreadChats = snapshot.chats
            .filter { it.unreadCount > 0 && snapshot.scope.allowsChat(it.id) }
        if (unreadChats.isEmpty()) return@withContext Result.Ready(emptyDigest())

        val totalUnread = unreadChats.sumOf { it.unreadCount }
        val selected = unreadChats
            .sortedWith(
                compareByDescending<ChatEntity> { it.pinnedAt > 0 }
                    .thenByDescending { it.lastMessageTime }
                    .thenBy { it.id }
            )
            .take(AgentUnreadDigestPolicy.MAX_CHATS)
        val nameById = loadDisplayNames(database, selected, ownerUserId)

        var remaining = AgentUnreadDigestPolicy.MAX_INPUT_CHARS
        var includedTotal = 0
        val includedChats = mutableListOf<UnreadDigestChat>()
        val context = mutableListOf<AiContextMessage>()

        for (chat in selected) {
            if (includedTotal >= AgentUnreadDigestPolicy.MAX_TOTAL_MESSAGES) break
            val limit = minOf(
                AgentUnreadDigestPolicy.perChatLimit(chat.unreadCount),
                AgentUnreadDigestPolicy.MAX_TOTAL_MESSAGES - includedTotal,
            )
            val recent = LocalMessageStore(database.messageDao(), database)
                .getRecentMessages(chat.id, (limit + 10).coerceAtMost(AgentUnreadDigestPolicy.MAX_TOTAL_MESSAGES))
                .asReversed()
            val title = AiPromptSafetyPolicy.sanitizeSender(chatTitle(chat, ownerUserId, nameById))
            var includedInChat = 0
            for (message in recent.filter { it.senderId != ownerUserId }.takeLast(limit)) {
                if (message.parsedMeta().aiAssisted) continue
                val text = message.aiSummaryContextText(AgentUnreadDigestPolicy.MAX_MESSAGE_CHARS)
                if (text.isBlank()) continue
                val sender = AiPromptSafetyPolicy.sanitizeSender(
                    nameById[message.senderId].orEmpty().ifBlank { message.senderId }
                )
                val lineChars = AgentUnreadDigestPolicy.lineChars(title, sender, text)
                if (lineChars > remaining) break
                remaining -= lineChars
                includedTotal++
                includedInChat++
                context += AiContextMessage(sender = "$title/$sender", text = text)
            }
            if (includedInChat > 0) {
                includedChats += UnreadDigestChat(
                    chatId = chat.id,
                    title = title,
                    unreadCount = chat.unreadCount,
                    includedMessages = includedInChat,
                )
                AgentToolAuditLog.recordRead(
                    database = database,
                    ownerUserId = ownerUserId,
                    toolName = AgentToolNamePolicy.GET_CHAT_HISTORY,
                    chatId = chat.id,
                    resultCount = includedInChat,
                )
            }
        }

        Result.Ready(
            UnreadDigest(
                chats = includedChats,
                contextMessages = context,
                totalUnread = totalUnread,
                includedMessages = includedTotal,
                truncated = includedTotal < totalUnread || includedChats.size < unreadChats.size,
            )
        )
    }

    private suspend fun loadDisplayNames(
        database: AppDatabase,
        chats: List<ChatEntity>,
        ownerUserId: String,
    ): Map<String, String> {
        val ids = chats.asSequence()
            .flatMap { it.participantIds.split(',').asSequence() }
            .map(String::trim)
            .filter { it.isNotBlank() && it != ownerUserId }
            .distinct()
            .toList()
        if (ids.isEmpty()) return emptyMap()
        return database.userDao().getUsersByIds(ids)
            .associate { user ->
                user.id to (user.nickname?.takeIf(String::isNotBlank)
                    ?: user.name.takeIf(String::isNotBlank)
                    ?: user.id)
            }
    }

    private fun chatTitle(chat: ChatEntity, ownerUserId: String, nameById: Map<String, String>): String =
        chat.groupName?.takeIf { it.isNotBlank() }
            ?: chat.participantIds.split(',')
                .map(String::trim)
                .firstOrNull { it.isNotBlank() && it != ownerUserId }
                ?.let { nameById[it] }
            ?: chat.id.take(12)

    private fun emptyDigest(): UnreadDigest = UnreadDigest(
        chats = emptyList(),
        contextMessages = emptyList(),
        totalUnread = 0,
        includedMessages = 0,
        truncated = false,
    )
}
