package com.maodouchat.ai.agent

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.messaging.AgentToolNamePolicy
import com.maodouchat.domain.messaging.AgentUnreadDigestPolicy
import com.maodouchat.domain.messaging.AiPromptSafetyPolicy
import com.maodouchat.domain.messaging.UnreadDigestChat
import com.maodouchat.domain.messaging.aiSummaryContextText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AI 收件箱的共享取数：未读摘要与「@我 / 问题 / 时间约定」提取走同一套
 * `AgentReadableScopes` 范围、同一份 12k 预算与同一套读审计。
 *
 * 密聊 / 未解锁 PIN 会话在取消息前排除；只取收到的消息。审计每读一个会话
 * 落一条 `get_chat_history` 元数据（会话 id + 条数），正文不进入审计。
 */
internal object AgentInboxReads {

    /** 一条可进入提示词的消息；正文只存在于本次调用的内存里。 */
    data class Line(
        val chatId: String,
        val chatTitle: String,
        val sender: String,
        val text: String,
        val sentAtMillis: Long,
    )

    data class Snapshot(
        val chats: List<UnreadDigestChat>,
        val lines: List<Line>,
        val totalUnread: Int,
        val truncated: Boolean,
    ) {
        val includedMessages: Int get() = lines.size
    }

    sealed interface Result {
        data class Ready(val snapshot: Snapshot) : Result

        /** 读范围事实取不到（DAO 失败等）；调用方必须报错，不能当成「没有未读」。 */
        data object Unavailable : Result
    }

    /**
     * @param lineOverheadChars 提示词每行除「会话/发送者: 正文」外的固定开销
     *   （提取清单的编号与发送时间），计入同一份预算，避免调用方截断时从头部丢最新消息。
     */
    suspend fun collect(
        database: AppDatabase,
        ownerUserId: String,
        lineOverheadChars: Int = 0,
    ): Result = withContext(Dispatchers.IO) {
        val snapshot = AgentReadableScopes.snapshot(database)
        if (snapshot.scope.degraded) return@withContext Result.Unavailable
        if (ownerUserId.isBlank()) {
            return@withContext Result.Ready(Snapshot(emptyList(), emptyList(), 0, false))
        }

        val unreadChats = snapshot.chats
            .filter { it.unreadCount > 0 && snapshot.scope.allowsChat(it.id) }
        if (unreadChats.isEmpty()) {
            return@withContext Result.Ready(Snapshot(emptyList(), emptyList(), 0, false))
        }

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
        val includedChats = mutableListOf<UnreadDigestChat>()
        val lines = mutableListOf<Line>()

        for (chat in selected) {
            if (lines.size >= AgentUnreadDigestPolicy.MAX_TOTAL_MESSAGES) break
            val limit = minOf(
                AgentUnreadDigestPolicy.perChatLimit(chat.unreadCount),
                AgentUnreadDigestPolicy.MAX_TOTAL_MESSAGES - lines.size,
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
                val lineChars =
                    AgentUnreadDigestPolicy.lineChars(title, sender, text) + lineOverheadChars
                if (lineChars > remaining) break
                remaining -= lineChars
                includedInChat++
                lines += Line(
                    chatId = chat.id,
                    chatTitle = title,
                    sender = sender,
                    text = text,
                    sentAtMillis = message.timestamp,
                )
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
            Snapshot(
                chats = includedChats,
                lines = lines,
                totalUnread = totalUnread,
                truncated = lines.size < totalUnread || includedChats.size < unreadChats.size,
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
}
