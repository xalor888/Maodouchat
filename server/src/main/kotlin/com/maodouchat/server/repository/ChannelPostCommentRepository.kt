package com.maodouchat.server.repository

import com.maodouchat.server.service.SocialGraphService
import com.maodouchat.server.db.ChannelDiscussionLinks
import com.maodouchat.server.db.ChannelPostComments
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChatType
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNull
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.SqlExpressionBuilder.notInList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.count
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.update
import java.security.SecureRandom

data class ChannelPostCommentItem(
    val id: String,
    val authorId: String,
    val text: String,
    val createdAt: Long,
    val editedAt: Long?,
)

sealed interface ChannelPostCommentError {
    data object ChannelNotFound : ChannelPostCommentError
    data object NotAChannel : ChannelPostCommentError
    data object DiscussionGroupNotBound : ChannelPostCommentError
    data object DiscussionGroupMemberRequired : ChannelPostCommentError
    data object PostNotFound : ChannelPostCommentError
    data object CommentNotFound : ChannelPostCommentError
    data object CommentAuthorRequired : ChannelPostCommentError
    data object CommentDeleteForbidden : ChannelPostCommentError
}

sealed interface ChannelPostCommentCreateResult {
    data class Created(val commentId: String, val createdAt: Long) : ChannelPostCommentCreateResult
    data class Failed(val error: ChannelPostCommentError) : ChannelPostCommentCreateResult
}

sealed interface ChannelPostCommentUpdateResult {
    data class Updated(val commentId: String, val editedAt: Long) : ChannelPostCommentUpdateResult
    data class Failed(val error: ChannelPostCommentError) : ChannelPostCommentUpdateResult
}

sealed interface ChannelPostCommentDeleteResult {
    data class Deleted(val commentId: String) : ChannelPostCommentDeleteResult
    data class Failed(val error: ChannelPostCommentError) : ChannelPostCommentDeleteResult
}

