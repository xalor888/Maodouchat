package com.maodouchat.server.db

import com.maodouchat.server.plugins.ActivityPubDeliveryPolicy
import com.maodouchat.server.plugins.ActivityPubDeliveryQueue
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

/**
 * 队列表的数据库实现（B1 第十五片）。
 *
 * 与 [com.maodouchat.server.plugins.InMemoryActivityPubDeliveryQueue] **语义一致**，但持久化：
 * 进程重启不丢、多实例共享同一张表（唯一键 `(inbox_uri, activity_id)` 保证多实例并发入队也只有一行）。
 *
 * 每个方法各自开一个事务，便于被 worker 循环直接调用；批量处理时调用方如需一致性可在外层包事务。
 */
class DbActivityPubDeliveryQueue(
    private val clock: () -> Long = System::currentTimeMillis,
) : ActivityPubDeliveryQueue {

    override fun enqueue(
        inboxUri: String,
        activityId: String,
        payload: String,
        nowMs: Long,
    ): ActivityPubDeliveryQueue.Pending = transaction {
        val existing = FederationDeliveryQueue.selectAll()
            .where { (FederationDeliveryQueue.inboxUri eq inboxUri) and (FederationDeliveryQueue.activityId eq activityId) }
            .any()
        if (existing) {
            // 幂等：已存在则更新载荷并把计数与下次时间重置（契约见接口 KDoc）
            FederationDeliveryQueue.update({
                (FederationDeliveryQueue.inboxUri eq inboxUri) and (FederationDeliveryQueue.activityId eq activityId)
            }) {
                it[FederationDeliveryQueue.payload] = payload
                it[attempts] = 0
                it[nextAttemptAt] = nowMs
            }
        } else {
            FederationDeliveryQueue.insert {
                it[FederationDeliveryQueue.inboxUri] = inboxUri
                it[FederationDeliveryQueue.activityId] = activityId
                it[FederationDeliveryQueue.payload] = payload
                it[attempts] = 0
                it[nextAttemptAt] = nowMs
                it[createdAt] = clock()
            }
        }
        ActivityPubDeliveryQueue.Pending(
            inboxUri = inboxUri,
            activityId = activityId,
            payload = payload,
            attempts = 0,
            nextAttemptAtMs = nowMs,
        )
    }

    override fun due(nowMs: Long, limit: Int): List<ActivityPubDeliveryQueue.Pending> = transaction {
        FederationDeliveryQueue.selectAll()
            .where { FederationDeliveryQueue.nextAttemptAt lessEq nowMs }
            .orderBy(FederationDeliveryQueue.nextAttemptAt)
            .limit(limit.coerceAtLeast(0))
            .map {
                ActivityPubDeliveryQueue.Pending(
                    inboxUri = it[FederationDeliveryQueue.inboxUri],
                    activityId = it[FederationDeliveryQueue.activityId],
                    payload = it[FederationDeliveryQueue.payload],
                    attempts = it[FederationDeliveryQueue.attempts],
                    nextAttemptAtMs = it[FederationDeliveryQueue.nextAttemptAt],
                )
            }
    }

    override fun recordFailure(inboxUri: String, activityId: String, nowMs: Long, jitter: Double): Boolean = transaction {
        val row = FederationDeliveryQueue.selectAll()
            .where { (FederationDeliveryQueue.inboxUri eq inboxUri) and (FederationDeliveryQueue.activityId eq activityId) }
            .singleOrNull() ?: return@transaction false
        when (val decision = ActivityPubDeliveryPolicy.nextDecision(row[FederationDeliveryQueue.attempts] + 1, nowMs, jitter)) {
            is ActivityPubDeliveryPolicy.Decision.Retry -> {
                FederationDeliveryQueue.update({
                    (FederationDeliveryQueue.inboxUri eq inboxUri) and (FederationDeliveryQueue.activityId eq activityId)
                }) {
                    it[attempts] = decision.attemptNumber - 1
                    it[nextAttemptAt] = decision.nextAttemptAtMs
                }
                true
            }
            is ActivityPubDeliveryPolicy.Decision.GiveUp -> {
                deleteRow(inboxUri, activityId)
                false
            }
        }
    }

    override fun recordSuccess(inboxUri: String, activityId: String) {
        transaction { deleteRow(inboxUri, activityId) }
    }

    override fun size(): Int = transaction {
        FederationDeliveryQueue.selectAll().count().toInt()
    }

    private fun deleteRow(inboxUri: String, activityId: String) {
        FederationDeliveryQueue.deleteWhere {
            (FederationDeliveryQueue.inboxUri eq inboxUri) and (FederationDeliveryQueue.activityId eq activityId)
        }
    }
}
