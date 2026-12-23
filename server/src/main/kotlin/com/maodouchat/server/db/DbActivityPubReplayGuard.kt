package com.maodouchat.server.db

import com.maodouchat.server.plugins.ActivityPubReplayGuard
import com.maodouchat.server.plugins.ReplayGuard
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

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

    override fun accept(guardKey: String): Boolean {
        if (guardKey.isBlank()) return false
        val now = clock()
        return transaction {
            FederationReplayKeys.deleteWhere { FederationReplayKeys.seenAt less (now - ttlMs) }
            val exists = FederationReplayKeys.selectAll()
                .where { org.jetbrains.exposed.sql.SqlExpressionBuilder.run { FederationReplayKeys.guardKey eq guardKey } }
                .any()
            if (exists) {
                false
            } else {
                runCatching {
                    FederationReplayKeys.insert {
                        it[FederationReplayKeys.guardKey] = guardKey.take(128)
                        it[seenAt] = now
                    }
                }.isSuccess
            }
        }
    }

    /** 当前票据条数（诊断/测试用）。 */
    fun size(): Int = transaction { FederationReplayKeys.selectAll().count().toInt() }
}
