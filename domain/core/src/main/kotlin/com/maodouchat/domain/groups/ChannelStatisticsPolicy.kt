package com.maodouchat.domain.groups

import com.maodouchat.core.model.ChannelStatisticsDto
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

enum class ChannelPostCategory {
    TEXT,
    MEDIA,
    VOICE,
    FILE,
    LOCATION,
    OTHER,
}

data class ChannelDailyActivityPoint(
    val date: LocalDate,
    val label: String,
    val postCount: Int,
    val reactionCount: Int,
)

data class ChannelReactionStat(
    val emoji: String,
    val count: Int,
)

data class ChannelCategoryBreakdown(
    val category: ChannelPostCategory,
    val count: Int,
    val sharePercent: Int,
)

data class ChannelTopPostStat(
    val messageId: String,
    val preview: String,
    val type: MessageType,
    val timestamp: Long,
    val viewCount: Long?,
    val reactionCount: Int,
    val replyCount: Int,
)

data class ChannelStatisticsSnapshot(
    val totalPosts: Int,
    val sampledMessages: Int,
    val sampleTruncated: Boolean,
    val postsLast7Days: Int,
    val postsPrevious7Days: Int,
    val postsLast30Days: Int,
    val postTrendPercent: Int?,
    val averagePostsPerDay7d: Double,
    val totalReactions: Int,
    val postsWithReactions: Int,
    val totalReplies: Int,
    val editedPosts: Int,
    val starredPosts: Int,
    val forwardedPosts: Int,
    val topEmojis: List<ChannelReactionStat>,
    val categoryBreakdown: List<ChannelCategoryBreakdown>,
    val dailyActivity14d: List<ChannelDailyActivityPoint>,
    val fetchedViewCountPosts: Int,
    val viewCandidatePosts: Int,
    val totalViews: Long,
    val averageViewsPerPost: Long?,
    val maxViews: Long?,
    val reachPercent: Double?,
    val engagementRatePercent: Double?,
    val topPosts: List<ChannelTopPostStat>,
) {
    val hasPosts: Boolean get() = totalPosts > 0
    val hasViews: Boolean get() = fetchedViewCountPosts > 0
}

object ChannelStatisticsPolicy {
    const val DEFAULT_SAMPLE_LIMIT = 500
    const val MAX_VIEW_COUNT_FETCHES = 20
    const val ACTIVITY_WINDOW_DAYS = 14
    const val MAX_TOP_EMOJIS = 6
    const val MAX_TOP_POSTS = 5
    const val MAX_PREVIEW_CHARS = 72

    private const val MS_PER_DAY = 86_400_000L
    private const val SEVEN_DAYS_MS = 7L * MS_PER_DAY
    private const val FOURTEEN_DAYS_MS = 14L * MS_PER_DAY
    private const val THIRTY_DAYS_MS = 30L * MS_PER_DAY

    private val whitespaceRegex = Regex("\\s+")
    private val dayLabelFormatter = DateTimeFormatter.ofPattern("MM/dd", Locale.US)

    fun isEligiblePost(message: Message): Boolean {
        if (message.id.isBlank()) return false
        if (message.type == MessageType.SYSTEM ||
            message.type == MessageType.SK_DIST ||
            message.type == MessageType.REVOKED
        ) {
            return false
        }
        if (message.status == MessageStatus.SENDING || message.status == MessageStatus.FAILED) {
            return false
        }
        return true
    }

    fun selectMessagesForViewLookup(
        messages: List<Message>,
        maxCount: Int = MAX_VIEW_COUNT_FETCHES,
    ): List<Message> {
        if (maxCount <= 0) return emptyList()
        return messages
            .asSequence()
            .filter(::isEligiblePost)
            .distinctBy { it.id }
            .sortedWith(compareByDescending<Message> { it.timestamp }.thenByDescending { it.id })
            .take(maxCount)
            .toList()
    }

    fun categorize(type: MessageType): ChannelPostCategory = when (type) {
        MessageType.TEXT, MessageType.MARKDOWN -> ChannelPostCategory.TEXT
        MessageType.IMAGE, MessageType.GIF, MessageType.VIDEO, MessageType.STICKER -> ChannelPostCategory.MEDIA
        MessageType.VOICE -> ChannelPostCategory.VOICE
        MessageType.FILE -> ChannelPostCategory.FILE
        MessageType.LOCATION -> ChannelPostCategory.LOCATION
        else -> ChannelPostCategory.OTHER
    }

