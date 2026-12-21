package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ChannelViewRepository
import com.maodouchat.server.repository.ChannelViewResult
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 频道消息阅读数统计（P1-5）：按成员幂等记阅读并返回去重计数。 */
internal fun Route.configureChannelViewRoutes(
    userRepo: UserRepository,
    channelViewRepo: ChannelViewRepository,
) {
    authenticate("auth-jwt") {
        post("/api/channels/{chatId}/messages/{messageId}/views") {
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID") ?: return@post
            val messageId = call.requirePathParamOr400("messageId", "缺少消息 ID") ?: return@post
            if (chatId.isBlank() || messageId.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@post
            }
            call.respondChannelViewResult(channelViewRepo.recordView(chatId, messageId, userId))
        }

        get("/api/channels/{chatId}/messages/{messageId}/views") {
            val userId = call.requireUserId()
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID") ?: return@get
            val messageId = call.requirePathParamOr400("messageId", "缺少消息 ID") ?: return@get
            if (chatId.isBlank() || messageId.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@get
            }
            call.respondChannelViewResult(channelViewRepo.viewCount(chatId, messageId, userId))
        }
    }
}

private suspend fun ApplicationCall.respondChannelViewResult(result: ChannelViewResult) {
    when (result) {
        is ChannelViewResult.Ok -> respond(
            buildJsonObject {
                put("ok", true)
                put("count", result.count)
            },
        )
        ChannelViewResult.ChannelNotFound -> respond(
            HttpStatusCode.NotFound,
            ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"),
        )
        ChannelViewResult.NotMember -> respond(
            HttpStatusCode.Forbidden,
            ErrorResponse("非频道成员无权访问", code = "CHANNEL_NOT_MEMBER"),
        )
        ChannelViewResult.MessageNotFound -> respond(
            HttpStatusCode.NotFound,
            ErrorResponse("消息不存在", code = "MESSAGE_NOT_FOUND"),
        )
    }
}
