package com.maodouchat.core.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ChannelStatisticsModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `round-trips full server statistics payload`() {
        val dto = ChannelStatisticsDto(
            channelId = "ch_1",
            generatedAt = 1_766_836_800_000L,
            timezone = "Asia/Shanghai",
            subscriberCount = 120,
            adminCount = 3,
            discussionBound = true,
            totalPosts = 25,
            postsLast7Days = 6,
            postsPrevious7Days = 4,
            postsLast30Days = 18,
            postTrendPercent = 50,
            averagePostsPerDay7d = 6.0 / 7.0,
            dailyActivity14d = listOf(
                ChannelStatsDailyPointDto(date = "2026-12-27", label = "12/27", postCount = 2),
            ),
            totalViews = 900L,
            viewCountPosts = 25,
            averageViewsPerPost = 36L,
            maxViews = 120L,
            reachPercent = 30.0,
            topPosts = listOf(
                ChannelStatsTopPostDto(messageId = "m_1", timestamp = 1_766_800_000_000L, viewCount = 120L),
            ),
        )
        val encoded = json.encodeToString(ChannelStatisticsDto.serializer(), dto)
        assertEquals(dto, json.decodeFromString(ChannelStatisticsDto.serializer(), encoded))
    }

    @Test
    fun `defaults safely for sparse payloads and ignores unknown fields`() {
        val decoded = json.decodeFromString(
            ChannelStatisticsDto.serializer(),
            """{"channelId":"ch_2","totalPosts":4,"extraField":"ignored"}""",
        )
        assertEquals("ch_2", decoded.channelId)
        assertEquals("UTC", decoded.timezone)
        assertEquals(4, decoded.totalPosts)
        assertFalse(decoded.discussionBound)
        assertNull(decoded.postTrendPercent)
        assertNull(decoded.averageViewsPerPost)
        assertNull(decoded.maxViews)
        assertNull(decoded.reachPercent)
        assertEquals(emptyList(), decoded.dailyActivity14d)
        assertEquals(emptyList(), decoded.topPosts)
    }
}
