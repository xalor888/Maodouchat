package com.maodouchat.server.repository

import com.maodouchat.server.db.AiAuditLogs
import com.maodouchat.server.db.serverTransaction
import java.util.UUID
import kotlinx.coroutines.CancellationException
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert

// AI 审计写入与过期清理。

private val logger = org.slf4j.LoggerFactory.getLogger(AiRepository::class.java)

suspend fun AiRepository.recordAudit(
    userId: String,
    chatId: String?,
    feature: String,
    model: String?,
    status: String,
    inputChars: Int,
    contextMessages: Int = 0,
    durationMs: Long? = null,
    error: String? = null,
    inputTokens: Long? = null,
    outputTokens: Long? = null
) {
    try {
        serverTransaction {
            AiAuditLogs.insert {
                it[id] = "ai_${UUID.randomUUID()}"
                it[AiAuditLogs.userId] = userId
                it[AiAuditLogs.chatId] = chatId?.takeIf(String::isNotBlank)
                it[AiAuditLogs.feature] = feature.take(40)
                it[AiAuditLogs.model] = model?.take(80)
                it[AiAuditLogs.status] = status.take(30)
                it[AiAuditLogs.inputChars] = inputChars.coerceAtLeast(0)
                it[AiAuditLogs.contextMessages] = contextMessages.coerceAtLeast(0)
                it[AiAuditLogs.durationMs] = durationMs
                it[AiAuditLogs.error] = error?.take(200)
                it[AiAuditLogs.inputTokens] = inputTokens
                it[AiAuditLogs.outputTokens] = outputTokens
                it[AiAuditLogs.createdAt] = System.currentTimeMillis()
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (auditError: Exception) {
        logger.warn(
            "recordAudit failed (best-effort): feature={} model={} userId={} error={}",
            feature.take(40),
            model?.take(80),
            userId.take(50),
            auditError.message
        )
    }
}


suspend fun AiRepository.purgeOldAuditLogs(retentionDays: Int = 90): Int {
    val cutoff = System.currentTimeMillis() - retentionDays * 86_400_000L
    return serverTransaction {
        AiAuditLogs.deleteWhere { AiAuditLogs.createdAt less cutoff }
    }
}
