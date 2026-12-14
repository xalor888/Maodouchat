package com.maodouchat.server.service

// outbox 持久化（落库/租约/终态/重放）：原 BotWebhookService 成员按域拆出的扩展函数（同包调用，零行为改动）。

import com.maodouchat.server.db.BotWebhookOutbox
import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNull
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.andWhere
import org.jetbrains.exposed.sql.innerJoin
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.SortOrder

/** 同步落一条 PENDING outbox（先持久化再异步投递，进程退出不丢事件）。 */
internal suspend fun BotWebhookService.insertOutbox(
    id: String, botId: String, url: String, tokenHash: String, body: String, ts: Long
) {
    val now = System.currentTimeMillis()
    serverTransaction {
        BotWebhookOutbox.insert {
            it[BotWebhookOutbox.id] = id
            it[BotWebhookOutbox.botId] = botId
            it[BotWebhookOutbox.url] = url
            it[BotWebhookOutbox.tokenHash] = tokenHash
            it[BotWebhookOutbox.body] = body
            it[BotWebhookOutbox.ts] = ts
            it[BotWebhookOutbox.attempts] = 0
            it[BotWebhookOutbox.status] = "PENDING"
            it[BotWebhookOutbox.leaseOwner] = null
            it[BotWebhookOutbox.leaseUntil] = 0L
            it[BotWebhookOutbox.createdAt] = now
            it[BotWebhookOutbox.updatedAt] = now
        }
    }
}

/**
 * 批量落 PENDING outbox：同一事件的 N 个 webhook 目标只开一个事务。
 * 每行字段与 [insertOutbox] 完全一致；调用方持 [OutboxEntry] 供异步投递。
 */
internal suspend fun BotWebhookService.insertOutboxBatch(entries: List<OutboxEntry>): List<OutboxEntry> {
    if (entries.isEmpty()) return emptyList()
    val now = System.currentTimeMillis()
    serverTransaction {
        insertOutboxInTransaction(entries, now)
    }
    return entries
}

/** 事务内批量落 outbox；调用方已持有事务时复用（与 inbox 批量写合并成同一事务）。 */
internal fun BotWebhookService.insertOutboxInTransaction(entries: List<OutboxEntry>, now: Long) {
    entries.forEach { entry ->
        BotWebhookOutbox.insert {
            it[BotWebhookOutbox.id] = entry.id
            it[BotWebhookOutbox.botId] = entry.botId
            it[BotWebhookOutbox.url] = entry.url
            it[BotWebhookOutbox.tokenHash] = entry.tokenHash
            it[BotWebhookOutbox.body] = entry.body
            it[BotWebhookOutbox.ts] = entry.ts
            it[BotWebhookOutbox.attempts] = 0
            it[BotWebhookOutbox.status] = "PENDING"
            it[BotWebhookOutbox.leaseOwner] = null
            it[BotWebhookOutbox.leaseUntil] = 0L
            it[BotWebhookOutbox.createdAt] = now
            it[BotWebhookOutbox.updatedAt] = now
        }
    }
}

/** 原子抢占租约；false 表示已终态或已被其他活跃 worker 认领。 */
internal suspend fun BotWebhookService.claimLease(id: String, now: Long = System.currentTimeMillis()): Boolean =
    serverTransaction {
        BotWebhookOutbox.update({
            (BotWebhookOutbox.id eq id) and
                (BotWebhookOutbox.status eq "PENDING") and
                ((BotWebhookOutbox.leaseUntil lessEq now) or BotWebhookOutbox.leaseOwner.isNull())
        }) {
            it[BotWebhookOutbox.leaseOwner] = workerId
            it[BotWebhookOutbox.leaseUntil] = now + WEBHOOK_LEASE_MS
            it[BotWebhookOutbox.updatedAt] = now
        }
    } > 0

