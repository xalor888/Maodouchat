package com.maodouchat.server.repository

import com.maodouchat.server.db.ChannelDiscussionLinks
import com.maodouchat.server.db.ChannelMessageViews
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChatType
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.count
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Serializable
data class ChannelStatsDailyPointResponse(
    val date: String,
    val label: String,
    val postCount: Int,
)

@Serializable
data class ChannelStatsTopPostResponse(
    val messageId: String,
    val timestamp: Long,
    val viewCount: Long,
)

@Serializable
data class ChannelStatisticsResponse(
    val channelId: String,
    val generatedAt: Long,
    val timezone: String,
    val subscriberCount: Int,
    val adminCount: Int,
    val discussionBound: Boolean,
    val totalPosts: Int,
    val postsLast7Days: Int,
    val postsPrevious7Days: Int,
    val postsLast30Days: Int,
    val postTrendPercent: Int?,
    val averagePostsPerDay7d: Double,
    val dailyActivity14d: List<ChannelStatsDailyPointResponse>,
    val totalViews: Long,
    val viewCountPosts: Int,
    val averageViewsPerPost: Long?,
    val maxViews: Long?,
    val reachPercent: Double?,
    val topPosts: List<ChannelStatsTopPostResponse>,
)

sealed interface ChannelStatisticsResult {
    data class Ok(val stats: ChannelStatisticsResponse) : ChannelStatisticsResult
    data object ChannelNotFound : ChannelStatisticsResult
    data object NotMember : ChannelStatisticsResult
    data object NotAChannel : ChannelStatisticsResult
}

class ChannelStatisticsRepository {

    suspend fun getStats(
        channelId: String,
        userId: String,
        zoneId: ZoneId = ZoneId.of("UTC"),
        nowEpochMs: Long = System.currentTimeMillis(),
    ): ChannelStatisticsResult = serverTransaction {
        val chat = Chats.select(Chats.id, Chats.chatType)
            .where { Chats.id eq channelId }
            .limit(1)
            .firstOrNull()
            ?: return@serverTransaction ChannelStatisticsResult.ChannelNotFound

        val isMember = ChatParticipants.select(ChatParticipants.userId)
            .where {
                (ChatParticipants.chatId eq channelId) and
                    (ChatParticipants.userId eq userId)
            }
            .limit(1)
            .any()
        if (!isMember) {
            return@serverTransaction ChannelStatisticsResult.NotMember
        }
        if (chat[Chats.chatType] != ChatType.CHANNEL) {
            return@serverTransaction ChannelStatisticsResult.NotAChannel
        }

        val participantRoles = ChatParticipants.select(ChatParticipants.role)
            .where { ChatParticipants.chatId eq channelId }
            .map { it[ChatParticipants.role] }
        val subscriberCount = participantRoles.size
        val adminCount = participantRoles.count { it in ADMIN_ROLES }
        val discussionBound = ChannelDiscussionLinks.select(ChannelDiscussionLinks.channelId)
            .where { ChannelDiscussionLinks.channelId eq channelId }
            .limit(1)
            .any()

        val postTimestamps = loadEligiblePostTimestampsInTx(channelId)
        val viewCountsByMessage = if (postTimestamps.isEmpty()) {
            emptyMap()
        } else {
            loadViewCountsInTx(channelId, postTimestamps.keys)
        }

        ChannelStatisticsResult.Ok(
            aggregate(
                channelId = channelId,
                postTimestamps = postTimestamps,
                viewCountsByMessage = viewCountsByMessage,
                subscriberCount = subscriberCount,
                adminCount = adminCount,
                discussionBound = discussionBound,
                zoneId = zoneId,
                nowEpochMs = nowEpochMs,
            ),
        )
    }

    private fun loadEligiblePostTimestampsInTx(channelId: String): Map<String, Long> {
        val excludedServiceIds = HashSet<String>()
        val activeServiceTimestamps = LinkedHashMap<String, Long>()
        ServiceMessages.select(
            ServiceMessages.id,
            ServiceMessages.type,
            ServiceMessages.timestamp,
            ServiceMessages.deletedAt,
        )
            .where { ServiceMessages.chatId eq channelId }
            .forEach { row ->
                val serviceId = row[ServiceMessages.id]
                val normalizedType = row[ServiceMessages.type].trim().uppercase(Locale.ROOT)
                val isDeleted = row[ServiceMessages.deletedAt] != null
                if (isDeleted || normalizedType in EXCLUDED_SERVICE_TYPES) {
                    excludedServiceIds += serviceId
                } else if (serviceId.isNotBlank()) {
                    activeServiceTimestamps[serviceId] = row[ServiceMessages.timestamp]
                }
            }

        val postTimestamps = LinkedHashMap<String, Long>()
        MessagingV2Messages.select(
            MessagingV2Messages.id,
            MessagingV2Messages.serverTimestamp,
        )
            .where {
                (MessagingV2Messages.conversationId eq channelId) and
                    (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE)
            }
            .forEach { row ->
                val messageId = row[MessagingV2Messages.id]
                if (messageId.isNotBlank() && messageId !in excludedServiceIds) {
                    postTimestamps[messageId] = row[MessagingV2Messages.serverTimestamp]
                }
            }

        for ((serviceId, serviceTimestamp) in activeServiceTimestamps) {
            if (serviceId !in postTimestamps) {
                postTimestamps[serviceId] = serviceTimestamp
            }
        }
        return postTimestamps
    }

