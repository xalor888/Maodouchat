package com.maodouchat.server.repository

import com.maodouchat.server.db.RateLimitStatsSnapshots
import com.maodouchat.server.db.isH2Db
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.common.RateLimitStats
import com.maodouchat.server.common.RateLimitStatsProvider
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.statements.UpdateBuilder
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.upsert

/** 限流采样写路径：分钟桶记录与过期清理。 */

/** 写入/更新一个分钟桶（幂等，按 bucketStartMs 唯一）。 */
suspend fun RateLimitStatsRepository.recordMinute(now: Long = System.currentTimeMillis()) {
    val stats = RateLimitStatsProvider.get().getStats()
    val bucketStart = now - now % 60_000L
    serverTransaction {
        if (isH2Db()) {
            // H2 2.x 不支持 Exposed 单键 upsert 生成的 MERGE ... USING (VALUES)，用 select→update/insert
            val exists = !RateLimitStatsSnapshots.select(RateLimitStatsSnapshots.id)
                .where { RateLimitStatsSnapshots.bucketStartMs eq bucketStart }
                .limit(1)
                .empty()
            if (!exists) {
                RateLimitStatsSnapshots.insert {
                    it[RateLimitStatsSnapshots.bucketStartMs] = bucketStart
                    it.fillSnapshotMetrics(stats, now)
                }
            } else {
                RateLimitStatsSnapshots.update({ RateLimitStatsSnapshots.bucketStartMs eq bucketStart }) {
                    it.fillSnapshotMetrics(stats, now)
                }
            }
        } else {
            RateLimitStatsSnapshots.upsert(RateLimitStatsSnapshots.bucketStartMs) {
                it[RateLimitStatsSnapshots.bucketStartMs] = bucketStart
                it.fillSnapshotMetrics(stats, now)
            }
        }
    }
}

/** 清理早于 [beforeMs] 的快照，返回删除行数。 */
suspend fun RateLimitStatsRepository.prune(beforeMs: Long): Int = serverTransaction {
    RateLimitStatsSnapshots.deleteWhere { RateLimitStatsSnapshots.bucketStartMs less beforeMs }
}

private fun UpdateBuilder<*>.fillSnapshotMetrics(stats: RateLimitStats, sampledAt: Long) {
    this[RateLimitStatsSnapshots.allowed] = stats.allowed
    this[RateLimitStatsSnapshots.rejected] = stats.rejected
    this[RateLimitStatsSnapshots.totalBuckets] = stats.totalBuckets
    this[RateLimitStatsSnapshots.maxBuckets] = stats.maxBuckets
    this[RateLimitStatsSnapshots.maxPerMinute] = stats.maxPerMinute
    this[RateLimitStatsSnapshots.sampledAt] = sampledAt
}
