package com.maodouchat.server.db

import com.maodouchat.server.plugins.ActivityPubDeliveryPolicy
import com.maodouchat.server.plugins.ActivityPubDeliveryQueue
import com.maodouchat.server.service.isUniqueViolation
import com.maodouchat.server.tx.withSerializationRetrySuspend
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.intParam
import org.jetbrains.exposed.sql.longParam
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.stringParam
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.upsert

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

    override suspend fun enqueue(
        inboxUri: String,
        activityId: String,
        payload: String,
        nowMs: Long,
    ): ActivityPubDeliveryQueue.Pending {
        val createdAtMs = clock()
        withSerializationRetrySuspend {
            try {
                serverTransaction {
                    if (isH2Db()) {
                        val updated = updateRow(inboxUri, activityId, payload, nowMs)
                        if (updated == 0) {
                            FederationDeliveryQueue.insert {
                                it[FederationDeliveryQueue.inboxUri] = inboxUri
                                it[FederationDeliveryQueue.activityId] = activityId
                                it[FederationDeliveryQueue.payload] = payload
                                it[attempts] = 0
                                it[nextAttemptAt] = nowMs
                                it[createdAt] = createdAtMs
                            }
                        }
                    } else {
                        FederationDeliveryQueue.upsert(
                            FederationDeliveryQueue.inboxUri,
                            FederationDeliveryQueue.activityId,
                            onUpdate = listOf(
                                FederationDeliveryQueue.payload to stringParam(payload),
                                FederationDeliveryQueue.attempts to intParam(0),
                                FederationDeliveryQueue.nextAttemptAt to longParam(nowMs),
                            ),
                        ) {
                            it[FederationDeliveryQueue.inboxUri] = inboxUri
                            it[FederationDeliveryQueue.activityId] = activityId
                            it[FederationDeliveryQueue.payload] = payload
                            it[attempts] = 0
                            it[nextAttemptAt] = nowMs
                            it[createdAt] = createdAtMs
                        }
                    }
                }
            } catch (error: Exception) {
                if (!isUniqueViolation(error)) throw error
                serverTransaction {
                    updateRow(inboxUri, activityId, payload, nowMs)
                }
            }
        }
        return ActivityPubDeliveryQueue.Pending(
            inboxUri = inboxUri,
            activityId = activityId,
            payload = payload,
            attempts = 0,
            nextAttemptAtMs = nowMs,
        )
    }

    override suspend fun due(nowMs: Long, limit: Int): List<ActivityPubDeliveryQueue.Pending> {
        if (limit <= 0) return emptyList()
        return serverTransaction {
            FederationDeliveryQueue
                .select(
                    FederationDeliveryQueue.inboxUri,
                    FederationDeliveryQueue.activityId,
                    FederationDeliveryQueue.payload,
                    FederationDeliveryQueue.attempts,
                    FederationDeliveryQueue.nextAttemptAt,
                )
                .where { FederationDeliveryQueue.nextAttemptAt lessEq nowMs }
                .orderBy(FederationDeliveryQueue.nextAttemptAt)
                .limit(limit)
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
    }

    override suspend fun recordFailure(inboxUri: String, activityId: String, nowMs: Long, jitter: Double): Boolean =
        withSerializationRetrySuspend {
            serverTransaction {
                val row = FederationDeliveryQueue
                    .select(FederationDeliveryQueue.attempts)
                    .where { (FederationDeliveryQueue.inboxUri eq inboxUri) and (FederationDeliveryQueue.activityId eq activityId) }
                    .forUpdate()
                    .singleOrNull() ?: return@serverTransaction false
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
        }

    override suspend fun recordSuccess(inboxUri: String, activityId: String) {
        serverTransaction { deleteRow(inboxUri, activityId) }
    }

    override suspend fun size(): Int = serverTransaction {
        FederationDeliveryQueue.selectAll().count().toInt()
    }

    private fun updateRow(inboxUri: String, activityId: String, payload: String, nowMs: Long): Int =
        FederationDeliveryQueue.update({
            (FederationDeliveryQueue.inboxUri eq inboxUri) and (FederationDeliveryQueue.activityId eq activityId)
        }) {
            it[FederationDeliveryQueue.payload] = payload
            it[attempts] = 0
            it[nextAttemptAt] = nowMs
        }

    private fun deleteRow(inboxUri: String, activityId: String) {
        FederationDeliveryQueue.deleteWhere {
            (FederationDeliveryQueue.inboxUri eq inboxUri) and (FederationDeliveryQueue.activityId eq activityId)
        }
    }
}
