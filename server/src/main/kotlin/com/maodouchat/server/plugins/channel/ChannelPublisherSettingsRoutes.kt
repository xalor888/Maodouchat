package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ChannelPublisherSettingsGetResult
import com.maodouchat.server.repository.ChannelPublisherSettingsRepository
import com.maodouchat.server.repository.ChannelPublisherSettingsUpdateResult
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import kotlinx.serialization.Serializable

private const val MAX_CHANNEL_ID_LENGTH = 50
private const val GET_RATE_LIMIT_PER_MIN = 120
private const val PUT_RATE_LIMIT_PER_MIN = 60

@Serializable
private data class UpdateChannelPublisherSettingsBody(
    val signMessages: Boolean = false,
    val includeCustomTitle: Boolean = true,
    val expectedVersion: Long? = null,
)

internal fun Route.configureChannelPublisherSettingsRoutes(
    userRepo: UserRepository,
    channelPublisherSettingsRepo: ChannelPublisherSettingsRepository,
    rateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
) {
    authenticate("auth-jwt") {
        get("/api/channels/{chatId}/publisher-settings") {
            val userId = call.requireUserId()
            if (!rateLimiter.acquire("channel-publisher-settings-get:$userId", maxPerMinute = GET_RATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@get
            }
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID")?.trim() ?: return@get
            if (chatId.isEmpty() || chatId.length > MAX_CHANNEL_ID_LENGTH) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@get
            }
            when (val result = channelPublisherSettingsRepo.get(chatId, userId)) {
                is ChannelPublisherSettingsGetResult.Ok -> call.respond(result.settings)
                ChannelPublisherSettingsGetResult.ChannelNotFound -> call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"),
                )
                ChannelPublisherSettingsGetResult.NotMember -> call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("非频道成员无权访问", code = "CHANNEL_NOT_MEMBER"),
                )
                ChannelPublisherSettingsGetResult.NotAChannel -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("仅频道支持发布者署名设置", code = "NOT_A_CHANNEL"),
                )
            }
        }

        put("/api/channels/{chatId}/publisher-settings") {
            if (call.rejectIfMaintenance()) return@put
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            if (!rateLimiter.acquire("channel-publisher-settings-put:$userId", maxPerMinute = PUT_RATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@put
            }
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID")?.trim() ?: return@put
            if (chatId.isEmpty() || chatId.length > MAX_CHANNEL_ID_LENGTH) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@put
            }
            val body = call.receiveJsonOr400<UpdateChannelPublisherSettingsBody>() ?: return@put
            if (body.expectedVersion != null && body.expectedVersion < 0L) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("expectedVersion 无效"))
                return@put
            }
            when (
                val result = channelPublisherSettingsRepo.update(
                    channelId = chatId,
                    userId = userId,
                    signMessages = body.signMessages,
                    includeCustomTitle = body.includeCustomTitle,
                    expectedVersion = body.expectedVersion,
                )
            ) {
                is ChannelPublisherSettingsUpdateResult.Ok -> call.respond(result.settings)
                is ChannelPublisherSettingsUpdateResult.Conflict -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse(
                        "署名设置已在其他设备更新，请刷新后重试",
                        code = "CHANNEL_PUBLISHER_SETTINGS_CONFLICT",
                    ),
                )
                ChannelPublisherSettingsUpdateResult.ChannelNotFound -> call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"),
                )
                ChannelPublisherSettingsUpdateResult.NotMember -> call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("非频道成员无权访问", code = "CHANNEL_NOT_MEMBER"),
                )
                ChannelPublisherSettingsUpdateResult.NotAChannel -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("仅频道支持发布者署名设置", code = "NOT_A_CHANNEL"),
                )
                ChannelPublisherSettingsUpdateResult.PublisherRoleRequired -> call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("仅频道主或管理员可修改署名设置", code = "CHANNEL_PUBLISHER_ROLE_REQUIRED"),
                )
            }
        }
    }
}
