package com.maodouchat.core.model

import kotlinx.serialization.Serializable

/** Server-authoritative channel statistics derived from transport metadata only. */
@Serializable
data class ChannelStatisticsRemoteDto(
    val channelId: String = "",
    val totalPosts: Int = 0,
    val postsLast7Days: Int = 0,
    val postsPrevious7Days: Int = 0,
    val postsLast30Days: Int = 0,
    val totalViews: Long = 0L,
    val postsWithViews: Int = 0,
    val averageViewsPerPost: Long? = null,
    val maxViews: Long? = null,
    val totalComments: Int = 0,
    val subscriberCount: Int = 0,
    val viewCountsByMessageId: Map<String, Long> = emptyMap(),
    val commentCountsByMessageId: Map<String, Int> = emptyMap(),
    val generatedAtMs: Long = 0L,
)