sealed interface ChannelPostCommentListResult {
    data class Page(
        val comments: List<ChannelPostCommentItem>,
        val hasMore: Boolean,
        /** 该帖子下未软删评论的**总数**（用于客户端显示计数角标；与分页无关）。 */
        val total: Long,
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
/** 评论的通知受众：谁能读（讨论群成员）与谁能管理（频道/讨论群 OWNER·ADMIN）。 */
data class CommentAudience(val readers: Set<String>, val moderators: Set<String>)

class ChannelPostCommentRepository {

    suspend fun createComment(
        channelId: String,
        postId: String,
        authorId: String,
        text: String,
        now: Long = System.currentTimeMillis(),
    ): ChannelPostCommentCreateResult = serverTransaction {
        val access = validateAccessInTx(channelId, postId, authorId)
        if (access is AccessCheck.Denied) {
            return@serverTransaction ChannelPostCommentCreateResult.Failed(access.error)
        }

        val commentId = generateCommentId()
        ChannelPostComments.insert {
            it[ChannelPostComments.id] = commentId
            it[ChannelPostComments.channelId] = channelId
            it[ChannelPostComments.postId] = postId
            it[ChannelPostComments.authorId] = authorId
            it[ChannelPostComments.content] = text
            it[ChannelPostComments.createdAt] = now
            it[ChannelPostComments.deletedAt] = null
            it[ChannelPostComments.editedAt] = null
        }
        ChannelPostCommentCreateResult.Created(commentId = commentId, createdAt = now)
    }

    /**
     * 编辑频道帖子评论正文（仅限评论作者；软删评论不可编辑）。
     *
     * 编辑时间落库：同步更新 `content` 与 `edited_at = now`，返回结果携带已持久化的 `editedAt`。
     */
    suspend fun updateComment(
        channelId: String,
        postId: String,
        commentId: String,
        actorId: String,
        text: String,
        now: Long = System.currentTimeMillis(),
    ): ChannelPostCommentUpdateResult = serverTransaction {
        val access = validateAccessInTx(channelId, postId, actorId)
        if (access is AccessCheck.Denied) {
            return@serverTransaction ChannelPostCommentUpdateResult.Failed(access.error)
        }

        val authorId = findActiveCommentAuthorInTx(channelId, postId, commentId)
            ?: return@serverTransaction ChannelPostCommentUpdateResult.Failed(ChannelPostCommentError.CommentNotFound)
        if (authorId != actorId) {
            return@serverTransaction ChannelPostCommentUpdateResult.Failed(ChannelPostCommentError.CommentAuthorRequired)
        }

        val updated = ChannelPostComments.update(
            where = {
                (ChannelPostComments.id eq commentId) and
                    (ChannelPostComments.channelId eq channelId) and
                    (ChannelPostComments.postId eq postId) and
                    ChannelPostComments.deletedAt.isNull()
            },
        ) {
            it[ChannelPostComments.content] = text
            it[ChannelPostComments.editedAt] = now
        }
        if (updated == 0) {
            return@serverTransaction ChannelPostCommentUpdateResult.Failed(ChannelPostCommentError.CommentNotFound)
        }
        ChannelPostCommentUpdateResult.Updated(commentId = commentId, editedAt = now)
    }

    /**
     * 软删频道帖子评论（写入 `deleted_at = now`）。
     *
     * 权限：评论作者，或频道 OWNER/ADMIN，或绑定讨论群 OWNER/ADMIN。
     * 已软删评论不可再次删除，返回 [ChannelPostCommentError.CommentNotFound]（404）。
     */
    suspend fun deleteComment(
        channelId: String,
        postId: String,
        commentId: String,
        actorId: String,
        now: Long = System.currentTimeMillis(),
    ): ChannelPostCommentDeleteResult = serverTransaction {
        val access = validateAccessInTx(channelId, postId, actorId)
        if (access is AccessCheck.Denied) {
            return@serverTransaction ChannelPostCommentDeleteResult.Failed(access.error)
        }
        val discussionGroupId = (access as AccessCheck.Allowed).discussionGroupId

        val authorId = findActiveCommentAuthorInTx(channelId, postId, commentId)
            ?: return@serverTransaction ChannelPostCommentDeleteResult.Failed(ChannelPostCommentError.CommentNotFound)
        val canDelete = authorId == actorId ||
            isOwnerOrAdminInTx(channelId, actorId) ||
            isOwnerOrAdminInTx(discussionGroupId, actorId)
        if (!canDelete) {
            return@serverTransaction ChannelPostCommentDeleteResult.Failed(ChannelPostCommentError.CommentDeleteForbidden)
        }

        val updated = ChannelPostComments.update(
            where = {
                (ChannelPostComments.id eq commentId) and
                    (ChannelPostComments.channelId eq channelId) and
                    (ChannelPostComments.postId eq postId) and
                    ChannelPostComments.deletedAt.isNull()
            },
        ) {
            it[ChannelPostComments.deletedAt] = now
        }
        if (updated == 0) {
            return@serverTransaction ChannelPostCommentDeleteResult.Failed(ChannelPostCommentError.CommentNotFound)
        }
        ChannelPostCommentDeleteResult.Deleted(commentId = commentId)
    }

    suspend fun listComments(
        channelId: String,
        postId: String,
        viewerId: String,
        limit: Int = DEFAULT_LIMIT,
        before: Long? = null,
        beforeId: String? = null,
    ): ChannelPostCommentListResult = serverTransaction {
        val access = validateAccessInTx(channelId, postId, viewerId)
        if (access is AccessCheck.Denied) {
            return@serverTransaction ChannelPostCommentListResult.Failed(access.error)
        }

        val clampedLimit = limit.coerceIn(1, MAX_LIMIT)
        // **拉黑语义**：产品内其他面（动态 feed、群玩法读、动态事件扇出）都按双向拉黑过滤，
        // 频道评论此前没有。这里对齐：只隐藏"双向拉黑"作者的评论，并且**同一套条件同时用于
        // 分页查询与 total 计数**——否则会出现"显示 12 条、只列出 9 条"的新不一致。
        val blockedUserIds = SocialGraphService.blockedEitherWayUserIds(viewerId)
        // `notInList` 通过 `SqlExpressionBuilder.notInList` 扩展导入，可直接在列上调用。
        val blockedCondition = if (blockedUserIds.isEmpty()) {
            Op.TRUE
        } else {
            ChannelPostComments.authorId.notInList(blockedUserIds.toList())
        }
        val baseCondition = (ChannelPostComments.channelId eq channelId) and
            (ChannelPostComments.postId eq postId) and
            ChannelPostComments.deletedAt.isNull() and
            blockedCondition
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
            ChannelPostComments.editedAt,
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
                    editedAt = row[ChannelPostComments.editedAt],
                )
            }

        val hasMore = rows.size > clampedLimit
        val page = if (hasMore) rows.take(clampedLimit) else rows
        val total = ChannelPostComments
            .select(ChannelPostComments.id.count())
            .where {
                (ChannelPostComments.channelId eq channelId) and
                    (ChannelPostComments.postId eq postId) and
                    ChannelPostComments.deletedAt.isNull() and
                    blockedCondition
            }
            .first()[ChannelPostComments.id.count()]
        ChannelPostCommentListResult.Page(comments = page, hasMore = hasMore, total = total)
    }

    private sealed interface AccessCheck {
        data class Allowed(val discussionGroupId: String) : AccessCheck
        data class Denied(val error: ChannelPostCommentError) : AccessCheck
    }

