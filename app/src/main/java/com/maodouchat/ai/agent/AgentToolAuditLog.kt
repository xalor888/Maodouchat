package com.maodouchat.ai.agent

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.AgentToolAuditEntity
import com.maodouchat.domain.messaging.AgentToolAuditPolicy
import com.maodouchat.domain.messaging.AgentToolHostPolicy
import com.maodouchat.domain.messaging.AgentToolPolicy
import com.maodouchat.domain.messaging.Risk

/**
 * AI 工具读审计写入：只读工具执行后记一条元数据。
 *
 * 写工具不记——审批卡已经承担「将要做什么 / 做了什么」；这里解决的是
 * 「AI 在某个会话读过什么、读了多少」，用于隐私合规与排障。
 * 审计写失败绝不影响工具结果。
 */
internal object AgentToolAuditLog {

    private const val KEEP_PER_OWNER = 500

    suspend fun record(
        database: AppDatabase,
        ownerUserId: String,
        toolName: String,
        arguments: Map<String, String>,
        result: String,
        sessionId: String? = null,
    ) {
        if (ownerUserId.isBlank()) return
        if (toolName == AgentToolHostPolicy.REWRITE_TOOL_NAME) return
        val spec = AgentToolPolicy.toolByName(toolName) ?: return
        if (spec.risk != Risk.READ) return
        val chatId = arguments["chatId"]?.trim()?.takeIf(String::isNotEmpty)
        runCatching {
            val dao = database.agentToolAuditDao()
            dao.insert(
                AgentToolAuditEntity(
                    ownerUserId = ownerUserId,
                    toolName = toolName,
                    chatId = chatId,
                    sessionId = sessionId?.takeIf(String::isNotBlank),
                    resultCount = AgentToolAuditPolicy.resultCount(result),
                )
            )
            dao.pruneOwner(ownerUserId, KEEP_PER_OWNER)
        }
    }
}