    fun formatPreview(message: Message, maxChars: Int = MAX_PREVIEW_CHARS): String {
        if (maxChars <= 0) return ""
        val cleaned = message.parsedContent()
            .filterNot { it.isISOControl() && it != '\n' && it != '\t' }
            .replace(whitespaceRegex, " ")
            .trim()
        if (cleaned.isEmpty()) return ""
        return if (cleaned.length <= maxChars) {
            cleaned
        } else {
            cleaned.take(maxChars - 1).trimEnd() + "…"
        }
    }

    fun formatCompactCount(value: Long): String {
        val safe = value.coerceAtLeast(0L)
        return when {
            safe < 1_000L -> safe.toString()
            safe < 10_000L -> {
                val tenths = (safe + 50L) / 100L
                val whole = tenths / 10L
                val frac = tenths % 10L
                if (frac == 0L) "${whole}K" else "${whole}.${frac}K"
            }
            safe < 1_000_000L -> "${(safe + 500L) / 1_000L}K"
            safe < 10_000_000L -> {
                val tenths = (safe + 50_000L) / 100_000L
                val whole = tenths / 10L
                val frac = tenths % 10L
                if (frac == 0L) "${whole}M" else "${whole}.${frac}M"
            }
            else -> "${(safe + 500_000L) / 1_000_000L}M"
        }
    }

