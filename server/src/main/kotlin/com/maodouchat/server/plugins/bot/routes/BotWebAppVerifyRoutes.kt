package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.logCommand
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val WEBAPP_VERIFY_MAX_BODY_BYTES = 16_384

/**
 * Bot 侧 WebApp `initData` 校验路由（`POST /api/bot/verifyWebAppInitData`，仅 full 档位注册）。
 *
 * Bot 后端携带自己的 bot token（经 [requireRateLimitedBot] 校验身份）提交 `{"initData":"..."}`；
 * 服务端使用 [WebAppInitData.verify] 进行规范 base64url、HMAC 常量时间验签、过期校验及
 * `payload.botId == bot.id` 归属校验。该协议**不兼容 Telegram 的 `initData` 算法**。
 */
internal fun Route.configureBotWebAppVerifyRoutes(
    botSendRateLimiter: BoundedRateLimiter,
) {
    post("/api/bot/verifyWebAppInitData") {
        val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
        val body = call.receiveBoundedTextOrEmpty(WEBAPP_VERIFY_MAX_BODY_BYTES)
        val obj = call.requireJsonObjectOr400(body) ?: return@post

        val initDataElem = obj["initData"]
        val initData = (initDataElem as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        if (initData.isEmpty()) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid initData"))
        }

        when (val result = WebAppInitData.verify(initData = initData, expectedBotId = bot.id)) {
            is WebAppInitData.VerifyResult.Valid -> {
                val payload = result.payload
                BotRepository.logCommand(bot.id, null, null, "verifyWebAppInitData")
                call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("userId", payload.userId)
                        if (payload.chatId != null) {
                            put("chatId", payload.chatId)
                        } else {
                            put("chatId", JsonNull)
                        }
                        put("botId", payload.botId)
                        put("issuedAt", payload.iat)
                        put("expiresAt", payload.exp)
                    },
                )
            }
            WebAppInitData.VerifyResult.Invalid ->
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid initData"))
            WebAppInitData.VerifyResult.Expired ->
                call.respond(HttpStatusCode.Gone, ErrorResponse("initData expired"))
            WebAppInitData.VerifyResult.BotMismatch ->
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
        }
    }
}
