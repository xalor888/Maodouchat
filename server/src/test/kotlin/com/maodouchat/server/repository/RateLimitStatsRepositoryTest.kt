package com.maodouchat.server.repository

import com.maodouchat.server.common.RateLimitStats
import com.maodouchat.server.common.RateLimitStatsProvider
import com.maodouchat.server.db.RateLimitStatsSnapshots
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RateLimitStatsRepositoryTest {

    private lateinit var repo: RateLimitStatsRepository
    private lateinit var previousProvider: RateLimitStatsProvider
    private var currentStats = RateLimitStats(0L, 0L, 0, 100, 60)

    @BeforeTest
    fun setUp() {
        Database.connect(
            "jdbc:h2:mem:rate_limit_stats_${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
        initDatabase()
        previousProvider = RateLimitStatsProvider.get()
        RateLimitStatsProvider.register { currentStats }
        repo = RateLimitStatsRepository()
    }

    @AfterTest
    fun tearDown() {
        RateLimitStatsProvider.register(previousProvider)
    }

    @Test
    fun `recordMinute aligns to minute bucket and updates existing row idempotently`() = runBlocking {
        assertNull(repo.lastSnapshotAt())

        currentStats = RateLimitStats(allowed = 10L, rejected = 1L, totalBuckets = 3, maxBuckets = 100, maxPerMinute = 60)
        repo.recordMinute(now = 120_005L)

        currentStats = RateLimitStats(allowed = 25L, rejected = 4L, totalBuckets = 5, maxBuckets = 100, maxPerMinute = 60)
        repo.recordMinute(now = 120_999L)

        val rows = transaction { RateLimitStatsSnapshots.selectAll().toList() }
        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals(120_000L, row[RateLimitStatsSnapshots.bucketStartMs])
        assertEquals(25L, row[RateLimitStatsSnapshots.allowed])
        assertEquals(4L, row[RateLimitStatsSnapshots.rejected])
        assertEquals(5, row[RateLimitStatsSnapshots.totalBuckets])
        assertEquals(120_999L, row[RateLimitStatsSnapshots.sampledAt])
        assertEquals(120_999L, repo.lastSnapshotAt())
    }

    @Test
    fun `summarize and dashboardSnapshot compute monotonic deltas, clamp resets, and honor range`() = runBlocking {
        currentStats = RateLimitStats(allowed = 100L, rejected = 10L, totalBuckets = 2, maxBuckets = 100, maxPerMinute = 60)
        repo.recordMinute(now = 60_000L)

        currentStats = RateLimitStats(allowed = 140L, rejected = 18L, totalBuckets = 4, maxBuckets = 100, maxPerMinute = 60)
        repo.recordMinute(now = 120_000L)

        // Simulate process restart counter reset: negative delta must clamp to 0
        currentStats = RateLimitStats(allowed = 5L, rejected = 2L, totalBuckets = 1, maxBuckets = 100, maxPerMinute = 60)
        repo.recordMinute(now = 180_000L)

        currentStats = RateLimitStats(allowed = 20L, rejected = 5L, totalBuckets = 2, maxBuckets = 100, maxPerMinute = 60)
        repo.recordMinute(now = 240_500L)

        val snapshot = repo.dashboardSnapshot(fromMs = 60_000L, toMs = 240_000L)
        assertEquals(240_500L, snapshot.lastSnapshotAt)
        assertEquals(listOf(60_000L, 120_000L, 180_000L), snapshot.summary.points.map { it.bucketStartMs })
        assertEquals(listOf(0L, 40L, 0L), snapshot.summary.points.map { it.allowedDelta })
        assertEquals(listOf(0L, 8L, 0L), snapshot.summary.points.map { it.rejectedDelta })
        assertEquals(40L, snapshot.summary.totalAllowed)
        assertEquals(8L, snapshot.summary.totalRejected)
        assertEquals(8L, snapshot.summary.peakRejectionsPerMinute)
        assertEquals(currentStats, snapshot.summary.live)
        assertEquals(snapshot.summary, repo.summarize(fromMs = 60_000L, toMs = 240_000L))
    }

    @Test
    fun `prune deletes only buckets strictly older than cutoff`() = runBlocking {
        currentStats = RateLimitStats(allowed = 1L, rejected = 0L, totalBuckets = 1, maxBuckets = 100, maxPerMinute = 60)
        repo.recordMinute(now = 60_000L)
        repo.recordMinute(now = 120_000L)
        repo.recordMinute(now = 180_000L)

        assertEquals(1, repo.prune(beforeMs = 120_000L))
        assertEquals(0, repo.prune(beforeMs = 120_000L))

        val remaining = transaction {
            RateLimitStatsSnapshots.selectAll()
                .map { it[RateLimitStatsSnapshots.bucketStartMs] }
                .sorted()
        }
        assertEquals(listOf(120_000L, 180_000L), remaining)
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
