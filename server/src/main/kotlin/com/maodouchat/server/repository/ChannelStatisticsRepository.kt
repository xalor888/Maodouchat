package com.maodouchat.server.repository

import com.maodouchat.server.db.ChannelMessageViews
import com.maodouchat.server.db.ChannelPostComments
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChannelStatisticsResponse
import com.maodouchat.server.model.ChatType
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greaterEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.count
import org.jetbrains.exposed.sql.select

sealed interface ChannelStatisticsGetResult {
    data class Ok(val statistics: ChannelStatisticsResponse) : ChannelStatisticsGetResult
    data object ChannelNotFound : ChannelStatisticsGetResult
    data object NotMember : ChannelStatisticsGetResult
    data object NotAChannel : ChannelStatisticsGetResult
}

/** Aggregates channel transport metadata without reading or exposing message plaintext. */
class ChannelStatisticsRepository {

    suspend fun get(
        chatId: String,
        userId: String,
        nowMs: Long = System.currentTimeMillis(),
        latestPostLimit: Int = DEFAULT_LATEST_POST_LIMIT,
    ): ChannelStatisticsGetResult = serverTransaction {
        val chat = Chats.select(Chats.id, Chats.chatType)
            .where { Chats.id eq chatId }
            .limit(1)
            .firstOrNull()
            ?: return@serverTransaction ChannelStatisticsGetResult.ChannelNotFound
        val isMember = ChatParticipants.select(ChatParticipants.userId)
            .where { (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq userId) }
            .limit(1)
            .any()
        if (!isMember) return@serverTransaction ChannelStatisticsGetResult.NotMember
        if (chat[Chats.chatType] != ChatType.CHANNEL) {
            return@serverTransaction ChannelStatisticsGetResult.NotAChannel
        }

        val now = nowMs.coerceAtLeast(0L)
        val start7d = now - SEVEN_DAYS_MS
        val start14d = now - FOURTEEN_DAYS_MS
        val start30d = now - THIRTY_DAYS_MS
        val totalPosts = countPosts(chatId, fromMs = null, toMs = null)
        val postsLast7Days = countPosts(chatId, fromMs = start7d, toMs = null)
        val postsPrevious7Days = countPosts(chatId, fromMs = start14d, toMs = start7d)
        val postsLast30Days = countPosts(chatId, fromMs = start30d, toMs = null)

        val allViewCounts = ChannelMessageViews
            .select(ChannelMessageViews.messageId, ChannelMessageViews.messageId.count())
            .where { ChannelMessageViews.chatId eq chatId }
            .groupBy(ChannelMessageViews.messageId)
            .associate { row ->
                row[ChannelMessageViews.messageId] to row[ChannelMessageViews.messageId.count()]
            }
        val totalViews = allViewCounts.values.sum()
        val postsWithViews = allViewCounts.size
        val averageViewsPerPost = if (postsWithViews > 0) totalViews / postsWithViews else null
        val maxViews = allViewCounts.values.maxOrNull()

        val totalComments = ChannelPostComments
            .select(ChannelPostComments.id)
            .where {
                (ChannelPostComments.channelId eq chatId) and
                    ChannelPostComments.deletedAt.isNull()
            }
            .count()
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val subscriberCount = ChatParticipants
            .select(ChatParticipants.userId)
            .where { ChatParticipants.chatId eq chatId }
            .count()
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()

        val limit = latestPostLimit.coerceIn(1, MAX_LATEST_POST_LIMIT)
        val latestPostIds = MessagingV2Messages
            .select(MessagingV2Messages.id)
            .where { postCondition(chatId) }
            .orderBy(MessagingV2Messages.serverTimestamp to SortOrder.DESC)
            .limit(limit)
            .map { it[MessagingV2Messages.id] }

        val viewCountsByMessageId = if (latestPostIds.isEmpty()) {
            emptyMap()
        } else {
            ChannelMessageViews
                .select(ChannelMessageViews.messageId, ChannelMessageViews.messageId.count())
                .where {
                    (ChannelMessageViews.chatId eq chatId) and
                        (ChannelMessageViews.messageId inList latestPostIds)
                }
                .groupBy(ChannelMessageViews.messageId)
                .associate { row ->
                    row[ChannelMessageViews.messageId] to row[ChannelMessageViews.messageId.count()]
                }
        }
        val commentCountsByMessageId = if (latestPostIds.isEmpty()) {
            emptyMap()
        } else {
            ChannelPostComments
                .select(ChannelPostComments.postId, ChannelPostComments.postId.count())
                .where {
                    (ChannelPostComments.channelId eq chatId) and
                        (ChannelPostComments.postId inList latestPostIds) and
                        ChannelPostComments.deletedAt.isNull()
                }
                .groupBy(ChannelPostComments.postId)
                .associate { row ->
                    row[ChannelPostComments.postId] to
                        row[ChannelPostComments.postId.count()].coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }
        }

        ChannelStatisticsGetResult.Ok(
            ChannelStatisticsResponse(
                channelId = chatId,
                totalPosts = totalPosts,
                postsLast7Days = postsLast7Days,
                postsPrevious7Days = postsPrevious7Days,
                postsLast30Days = postsLast30Days,
                totalViews = totalViews,
                postsWithViews = postsWithViews,
                averageViewsPerPost = averageViewsPerPost,
                maxViews = maxViews,
                totalComments = totalComments,
                subscriberCount = subscriberCount,
                viewCountsByMessageId = viewCountsByMessageId,
                commentCountsByMessageId = commentCountsByMessageId,
                generatedAtMs = now,
            ),
        )
    }

    private fun countPosts(chatId: String, fromMs: Long?, toMs: Long?): Int {
        val query = MessagingV2Messages
            .select(MessagingV2Messages.id)
            .where {
                var condition = postCondition(chatId)
                if (fromMs != null) {
                    condition = condition and (MessagingV2Messages.serverTimestamp greaterEq fromMs)
                }
                if (toMs != null) {
                    condition = condition and (MessagingV2Messages.serverTimestamp less toMs)
                }
                condition
            }
        return query.count().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun postCondition(chatId: String) =
        (MessagingV2Messages.conversationId eq chatId) and
            (MessagingV2Messages.kind eq KIND_DATA) and
            (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE)

    private companion object {
        const val KIND_DATA = "DATA"
        const val DEFAULT_LATEST_POST_LIMIT = 20
        const val MAX_LATEST_POST_LIMIT = 50
        const val MS_PER_DAY = 86_400_000L
        const val SEVEN_DAYS_MS = 7L * MS_PER_DAY
        const val FOURTEEN_DAYS_MS = 14L * MS_PER_DAY
        const val THIRTY_DAYS_MS = 30L * MS_PER_DAY
    }
}
