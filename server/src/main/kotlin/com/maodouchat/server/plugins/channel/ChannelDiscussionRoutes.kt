package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ChannelDiscussionBindResult
import com.maodouchat.server.repository.ChannelDiscussionGetResult
import com.maodouchat.server.repository.ChannelDiscussionRepository
import com.maodouchat.server.repository.ChannelDiscussionUnbindResult
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
private data class BindDiscussionGroupRequest(val groupId: String = "")

/** 频道讨论群绑定关系路由（full profile；本轮仅实现绑定/查询/解绑，不含帖子镜像与评论 API）。 */
internal fun Route.configureChannelDiscussionRoutes(
    userRepo: UserRepository,
    channelDiscussionRepo: ChannelDiscussionRepository,
) {
    authenticate("auth-jwt") {
        put("/api/channels/{chatId}/discussion-group") {
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID") ?: return@put
            if (chatId.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少频道 ID"))
                return@put
            }
            val body = call.receiveJsonOr400<BindDiscussionGroupRequest>() ?: return@put
            val groupId = call.requireNonBlankValueOr400(body.groupId.trim(), "缺少讨论群 ID") ?: return@put

            when (val result = channelDiscussionRepo.bind(chatId, groupId, userId)) {
                is ChannelDiscussionBindResult.Bound -> call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("channelId", result.channelId)
                        put("groupId", result.groupId)
                    },
                )
                ChannelDiscussionBindResult.ChannelNotFound -> call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"),
                )
                ChannelDiscussionBindResult.NotAChannel -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("仅频道可绑定讨论群", code = "NOT_A_CHANNEL"),
                )
                ChannelDiscussionBindResult.ChannelOwnerRequired -> call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("需要频道主权限", code = "CHANNEL_OWNER_REQUIRED"),
                )
                ChannelDiscussionBindResult.GroupNotFound -> call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("讨论群不存在", code = "DISCUSSION_GROUP_NOT_FOUND"),
                )
                ChannelDiscussionBindResult.InvalidDiscussionGroup -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("讨论群必须是普通群聊", code = "INVALID_DISCUSSION_GROUP"),
                )
                ChannelDiscussionBindResult.GroupAdminRequired -> call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("需要讨论群管理员权限", code = "DISCUSSION_GROUP_ADMIN_REQUIRED"),
                )
            }
        }

        get("/api/channels/{chatId}/discussion-group") {
            val userId = call.requireUserId()
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID") ?: return@get
            if (chatId.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少频道 ID"))
                return@get
            }

            when (val result = channelDiscussionRepo.get(chatId, userId)) {
                is ChannelDiscussionGetResult.Binding -> call.respond(
                    buildJsonObject {
                        put("channelId", result.channelId)
                        put("bound", result.bound)
                        put("groupId", result.groupId)
                    },
                )
                ChannelDiscussionGetResult.ChannelNotFound -> call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"),
                )
                ChannelDiscussionGetResult.NotAChannel -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("仅频道可绑定讨论群", code = "NOT_A_CHANNEL"),
                )
                ChannelDiscussionGetResult.NotChannelMember -> call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("非频道成员无权访问", code = "CHANNEL_NOT_MEMBER"),
                )
            }
        }

        delete("/api/channels/{chatId}/discussion-group") {
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@delete
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID") ?: return@delete
            if (chatId.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少频道 ID"))
                return@delete
            }

            when (val result = channelDiscussionRepo.unbind(chatId, userId)) {
                is ChannelDiscussionUnbindResult.Unbound -> call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("unbound", result.unbound)
                    },
                )
                ChannelDiscussionUnbindResult.ChannelNotFound -> call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"),
                )
                ChannelDiscussionUnbindResult.NotAChannel -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("仅频道可绑定讨论群", code = "NOT_A_CHANNEL"),
                )
                ChannelDiscussionUnbindResult.ChannelOwnerRequired -> call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("需要频道主权限", code = "CHANNEL_OWNER_REQUIRED"),
                )
            }
        }
    }
}
