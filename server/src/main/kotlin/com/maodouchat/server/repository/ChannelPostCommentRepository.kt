package com.maodouchat.server.repository

import com.maodouchat.server.db.ChannelDiscussionLinks
import com.maodouchat.server.db.ChannelPostComments
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChatType
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNull
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import java.security.SecureRandom

data class ChannelPostCommentItem(
    val id: String,
    val authorId: String,
    val text: String,
    val createdAt: Long,
)

sealed interface ChannelPostCommentError {
    data object ChannelNotFound : ChannelPostCommentError
    data object NotAChannel : ChannelPostCommentError
    data object DiscussionGroupNotBound : ChannelPostCommentError
    data object DiscussionGroupMemberRequired : ChannelPostCommentError
    data object PostNotFound : ChannelPostCommentError
}

sealed interface ChannelPostCommentCreateResult {
    data class Created(val commentId: String, val createdAt: Long) : ChannelPostCommentCreateResult
    data class Failed(val error: ChannelPostCommentError) : ChannelPostCommentCreateResult
}

sealed interface ChannelPostCommentListResult {
    data class Page(
        val comments: List<ChannelPostCommentItem>,
        val hasMore: Boolean,
    ) : ChannelPostCommentListResult

    data class Failed(val error: ChannelPostCommentError) : ChannelPostCommentListResult
}

/**
 * 频道帖子评论仓储（频道讨论群第二步）。
 *
 * 设计取舍：评论独立存储在 `channel_post_comments`，不往绑定讨论群写入/镜像消息，
 * 避免侵入客户端 E2EE SenderKey / Signal 发送与信封投递链路。
 *
 * 校验顺序故意先判「已绑定讨论群 + 调用者是讨论群成员」，再判 `postId` 是否属于该频道且未删除，
 * 与 `ChannelViewRepository` 保持一致，避免非讨论群成员枚举私有频道的帖子 ID。
 */
class ChannelPostCommentRepository {

    suspend fun createComment(
        channelId: String,
        postId: String,
        authorId: String,
        text: String,
        now: Long = System.currentTimeMillis(),
    ): ChannelPostCommentCreateResult = serverTransaction {
        val error = validateAccessInTx(channelId, postId, authorId)
        if (error != null) return@serverTransaction ChannelPostCommentCreateResult.Failed(error)

        val commentId = generateCommentId()
        ChannelPostComments.insert {
            it[ChannelPostComments.id] = commentId
            it[ChannelPostComments.channelId] = channelId
            it[ChannelPostComments.postId] = postId
            it[ChannelPostComments.authorId] = authorId
            it[ChannelPostComments.content] = text
            it[ChannelPostComments.createdAt] = now
            it[ChannelPostComments.deletedAt] = null
        }
        ChannelPostCommentCreateResult.Created(commentId = commentId, createdAt = now)
    }

    suspend fun listComments(
        channelId: String,
        postId: String,
        viewerId: String,
        limit: Int = DEFAULT_LIMIT,
        before: Long? = null,
        beforeId: String? = null,
    ): ChannelPostCommentListResult = serverTransaction {
        val error = validateAccessInTx(channelId, postId, viewerId)
        if (error != null) return@serverTransaction ChannelPostCommentListResult.Failed(error)

        val clampedLimit = limit.coerceIn(1, MAX_LIMIT)
        val baseCondition = (ChannelPostComments.channelId eq channelId) and
            (ChannelPostComments.postId eq postId) and
            ChannelPostComments.deletedAt.isNull()
        val condition = when {
            before != null && beforeId != null -> baseCondition and (
                (ChannelPostComments.createdAt less before) or
                    ((ChannelPostComments.createdAt eq before) and (ChannelPostComments.id less beforeId))
                )
            before != null -> baseCondition and (ChannelPostComments.createdAt less before)
            else -> baseCondition
        }

        val rows = ChannelPostComments.select(
            ChannelPostComments.id,
            ChannelPostComments.authorId,
            ChannelPostComments.content,
            ChannelPostComments.createdAt,
        )
            .where { condition }
            .orderBy(
                ChannelPostComments.createdAt to SortOrder.DESC,
                ChannelPostComments.id to SortOrder.DESC,
            )
            .limit(clampedLimit + 1)
            .map { row ->
                ChannelPostCommentItem(
                    id = row[ChannelPostComments.id],
                    authorId = row[ChannelPostComments.authorId],
                    text = row[ChannelPostComments.content],
                    createdAt = row[ChannelPostComments.createdAt],
                )
            }

        val hasMore = rows.size > clampedLimit
        val page = if (hasMore) rows.take(clampedLimit) else rows
        ChannelPostCommentListResult.Page(comments = page, hasMore = hasMore)
    }

    private fun validateAccessInTx(
        channelId: String,
        postId: String,
        actorId: String,
    ): ChannelPostCommentError? {
        val channelType = Chats.select(Chats.chatType)
            .where { Chats.id eq channelId }
            .limit(1)
            .firstOrNull()
            ?.get(Chats.chatType)
            ?: return ChannelPostCommentError.ChannelNotFound
        if (channelType != ChatType.CHANNEL) {
            return ChannelPostCommentError.NotAChannel
        }

        val discussionGroupId = ChannelDiscussionLinks.select(ChannelDiscussionLinks.groupId)
            .where { ChannelDiscussionLinks.channelId eq channelId }
            .limit(1)
            .firstOrNull()
            ?.get(ChannelDiscussionLinks.groupId)
            ?: return ChannelPostCommentError.DiscussionGroupNotBound

        val isGroupMember = ChatParticipants.select(ChatParticipants.userId)
            .where {
                (ChatParticipants.chatId eq discussionGroupId) and
                    (ChatParticipants.userId eq actorId)
            }
            .limit(1)
            .any()
        if (!isGroupMember) {
            return ChannelPostCommentError.DiscussionGroupMemberRequired
        }

        if (!postExistsAndNotDeletedInTx(channelId, postId)) {
            return ChannelPostCommentError.PostNotFound
        }
        return null
    }

    /**
     * 校验帖子归属该频道且未删除：
     * 1. 若存在 `service_messages` 记录（bot/服务端发布的频道帖子），要求 `deleted_at IS NULL`
     *    （注意 `ServiceMessageMutations.deleteOwn` 仅软删 `service_messages` 而不删 `messaging_v2_messages`）；
     * 2. 否则按人类 E2EE 频道消息口径校验 `messaging_v2_messages`（`record_class = MESSAGE`）。
     */
    private fun postExistsAndNotDeletedInTx(channelId: String, postId: String): Boolean {
        val serviceRow = ServiceMessages.select(ServiceMessages.deletedAt)
            .where {
                (ServiceMessages.id eq postId) and
                    (ServiceMessages.chatId eq channelId)
            }
            .limit(1)
            .firstOrNull()
        if (serviceRow != null) {
            return serviceRow[ServiceMessages.deletedAt] == null
        }
        return MessagingV2Messages.select(MessagingV2Messages.id)
            .where {
                (MessagingV2Messages.id eq postId) and
                    (MessagingV2Messages.conversationId eq channelId) and
                    (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE)
            }
            .limit(1)
            .any()
    }

    private fun generateCommentId(): String {
        val bytes = ByteArray(8)
        secureRandom.nextBytes(bytes)
        val hex = buildString(16) {
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
        return "cmt_$hex"
    }

    companion object {
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 100
        private const val HEX_CHARS = "0123456789abcdef"
        private val secureRandom = SecureRandom()
    }
}
