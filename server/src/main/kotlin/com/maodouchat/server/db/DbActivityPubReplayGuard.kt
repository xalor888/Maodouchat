package com.maodouchat.server.db

import com.maodouchat.server.plugins.ActivityPubReplayGuard
import com.maodouchat.server.plugins.ReplayGuard
import com.maodouchat.server.service.isUniqueViolation
import com.maodouchat.server.tx.withSerializationRetrySuspend
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.insertIgnore
import org.jetbrains.exposed.sql.selectAll

/**
 * 重放票据的**跨实例实现**（B1 第二十五片）。
 *
 * 与 [ActivityPubReplayGuard] 语义一致（首次 true、TTL 内重复 false、空白键 false），
 * 但共享同一张表：多节点部署时同一请求**全局只被接受一次**。
 *
 * ## 与内存实现的差异
 * - 每次 `accept()` 会顺带删除过期行（`DELETE WHERE seen_at < now - ttl`），
 *   因此**不需要**再登记到维护循环；
 * - 并发下可能有两个实例同时判定"首次"，此时 `INSERT` 会撞主键——
 *   本实现把**主键冲突视为"已被别人接受"**返回 `false`，方向是安全的（宁可拒绝一次重试，
 *   也不重复处理同一请求）。
 */
class DbActivityPubReplayGuard(
    private val ttlMs: Long = ActivityPubReplayGuard.DEFAULT_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) : ReplayGuard {

    override suspend fun accept(guardKey: String): Boolean {
        if (guardKey.isBlank()) return false
        val normalizedKey = guardKey.take(MAX_GUARD_KEY_LENGTH)
        val now = clock()
        val expiredBefore = now - ttlMs
        return withSerializationRetrySuspend {
            try {
                serverTransaction {
                    FederationReplayKeys.deleteWhere { FederationReplayKeys.seenAt less expiredBefore }
                    if (isH2Db()) {
                        val exists = !FederationReplayKeys
                            .select(FederationReplayKeys.guardKey)
                            .where { FederationReplayKeys.guardKey eq normalizedKey }
                            .limit(1)
                            .empty()
                        if (exists) {
                            false
                        } else {
                            FederationReplayKeys.insert {
                                it[FederationReplayKeys.guardKey] = normalizedKey
                                it[seenAt] = now
                            }
                            true
                        }
                    } else {
                        FederationReplayKeys.insertIgnore {
                            it[FederationReplayKeys.guardKey] = normalizedKey
                            it[seenAt] = now
                        }.insertedCount > 0
                    }
                }
            } catch (error: Exception) {
                if (!isUniqueViolation(error)) throw error
                false
            }
        }
    }

    /** 当前票据条数（诊断/测试用）。 */
    suspend fun size(): Int = serverTransaction { FederationReplayKeys.selectAll().count().toInt() }

    private companion object {
        const val MAX_GUARD_KEY_LENGTH: Int = 128
    }
}
