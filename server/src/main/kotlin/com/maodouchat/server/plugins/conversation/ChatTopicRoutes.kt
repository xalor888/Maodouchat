package com.maodouchat.server.plugins

import com.maodouchat.server.model.AssignMessageTopicRequest
import com.maodouchat.server.model.CreateChatTopicRequest
import com.maodouchat.server.model.DeleteChatTopicResponse
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.MessageTopicAssignmentResponse
import com.maodouchat.server.model.UpdateChatTopicRequest
import com.maodouchat.server.repository.ChatTopicAssignResult
import com.maodouchat.server.repository.ChatTopicDeleteResult
import com.maodouchat.server.repository.ChatTopicError
import com.maodouchat.server.repository.ChatTopicListResult
import com.maodouchat.server.repository.ChatTopicMutateResult
import com.maodouchat.server.repository.ChatTopicRepository
import com.maodouchat.server.repository.UserRepository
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

private const val TOPIC_CREATE_LIMIT_PER_MIN = 30
private const val TOPIC_UPDATE_LIMIT_PER_MIN = 60
private const val TOPIC_DELETE_LIMIT_PER_MIN = 30
private const val TOPIC_ASSIGN_LIMIT_PER_MIN = 120

internal fun Route.configureChatTopicRoutes(
    userRepo: UserRepository,
    chatTopicRepo: ChatTopicRepository,
    writeRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    assignRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
) {
    authenticate("auth-jwt") {
        get("/api/chats/{chatId}/topics") {
            val userId = call.requireUserId()
            val chatId = call.requirePathParamOr400("chatId", "缺少会话 ID") ?: return@get
            when (val result = chatTopicRepo.listTopics(chatId, userId)) {
                is ChatTopicListResult.Loaded -> call.respond(result.snapshot)
                is ChatTopicListResult.Failed -> call.respondChatTopicError(result.error)
            }
        }

        post("/api/chats/{chatId}/topics") {
            if (call.rejectIfMaintenance()) return@post
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            if (!writeRateLimiter.acquire("topic-create:$userId", maxPerMinute = TOPIC_CREATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@post
            }
            val chatId = call.requirePathParamOr400("chatId", "缺少会话 ID") ?: return@post
            val req = call.receiveJsonOr400<CreateChatTopicRequest>(message = "话题参数无效") ?: return@post
            when (val result = chatTopicRepo.createTopic(chatId, userId, req.title, req.iconEmoji)) {
                is ChatTopicMutateResult.Saved -> {
                    broadcastChatTopicsChanged(
                        chatId = chatId,
                        recipientUserIds = result.recipientUserIds,
                        actorId = userId,
                    )
                    call.respond(HttpStatusCode.Created, result.topic)
                }
                is ChatTopicMutateResult.Failed -> call.respondChatTopicError(result.error)
            }
        }

        put("/api/chats/{chatId}/topics/{topicId}") {
            if (call.rejectIfMaintenance()) return@put
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            if (!writeRateLimiter.acquire("topic-update:$userId", maxPerMinute = TOPIC_UPDATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@put
            }
            val chatId = call.requirePathParamOr400("chatId", "缺少会话 ID") ?: return@put
            val topicId = call.requirePathParamOr400("topicId", "缺少话题 ID") ?: return@put
            val req = call.receiveJsonOr400<UpdateChatTopicRequest>(message = "话题参数无效") ?: return@put
            when (
                val result = chatTopicRepo.updateTopic(
                    chatId = chatId,
                    topicId = topicId,
                    actorId = userId,
                    title = req.title,
                    iconEmoji = req.iconEmoji,
                    isPinned = req.isPinned,
                    isClosed = req.isClosed,
                )
            ) {
                is ChatTopicMutateResult.Saved -> {
                    broadcastChatTopicsChanged(
                        chatId = chatId,
                        recipientUserIds = result.recipientUserIds,
                        actorId = userId,
                    )
                    call.respond(result.topic)
                }
                is ChatTopicMutateResult.Failed -> call.respondChatTopicError(result.error)
            }
        }

        delete("/api/chats/{chatId}/topics/{topicId}") {
            if (call.rejectIfMaintenance()) return@delete
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@delete
            if (!writeRateLimiter.acquire("topic-delete:$userId", maxPerMinute = TOPIC_DELETE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@delete
            }
            val chatId = call.requirePathParamOr400("chatId", "缺少会话 ID") ?: return@delete
            val topicId = call.requirePathParamOr400("topicId", "缺少话题 ID") ?: return@delete
            when (val result = chatTopicRepo.deleteTopic(chatId, topicId, userId)) {
                is ChatTopicDeleteResult.Deleted -> {
                    broadcastChatTopicsChanged(
                        chatId = chatId,
                        recipientUserIds = result.recipientUserIds,
                        actorId = userId,
                    )
                    call.respond(
                        DeleteChatTopicResponse(
                            ok = true,
                            chatId = result.chatId,
                            topicId = result.topicId,
                            deleted = result.deleted,
                        ),
                    )
                }
                is ChatTopicDeleteResult.Failed -> call.respondChatTopicError(result.error)
            }
        }

        put("/api/chats/{chatId}/messages/{messageId}/topic") {
            if (call.rejectIfMaintenance()) return@put
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            if (!assignRateLimiter.acquire("topic-assign:$userId", maxPerMinute = TOPIC_ASSIGN_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@put
            }
            val chatId = call.requirePathParamOr400("chatId", "缺少会话 ID") ?: return@put
            val messageId = call.requirePathParamOr400("messageId", "缺少消息 ID") ?: return@put
            val req = call.receiveJsonOr400<AssignMessageTopicRequest>(message = "话题归属参数无效") ?: return@put
            when (val result = chatTopicRepo.assignMessage(chatId, messageId, req.topicId, userId)) {
                is ChatTopicAssignResult.Updated -> {
                    if (result.changed) {
                        broadcastChatTopicsChanged(
                            chatId = chatId,
                            recipientUserIds = result.recipientUserIds,
                            actorId = userId,
                        )
                    }
                    call.respond(
                        MessageTopicAssignmentResponse(
                            ok = true,
                            chatId = result.chatId,
                            messageId = result.messageId,
                            topicId = result.topicId,
                            updatedAtMs = result.updatedAtMs,
                        ),
                    )
                }
                is ChatTopicAssignResult.Failed -> call.respondChatTopicError(result.error)
            }
        }
    }
}

private suspend fun ApplicationCall.respondChatTopicError(error: ChatTopicError) {
    when (error) {
        ChatTopicError.ChatNotFound -> respond(
            HttpStatusCode.NotFound,
            ErrorResponse("会话不存在", code = "CHAT_NOT_FOUND"),
        )
        ChatTopicError.NotGroup -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("仅群聊支持跨设备话题同步", code = "TOPIC_NOT_GROUP"),
        )
        ChatTopicError.Forbidden -> respond(
            HttpStatusCode.Forbidden,
            ErrorResponse("当前角色无权执行该话题操作", code = "TOPIC_FORBIDDEN"),
        )
        ChatTopicError.Muted -> respond(
            HttpStatusCode.Forbidden,
            ErrorResponse("你已被禁言，暂时无法修改消息话题归属", code = "TOPIC_MUTED"),
        )
        ChatTopicError.TopicClosed -> respond(
            HttpStatusCode.Forbidden,
            ErrorResponse("该话题已关闭，仅管理员可调整归属", code = "TOPIC_CLOSED"),
        )
        ChatTopicError.BlankTitle -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("请输入话题名称", code = "TOPIC_BLANK_TITLE"),
        )
        ChatTopicError.TitleTooLong -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("话题名称超过长度限制", code = "TOPIC_TITLE_TOO_LONG"),
        )
        ChatTopicError.DuplicateTitle -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("已存在同名话题", code = "TOPIC_DUPLICATE_TITLE"),
        )
        ChatTopicError.LimitReached -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("单个群聊最多创建 50 个话题", code = "TOPIC_LIMIT_REACHED"),
        )
        ChatTopicError.AssignmentLimitReached -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("单个群聊的话题消息归属已达上限", code = "TOPIC_ASSIGNMENT_LIMIT_REACHED"),
        )
        ChatTopicError.NotFound -> respond(
            HttpStatusCode.NotFound,
            ErrorResponse("未找到该话题", code = "TOPIC_NOT_FOUND"),
        )
        ChatTopicError.MessageNotFound -> respond(
            HttpStatusCode.NotFound,
            ErrorResponse("未找到该消息", code = "MESSAGE_NOT_FOUND"),
        )
    }
}
