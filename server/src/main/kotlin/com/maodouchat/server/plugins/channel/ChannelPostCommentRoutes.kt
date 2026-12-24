package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ChannelPostCommentCreateResult
import com.maodouchat.server.repository.ChannelPostCommentDeleteResult
import com.maodouchat.server.repository.ChannelPostCommentError
import com.maodouchat.server.repository.ChannelPostCommentListResult
import com.maodouchat.server.repository.ChannelPostCommentRepository
import com.maodouchat.server.repository.ChannelPostCommentUpdateResult
import com.maodouchat.server.repository.UserEventKind
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.UserSyncRepository
import com.maodouchat.server.repository.findByUsername
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MAX_COMMENT_LENGTH = 2000
private const val POST_COMMENT_RATE_LIMIT_PER_MIN = 30
private const val COMMENT_EDIT_RATE_LIMIT_PER_MIN = 30
private const val COMMENT_DELETE_RATE_LIMIT_PER_MIN = 30

@Serializable
private data class CreateChannelPostCommentRequest(val text: String = "")

/**
 * 频道帖子评论路由（full profile；频道讨论群第二步 + 编辑/删除）。
 *
 * 设计取舍：
 * - 评论独立存储在 `channel_post_comments`，不向绑定讨论群镜像/注入 E2EE 消息。
 *   原因：讨论群普通消息走客户端 E2EE 发送链路，服务端不持有群成员密钥；独立存储可在零 E2EE
 *   链路改动风险下交付评论能力，并严格执行「频道须已绑定讨论群且调用者为讨论群成员」权限。
 * - 编辑时间落库：`PUT` 同步写入 `channel_post_comments.edited_at`，响应体 `updatedAt` 返回已持久化的
 *   `edited_at`；`GET` 列表每项包含 `editedAt`（毫秒时间戳，未编辑为 `null`）。
 * - 软删评论（`deleted_at IS NOT NULL`）不可编辑、再次删除或出现在 `GET` 列表中（均按 404 处理）。
 */
