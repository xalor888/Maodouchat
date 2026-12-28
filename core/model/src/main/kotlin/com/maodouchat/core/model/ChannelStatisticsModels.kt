package com.maodouchat.core.model

import kotlinx.serialization.Serializable

@Serializable
data class ChannelStatsDailyPointDto(
    val date: String = "",
    val label: String = "",
    val postCount: Int = 0,
)

@Serializable
data class ChannelStatsTopPostDto(
    val messageId: String = "",
    val timestamp: Long = 0L,
    val viewCount: Long = 0L,
)

@Serializable
data class ChannelStatisticsDto(
    val channelId: String = "",
    val generatedAt: Long = 0L,
    val timezone: String = "UTC",
    val subscriberCount: Int = 0,
    val adminCount: Int = 0,
    val discussionBound: Boolean = false,
    val totalPosts: Int = 0,
    val postsLast7Days: Int = 0,
    val postsPrevious7Days: Int = 0,
    val postsLast30Days: Int = 0,
    val postTrendPercent: Int? = null,
    val averagePostsPerDay7d: Double = 0.0,
    val dailyActivity14d: List<ChannelStatsDailyPointDto> = emptyList(),
    val totalViews: Long = 0L,
    val viewCountPosts: Int = 0,
    val averageViewsPerPost: Long? = null,
    val maxViews: Long? = null,
    val reachPercent: Double? = null,
    val topPosts: List<ChannelStatsTopPostDto> = emptyList(),
)
