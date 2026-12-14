package com.maodouchat.ai

import android.content.Context
import com.maodouchat.domain.messaging.AiPromptSafetyPolicy
import com.maodouchat.domain.messaging.AiWeeklyReportWeekRange
import com.maodouchat.domain.messaging.WeeklyReport
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.toDomain
import com.maodouchat.data.repository.AiProfileRepository
import com.maodouchat.domain.messaging.AiContextMessage
import com.maodouchat.domain.messaging.AiWeeklyReportPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.maodouchat.ai.agent.AgentReadableScopes

// 周报生成流水线：本周群消息加载 → 消毒 → 本机模型生成结构化周报 → 缓存；有本周缓存直接复用，不重复消耗 AI 预算。原逻辑逐字搬入。
internal object AiWeeklyReportGeneration {

    suspend fun generate(context: Context, database: AppDatabase, chatId: String): WeeklyReport? {
        // 密聊 / 未解锁 PIN 会话直接不生成：摘要既会落缓存，也会发到模型接口。
        if (AgentReadableScopes.forDatabase(database).blocksChat(chatId)) return null
        val (weekStart, weekEnd) = AiWeeklyReportWeekRange.currentWeekRange()
        val repository = AiProfileRepository.getInstance(context)
        AiWeeklyReportCache.readCached(repository, database, chatId, weekStart, weekEnd)?.let { return it }
        if (!AiWeeklyReport.isAllowed(context)) return null

        val messages = withContext(Dispatchers.IO) {
            // 8.48 修复：按会话查询——此前「全库最新 2000 条后按 chatId 过滤」在活跃大库下
            // 目标会话的周消息被其他活跃会话挤掉窗口，周报漏消息/空结果
            database.messageDao()
                .getSearchableMessagesForChat(chatId, limit = AiWeeklyReportPolicy.QUERY_LIMIT)
                .map { it.toDomain() }
                .filter { it.timestamp in weekStart until weekEnd }
                .let { AiMessageWindow.latestChronological(it, AiWeeklyReportPolicy.MAX_REPORT_MESSAGES) }
        }
        if (messages.isEmpty()) return null
        val contextMessages = messages.mapNotNull { message ->
            AiPromptSafetyPolicy.sanitizeContextLine(
                sender = message.senderId,
                text = message.parsedContent()
            )?.let { AiContextMessage(it.sender, it.text) }
        }
        if (contextMessages.isEmpty()) return null

        val report = com.maodouchat.ai.agent.LocalAiGateway.groupAssistant(
            context,
            AiWeeklyReportPolicy.REPORT_TITLE,
            contextMessages,
            AiWeeklyReportPolicy.REPORT_MODE
        ).getOrNull()?.let { AiWeeklyReportPolicy.truncateReport(it) } ?: return null
        if (report.isBlank()) return null
        val model = com.maodouchat.ai.agent.LocalAiProviderStore.activeProvider(context)?.model
        AiWeeklyReportCache.save(repository, chatId, weekStart, weekEnd, report, model)
        return WeeklyReport(chatId, weekStart, weekEnd, report, model)
    }
}