    fun compute(
        messages: List<Message>,
        viewCounts: Map<String, Long> = emptyMap(),
        replyCountByMessageId: Map<String, Int> = emptyMap(),
        subscriberCount: Int = 0,
        nowEpochMs: Long = System.currentTimeMillis(),
        sampleLimit: Int = DEFAULT_SAMPLE_LIMIT,
        zoneId: ZoneId = ZoneId.systemDefault(),
        viewCandidatePosts: Int = -1,
    ): ChannelStatisticsSnapshot {
        val distinctMessages = messages.distinctBy { it.id }
        val posts = distinctMessages.filter(::isEligiblePost)
        val sampleTruncated = sampleLimit > 0 && distinctMessages.size >= sampleLimit

        val start7d = nowEpochMs - SEVEN_DAYS_MS
        val start14d = nowEpochMs - FOURTEEN_DAYS_MS
        val start30d = nowEpochMs - THIRTY_DAYS_MS

        val resolvedReplies = resolveReplyCounts(posts, replyCountByMessageId)

        val postsLast7Days = posts.count { it.timestamp in start7d..nowEpochMs }
        val postsPrevious7Days = posts.count { it.timestamp >= start14d && it.timestamp < start7d }
        val postsLast30Days = posts.count { it.timestamp in start30d..nowEpochMs }
        val postTrendPercent = if (postsPrevious7Days > 0) {
            (((postsLast7Days - postsPrevious7Days).toDouble() / postsPrevious7Days.toDouble()) * 100.0).roundToInt()
        } else {
            null
        }

        val emojiCounts = mutableMapOf<String, Int>()
        val categoryCounts = mutableMapOf<ChannelPostCategory, Int>()
        var totalReactions = 0
        var postsWithReactions = 0
        var editedPosts = 0
        var starredPosts = 0
        var forwardedPosts = 0

        val today = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalDate()
        val windowStartDate = today.minusDays((ACTIVITY_WINDOW_DAYS - 1).toLong())
        val dailyPosts = mutableMapOf<LocalDate, Int>()
        val dailyReactions = mutableMapOf<LocalDate, Int>()

        posts.forEach { post ->
            val reactionCount = post.reactions.size
            totalReactions += reactionCount
            if (reactionCount > 0) postsWithReactions++
            post.reactions.forEach { reaction ->
                val emoji = reaction.emoji.trim()
                if (emoji.isNotEmpty()) {
                    emojiCounts[emoji] = (emojiCounts[emoji] ?: 0) + 1
                }
            }
            if (post.editedAt != null) editedPosts++
            if (post.starred) starredPosts++
            if (!post.parsedMeta().forwardedFrom.isNullOrBlank()) forwardedPosts++

            val category = categorize(post.type)
            categoryCounts[category] = (categoryCounts[category] ?: 0) + 1

            val postDate = Instant.ofEpochMilli(post.timestamp).atZone(zoneId).toLocalDate()
            if (!postDate.isBefore(windowStartDate) && !postDate.isAfter(today)) {
                dailyPosts[postDate] = (dailyPosts[postDate] ?: 0) + 1
                dailyReactions[postDate] = (dailyReactions[postDate] ?: 0) + reactionCount
            }
        }

        val totalReplies = posts.sumOf { resolvedReplies[it.id] ?: 0 }
        val topEmojis = emojiCounts.entries
            .map { ChannelReactionStat(emoji = it.key, count = it.value) }
            .sortedWith(compareByDescending<ChannelReactionStat> { it.count }.thenBy { it.emoji })
            .take(MAX_TOP_EMOJIS)

        val categoryBreakdown = categoryCounts.entries
            .filter { it.value > 0 }
            .map { (category, count) ->
                val share = if (posts.isEmpty()) 0 else ((count.toDouble() / posts.size.toDouble()) * 100.0).roundToInt()
                ChannelCategoryBreakdown(category = category, count = count, sharePercent = share)
            }
            .sortedWith(compareByDescending<ChannelCategoryBreakdown> { it.count }.thenBy { it.category.ordinal })

        val dailyActivity14d = (0 until ACTIVITY_WINDOW_DAYS).map { offset ->
            val date = windowStartDate.plusDays(offset.toLong())
            ChannelDailyActivityPoint(
                date = date,
                label = date.format(dayLabelFormatter),
                postCount = dailyPosts[date] ?: 0,
                reactionCount = dailyReactions[date] ?: 0,
            )
        }

        val eligibleIds = posts.map { it.id }.toSet()
        val matchedViews = viewCounts.entries
            .filter { it.key in eligibleIds && it.value >= 0L }
            .associate { it.key to it.value }
        val fetchedViewCountPosts = matchedViews.size
        val totalViews = matchedViews.values.sum()
        val averageViewsPerPost = if (fetchedViewCountPosts > 0) {
            (totalViews.toDouble() / fetchedViewCountPosts.toDouble()).roundToInt().toLong()
        } else {
            null
        }
        val maxViews = matchedViews.values.maxOrNull()
        val resolvedViewCandidates = if (viewCandidatePosts >= 0) {
            viewCandidatePosts
        } else {
            selectMessagesForViewLookup(posts).size
        }
        val reachPercent = if (averageViewsPerPost != null && subscriberCount > 0) {
            (averageViewsPerPost.toDouble() / subscriberCount.toDouble()) * 100.0
        } else {
            null
        }
        val engagementRatePercent = if (totalViews > 0L) {
            val interactionsOnViewedPosts = posts
                .filter { it.id in matchedViews }
                .sumOf { post -> post.reactions.size + (resolvedReplies[post.id] ?: 0) }
            (interactionsOnViewedPosts.toDouble() / totalViews.toDouble()) * 100.0
        } else {
            null
        }

        val topPosts = posts
            .map { post ->
                ChannelTopPostStat(
                    messageId = post.id,
                    preview = formatPreview(post),
                    type = post.type,
                    timestamp = post.timestamp,
                    viewCount = matchedViews[post.id],
                    reactionCount = post.reactions.size,
                    replyCount = resolvedReplies[post.id] ?: 0,
                )
            }
            .sortedWith(
                compareByDescending<ChannelTopPostStat> { it.viewCount ?: Long.MIN_VALUE }
                    .thenByDescending { it.reactionCount + it.replyCount }
                    .thenByDescending { it.timestamp },
            )
            .take(MAX_TOP_POSTS)

        return ChannelStatisticsSnapshot(
            totalPosts = posts.size,
            sampledMessages = distinctMessages.size,
            sampleTruncated = sampleTruncated,
            postsLast7Days = postsLast7Days,
            postsPrevious7Days = postsPrevious7Days,
            postsLast30Days = postsLast30Days,
            postTrendPercent = postTrendPercent,
            averagePostsPerDay7d = postsLast7Days.toDouble() / 7.0,
            totalReactions = totalReactions,
            postsWithReactions = postsWithReactions,
            totalReplies = totalReplies,
            editedPosts = editedPosts,
            starredPosts = starredPosts,
            forwardedPosts = forwardedPosts,
            topEmojis = topEmojis,
            categoryBreakdown = categoryBreakdown,
            dailyActivity14d = dailyActivity14d,
            fetchedViewCountPosts = fetchedViewCountPosts,
            viewCandidatePosts = resolvedViewCandidates,
            totalViews = totalViews,
            averageViewsPerPost = averageViewsPerPost,
            maxViews = maxViews,
            reachPercent = reachPercent,
            engagementRatePercent = engagementRatePercent,
            topPosts = topPosts,
        )
    }

