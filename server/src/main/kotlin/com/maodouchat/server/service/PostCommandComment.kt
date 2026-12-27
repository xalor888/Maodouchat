package com.maodouchat.server.service

import com.maodouchat.server.db.CommentLikes
import com.maodouchat.server.db.PostComments
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.PostCommentResponse
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

// 评论写命令：审核删除、用户自删、用户编辑。

internal fun PostCommandService.deleteCommentForModerationInTx(commentId: String): Boolean {
    // 与用户自删一致：先置空子回复的 parentId，避免悬挂引用。
    PostComments.update({ PostComments.parentId eq commentId }) { it[parentId] = null }
    CommentLikes.deleteWhere { CommentLikes.commentId eq commentId }
    return PostComments.deleteWhere { PostComments.id eq commentId } > 0
}

internal suspend fun PostCommandService.deleteCommentForModeration(commentId: String): Boolean {
    return serverTransaction {
        deleteCommentForModerationInTx(commentId)
    }
}

internal suspend fun PostCommandService.deleteCommentForUser(postId: String, commentId: String, userId: String): Boolean {
    return serverTransaction {
        val comment = PostComments.selectAll().where { PostComments.id eq commentId }.forUpdate().firstOrNull()
            ?: return@serverTransaction false
        if (comment[PostComments.authorId] != userId || comment[PostComments.postId] != postId) return@serverTransaction false
        // 删除评论时其回复的 parentId 一并置空（避免悬挂引用）
        PostComments.update({ PostComments.parentId eq commentId }) { it[parentId] = null }
        // 删除评论时清理其点赞（孤儿行不再等 6h 回退）
        CommentLikes.deleteWhere { CommentLikes.commentId eq commentId }
        PostComments.deleteWhere { PostComments.id eq commentId } > 0
    }
}

internal suspend fun PostCommandService.updateCommentForUser(
    commentId: String,
    postId: String,
    userId: String,
    content: String
): PostCommentResponse? {
    return serverTransaction {
        val comment = PostComments.selectAll().where { PostComments.id eq commentId }.forUpdate().firstOrNull()
            ?: return@serverTransaction null
        if (comment[PostComments.authorId] != userId || comment[PostComments.postId] != postId) {
            return@serverTransaction null
        }
        PostComments.update({ PostComments.id eq commentId }) {
            it[PostComments.content] = content
        }
        feedQueryService.getCommentByIdInTx(commentId, userId)
    }
}
