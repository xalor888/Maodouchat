package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.get
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val WEBAPP_SESSION_MAX_PER_MINUTE = 30
private const val WEBAPP_SESSION_MAX_BODY_BYTES = 16_384

/**
 * 用户侧 Bot WebApp 会话签发路由（在 `full` 与 `lite` 档位下均注册）：
 * - `POST /api/bots/{botId}/webapp-session`：为用户打开指定 bot 的 WebApp 签发短时效 `initData`。
 *
 * 签发协议见 [WebAppInitData]（**不兼容 Telegram 的 `initData` 算法**）。
 * 可选 body `{"chatId":"c_..."}`；传入 `chatId` 时校验调用者为该聊天成员。
 */
internal fun Route.configureBotWebAppSessionRoutes(
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    rateLimiter: BoundedRateLimiter,
) {
    authenticate("auth-jwt") {
        post("/api/bots/{botId}/webapp-session") {
            if (call.rejectIfMaintenance()) return@post
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val botId = call.requirePathParamOr400("botId", "缺少 Bot ID") ?: return@post
            if (!rateLimiter.acquire("webapp-session:$userId", maxPerMinute = WEBAPP_SESSION_MAX_PER_MINUTE)) {
                call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("操作过于频繁，请稍后再试"))
                return@post
            }

            val body = call.receiveBoundedTextOrEmpty(WEBAPP_SESSION_MAX_BODY_BYTES)
            val chatId = if (body.isBlank()) {
                null
            } else {
                val obj = call.requireJsonObjectOr400(body) ?: return@post
                when (val chatIdElem = obj["chatId"]) {
                    null, is JsonNull -> null
                    is JsonPrimitive -> {
                        if (!chatIdElem.isString) {
                            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid chatId"))
                        }
                        val trimmed = chatIdElem.content.trim()
                        if (trimmed.isEmpty()) {
                            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid chatId"))
                        }
                        trimmed
                    }
                    else -> return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid chatId"))
                }
            }

            if (chatId != null && !conversationParticipantRepo.isParticipant(chatId, userId)) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该聊天"))
                return@post
            }

            val bot = BotRepository.get(botId)
                ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("bot not found"))
            if (!bot.enabled) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot disabled"))
            }

            val issued = try {
                WebAppInitData.issue(
                    botId = bot.id,
                    userId = userId,
                    chatId = chatId,
                )
            } catch (_: IllegalStateException) {
                return@post call.respond(
                    HttpStatusCode.InternalServerError,
                    ErrorResponse("webapp initData secret unavailable"),
                )
            }

            call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("initData", issued.initData)
                    put("expiresAt", issued.payload.exp)
                    put("botId", issued.payload.botId)
                    put("userId", issued.payload.userId)
                    // Mini App 入口：客户端拿到 initData 后要打开的就是这个地址。
                    // 未设置时给 null（不是空串）——客户端据此决定是否显示"打开小程序"。
                    put("webAppUrl", bot.webAppUrl)
                },
            )
        }
    }
}