    private fun validateAccessInTx(
        channelId: String,
        postId: String,
        actorId: String,
    ): AccessCheck {
        val channelType = Chats.select(Chats.chatType)
            .where { Chats.id eq channelId }
            .limit(1)
            .firstOrNull()
            ?.get(Chats.chatType)
            ?: return AccessCheck.Denied(ChannelPostCommentError.ChannelNotFound)
        if (channelType != ChatType.CHANNEL) {
            return AccessCheck.Denied(ChannelPostCommentError.NotAChannel)
        }

        val discussionGroupId = ChannelDiscussionLinks.select(ChannelDiscussionLinks.groupId)
            .where { ChannelDiscussionLinks.channelId eq channelId }
            .limit(1)
            .firstOrNull()
            ?.get(ChannelDiscussionLinks.groupId)
            ?: return AccessCheck.Denied(ChannelPostCommentError.DiscussionGroupNotBound)

        val isGroupMember = ChatParticipants.select(ChatParticipants.userId)
            .where {
                (ChatParticipants.chatId eq discussionGroupId) and
                    (ChatParticipants.userId eq actorId)
            }
            .limit(1)
            .any()
        if (!isGroupMember) {
            return AccessCheck.Denied(ChannelPostCommentError.DiscussionGroupMemberRequired)
        }

        if (!postExistsAndNotDeletedInTx(channelId, postId)) {
            return AccessCheck.Denied(ChannelPostCommentError.PostNotFound)
        }
        return AccessCheck.Allowed(discussionGroupId = discussionGroupId)
    }

    private fun findActiveCommentAuthorInTx(
        channelId: String,
        postId: String,
        commentId: String,
    ): String? = ChannelPostComments.select(ChannelPostComments.authorId)
        .where {
            (ChannelPostComments.id eq commentId) and
                (ChannelPostComments.channelId eq channelId) and
                (ChannelPostComments.postId eq postId) and
                ChannelPostComments.deletedAt.isNull()
        }
        .limit(1)
        .firstOrNull()
        ?.get(ChannelPostComments.authorId)

    /**
     * 频道的评论**读者集**与**管理者集**——一次事务查出来。
     *
     * ## 为什么合并
     * 原先分成 `discussionGroupMemberIds` 与 `commentModeratorIds` 两个方法，各自：
     * 查一次 `ChannelDiscussionLinks` 拿讨论群 id，再查一次 `ChatParticipants`。
     * 创建评论的路径两个都要用，于是**同一个请求打了 4 次库、其中 2 次查的是同一行**。
     * 合并后是 2 次，且两个集合天然同源。
     *
     * ## 两个集合的语义（与权限判定对齐）
     * - `readers`：**绑定讨论群的成员**——评论读权限由 `validateAccessInTx` 定义，判的就是这个。
     *   不能用"频道订阅者"：会漏掉"在讨论群但没订阅频道"的合法读者，又把评论 id
     *   推给"订阅了频道但不在讨论群"的人（他们打不开这条评论）。
     * - `moderators`：频道 OWNER/ADMIN ∪ 讨论群 OWNER/ADMIN——与 `deleteComment` 放行条件同源。
     *
     * 未绑定讨论群时 `readers` 为空；`moderators` 仍含频道管理员（与旧行为一致）。
     */
    suspend fun commentAudience(channelId: String): CommentAudience = serverTransaction {
        val groupId = ChannelDiscussionLinks.select(ChannelDiscussionLinks.groupId)
            .where { ChannelDiscussionLinks.channelId eq channelId }
            .limit(1)
            .firstOrNull()
            ?.get(ChannelDiscussionLinks.groupId)
        val scopes = listOfNotNull(channelId, groupId).distinct()
        val rows = ChatParticipants
            .select(ChatParticipants.chatId, ChatParticipants.userId, ChatParticipants.role)
            .where { ChatParticipants.chatId inList scopes }
            .map { Triple(it[ChatParticipants.chatId], it[ChatParticipants.userId], it[ChatParticipants.role]) }
        CommentAudience(
            readers = if (groupId == null) emptySet() else rows.filter { it.first == groupId }.map { it.second }.toSet(),
            moderators = rows.filter { it.third in ADMIN_ROLES }.map { it.second }.toSet(),
        )
    }

    private fun isOwnerOrAdminInTx(chatId: String, userId: String): Boolean =
        ChatParticipants.select(ChatParticipants.role)
            .where {
                (ChatParticipants.chatId eq chatId) and
                    (ChatParticipants.userId eq userId)
            }
            .limit(1)
            .firstOrNull()
            ?.get(ChatParticipants.role) in ADMIN_ROLES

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
