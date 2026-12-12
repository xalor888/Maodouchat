package com.maodouchat.ai

import android.content.Context
import com.maodouchat.domain.messaging.AiPromptSafetyPolicy
import com.maodouchat.domain.messaging.LocalStats
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.toDomain
import com.maodouchat.domain.messaging.AiContextMessage
import com.maodouchat.domain.messaging.AiProfileNarrativePolicy
import com.maodouchat.ai.agent.AgentReadableScopes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 叙事摘要抓取簇：取对方最近消息 → 消毒 → 本地 AI 生成一句叙事摘要。
internal object AiProfileNarrative {

    internal suspend fun fetchNarrative(
        context: Context,
        database: AppDatabase,
        chatId: String,
        stats: LocalStats
    ): String {
        // 门禁兜底：即使上层漏判，叙事摘要也不读密聊 / 未解锁会话。
        if (AgentReadableScopes.forDatabase(database).blocksChat(chatId)) return ""
        val messages = withContext(Dispatchers.IO) {
            // 9.231：同上按会话查询，仅保留对方消息供叙事摘要
            database.messageDao().getSearchableMessagesForChat(chatId, limit = 200)
                .map { it.toDomain() }
                .filter { it.senderId != selfSenderId() }
                .let { AiMessageWindow.latestChronological(it, AiProfileNarrativePolicy.MAX_CONTEXT_MESSAGES) }
        }
        if (messages.isEmpty()) return ""
        val contextMessages = messages.mapNotNull { message ->
            AiPromptSafetyPolicy.sanitizeContextLine(
                sender = message.senderId,
                text = message.parsedContent()
            )?.let { AiContextMessage(it.sender, it.text) }
        }
        if (contextMessages.isEmpty()) return ""
        val statsHint = AiProfileNarrativePolicy.statsHint(stats)
        return com.maodouchat.ai.agent.LocalAiGateway.summarize(
            context,
            contextMessages,
            "brief"
        ).getOrNull()?.let { AiProfileNarrativePolicy.combineNarrative(statsHint, it) }.orEmpty()
    }

    private fun selfSenderId(): String {
        val tokenManager = com.maodouchat.network.TokenManager.getInstanceOrNull() ?: return ""
        return tokenManager.getUserId().orEmpty()
    }
}
