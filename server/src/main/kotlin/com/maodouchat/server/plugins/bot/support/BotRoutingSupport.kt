package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.authenticate
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.response.respond
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Resolves the single supported bot credential flow for every bot endpoint. */
internal suspend fun ApplicationCall.requireBot(): BotDto? {
    val token = request.headers["X-Bot-Token"].orEmpty()
        .ifBlank { request.header(HttpHeaders.Authorization).bearerTokenOrNull().orEmpty() }
    val bot = BotRepository.authenticate(token)
    if (bot == null) {
        respond(HttpStatusCode.Unauthorized, ErrorResponse("invalid bot token"))
    }
    return bot
}

internal suspend fun ApplicationCall.acquireBotRequestPermit(
    rateLimiter: BoundedRateLimiter,
    botId: String,
): Boolean {
    if (rateLimiter.acquire(botId, maxPerMinute = 60)) return true
    respond(HttpStatusCode.TooManyRequests, ErrorResponse("操作太频繁，请稍后再试"))
    return false
}

internal suspend fun ApplicationCall.requireRateLimitedBot(
    rateLimiter: BoundedRateLimiter,
): BotDto? {
    val bot = requireBot() ?: return null
    return if (acquireBotRequestPermit(rateLimiter, bot.id)) bot else null
}

internal suspend fun ApplicationCall.respondBotUnavailable() {
    respond(HttpStatusCode.Forbidden, ErrorResponse("bot unavailable or disabled", code = "BOT_UNAVAILABLE"))
}

/** Appends `<meta>...</meta>` carrying inline keyboard rows and/or forceReply flag when present. */
internal fun appendBotMessageMeta(
    content: String,
    keyboardRows: List<List<Map<String, String>>>?,
    forceReply: Boolean,
): String {
    if (keyboardRows.isNullOrEmpty() && !forceReply) return content
    val metaObj = buildJsonObject {
        if (!keyboardRows.isNullOrEmpty()) {
            put(
                "inlineKeyboard",
                JsonArray(
                    keyboardRows.map { row ->
                        JsonArray(
                            row.map { btn ->
                                buildJsonObject {
                                    put("text", JsonPrimitive(btn["text"].orEmpty()))
                                    put("callbackData", JsonPrimitive(btn["callbackData"].orEmpty()))
                                }
                            },
                        )
                    },
                ),
            )
        }
        if (forceReply) put("forceReply", JsonPrimitive(true))
    }
    return content + "<meta>" + metaObj.toString() + "</meta>"
}
