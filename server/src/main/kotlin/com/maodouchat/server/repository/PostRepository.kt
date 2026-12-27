package com.maodouchat.server.repository

import com.maodouchat.server.db.PostComments
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.PostCommentResponse
import com.maodouchat.server.model.PostResponse
import com.maodouchat.server.model.UserResponse
import com.maodouchat.server.service.FeedQueryService
import com.maodouchat.server.service.PostCommandService
import com.maodouchat.server.service.PostInteractionService
import com.maodouchat.server.service.allReferencedImageFilenames
import com.maodouchat.server.service.canView
import com.maodouchat.server.service.cleanupDeletedPostImages
import com.maodouchat.server.service.commentLikeCount
import com.maodouchat.server.service.createPost
import com.maodouchat.server.service.deleteAllPostsForAuthor
import com.maodouchat.server.service.deleteCommentForModeration
import com.maodouchat.server.service.deleteCommentForModerationInTx
import com.maodouchat.server.service.deleteCommentForUser
import com.maodouchat.server.service.deletePost
import com.maodouchat.server.service.deletePostForModeration
import com.maodouchat.server.service.deletePostForModerationInTx
import com.maodouchat.server.service.deleteStaleUnreferencedImages
import com.maodouchat.server.service.deleteUnclaimedPostImage
import com.maodouchat.server.service.findPostIdByImageFilename
import com.maodouchat.server.service.updateCommentForUser
import com.maodouchat.server.service.updatePost
import com.maodouchat.server.service.exists
import com.maodouchat.server.service.getComment
import com.maodouchat.server.service.getCommentAuthorId
import com.maodouchat.server.service.getCommentByIdInTx
import com.maodouchat.server.service.getCommentPostIdInTx
import com.maodouchat.server.service.getCommentPostId
import com.maodouchat.server.service.getComments
import com.maodouchat.server.service.getFeed
import com.maodouchat.server.service.getPostAuthorId
import com.maodouchat.server.service.getPostById
import com.maodouchat.server.service.getPostBroadcastAudience
import com.maodouchat.server.service.getPostsByAuthor
import com.maodouchat.server.service.hasLiked
import com.maodouchat.server.service.isAuthor
import com.maodouchat.server.service.likeComment
import com.maodouchat.server.service.likePost
import com.maodouchat.server.service.listPostLikers
import com.maodouchat.server.service.purgeOrphanedCommentLikes
import com.maodouchat.server.service.unlikeComment
import com.maodouchat.server.service.unlikePost
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID

/**
 * 动态领域门面。写命令（[PostCommandService]）、读查询（[FeedQueryService]）与
 * 点赞交互（[PostInteractionService]）各自独立，本类仅组合依赖并保留原公开 API。
 */
class PostRepository {
    private val feedQueryService = FeedQueryService()
    private val postCommandService = PostCommandService(feedQueryService)
    private val postInteractionService = PostInteractionService()

    // 写命令
    suspend fun createPost(authorId: String, content: String, imageUrls: List<String>, visibility: String): PostResponse =
        postCommandService.createPost(authorId, content, imageUrls, visibility)

    suspend fun deletePost(postId: String, requesterId: String): Boolean =
        postCommandService.deletePost(postId, requesterId)

    suspend fun updatePost(postId: String, requesterId: String, content: String, visibility: String?): PostResponse? =
        postCommandService.updatePost(postId, requesterId, content, visibility)

    suspend fun deletePostForModeration(postId: String): Boolean =
        postCommandService.deletePostForModeration(postId)

    internal fun deletePostForModerationInTx(postId: String): List<String>? =
        postCommandService.deletePostForModerationInTx(postId)

    internal suspend fun cleanupDeletedPostImages(postId: String, filenames: List<String>) =
        postCommandService.cleanupDeletedPostImages(postId, filenames)

    suspend fun deleteCommentForModeration(commentId: String): Boolean =
        postCommandService.deleteCommentForModeration(commentId)

    internal fun deleteCommentForModerationInTx(commentId: String): Boolean =
        postCommandService.deleteCommentForModerationInTx(commentId)

    suspend fun deleteCommentForUser(postId: String, commentId: String, userId: String): Boolean =
        postCommandService.deleteCommentForUser(postId, commentId, userId)

    suspend fun updateCommentForUser(
        commentId: String,
        postId: String,
        userId: String,
        content: String,
    ): PostCommentResponse? = postCommandService.updateCommentForUser(commentId, postId, userId, content)

    suspend fun findPostIdByImageFilename(filename: String): String? =
        postCommandService.findPostIdByImageFilename(filename)

