package com.maodouchat.channel

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.ChannelStatisticsRemoteDto
import com.maodouchat.core.model.ChannelViewCountDto
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.repository.ChannelStatisticsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class ChannelStatisticsRepositoryTest {

    private val nowMs = Instant.parse("2026-12-27T12:00:00Z").toEpochMilli()

    private fun post(id: String, offsetSec: Long = 0L) = Message(
        id = id,
        chatId = "ch-1",
        senderId = "owner",
        content = "Content $id",
        type = MessageType.TEXT,
        timestamp = nowMs - offsetSec * 1_000L,
    )

    @Test
    fun `blank chatId fails cleanly`() = runBlocking {
        val repo = ChannelStatisticsRepository(
            resolveToken = { "tok" },
            loadMessages = { _, _ -> emptyList() },
        )
        assertTrue(repo.load("   ", subscriberCount = 10).isFailure)
    }

    @Test
    fun `loads local metrics reply counts remote views and discussion binding`() = runBlocking {
        val messages = listOf(post("m1", 10), post("m2", 20))
        val repo = ChannelStatisticsRepository(
            resolveToken = { "tok" },
            loadMessages = { _, _ -> messages },
            loadReplyCounts = { _, ids ->
                assertEquals(listOf("m1", "m2"), ids)
                mapOf("m1" to 4, "m2" to 1)
            },
            fetchViewCount = { _, _, id ->
                Result.success(ChannelViewCountDto(ok = true, count = if (id == "m1") 80L else 20L))
            },
            loadDiscussionBound = { _, _ -> true },
            nowProvider = { nowMs },
            zoneIdProvider = { ZoneOffset.UTC },
        )

        val result = repo.load("ch-1", subscriberCount = 100).getOrThrow()
        assertEquals(2, result.snapshot.totalPosts)
        assertEquals(5, result.snapshot.totalReplies)
        assertEquals(100L, result.snapshot.totalViews)
        assertEquals(50L, result.snapshot.averageViewsPerPost)
        assertEquals(0, result.viewsLoadFailedCount)
        assertEquals(true, result.discussionBound)
    }

    @Test
    fun `stops fetching remaining views after 429 rate limit`() = runBlocking {
        val requested = mutableListOf<String>()
        val messages = listOf(post("m1", 1), post("m2", 2), post("m3", 3))
        val repo = ChannelStatisticsRepository(
            resolveToken = { "tok" },
            loadMessages = { _, _ -> messages },
            loadReplyCounts = { _, _ -> emptyMap() },
            fetchViewCount = { _, _, id ->
                requested += id
                Result.failure(
                    ApiException(
                        serverMessage = "Too many requests",
                        statusCode = 429,
                        kind = ApiFailureKind.HTTP,
                    ),
                )
            },
            loadDiscussionBound = { _, _ -> false },
            nowProvider = { nowMs },
            zoneIdProvider = { ZoneOffset.UTC },
        )

        val result = repo.load("ch-1", subscriberCount = 50).getOrThrow()
        assertEquals(listOf("m1"), requested)
        assertEquals(3, result.viewsLoadFailedCount)
        assertEquals(0, result.snapshot.fetchedViewCountPosts)
        assertFalse(result.snapshot.hasViews)
        assertEquals(false, result.discussionBound)
    }

    @Test
    fun `missing token skips remote calls without failing local stats`() = runBlocking {
        var viewCalls = 0
        var bindingCalls = 0
        val repo = ChannelStatisticsRepository(
            resolveToken = { null },
            loadMessages = { _, _ -> listOf(post("m1")) },
            loadReplyCounts = { _, _ -> emptyMap() },
            fetchViewCount = { _, _, _ ->
                viewCalls++
                Result.success(ChannelViewCountDto(ok = true, count = 1L))
            },
            loadDiscussionBound = { _, _ ->
                bindingCalls++
                true
            },
            nowProvider = { nowMs },
            zoneIdProvider = { ZoneOffset.UTC },
        )

        val result = repo.load("ch-1", subscriberCount = 10).getOrThrow()
        assertEquals(0, viewCalls)
        assertEquals(0, bindingCalls)
        assertEquals(1, result.snapshot.totalPosts)
        assertEquals(1, result.viewsLoadFailedCount)
        assertNull(result.discussionBound)
    }

    @Test
    fun `server aggregate fills truncated totals and reuses per-post view and comment counts`() = runBlocking {
        var viewCalls = 0
        val messages = listOf(post("m1", 10), post("m2", 20), post("m3", 30))
        val repo = ChannelStatisticsRepository(
            resolveToken = { "tok" },
            fetchRemoteStatistics = { _, _ ->
                Result.success(
                    ChannelStatisticsRemoteDto(
                        channelId = "ch-1",
                        totalPosts = 900,
                        postsLast7Days = 12,
                        postsPrevious7Days = 8,
                        postsLast30Days = 40,
                        totalViews = 5000L,
                        postsWithViews = 100,
                        averageViewsPerPost = 50L,
                        maxViews = 300L,
                        totalComments = 77,
                        subscriberCount = 200,
                        viewCountsByMessageId = mapOf("m1" to 80L, "m2" to 20L),
                        commentCountsByMessageId = mapOf("m1" to 4, "m2" to 1),
                    ),
                )
            },
            loadMessages = { _, _ -> messages },
            loadReplyCounts = { _, _ -> mapOf("m1" to 1) },
            fetchViewCount = { _, _, _ ->
                viewCalls++
                error("server-provided view counts should not be fetched again")
            },
            loadDiscussionBound = { _, _ -> true },
            nowProvider = { nowMs },
            zoneIdProvider = { ZoneOffset.UTC },
        )

        val result = repo.load("ch-1", subscriberCount = 100, sampleLimit = 2, maxViewFetches = 2).getOrThrow()
        val snapshot = result.snapshot
        assertTrue(result.serverAggregateApplied)
        assertEquals(0, viewCalls)
        assertEquals(900, snapshot.totalPosts)
        assertEquals(12, snapshot.postsLast7Days)
        assertEquals(8, snapshot.postsPrevious7Days)
        assertEquals(40, snapshot.postsLast30Days)
        assertEquals(5000L, snapshot.totalViews)
        assertEquals(100, snapshot.fetchedViewCountPosts)
        assertEquals(50L, snapshot.averageViewsPerPost)
        assertEquals(300L, snapshot.maxViews)
        assertEquals(77, snapshot.totalReplies)
        assertEquals(50.0, snapshot.reachPercent!!, 0.001)
        assertNull(snapshot.engagementRatePercent)
        assertEquals(80L, snapshot.topPosts.first { it.messageId == "m1" }.viewCount)
        assertEquals(4, snapshot.topPosts.first { it.messageId == "m1" }.replyCount)
    }

    @Test
    fun `server view counts skip only the posts already covered`() = runBlocking {
        val requested = mutableListOf<String>()
        val repo = ChannelStatisticsRepository(
            resolveToken = { "tok" },
            fetchRemoteStatistics = { _, _ ->
                Result.success(
                    ChannelStatisticsRemoteDto(
                        channelId = "ch-1",
                        totalPosts = 2,
                        viewCountsByMessageId = mapOf("m1" to 80L),
                    ),
                )
            },
            loadMessages = { _, _ -> listOf(post("m1", 10), post("m2", 20)) },
            loadReplyCounts = { _, _ -> emptyMap() },
            fetchViewCount = { _, _, id ->
                requested += id
                Result.success(ChannelViewCountDto(ok = true, count = 20L))
            },
            loadDiscussionBound = { _, _ -> null },
            nowProvider = { nowMs },
            zoneIdProvider = { ZoneOffset.UTC },
        )

        val result = repo.load("ch-1", subscriberCount = 10).getOrThrow()
        assertEquals(listOf("m2"), requested)
        assertFalse(result.serverAggregateApplied)
        assertEquals(2, result.snapshot.totalPosts)
        assertEquals(100L, result.snapshot.totalViews)
    }

    @Test
    fun `rethrows coroutine cancellation during view fetch`() {
        var threwCancellation = false
        runBlocking {
            val repo = ChannelStatisticsRepository(
                resolveToken = { "tok" },
                loadMessages = { _, _ -> listOf(post("m1")) },
                loadReplyCounts = { _, _ -> emptyMap() },
                fetchViewCount = { _, _, _ -> throw CancellationException("cancelled") },
                nowProvider = { nowMs },
                zoneIdProvider = { ZoneOffset.UTC },
            )
            try {
                repo.load("ch-1", subscriberCount = 10)
            } catch (_: CancellationException) {
                threwCancellation = true
            }
        }
        assertTrue(threwCancellation)
    }
}
