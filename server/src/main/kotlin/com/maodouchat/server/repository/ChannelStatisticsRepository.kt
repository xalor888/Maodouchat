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
import org.jetbrains.exposed.sql.Column
import org.jetbrains.exposed.sql.IColumnType
import org.jetbrains.exposed.sql.IntegerColumnType
import org.jetbrains.exposed.sql.LongColumnType
import org.jetbrains.exposed.sql.VarCharColumnType
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.statements.StatementType
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.vendors.PostgreSQLDialect
import java.sql.ResultSet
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

        val participantCounts = loadParticipantCountsInTx(channelId)
        val discussionBound = ChannelDiscussionLinks.select(ChannelDiscussionLinks.channelId)
            .where { ChannelDiscussionLinks.channelId eq channelId }
            .limit(1)
            .any()

        val window = buildActivityWindow(nowEpochMs = nowEpochMs, zoneId = zoneId)
        val postSummary = loadPostSummaryInTx(channelId, window)
        val viewSummary = if (postSummary.totalPosts == 0) {
            ViewSummary(totalViews = 0L, maxViews = null)
        } else {
            loadViewSummaryInTx(channelId)
        }
        val topPosts = if (postSummary.totalPosts == 0) {
            emptyList()
        } else {
            loadTopPostsInTx(channelId, viewSummary.totalViews)
        }

        ChannelStatisticsResult.Ok(
            buildResponse(
                channelId = channelId,
                participantCounts = participantCounts,
                discussionBound = discussionBound,
                zoneId = zoneId,
                window = window,
                postSummary = postSummary,
                viewSummary = viewSummary,
                topPosts = topPosts,
            ),
        )
    }

    private fun loadParticipantCountsInTx(channelId: String): ParticipantCounts {
        val rolePlaceholders = placeholders(ADMIN_ROLES.size)
        val roleCol = col(ChatParticipants.role)
        val chatIdCol = col(ChatParticipants.chatId)
        val sql = """
            SELECT COUNT(*) AS subscriber_count,
                   COALESCE(SUM(CASE WHEN $roleCol IN ($rolePlaceholders) THEN 1 ELSE 0 END), 0) AS admin_count
            FROM ${ChatParticipants.tableName}
            WHERE $chatIdCol = ?
        """.trimIndent()
        val params = ArrayList<Pair<IColumnType, Any>>(ADMIN_ROLES.size + 1)
        ADMIN_ROLES.forEach { role ->
            params += VarCharColumnType() to role
        }
        params += VarCharColumnType() to channelId
        return execSelect(sql, params) { resultSet ->
            if (resultSet.next()) {
                ParticipantCounts(
                    subscriberCount = resultSet.getLong("subscriber_count").toInt(),
                    adminCount = resultSet.getLong("admin_count").toInt(),
                )
            } else {
                ParticipantCounts(subscriberCount = 0, adminCount = 0)
            }
        } ?: ParticipantCounts(subscriberCount = 0, adminCount = 0)
    }

    private fun loadPostSummaryInTx(
        channelId: String,
        window: ActivityWindow,
    ): PostSummary {
        val cte = buildEligiblePostsCte(channelId)
        val dailySelects = (0 until ACTIVITY_WINDOW_DAYS).joinToString(",\n                   ") { offset ->
            "COALESCE(SUM(CASE WHEN eligible.post_ts >= ? AND eligible.post_ts < ? THEN 1 ELSE 0 END), 0) AS day_$offset"
        }
        val sql = """
            WITH ${cte.sql}
            SELECT COUNT(*) AS total_posts,
                   COALESCE(SUM(CASE WHEN eligible.post_ts >= ? AND eligible.post_ts <= ? THEN 1 ELSE 0 END), 0) AS posts_last_7d,
                   COALESCE(SUM(CASE WHEN eligible.post_ts >= ? AND eligible.post_ts < ? THEN 1 ELSE 0 END), 0) AS posts_prev_7d,
                   COALESCE(SUM(CASE WHEN eligible.post_ts >= ? AND eligible.post_ts <= ? THEN 1 ELSE 0 END), 0) AS posts_last_30d,
                   $dailySelects
            FROM eligible_posts eligible
        """.trimIndent()
        val params = ArrayList<Pair<IColumnType, Any>>(cte.params.size + 6 + ACTIVITY_WINDOW_DAYS * 2)
        params += cte.params
        params += LongColumnType() to window.start7d
        params += LongColumnType() to window.nowEpochMs
        params += LongColumnType() to window.start14d
        params += LongColumnType() to window.start7d
        params += LongColumnType() to window.start30d
        params += LongColumnType() to window.nowEpochMs
        for (offset in 0 until ACTIVITY_WINDOW_DAYS) {
            params += LongColumnType() to window.dayBoundaries[offset]
            params += LongColumnType() to window.dayBoundaries[offset + 1]
        }
        return execSelect(sql, params) { resultSet ->
            if (!resultSet.next()) {
                PostSummary.empty()
            } else {
                val dailyCounts = IntArray(ACTIVITY_WINDOW_DAYS) { offset ->
                    resultSet.getLong("day_$offset").toInt()
                }
                PostSummary(
                    totalPosts = resultSet.getLong("total_posts").toInt(),
                    postsLast7Days = resultSet.getLong("posts_last_7d").toInt(),
                    postsPrevious7Days = resultSet.getLong("posts_prev_7d").toInt(),
                    postsLast30Days = resultSet.getLong("posts_last_30d").toInt(),
                    dailyCounts = dailyCounts,
                )
            }
        } ?: PostSummary.empty()
    }

    private fun loadViewSummaryInTx(channelId: String): ViewSummary {
        val cte = buildEligiblePostsCte(channelId)
        val viewChatIdCol = col(ChannelMessageViews.chatId)
        val viewMessageIdCol = col(ChannelMessageViews.messageId)
        val viewViewerIdCol = col(ChannelMessageViews.viewerId)
        val sql = """
            WITH ${cte.sql}
            SELECT COALESCE(SUM(post_views.view_count), 0) AS total_views,
                   MAX(post_views.view_count) AS max_views
            FROM (
                SELECT view_rows.$viewMessageIdCol AS message_id, COUNT(view_rows.$viewViewerIdCol) AS view_count
                FROM ${ChannelMessageViews.tableName} view_rows
                INNER JOIN eligible_posts eligible ON eligible.message_id = view_rows.$viewMessageIdCol
                WHERE view_rows.$viewChatIdCol = ?
                GROUP BY view_rows.$viewMessageIdCol
            ) post_views
        """.trimIndent()
        val params = ArrayList<Pair<IColumnType, Any>>(cte.params.size + 1)
        params += cte.params
        params += VarCharColumnType() to channelId
        return execSelect(sql, params) { resultSet ->
            if (!resultSet.next()) {
                ViewSummary(totalViews = 0L, maxViews = 0L)
            } else {
                val totalViews = resultSet.getLong("total_views").coerceAtLeast(0L)
                val rawMaxViews = resultSet.getLong("max_views")
                val maxViews = if (resultSet.wasNull()) 0L else rawMaxViews.coerceAtLeast(0L)
                ViewSummary(totalViews = totalViews, maxViews = maxViews)
            }
        } ?: ViewSummary(totalViews = 0L, maxViews = 0L)
    }

    private fun loadTopPostsInTx(
        channelId: String,
        totalViews: Long,
    ): List<ChannelStatsTopPostResponse> {
        val messageIdOrder = if (isPostgresDialect()) {
            "eligible.message_id COLLATE \"C\" DESC"
        } else {
            "eligible.message_id DESC"
        }
        val viewChatIdCol = col(ChannelMessageViews.chatId)
        val viewMessageIdCol = col(ChannelMessageViews.messageId)
        val viewViewerIdCol = col(ChannelMessageViews.viewerId)
        val topPosts = ArrayList<ChannelStatsTopPostResponse>(MAX_TOP_POSTS)
        if (totalViews > 0L) {
            val cte = buildEligiblePostsCte(channelId)
            val sql = """
                WITH ${cte.sql}
                SELECT eligible.message_id,
                       eligible.post_ts,
                       COUNT(view_rows.$viewViewerIdCol) AS view_count
                FROM eligible_posts eligible
                INNER JOIN ${ChannelMessageViews.tableName} view_rows
                    ON view_rows.$viewChatIdCol = ? AND view_rows.$viewMessageIdCol = eligible.message_id
                GROUP BY eligible.message_id, eligible.post_ts
                ORDER BY view_count DESC, eligible.post_ts DESC, $messageIdOrder
                LIMIT ?
            """.trimIndent()
            val params = ArrayList<Pair<IColumnType, Any>>(cte.params.size + 2)
            params += cte.params
            params += VarCharColumnType() to channelId
            params += IntegerColumnType() to MAX_TOP_POSTS
            execSelect(sql, params) { resultSet ->
                while (resultSet.next()) {
                    topPosts += ChannelStatsTopPostResponse(
                        messageId = resultSet.getString("message_id"),
                        timestamp = resultSet.getLong("post_ts"),
                        viewCount = resultSet.getLong("view_count").coerceAtLeast(0L),
                    )
                }
            }
        }

        if (topPosts.size < MAX_TOP_POSTS) {
            val remaining = MAX_TOP_POSTS - topPosts.size
            val cte = buildEligiblePostsCte(channelId)
            val params = ArrayList<Pair<IColumnType, Any>>(cte.params.size + 2)
            params += cte.params
            val sql = if (totalViews == 0L) {
                params += IntegerColumnType() to remaining
                """
                    WITH ${cte.sql}
                    SELECT eligible.message_id, eligible.post_ts
                    FROM eligible_posts eligible
                    ORDER BY eligible.post_ts DESC, $messageIdOrder
                    LIMIT ?
                """.trimIndent()
            } else {
                params += VarCharColumnType() to channelId
                params += IntegerColumnType() to remaining
                """
                    WITH ${cte.sql}
                    SELECT eligible.message_id, eligible.post_ts
                    FROM eligible_posts eligible
                    WHERE NOT EXISTS (
                        SELECT 1
                        FROM ${ChannelMessageViews.tableName} view_rows
                        WHERE view_rows.$viewChatIdCol = ?
                          AND view_rows.$viewMessageIdCol = eligible.message_id
                    )
                    ORDER BY eligible.post_ts DESC, $messageIdOrder
                    LIMIT ?
                """.trimIndent()
            }
            execSelect(sql, params) { resultSet ->
                while (resultSet.next()) {
                    topPosts += ChannelStatsTopPostResponse(
                        messageId = resultSet.getString("message_id"),
                        timestamp = resultSet.getLong("post_ts"),
                        viewCount = 0L,
                    )
                }
            }
        }
        return topPosts
    }

    private fun buildEligiblePostsCte(channelId: String): SqlFragment {
        val excludedPlaceholders = placeholders(EXCLUDED_SERVICE_TYPES.size)
        val msgIdCol = col(MessagingV2Messages.id)
        val msgConversationIdCol = col(MessagingV2Messages.conversationId)
        val msgRecordClassCol = col(MessagingV2Messages.recordClass)
        val msgServerTsCol = col(MessagingV2Messages.serverTimestamp)
        val svcIdCol = col(ServiceMessages.id)
        val svcChatIdCol = col(ServiceMessages.chatId)
        val svcTypeCol = col(ServiceMessages.type)
        val svcTsCol = col(ServiceMessages.timestamp)
        val svcDeletedAtCol = col(ServiceMessages.deletedAt)
        val sql = """
            eligible_posts(message_id, post_ts) AS (
                SELECT msg_rows.$msgIdCol, msg_rows.$msgServerTsCol
                FROM ${MessagingV2Messages.tableName} msg_rows
                WHERE msg_rows.$msgConversationIdCol = ?
                  AND msg_rows.$msgRecordClassCol = ?
                  AND ${nonBlankSql("msg_rows.$msgIdCol")}
                  AND NOT EXISTS (
                      SELECT 1
                      FROM ${ServiceMessages.tableName} svc_rows
                      WHERE svc_rows.$svcChatIdCol = ?
                        AND svc_rows.$svcIdCol = msg_rows.$msgIdCol
                        AND (
                            svc_rows.$svcDeletedAtCol IS NOT NULL
                            OR ${normalizedServiceTypeSql("svc_rows.$svcTypeCol")} IN ($excludedPlaceholders)
                        )
                  )
                UNION ALL
                SELECT svc_rows.$svcIdCol, svc_rows.$svcTsCol
                FROM ${ServiceMessages.tableName} svc_rows
                WHERE svc_rows.$svcChatIdCol = ?
                  AND svc_rows.$svcDeletedAtCol IS NULL
                  AND ${normalizedServiceTypeSql("svc_rows.$svcTypeCol")} NOT IN ($excludedPlaceholders)
                  AND ${nonBlankSql("svc_rows.$svcIdCol")}
                  AND NOT EXISTS (
                      SELECT 1
                      FROM ${MessagingV2Messages.tableName} msg_rows
                      WHERE msg_rows.$msgConversationIdCol = ?
                        AND msg_rows.$msgRecordClassCol = ?
                        AND msg_rows.$msgIdCol = svc_rows.$svcIdCol
                  )
            )
        """.trimIndent()
        val params = ArrayList<Pair<IColumnType, Any>>(24)
        params += VarCharColumnType() to channelId
        params += VarCharColumnType() to MessagingV2RecordClass.MESSAGE
        appendWhitespaceParams(params)
        params += VarCharColumnType() to channelId
        appendWhitespaceParams(params)
        EXCLUDED_SERVICE_TYPES.forEach { serviceType ->
            params += VarCharColumnType() to serviceType
        }
        params += VarCharColumnType() to channelId
        appendWhitespaceParams(params)
        EXCLUDED_SERVICE_TYPES.forEach { serviceType ->
            params += VarCharColumnType() to serviceType
        }
        appendWhitespaceParams(params)
        params += VarCharColumnType() to channelId
        params += VarCharColumnType() to MessagingV2RecordClass.MESSAGE
        return SqlFragment(sql = sql, params = params)
    }

    private fun buildActivityWindow(nowEpochMs: Long, zoneId: ZoneId): ActivityWindow {
        val today = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalDate()
        val windowStartDate = today.minusDays((ACTIVITY_WINDOW_DAYS - 1).toLong())
        val dates = ArrayList<LocalDate>(ACTIVITY_WINDOW_DAYS)
        val dayBoundaries = LongArray(ACTIVITY_WINDOW_DAYS + 1)
        for (offset in 0 until ACTIVITY_WINDOW_DAYS) {
            val date = windowStartDate.plusDays(offset.toLong())
            dates += date
            dayBoundaries[offset] = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        }
        dayBoundaries[ACTIVITY_WINDOW_DAYS] = windowStartDate
            .plusDays(ACTIVITY_WINDOW_DAYS.toLong())
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()
        return ActivityWindow(
            dates = dates,
            dayBoundaries = dayBoundaries,
            start7d = nowEpochMs - SEVEN_DAYS_MS,
            start14d = nowEpochMs - FOURTEEN_DAYS_MS,
            start30d = nowEpochMs - THIRTY_DAYS_MS,
            nowEpochMs = nowEpochMs,
        )
    }

    private fun buildResponse(
        channelId: String,
        participantCounts: ParticipantCounts,
        discussionBound: Boolean,
        zoneId: ZoneId,
        window: ActivityWindow,
        postSummary: PostSummary,
        viewSummary: ViewSummary,
        topPosts: List<ChannelStatsTopPostResponse>,
    ): ChannelStatisticsResponse {
        val totalPosts = postSummary.totalPosts
        val postTrendPercent = if (postSummary.postsPrevious7Days > 0) {
            (((postSummary.postsLast7Days - postSummary.postsPrevious7Days).toDouble() / postSummary.postsPrevious7Days.toDouble()) * 100.0).roundToInt()
        } else {
            null
        }
        val averageViewsPerPost = if (totalPosts > 0) {
            (viewSummary.totalViews.toDouble() / totalPosts.toDouble()).roundToLong()
        } else {
            null
        }
        val reachPercent = if (averageViewsPerPost != null && participantCounts.subscriberCount > 0) {
            (averageViewsPerPost.toDouble() / participantCounts.subscriberCount.toDouble()) * 100.0
        } else {
            null
        }
        val dailyActivity14d = (0 until ACTIVITY_WINDOW_DAYS).map { offset ->
            val date = window.dates[offset]
            ChannelStatsDailyPointResponse(
                date = date.toString(),
                label = date.format(dayLabelFormatter),
                postCount = postSummary.dailyCounts[offset],
            )
        }

        return ChannelStatisticsResponse(
            channelId = channelId,
            generatedAt = window.nowEpochMs,
            timezone = zoneId.id,
            subscriberCount = participantCounts.subscriberCount,
            adminCount = participantCounts.adminCount,
            discussionBound = discussionBound,
            totalPosts = totalPosts,
            postsLast7Days = postSummary.postsLast7Days,
            postsPrevious7Days = postSummary.postsPrevious7Days,
            postsLast30Days = postSummary.postsLast30Days,
            postTrendPercent = postTrendPercent,
            averagePostsPerDay7d = postSummary.postsLast7Days.toDouble() / 7.0,
            dailyActivity14d = dailyActivity14d,
            totalViews = viewSummary.totalViews,
            viewCountPosts = totalPosts,
            averageViewsPerPost = averageViewsPerPost,
            maxViews = viewSummary.maxViews,
            reachPercent = reachPercent,
            topPosts = topPosts,
        )
    }

    private fun isPostgresDialect(): Boolean =
        TransactionManager.current().db.dialect is PostgreSQLDialect

    private fun <T : Any> execSelect(
        sql: String,
        params: List<Pair<IColumnType, Any>>,
        transform: (ResultSet) -> T,
    ): T? = TransactionManager.current().exec(
        stmt = sql,
        args = params,
        explicitStatementType = StatementType.SELECT,
        transform = transform,
    )

    private fun col(column: Column<*>): String =
        TransactionManager.current().db.identifierManager.quoteIfNecessary(column.name)

    private fun placeholders(count: Int): String =
        List(count) { "?" }.joinToString(", ")

    private fun nonBlankSql(column: String): String =
        "TRIM(REPLACE(REPLACE(REPLACE($column, ?, ' '), ?, ' '), ?, ' ')) <> ''"

    private fun normalizedServiceTypeSql(column: String): String =
        "UPPER(TRIM(REPLACE(REPLACE(REPLACE($column, ?, ' '), ?, ' '), ?, ' ')))"

    private fun appendWhitespaceParams(params: MutableList<Pair<IColumnType, Any>>) {
        WHITESPACE_CHARS.forEach { whitespace ->
            params += VarCharColumnType() to whitespace
        }
    }

    private class SqlFragment(
        val sql: String,
        val params: List<Pair<IColumnType, Any>>,
    )

    private class ParticipantCounts(
        val subscriberCount: Int,
        val adminCount: Int,
    )

    private class ActivityWindow(
        val dates: List<LocalDate>,
        val dayBoundaries: LongArray,
        val start7d: Long,
        val start14d: Long,
        val start30d: Long,
        val nowEpochMs: Long,
    )

    private class PostSummary(
        val totalPosts: Int,
        val postsLast7Days: Int,
        val postsPrevious7Days: Int,
        val postsLast30Days: Int,
        val dailyCounts: IntArray,
    ) {
        companion object {
            fun empty(): PostSummary = PostSummary(
                totalPosts = 0,
                postsLast7Days = 0,
                postsPrevious7Days = 0,
                postsLast30Days = 0,
                dailyCounts = IntArray(ACTIVITY_WINDOW_DAYS),
            )
        }
    }

    private class ViewSummary(
        val totalViews: Long,
        val maxViews: Long?,
    )

    companion object {
        const val ACTIVITY_WINDOW_DAYS = 14
        const val MAX_TOP_POSTS = 5
        private const val MS_PER_DAY = 86_400_000L
        private const val SEVEN_DAYS_MS = 7L * MS_PER_DAY
        private const val FOURTEEN_DAYS_MS = 14L * MS_PER_DAY
        private const val THIRTY_DAYS_MS = 30L * MS_PER_DAY
        private val EXCLUDED_SERVICE_TYPES = listOf("SYSTEM", "SK_DIST", "REVOKED")
        private val WHITESPACE_CHARS = listOf("\t", "\n", "\r")
        private val dayLabelFormatter = DateTimeFormatter.ofPattern("MM/dd", Locale.US)
    }
}
