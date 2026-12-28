package com.maodouchat.core.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class ChannelStatisticsModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `remote channel statistics round trip maps and ignores unknown fields`() {
        val dto = ChannelStatisticsRemoteDto(
            channelId = "ch_1",
            totalPosts = 42,
            postsLast7Days = 7,
            postsPrevious7Days = 5,
            postsLast30Days = 30,
            totalViews = 900L,
            postsWithViews = 18,
            averageViewsPerPost = 50L,
            maxViews = 120L,
            totalComments = 14,
            subscriberCount = 200,
            viewCountsByMessageId = mapOf("m1" to 80L, "m2" to 20L),
            commentCountsByMessageId = mapOf("m1" to 3, "m2" to 1),
            generatedAtMs = 1234L,
        )

        val encoded = json.encodeToString(ChannelStatisticsRemoteDto.serializer(), dto)
        assertEquals(dto, json.decodeFromString(ChannelStatisticsRemoteDto.serializer(), encoded))
        assertEquals(
            dto,
            json.decodeFromString(
                ChannelStatisticsRemoteDto.serializer(),
                encoded.dropLast(1) + ""","extra":"ignored"}""",
            ),
        )
    }
}
