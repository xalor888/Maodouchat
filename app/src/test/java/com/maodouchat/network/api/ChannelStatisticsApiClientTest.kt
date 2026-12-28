package com.maodouchat.network.api

import com.maodouchat.core.model.ChannelStatisticsDto
import com.maodouchat.core.model.ChannelStatsDailyPointDto
import com.maodouchat.core.model.ChannelStatsTopPostDto
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelStatisticsApiClientTest {

    @Test
    fun `getStats requests channel stats endpoint with encoded timezone and bearer token`() = runBlocking {
        var captured: Request? = null
        val client = HttpChannelStatisticsApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { request ->
                captured = request
                Result.success(
                    """
                    {
                      "channelId": "ch_1",
                      "generatedAt": 1766836800000,
                      "timezone": "Asia/Shanghai",
                      "subscriberCount": 12,
                      "adminCount": 2,
                      "discussionBound": true,
                      "totalPosts": 5,
                      "postsLast7Days": 3,
                      "postsPrevious7Days": 2,
                      "postsLast30Days": 5,
                      "postTrendPercent": 50,
                      "averagePostsPerDay7d": 0.42857142857142855,
                      "dailyActivity14d": [{"date":"2026-12-27","label":"12/27","postCount":2}],
                      "totalViews": 100,
                      "viewCountPosts": 5,
                      "averageViewsPerPost": 20,
                      "maxViews": 60,
                      "reachPercent": 166.6,
                      "topPosts": [{"messageId":"m1","timestamp":1766830000000,"viewCount":60}]
                    }
                    """.trimIndent(),
                )
            },
        )

        val dto = client.getStats("tok_1", "ch_1", "Asia/Shanghai").getOrThrow()
        assertEquals("GET", captured?.method)
        assertEquals("Bearer tok_1", captured?.header("Authorization"))
        assertEquals(
            "https://api.example.com/api/channels/ch_1/stats?timezone=Asia%2FShanghai",
            captured?.url.toString(),
        )
        assertEquals(
            ChannelStatisticsDto(
                channelId = "ch_1",
                generatedAt = 1_766_836_800_000L,
                timezone = "Asia/Shanghai",
                subscriberCount = 12,
                adminCount = 2,
                discussionBound = true,
                totalPosts = 5,
                postsLast7Days = 3,
                postsPrevious7Days = 2,
                postsLast30Days = 5,
                postTrendPercent = 50,
                averagePostsPerDay7d = 3.0 / 7.0,
                dailyActivity14d = listOf(ChannelStatsDailyPointDto("2026-12-27", "12/27", 2)),
                totalViews = 100L,
                viewCountPosts = 5,
                averageViewsPerPost = 20L,
                maxViews = 60L,
                reachPercent = 166.6,
                topPosts = listOf(ChannelStatsTopPostDto("m1", 1_766_830_000_000L, 60L)),
            ),
            dto,
        )
    }

    @Test
    fun `getStats rejects blank channel id and parse rejects invalid payloads`() = runBlocking {
        val client = HttpChannelStatisticsApiClient(
            baseUrl = { "https://api.example.com" },
            execute = { Result.success("{}") },
        )
        assertTrue(client.getStats("tok", "   ").isFailure)
        assertNull(parseChannelStatistics("""{"channelId":"ch_1","totalPosts":-1}""", "ch_1"))
        assertNull(parseChannelStatistics("""{"channelId":"ch_1","totalViews":-5}""", "ch_1"))
        assertNull(
            parseChannelStatistics(
                """{"channelId":"ch_1","dailyActivity14d":[{"date":"bad-date","label":"x","postCount":1}]}""",
                "ch_1",
            ),
        )
        assertNull(
            parseChannelStatistics(
                """{"channelId":"ch_1","topPosts":[{"messageId":" ","timestamp":1,"viewCount":1}]}""",
                "ch_1",
            ),
        )
    }
}
