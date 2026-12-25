package com.maodouchat.server.repository

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.BotCommandLogs
import com.maodouchat.server.db.BotUpdateInbox
import com.maodouchat.server.db.BotWebhookOutbox
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.transactions.transaction

object BotRepository {
    internal val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    internal val logger = org.slf4j.LoggerFactory.getLogger(BotRepository::class.java)

    internal fun org.jetbrains.exposed.sql.ResultRow.toDto() = BotDto(
        id = this[BotApps.id],
        ownerUserId = this[BotApps.ownerUserId],
        name = this[BotApps.name],
        username = this[BotApps.username],
        description = this[BotApps.description],
        tokenPrefix = this[BotApps.tokenPrefix],
        webhookUrl = this[BotApps.webhookUrl],
        webAppUrl = this[BotApps.webAppUrl],
        commandsJson = this[BotApps.commandsJson],
        enabled = this[BotApps.enabled],
        createdAt = this[BotApps.createdAt],
        updatedAt = this[BotApps.updatedAt]
    )

    // 清理超过保留期的未消费 bot 更新（默认 30 天）：停服/失联 bot 的回退，防止收件箱无限增长。
    fun purgeOldInbox(retentionDays: Int = 30): Int {
        val cutoff = System.currentTimeMillis() - retentionDays * 86_400_000L
        return transaction {
            BotUpdateInbox.deleteWhere { BotUpdateInbox.createdAt less cutoff }
        }
    }

    // 清理超过保留期的 bot 命令日志（默认 180 天），防止长期累积。
    fun purgeOldCommandLogs(retentionDays: Int = 180): Int {
        val cutoff = System.currentTimeMillis() - retentionDays * 86_400_000L
        return transaction {
            BotCommandLogs.deleteWhere { BotCommandLogs.createdAt less cutoff }
        }
    }

    /**
     * 清理 webhook outbox 终态行：DELIVERED 默认保留 7 天、DEAD 默认保留 30 天。
     *
     * PENDING 永不由此清理：它仍在等待（重）投递，删掉就等于丢事件。保留期与其它
     * bot 清理任务一致，以 `createdAt` 起算。
     * DEAD 目前没有重放入口，也没有审计读取，只作为 30 天保留的诊断数据（见
     * `docs/bot-webhook-outbox-retention.md`）。
     */
    suspend fun purgeOldWebhookOutbox(deliveredRetentionDays: Int = 7, deadRetentionDays: Int = 30): Int {
        require(deliveredRetentionDays >= 0 && deadRetentionDays >= 0) { "retention days must be non-negative" }
        val now = System.currentTimeMillis()
        val deliveredCutoff = now - deliveredRetentionDays * 86_400_000L
        val deadCutoff = now - deadRetentionDays * 86_400_000L
        return serverTransaction {
            BotWebhookOutbox.deleteWhere {
                ((BotWebhookOutbox.status eq "DELIVERED") and (BotWebhookOutbox.createdAt less deliveredCutoff)) or
                    ((BotWebhookOutbox.status eq "DEAD") and (BotWebhookOutbox.createdAt less deadCutoff))
            }
        }
    }
}