    private fun loadViewCountsInTx(
        channelId: String,
        eligiblePostIds: Set<String>,
    ): Map<String, Long> {
        val viewCountExpr = ChannelMessageViews.viewerId.count()
        val counts = HashMap<String, Long>()
        ChannelMessageViews.select(ChannelMessageViews.messageId, viewCountExpr)
            .where { ChannelMessageViews.chatId eq channelId }
            .groupBy(ChannelMessageViews.messageId)
            .forEach { row ->
                val messageId = row[ChannelMessageViews.messageId]
                if (messageId in eligiblePostIds) {
                    counts[messageId] = row[viewCountExpr]
                }
            }
        return counts
    }

    private fun aggregate(
        channelId: String,
        postTimestamps: Map<String, Long>,
        viewCountsByMessage: Map<String, Long>,
        subscriberCount: Int,
        adminCount: Int,
        discussionBound: Boolean,
        zoneId: ZoneId,
        nowEpochMs: Long,
    ): ChannelStatisticsResponse {
        val start7d = nowEpochMs - SEVEN_DAYS_MS
        val start14d = nowEpochMs - FOURTEEN_DAYS_MS
        val start30d = nowEpochMs - THIRTY_DAYS_MS

        val today = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalDate()
        val windowStartDate = today.minusDays((ACTIVITY_WINDOW_DAYS - 1).toLong())
        val dailyCounts = HashMap<LocalDate, Int>()

        var postsLast7Days = 0
        var postsPrevious7Days = 0
        var postsLast30Days = 0
        var totalViews = 0L
        var maxViews: Long? = null

        val rankedPosts = ArrayList<ChannelStatsTopPostResponse>(postTimestamps.size)
        for ((messageId, timestamp) in postTimestamps) {
            if (timestamp in start7d..nowEpochMs) postsLast7Days++
            if (timestamp >= start14d && timestamp < start7d) postsPrevious7Days++
            if (timestamp in start30d..nowEpochMs) postsLast30Days++

            val postDate = Instant.ofEpochMilli(timestamp).atZone(zoneId).toLocalDate()
            if (!postDate.isBefore(windowStartDate) && !postDate.isAfter(today)) {
                dailyCounts[postDate] = (dailyCounts[postDate] ?: 0) + 1
            }

            val views = (viewCountsByMessage[messageId] ?: 0L).coerceAtLeast(0L)
            totalViews += views
            if (maxViews == null || views > maxViews) {
                maxViews = views
            }
            rankedPosts += ChannelStatsTopPostResponse(
                messageId = messageId,
                timestamp = timestamp,
                viewCount = views,
            )
        }

        val totalPosts = postTimestamps.size
        val postTrendPercent = if (postsPrevious7Days > 0) {
            (((postsLast7Days - postsPrevious7Days).toDouble() / postsPrevious7Days.toDouble()) * 100.0).roundToInt()
        } else {
            null
        }
        val averageViewsPerPost = if (totalPosts > 0) {
            (totalViews.toDouble() / totalPosts.toDouble()).roundToLong()
        } else {
            null
        }
        val reachPercent = if (averageViewsPerPost != null && subscriberCount > 0) {
            (averageViewsPerPost.toDouble() / subscriberCount.toDouble()) * 100.0
        } else {
            null
        }
        val dailyActivity14d = (0 until ACTIVITY_WINDOW_DAYS).map { offset ->
            val date = windowStartDate.plusDays(offset.toLong())
            ChannelStatsDailyPointResponse(
                date = date.toString(),
                label = date.format(dayLabelFormatter),
                postCount = dailyCounts[date] ?: 0,
            )
        }
        val topPosts = rankedPosts
            .sortedWith(
                compareByDescending<ChannelStatsTopPostResponse> { it.viewCount }
                    .thenByDescending { it.timestamp }
                    .thenByDescending { it.messageId },
            )
            .take(MAX_TOP_POSTS)

        return ChannelStatisticsResponse(
            channelId = channelId,
            generatedAt = nowEpochMs,
            timezone = zoneId.id,
            subscriberCount = subscriberCount,
            adminCount = adminCount,
            discussionBound = discussionBound,
            totalPosts = totalPosts,
            postsLast7Days = postsLast7Days,
            postsPrevious7Days = postsPrevious7Days,
            postsLast30Days = postsLast30Days,
            postTrendPercent = postTrendPercent,
            averagePostsPerDay7d = postsLast7Days.toDouble() / 7.0,
            dailyActivity14d = dailyActivity14d,
            totalViews = totalViews,
            viewCountPosts = totalPosts,
            averageViewsPerPost = averageViewsPerPost,
            maxViews = maxViews,
            reachPercent = reachPercent,
            topPosts = topPosts,
        )
    }

    companion object {
        const val ACTIVITY_WINDOW_DAYS = 14
        const val MAX_TOP_POSTS = 5
        private const val MS_PER_DAY = 86_400_000L
        private const val SEVEN_DAYS_MS = 7L * MS_PER_DAY
        private const val FOURTEEN_DAYS_MS = 14L * MS_PER_DAY
        private const val THIRTY_DAYS_MS = 30L * MS_PER_DAY
        private val EXCLUDED_SERVICE_TYPES = setOf("SYSTEM", "SK_DIST", "REVOKED")
        private val dayLabelFormatter = DateTimeFormatter.ofPattern("MM/dd", Locale.US)
    }
}
