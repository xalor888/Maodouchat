package com.maodouchat.server.repository

import com.maodouchat.server.db.RateLimitStatsSnapshots
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.common.RateLimitStatsProvider
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greaterEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll

/** 限流仪表盘读路径：区间聚合与快照新鲜度。 */

/** 聚合 [fromMs, toMs) 范围内的分钟桶为仪表盘序列。 */
suspend fun RateLimitStatsRepository.summarize(fromMs: Long, toMs: Long): DashboardSummary = serverTransaction {
    summarizeInTx(fromMs, toMs)
}

/** 单事务读取仪表盘聚合序列与最新快照时间戳，避免同一请求开两次事务。 */
suspend fun RateLimitStatsRepository.dashboardSnapshot(
    fromMs: Long,
    toMs: Long,
): RateLimitDashboardSnapshot = serverTransaction {
    RateLimitDashboardSnapshot(
        summary = summarizeInTx(fromMs, toMs),
        lastSnapshotAt = lastSnapshotAtInTx(),
    )
}

/** 最近一次快照时间（用于前端展示数据新鲜度）。 */
suspend fun RateLimitStatsRepository.lastSnapshotAt(): Long? = serverTransaction {
    lastSnapshotAtInTx()
}

private fun summarizeInTx(fromMs: Long, toMs: Long): DashboardSummary {
    val buckets = RateLimitStatsSnapshots.selectAll().where {
        (RateLimitStatsSnapshots.bucketStartMs greaterEq fromMs) and
            (RateLimitStatsSnapshots.bucketStartMs less toMs)
    }.orderBy(RateLimitStatsSnapshots.bucketStartMs)
        .map { it.toMinuteBucket() }

    val points = mutableListOf<SummaryPoint>()
    var prev: MinuteBucket? = null
    var totalAllowed = 0L
    var totalRejected = 0L
    var peakRejectedPerMinute = 0L
    for (b in buckets) {
        val prevB = prev
        val allowedDelta = if (prevB != null) (b.allowed - prevB.allowed).coerceAtLeast(0) else 0L
        val rejectedDelta = if (prevB != null) (b.rejected - prevB.rejected).coerceAtLeast(0) else 0L
        totalAllowed += allowedDelta
        totalRejected += rejectedDelta
        if (rejectedDelta > peakRejectedPerMinute) peakRejectedPerMinute = rejectedDelta
        points += SummaryPoint(
            bucketStartMs = b.bucketStartMs,
            allowedDelta = allowedDelta,
            rejectedDelta = rejectedDelta,
            avgTotalBuckets = b.totalBuckets.toLong(),
            maxTotalBuckets = b.totalBuckets.toLong(),
            maxPerMinute = b.maxPerMinute
        )
        prev = b
    }
    return DashboardSummary(
        points = points,
        totalAllowed = totalAllowed,
        totalRejected = totalRejected,
        peakRejectionsPerMinute = peakRejectedPerMinute,
        live = RateLimitStatsProvider.get().getStats()
    )
}

private fun lastSnapshotAtInTx(): Long? =
    RateLimitStatsSnapshots.select(RateLimitStatsSnapshots.sampledAt)
        .orderBy(RateLimitStatsSnapshots.sampledAt, SortOrder.DESC)
        .limit(1)
        .firstOrNull()
        ?.get(RateLimitStatsSnapshots.sampledAt)

internal fun ResultRow.toMinuteBucket(): MinuteBucket = MinuteBucket(
    bucketStartMs = this[RateLimitStatsSnapshots.bucketStartMs],
    allowed = this[RateLimitStatsSnapshots.allowed],
    rejected = this[RateLimitStatsSnapshots.rejected],
    totalBuckets = this[RateLimitStatsSnapshots.totalBuckets],
    maxBuckets = this[RateLimitStatsSnapshots.maxBuckets],
    maxPerMinute = this[RateLimitStatsSnapshots.maxPerMinute],
    sampledAt = this[RateLimitStatsSnapshots.sampledAt]
)
