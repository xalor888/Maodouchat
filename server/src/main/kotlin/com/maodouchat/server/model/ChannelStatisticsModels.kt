package com.maodouchat.server.model

import kotlinx.serialization.Serializable

/** Server-authoritative channel statistics derived from transport metadata only. */
@Serializable
data class ChannelStatisticsResponse(
    val channelId: String,
    val totalPosts: Int,
    val postsLast7Days: Int,
    val postsPrevious7Days: Int,
    val postsLast30Days: Int,
    val totalViews: Long,
    val postsWithViews: Int,
    val averageViewsPerPost: Long?,
    val maxViews: Long?,
    val totalComments: Int,
    val subscriberCount: Int,
    val viewCountsByMessageId: Map<String, Long>,
    val commentCountsByMessageId: Map<String, Int>,
    val generatedAtMs: Long,
)
