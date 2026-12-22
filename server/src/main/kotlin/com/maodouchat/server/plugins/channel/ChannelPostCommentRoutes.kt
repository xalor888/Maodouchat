package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ChannelPostCommentCreateResult
import com.maodouchat.server.repository.ChannelPostCommentError
import com.maodouchat.server.repository.ChannelPostCommentListResult
import com.maodouchat.server.repository.ChannelPostCommentRepository
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MAX_COMMENT_LENGTH = 2000
private const val POST_COMMENT_RATE_LIMIT_PER_MIN = 30

@Serializable
private data class CreateChannelPostCommentRequest(val text: String = "")

/**
 * 频道帖子评论路由（full profile；频道讨论群第二步）。
 *
 * 设计取舍：评论独立存储在 `channel_post_comments`，不向绑定讨论群镜像/注入 E2EE 消息。
 * 原因：讨论群普通消息走客户端 E2EE 发送链路，服务端不持有群成员密钥；独立存储可在零 E2EE
 * 链路改动风险下交付评论能力，并严格执行「频道须已绑定讨论群且调用者为讨论群成员」权限。
 */
internal fun Route.configureChannelPostCommentRoutes(
    userRepo: UserRepository,
    channelPostCommentRepo: ChannelPostCommentRepository,
    rateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
) {
    authenticate("auth-jwt") {
        post("/api/channels/{channelId}/posts/{postId}/comments") {
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            if (!rateLimiter.acquire("post-comment:$userId", maxPerMinute = POST_COMMENT_RATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@post
            }
            val channelId = call.requirePathParamOr400("channelId", "缺少频道 ID") ?: return@post
            val postId = call.requirePathParamOr400("postId", "缺少帖子 ID") ?: return@post
            if (channelId.isBlank() || postId.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@post
            }
            val body = call.receiveJsonOr400<CreateChannelPostCommentRequest>() ?: return@post
            val trimmed = body.text.trim()
            if (trimmed.length !in 1..MAX_COMMENT_LENGTH) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("评论长度需在 1..$MAX_COMMENT_LENGTH 字符之间", code = "INVALID_COMMENT"),
                )
                return@post
            }

            when (val result = channelPostCommentRepo.createComment(channelId, postId, userId, trimmed)) {
                is ChannelPostCommentCreateResult.Created -> call.respond(
                    HttpStatusCode.Created,
                    buildJsonObject {
                        put("ok", true)
                        put("commentId", result.commentId)
                        put("createdAt", result.createdAt)
                    },
                )
                is ChannelPostCommentCreateResult.Failed -> call.respondCommentError(result.error)
            }
        }

        get("/api/channels/{channelId}/posts/{postId}/comments") {
            val userId = call.requireUserId()
            val channelId = call.requirePathParamOr400("channelId", "缺少频道 ID") ?: return@get
            val postId = call.requirePathParamOr400("postId", "缺少帖子 ID") ?: return@get
            if (channelId.isBlank() || postId.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@get
            }
            val limit = parseAdminListLimit(
                call.request.queryParameters,
                defaultLimit = ChannelPostCommentRepository.DEFAULT_LIMIT,
                maxLimit = ChannelPostCommentRepository.MAX_LIMIT,
            )
            val before = parseSocialFeedBefore(call.request.queryParameters)
            val beforeId = parseSocialFeedBeforeId(call.request.queryParameters, before)

            when (
                val result = channelPostCommentRepo.listComments(
                    channelId = channelId,
                    postId = postId,
                    viewerId = userId,
                    limit = limit,
                    before = before,
                    beforeId = beforeId,
                )
            ) {
                is ChannelPostCommentListResult.Page -> call.respond(
                    buildJsonObject {
                        put(
                            "comments",
                            buildJsonArray {
                                for (item in result.comments) {
                                    add(
                                        buildJsonObject {
                                            put("id", item.id)
                                            put("authorId", item.authorId)
                                            put("text", item.text)
                                            put("createdAt", item.createdAt)
                                        },
                                    )
                                }
                            },
                        )
                        put("hasMore", result.hasMore)
                    },
                )
                is ChannelPostCommentListResult.Failed -> call.respondCommentError(result.error)
            }
        }
    }
}

private suspend fun ApplicationCall.respondCommentError(error: ChannelPostCommentError) {
    when (error) {
        ChannelPostCommentError.ChannelNotFound -> respond(
            HttpStatusCode.NotFound,
            ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"),
        )
        ChannelPostCommentError.NotAChannel -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("仅频道支持帖子评论", code = "NOT_A_CHANNEL"),
        )
        ChannelPostCommentError.DiscussionGroupNotBound -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("频道尚未绑定讨论群", code = "DISCUSSION_GROUP_NOT_BOUND"),
        )
        ChannelPostCommentError.DiscussionGroupMemberRequired -> respond(
            HttpStatusCode.Forbidden,
            ErrorResponse("需要成为绑定讨论群成员才能评论或查看评论", code = "DISCUSSION_GROUP_MEMBER_REQUIRED"),
        )
        ChannelPostCommentError.PostNotFound -> respond(
            HttpStatusCode.NotFound,
            ErrorResponse("帖子不存在", code = "POST_NOT_FOUND"),
        )
    }
}