internal fun Route.configureChannelPostCommentRoutes(
    userRepo: UserRepository,
    channelPostCommentRepo: ChannelPostCommentRepository,
    rateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    userSyncRepository: UserSyncRepository = UserSyncRepository(),
) {
    authenticate("auth-jwt") {
        post("/api/channels/{channelId}/posts/{postId}/comments") {
            // 维护态拦截：与同文件的 PUT/DELETE 保持一致。
            // 早先只有后两者有，于是"维护中"依然能**新建**评论（写），只是不能改/删——
            // 这种不一致比"全都拦"或"全都不拦"更难解释，也让维护模式失去意义。
            if (call.rejectIfMaintenance()) return@post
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
                is ChannelPostCommentCreateResult.Created -> {
                    // B7：给「读得到这条评论的管理者」（排除评论作者本人）写一条用户专属事件，
                    // 客户端可从统一的 /api/v2/sync 流里拿到并提示「有新评论」。
                    // 通知失败不应影响评论本身（评论已落库），因此 best-effort；
                    // 但**失败要留痕**——否则"评论发出去了、管理员却永远收不到通知"会变成悬案
                    // （与本会话联邦侧 `onFollowAccepted` 的同类修复）。
                    runCatching {
                        // **通知对象必须同时满足两个条件**：是评论的管理者（频道/讨论群 OWNER/ADMIN），
                        // 且**读得到这条评论**（讨论群成员，见 `validateAccessInTx`）。
                        // 早先只取频道管理员：一个不在讨论群里的频道 OWNER 会收到事件，
                        // 却打不开这条评论——与 @提及侧修掉的是**同一类泄露**（事件带 conversationId + payloadRef）。
                        // 一次事务查出「谁能读」与「谁能管」，两个集合天然同源。
                        val audience = channelPostCommentRepo.commentAudience(channelId)
                        val readerIds = audience.readers
                        val adminIds = audience.moderators.filter { it in readerIds }
                        adminIds
                            .filter { it != userId }
                            .forEach { adminId ->
                                userSyncRepository.recordEvent(
                                    userId = adminId,
                                    kind = UserEventKind.CHANNEL_COMMENT,
                                    conversationId = channelId,
                                    payloadRef = result.commentId,
                                )
                            }
                        // B7 @提及：把「@username」解析成用户后单独通知。
                        // - 作者本人不通知（自己提到自己没意义）；
                        // - 已作为管理员通知过的不重复写事件（避免同一人收两条）；
                        // - 单个用户名解析失败/不存在直接跳过，绝不影响评论落库；
                        // - **只通知频道成员**：否则任何人在评论里 @ 一批用户名，就能把事件写进
                        //   那些用户的同步流——既是通知骚扰（30 条/分 × 10 人 = 300 条/分），
                        //   也泄露了"某频道存在某条评论"（conversationId + payloadRef）。
                        //   判据用**讨论群成员**而不是频道订阅者：评论的读权限就定义在讨论群上
                        //   （`validateAccessInTx`），用订阅者会两头错——漏掉合法读者、又把 id 推给打不开的人。
                        val alreadyNotified = adminIds.toMutableSet().apply { add(userId) }
                        // 复用上面已查到的读者集合，避免同一次请求打两次同样的查询。
                        val memberIds = readerIds
                        ChannelCommentMentions.parse(trimmed)
                            .mapNotNull { handle -> runCatching { userRepo.findByUsername(handle) }.getOrNull()?.id }
                            .filter { it !in alreadyNotified && it in memberIds }
                            .distinct()
                            .forEach { mentionedId ->
                                alreadyNotified += mentionedId
                                userSyncRepository.recordEvent(
                                    userId = mentionedId,
                                    kind = UserEventKind.CHANNEL_COMMENT,
                                    conversationId = channelId,
                                    payloadRef = result.commentId,
                                )
                            }
                    }.onFailure { error ->
                        org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.ChannelComment")
                            .warn("channel comment notifications failed for $channelId", error)
                    }
                    call.respond(
                    HttpStatusCode.Created,
                    buildJsonObject {
                        put("ok", true)
                        put("commentId", result.commentId)
                        put("createdAt", result.createdAt)
                    },
                    )
                }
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
                is ChannelPostCommentListResult.Page -> {
                    // `canDelete` 由服务端裁定，且**必须与 `deleteComment` 的判定同源**：
                    // 后者算的是「作者本人 ∪ 频道 OWNER/ADMIN ∪ 讨论群 OWNER/ADMIN」。
                    // 早先这里只取频道管理员，导致"讨论群管理员能被服务端放行、界面却看不到按钮"。
                    // 失败时**降级为"谁都不能删"**（fail-closed，比对所有人放行安全），
                    // 但必须留痕：否则"管理员看不到删除按钮"会变成一条查不出来的悬案
                    // （本会话在通知分支修过同一类问题）。
                    val adminIds = runCatching { channelPostCommentRepo.commentAudience(channelId).moderators }
                        .onFailure { error ->
                            org.slf4j.LoggerFactory.getLogger("com.maodouchat.server.plugins.ChannelComment")
                                .warn("comment audience lookup failed for $channelId; canDelete degrades to false", error)
                        }
                        .getOrDefault(emptySet<String>())
                    call.respond(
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
                                                put("editedAt", item.editedAt)
                                                put("canDelete", item.authorId == userId || userId in adminIds)
                                            },
                                        )
                                    }
                                },
                            )
                            put("hasMore", result.hasMore)
                            put("total", result.total)
                        },
                    )
                }
                is ChannelPostCommentListResult.Failed -> call.respondCommentError(result.error)
            }
        }

        /**
         * 编辑频道帖子评论（仅评论作者）。
         *
         * 校验顺序：维护态 → 鉴权 → 暂停态 → 限流（`comment-edit:$userId` 30/min）→
         * 路径与正文校验 → 频道存在且 CHANNEL → 已绑定讨论群 → 调用者是讨论群成员 →
         * 帖子存在 → 评论存在且属于该 channelId/postId 且未软删 → 调用者是评论作者。
         *
         * 编辑时间落库：`updatedAt` 返回已持久化的 `edited_at`。
         */
        put("/api/channels/{channelId}/posts/{postId}/comments/{commentId}") {
            if (call.rejectIfMaintenance()) return@put
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            if (!rateLimiter.acquire("comment-edit:$userId", maxPerMinute = COMMENT_EDIT_RATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@put
            }
            val channelId = call.requirePathParamOr400("channelId", "缺少频道 ID") ?: return@put
            val postId = call.requirePathParamOr400("postId", "缺少帖子 ID") ?: return@put
            val commentId = call.requirePathParamOr400("commentId", "缺少评论 ID") ?: return@put
            if (channelId.isBlank() || postId.isBlank() || commentId.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@put
            }
            val body = call.receiveJsonOr400<CreateChannelPostCommentRequest>() ?: return@put
            val trimmed = body.text.trim()
            if (trimmed.length !in 1..MAX_COMMENT_LENGTH) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("评论长度需在 1..$MAX_COMMENT_LENGTH 字符之间", code = "INVALID_COMMENT"),
                )
                return@put
            }

            when (
                val result = channelPostCommentRepo.updateComment(
                    channelId = channelId,
                    postId = postId,
                    commentId = commentId,
                    actorId = userId,
                    text = trimmed,
                )
            ) {
                is ChannelPostCommentUpdateResult.Updated -> call.respond(
                    HttpStatusCode.OK,
                    buildJsonObject {
                        put("ok", true)
                        put("commentId", result.commentId)
                        put("updatedAt", result.editedAt)
                    },
                )
                is ChannelPostCommentUpdateResult.Failed -> call.respondCommentError(result.error)
            }
        }

        /**
         * 软删频道帖子评论（作者、频道 OWNER/ADMIN 或绑定讨论群 OWNER/ADMIN）。
         *
         * 校验顺序：维护态 → 鉴权 → 暂停态 → 限流（`comment-delete:$userId` 30/min）→
         * 路径校验 → 频道存在且 CHANNEL → 已绑定讨论群 → 调用者是讨论群成员 →
         * 帖子存在 → 评论存在且属于该 channelId/postId 且未软删 → 作者或管理员权限校验。
         * 已软删评论再次删除返回 404 `COMMENT_NOT_FOUND`。
         */
        delete("/api/channels/{channelId}/posts/{postId}/comments/{commentId}") {
            if (call.rejectIfMaintenance()) return@delete
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@delete
            if (!rateLimiter.acquire("comment-delete:$userId", maxPerMinute = COMMENT_DELETE_RATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@delete
            }
            val channelId = call.requirePathParamOr400("channelId", "缺少频道 ID") ?: return@delete
            val postId = call.requirePathParamOr400("postId", "缺少帖子 ID") ?: return@delete
            val commentId = call.requirePathParamOr400("commentId", "缺少评论 ID") ?: return@delete
            if (channelId.isBlank() || postId.isBlank() || commentId.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@delete
            }

            when (
                val result = channelPostCommentRepo.deleteComment(
                    channelId = channelId,
                    postId = postId,
                    commentId = commentId,
                    actorId = userId,
                )
            ) {
                is ChannelPostCommentDeleteResult.Deleted -> call.respond(
                    HttpStatusCode.OK,
                    buildJsonObject {
                        put("ok", true)
                        put("commentId", result.commentId)
                        put("deleted", true)
                    },
                )
                is ChannelPostCommentDeleteResult.Failed -> call.respondCommentError(result.error)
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
        ChannelPostCommentError.CommentNotFound -> respond(
            HttpStatusCode.NotFound,
            ErrorResponse("评论不存在", code = "COMMENT_NOT_FOUND"),
        )
        ChannelPostCommentError.CommentAuthorRequired -> respond(
            HttpStatusCode.Forbidden,
            ErrorResponse("仅评论作者可编辑评论", code = "COMMENT_AUTHOR_REQUIRED"),
        )
        ChannelPostCommentError.CommentDeleteForbidden -> respond(
            HttpStatusCode.Forbidden,
            ErrorResponse("仅评论作者或管理员可删除评论", code = "COMMENT_DELETE_FORBIDDEN"),
        )
    }
}