    fun mergeWithServer(
        localSnapshot: ChannelStatisticsSnapshot,
        server: ChannelStatisticsDto,
        localMessages: List<Message>,
        localReplyCounts: Map<String, Int> = emptyMap(),
    ): ChannelStatisticsSnapshot {
        val eligibleLocalPosts = localMessages
            .distinctBy { it.id }
            .filter(::isEligiblePost)
        val localPostsById = eligibleLocalPosts.associateBy { it.id }
        val resolvedLocalReplies = resolveReplyCounts(eligibleLocalPosts, localReplyCounts)

        val localReactionsByDate = localSnapshot.dailyActivity14d.associate { it.date to it.reactionCount }
        val parsedServerActivity = server.dailyActivity14d.mapNotNull { point ->
            val parsedDate = runCatching { LocalDate.parse(point.date) }.getOrNull() ?: return@mapNotNull null
            ChannelDailyActivityPoint(
                date = parsedDate,
                label = point.label.ifBlank { parsedDate.format(dayLabelFormatter) },
                postCount = point.postCount.coerceAtLeast(0),
                reactionCount = localReactionsByDate[parsedDate] ?: 0,
            )
        }
        val dailyActivity = if (
            server.dailyActivity14d.isNotEmpty() &&
            parsedServerActivity.size == server.dailyActivity14d.size
        ) {
            parsedServerActivity
        } else {
            localSnapshot.dailyActivity14d
        }

        val totalPosts = server.totalPosts.coerceAtLeast(0)
        val viewCountPosts = server.viewCountPosts.coerceAtLeast(0)
        val totalViews = server.totalViews.coerceAtLeast(0L)
        val averageViewsPerPost = server.averageViewsPerPost?.coerceAtLeast(0L)
        val maxViews = server.maxViews?.coerceAtLeast(0L)
        val reachPercent = server.reachPercent?.takeIf { it.isFinite() && it >= 0.0 }
        val averagePostsPerDay7d = server.averagePostsPerDay7d.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

        val engagementRatePercent = if (
            !localSnapshot.sampleTruncated &&
            localSnapshot.totalPosts == totalPosts &&
            totalViews > 0L
        ) {
            ((localSnapshot.totalReactions + localSnapshot.totalReplies).toDouble() / totalViews.toDouble()) * 100.0
        } else {
            null
        }

        val topPosts = if (totalPosts == 0) {
            emptyList()
        } else {
            server.topPosts
                .asSequence()
                .filter { it.messageId.isNotBlank() }
                .distinctBy { it.messageId }
                .sortedWith(
                    compareByDescending<com.maodouchat.core.model.ChannelStatsTopPostDto> { it.viewCount.coerceAtLeast(0L) }
                        .thenByDescending { it.timestamp }
                        .thenByDescending { it.messageId },
                )
                .take(MAX_TOP_POSTS)
                .map { serverPost ->
                    val local = localPostsById[serverPost.messageId]
                    ChannelTopPostStat(
                        messageId = serverPost.messageId,
                        preview = if (local != null) formatPreview(local) else "",
                        type = local?.type ?: MessageType.TEXT,
                        timestamp = serverPost.timestamp,
                        viewCount = serverPost.viewCount.coerceAtLeast(0L),
                        reactionCount = local?.reactions?.size ?: 0,
                        replyCount = resolvedLocalReplies[serverPost.messageId] ?: 0,
                    )
                }
                .toList()
        }

        return localSnapshot.copy(
            totalPosts = totalPosts,
            sampleTruncated = false,
            postsLast7Days = server.postsLast7Days.coerceAtLeast(0),
            postsPrevious7Days = server.postsPrevious7Days.coerceAtLeast(0),
            postsLast30Days = server.postsLast30Days.coerceAtLeast(0),
            postTrendPercent = server.postTrendPercent,
            averagePostsPerDay7d = averagePostsPerDay7d,
            dailyActivity14d = dailyActivity,
            fetchedViewCountPosts = viewCountPosts,
            viewCandidatePosts = viewCountPosts,
            totalViews = totalViews,
            averageViewsPerPost = averageViewsPerPost,
            maxViews = maxViews,
            reachPercent = reachPercent,
            engagementRatePercent = engagementRatePercent,
            topPosts = topPosts,
        )
    }

    private fun resolveReplyCounts(
        posts: List<Message>,
        replyCountByMessageId: Map<String, Int>,
    ): Map<String, Int> = if (replyCountByMessageId.isNotEmpty()) {
        posts.associate { post -> post.id to (replyCountByMessageId[post.id] ?: 0).coerceAtLeast(0) }
    } else {
        val counts = mutableMapOf<String, Int>()
        posts.forEach { post ->
            val rootId = post.parsedMeta().replyToId?.takeIf(String::isNotBlank) ?: return@forEach
            counts[rootId] = (counts[rootId] ?: 0) + 1
        }
        posts.associate { post -> post.id to (counts[post.id] ?: 0) }
    }
}