    suspend fun deleteUnclaimedPostImage(filename: String, userId: String): Boolean =
        postCommandService.deleteUnclaimedPostImage(filename, userId)

    suspend fun allReferencedImageFilenames(): Set<String> =
        postCommandService.allReferencedImageFilenames()

    suspend fun deleteStaleUnreferencedImages(olderThan: Long): Int =
        postCommandService.deleteStaleUnreferencedImages(olderThan)

    suspend fun deleteAllPostsForAuthor(authorId: String): Int =
        postCommandService.deleteAllPostsForAuthor(authorId)

    // 读查询
    suspend fun getFeed(currentUserId: String, limit: Int = 20, before: Long? = null, beforeId: String? = null): List<PostResponse> =
        feedQueryService.getFeed(currentUserId, limit, before, beforeId)

    suspend fun getPostById(postId: String, currentUserId: String): PostResponse? =
        feedQueryService.getPostById(postId, currentUserId)

    suspend fun getPostsByAuthor(currentUserId: String, authorId: String, limit: Int = 30, before: Long? = null, beforeId: String? = null): List<PostResponse> =
        feedQueryService.getPostsByAuthor(currentUserId, authorId, limit, before, beforeId)

    suspend fun getComments(postId: String, currentUserId: String, limit: Int = 50, before: Long? = null, beforeId: String? = null): List<PostCommentResponse>? =
        feedQueryService.getComments(postId, currentUserId, limit, before, beforeId)

    suspend fun listPostLikers(postId: String, currentUserId: String, limit: Int = 50): List<UserResponse>? =
        feedQueryService.listPostLikers(postId, currentUserId, limit)

    suspend fun getComment(commentId: String, currentUserId: String): PostCommentResponse? =
        feedQueryService.getComment(commentId, currentUserId)

    suspend fun canView(postId: String, userId: String): Boolean = feedQueryService.canView(postId, userId)
    suspend fun isAuthor(postId: String, userId: String): Boolean = feedQueryService.isAuthor(postId, userId)
    suspend fun getPostAuthorId(postId: String): String? = feedQueryService.getPostAuthorId(postId)
    internal suspend fun getPostBroadcastAudience(postId: String): PostBroadcastAudience? =
        feedQueryService.getPostBroadcastAudience(postId)
    suspend fun getCommentAuthorId(commentId: String): String? = feedQueryService.getCommentAuthorId(commentId)
    suspend fun getCommentPostId(commentId: String): String? = feedQueryService.getCommentPostId(commentId)
    suspend fun exists(postId: String): Boolean = feedQueryService.exists(postId)

    /** 已在事务内时复用（举报处置回调），不得改回阻塞 transaction。 */
    internal fun getCommentPostIdInTx(commentId: String): String? = feedQueryService.getCommentPostIdInTx(commentId)

    // 点赞交互
    suspend fun likePost(postId: String, userId: String): Boolean = postInteractionService.likePost(postId, userId)
    suspend fun hasLiked(postId: String, userId: String): Boolean = postInteractionService.hasLiked(postId, userId)
    suspend fun unlikePost(postId: String, userId: String): Boolean = postInteractionService.unlikePost(postId, userId)
    suspend fun likeComment(postId: String, commentId: String, userId: String): Pair<Int, Boolean> = postInteractionService.likeComment(postId, commentId, userId)
    suspend fun unlikeComment(postId: String, commentId: String, userId: String): Int = postInteractionService.unlikeComment(postId, commentId, userId)
    fun commentLikeCount(commentId: String): Int = postInteractionService.commentLikeCount(commentId)
    suspend fun purgeOrphanedCommentLikes(): Int = postInteractionService.purgeOrphanedCommentLikes()

    // 评论创建（跨读/写）
    suspend fun addComment(postId: String, authorId: String, content: String, replyToId: String? = null): PostCommentResponse? {
        return serverTransaction {
            if (!PostVisibility.canViewInTransaction(postId, authorId, lockPost = true)) return@serverTransaction null
            val parentExists = replyToId.isNullOrBlank() ||
                PostComments.selectAll()
                    .where { (PostComments.id eq replyToId) and (PostComments.postId eq postId) }
                    .limit(1).empty().not()
            if (!parentExists) return@serverTransaction null
            val commentId = "pc_${UUID.randomUUID()}"
            val now = System.currentTimeMillis()
            PostComments.insert {
                it[id] = commentId
                it[PostComments.postId] = postId
                it[PostComments.authorId] = authorId
                it[PostComments.content] = content
                it[createdAt] = now
                it[parentId] = replyToId?.takeIf(String::isNotBlank)
            }
            feedQueryService.getCommentByIdInTx(commentId, authorId)
        }
    }
}
