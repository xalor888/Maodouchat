package com.maodouchat.channel

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.ChannelStatisticsDto
import com.maodouchat.core.model.ChannelStatsDailyPointDto
import com.maodouchat.core.model.ChannelStatsTopPostDto
import com.maodouchat.core.model.ChannelViewCountDto
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.repository.ChannelStatisticsRepository
import com.maodouchat.data.repository.ChannelStatisticsSource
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
    private val legacyServerError = Result.failure<ChannelStatisticsDto>(
        ApiException(kind = ApiFailureKind.HTTP, statusCode = 404, serverMessage = "Not Found"),
    )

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
            fetchServerStats = { _, _, _ -> legacyServerError },
            fetchViewCount = { _, _, id ->
                Result.success(ChannelViewCountDto(ok = true, count = if (id == "m1") 80L else 20L))
            },
            loadDiscussionBound = { _, _ -> true },
            nowProvider = { nowMs },
            zoneIdProvider = { ZoneOffset.UTC },
        )

        val result = repo.load("ch-1", subscriberCount = 100).getOrThrow()
        assertEquals(ChannelStatisticsSource.LOCAL_FALLBACK, result.source)
        assertEquals(2, result.snapshot.totalPosts)
        assertEquals(5, result.snapshot.totalReplies)
        assertEquals(100L, result.snapshot.totalViews)
        assertEquals(50L, result.snapshot.averageViewsPerPost)
        assertEquals(0, result.viewsLoadFailedCount)
        assertEquals(true, result.discussionBound)
    }

    @Test
    fun `prefers server authoritative stats without per-message view or discussion calls`() = runBlocking {
        var viewCalls = 0
        var bindingCalls = 0
        var capturedTimezone: String? = null
        val localPost = post("m1", 10)
        val repo = ChannelStatisticsRepository(
            resolveToken = { "tok" },
            loadMessages = { _, _ -> listOf(localPost) },
            loadReplyCounts = { _, _ -> mapOf("m1" to 2) },
            fetchServerStats = { _, _, tz ->
                capturedTimezone = tz
                Result.success(
                    ChannelStatisticsDto(
                        channelId = "ch-1",
                        generatedAt = nowMs,
                        timezone = tz,
                        subscriberCount = 200,
                        adminCount = 4,
                        discussionBound = true,
                        totalPosts = 25,
                        postsLast7Days = 6,
                        postsPrevious7Days = 3,
                        postsLast30Days = 18,
                        postTrendPercent = 100,
                        averagePostsPerDay7d = 6.0 / 7.0,
                        dailyActivity14d = listOf(ChannelStatsDailyPointDto("2026-12-27", "12/27", 2)),
                        totalViews = 500L,
                        viewCountPosts = 25,
                        averageViewsPerPost = 20L,
                        maxViews = 90L,
                        reachPercent = 10.0,
                        topPosts = listOf(
                            ChannelStatsTopPostDto("remote-only", nowMs - 20_000L, 90L),
                            ChannelStatsTopPostDto("m1", nowMs - 10_000L, 45L),
                        ),
                    ),
                )
            },
            fetchViewCount = { _, _, _ ->
                viewCalls++
                Result.success(ChannelViewCountDto(ok = true, count = 1L))
            },
            loadDiscussionBound = { _, _ ->
                bindingCalls++
                false
            },
            nowProvider = { nowMs },
            zoneIdProvider = { ZoneOffset.UTC },
        )

        val result = repo.load("ch-1", subscriberCount = 12).getOrThrow()
        assertEquals("Z", capturedTimezone)
        assertEquals(0, viewCalls)
        assertEquals(0, bindingCalls)
        assertEquals(ChannelStatisticsSource.SERVER_AUTHORITATIVE, result.source)
        assertEquals(200, result.subscriberCount)
        assertEquals(4, result.adminCount)
        assertEquals(true, result.discussionBound)
        assertEquals(0, result.viewsLoadFailedCount)
        assertEquals(25, result.snapshot.totalPosts)
        assertEquals(500L, result.snapshot.totalViews)
        assertEquals(25, result.snapshot.fetchedViewCountPosts)
        assertEquals(25, result.snapshot.viewCandidatePosts)
        assertEquals("remote-only", result.snapshot.topPosts[0].messageId)
        assertEquals("Content m1", result.snapshot.topPosts[1].preview)
        assertEquals(2, result.snapshot.topPosts[1].replyCount)
    }

    @Test
    fun `skips legacy per-message fallback on forbidden or missing channel errors`() = runBlocking {
        val blockingErrors = listOf(
            ApiException(kind = ApiFailureKind.HTTP, statusCode = 403, serverCode = "CHANNEL_NOT_MEMBER"),
            ApiException(kind = ApiFailureKind.HTTP, statusCode = 401),
            ApiException(kind = ApiFailureKind.HTTP, statusCode = 429, serverCode = "RATE_LIMITED"),
            ApiException(kind = ApiFailureKind.HTTP, statusCode = 400, serverCode = "NOT_A_CHANNEL"),
            ApiException(kind = ApiFailureKind.HTTP, statusCode = 404, serverCode = "CHANNEL_NOT_FOUND"),
        )
        for (error in blockingErrors) {
            var viewCalls = 0
            var bindingCalls = 0
            val repo = ChannelStatisticsRepository(
                resolveToken = { "tok" },
                loadMessages = { _, _ -> listOf(post("m1")) },
                loadReplyCounts = { _, _ -> emptyMap() },
                fetchServerStats = { _, _, _ -> Result.failure(error) },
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
            assertEquals(ChannelStatisticsSource.LOCAL_FALLBACK, result.source)
            assertEquals(1, result.viewsLoadFailedCount)
            assertNull(result.discussionBound)
        }
    }

    @Test
    fun `stops fetching remaining views after 429 rate limit`() = runBlocking {
        val requested = mutableListOf<String>()
        val messages = listOf(post("m1", 1), post("m2", 2), post("m3", 3))
        val repo = ChannelStatisticsRepository(
            resolveToken = { "tok" },
            loadMessages = { _, _ -> messages },
            loadReplyCounts = { _, _ -> emptyMap() },
            fetchServerStats = { _, _, _ -> legacyServerError },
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
    fun `rethrows coroutine cancellation during view fetch`() {
        var threwCancellation = false
        runBlocking {
            val repo = ChannelStatisticsRepository(
                resolveToken = { "tok" },
                loadMessages = { _, _ -> listOf(post("m1")) },
                loadReplyCounts = { _, _ -> emptyMap() },
                fetchServerStats = { _, _, _ -> legacyServerError },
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

    @Test
    fun `rethrows coroutine cancellation during server stats fetch`() {
        var threwCancellation = false
        runBlocking {
            val repo = ChannelStatisticsRepository(
                resolveToken = { "tok" },
                loadMessages = { _, _ -> listOf(post("m1")) },
                loadReplyCounts = { _, _ -> emptyMap() },
                fetchServerStats = { _, _, _ -> throw CancellationException("cancelled") },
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