/** 终态落库：仅当仍由本 worker 持有时才写，避免覆盖已被抢占的行。 */
internal suspend fun BotWebhookService.finalizeOutbox(id: String, status: String, attempts: Int) {
    val now = System.currentTimeMillis()
    serverTransaction {
        BotWebhookOutbox.update({
            (BotWebhookOutbox.id eq id) and (BotWebhookOutbox.leaseOwner eq workerId)
        }) {
            it[BotWebhookOutbox.status] = status
            it[BotWebhookOutbox.attempts] = attempts
            it[BotWebhookOutbox.leaseOwner] = null
            it[BotWebhookOutbox.leaseUntil] = 0L
            it[BotWebhookOutbox.updatedAt] = now
        }
    }
}

/**
 * B12：重放——认领所有“无活跃租约”的 PENDING outbox 重新投递。租约过期或未认领的
 * 行都会在 [deliverWebhook] 内以原子 UPDATE 抢占，多实例下同一行只会被一个 worker 拿走。
 */
internal suspend fun BotWebhookService.replayStalePending() {
    var afterCreatedAt: Long? = null
    var afterId: String? = null
    repeat(MAX_REPLAY_PAGES_PER_SWEEP) {
        val page = replayStalePendingPage(DEFAULT_REPLAY_PAGE_SIZE, afterCreatedAt, afterId)
        if (page.size < DEFAULT_REPLAY_PAGE_SIZE) return
        val last = page.last()
        afterCreatedAt = last.createdAt
        afterId = last.id
    }
}

/**
 * B12：重放——只认领所有“无活跃租约”的 PENDING outbox 重新投递。
 *
 * P1-SRV-15：旧实现用 `selectAll()` 拉全表并把停用 Bot / 封禁 owner 的事件也重新入队，
 * 造成重放风暴。这里改为：
 * - 按 `created_at, id` 游标有界分页，单次调用只读取一个页面；
 * - 只保留 `BotApps.enabled = true` 且 owner 未删除、未封禁的条目；
 * - 仍然只处理 `PENDING` 且租约过期/未认领的行。
 * 多实例安全继续由 [claimLease] 的原子 UPDATE 保证，语义不变。
 */
internal suspend fun BotWebhookService.replayStalePendingPage(
    limit: Int,
    afterCreatedAt: Long?,
    afterId: String?,
): List<OutboxEntry> {
    require(limit > 0) { "limit must be positive" }
    val now = System.currentTimeMillis()
    val stale = serverTransaction {
        BotWebhookOutbox
            .innerJoin(BotApps, { BotWebhookOutbox.botId }, { BotApps.id })
            .innerJoin(Users, { BotApps.ownerUserId }, { Users.id })
            .selectAll()
            .where {
                (BotWebhookOutbox.status eq "PENDING") and
                    ((BotWebhookOutbox.leaseUntil lessEq now) or BotWebhookOutbox.leaseOwner.isNull()) and
                    (BotApps.enabled eq true) and
                    Users.deletedAt.isNull() and
                    (Users.suspendedUntil lessEq now)
            }
            .let { page ->
                if (afterCreatedAt == null || afterId == null) page
                    else page.andWhere {
                        ((BotWebhookOutbox.createdAt greater afterCreatedAt) or
                            ((BotWebhookOutbox.createdAt eq afterCreatedAt) and (BotWebhookOutbox.id greater afterId)))
                    }
            }
            .orderBy(BotWebhookOutbox.createdAt to SortOrder.ASC, BotWebhookOutbox.id to SortOrder.ASC)
            .limit(limit)
            .map { row ->
                OutboxEntry(
                    id = row[BotWebhookOutbox.id],
                    botId = row[BotWebhookOutbox.botId],
                    url = row[BotWebhookOutbox.url],
                    tokenHash = row[BotWebhookOutbox.tokenHash],
                    body = row[BotWebhookOutbox.body],
                    ts = row[BotWebhookOutbox.ts],
                    createdAt = row[BotWebhookOutbox.createdAt],
                )
            }
    }
    stale.forEach { entry ->
        enqueue {
            deliverWebhook(entry.id, entry.url, entry.body, entry.ts, entry.tokenHash, entry.botId)
        }
    }
    return stale
}

/** 单次重放页面大小；有界分页避免 outbox 积压时全表读与重放风暴。 */
internal const val DEFAULT_REPLAY_PAGE_SIZE = 100
internal const val MAX_REPLAY_PAGES_PER_SWEEP = 10
