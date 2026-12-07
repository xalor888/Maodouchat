package com.maodouchat.ai

import android.content.Context
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.network.TokenManager

/** AI 工具读审计的一行（只含元数据，不含消息正文）。 */
data class AiToolAuditEntry(
    val toolName: String,
    val chatId: String?,
    val sessionId: String?,
    val resultCount: Int,
    val createdAt: Long,
)

/**
 * 用户 / 管理员侧查询入口：AI 在某个会话读过什么、什么时候读的、读了几条。
 *
 * 数据只在本机 SQLCipher 主库，按当前登录账号隔离；不做任何上传。
 */
object AiToolAudit {

    suspend fun recent(context: Context, limit: Int = DEFAULT_LIMIT): List<AiToolAuditEntry> =
        recent(
            database = AppDatabase.getInstance(context),
            ownerUserId = TokenManager.getInstance(context).getUserId().orEmpty(),
            limit = limit,
        )

    suspend fun forChat(context: Context, chatId: String, limit: Int = DEFAULT_LIMIT): List<AiToolAuditEntry> =
        forChat(
            database = AppDatabase.getInstance(context),
            ownerUserId = TokenManager.getInstance(context).getUserId().orEmpty(),
            chatId = chatId,
            limit = limit,
        )

    internal suspend fun recent(
        database: AppDatabase,
        ownerUserId: String,
        limit: Int = DEFAULT_LIMIT,
    ): List<AiToolAuditEntry> {
        if (ownerUserId.isBlank()) return emptyList()
        return database.agentToolAuditDao()
            .listRecent(ownerUserId, limit.coerceIn(1, MAX_LIMIT))
            .map(::toEntry)
    }

    internal suspend fun forChat(
        database: AppDatabase,
        ownerUserId: String,
        chatId: String,
        limit: Int = DEFAULT_LIMIT,
    ): List<AiToolAuditEntry> {
        if (ownerUserId.isBlank() || chatId.isBlank()) return emptyList()
        return database.agentToolAuditDao()
            .listForChat(ownerUserId, chatId, limit.coerceIn(1, MAX_LIMIT))
            .map(::toEntry)
    }

    private fun toEntry(row: com.maodouchat.data.local.entity.AgentToolAuditEntity): AiToolAuditEntry =
        AiToolAuditEntry(
            toolName = row.toolName,
            chatId = row.chatId,
            sessionId = row.sessionId,
            resultCount = row.resultCount,
            createdAt = row.createdAt,
        )

    private const val DEFAULT_LIMIT = 50
    private const val MAX_LIMIT = 200
}
