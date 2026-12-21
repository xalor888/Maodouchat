package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.authenticate
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond

/** 从 X-Bot-Token / Authorization Bearer 提取并校验 Bot，失败时已响应 401 并返回 null。 */
internal suspend fun authenticateBot(call: io.ktor.server.application.ApplicationCall): BotDto? {
    val headerToken = call.request.headers["X-Bot-Token"].orEmpty()
    val bearer = call.request.headers["Authorization"].bearerTokenOrNull().orEmpty()
    val token = headerToken.ifBlank { bearer }
    return BotRepository.authenticate(token)
        ?: run {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("invalid bot token"))
            null
        }
}

/**
 * 只读 surface（flags / healthz）的 per-bot 限流。
 *
 * 这些端点此前只校验 token、不限流：一个持合法 bot token 的客户端可以无限次
 * `getSecretSurfaceFlags` / `burnz` 之类把 `BotRepository.logCommand` 打成写风暴。
 * 读接口比写接口宽松（120/min），但必须有上限。
 */
internal val secretSurfaceReadRateLimiter = BoundedRateLimiter()

internal suspend fun ApplicationCall.acquireSecretSurfaceReadPermit(botId: String): Boolean {
    if (secretSurfaceReadRateLimiter.acquire("surface:$botId", maxPerMinute = 120)) return true
    respond(HttpStatusCode.TooManyRequests, ErrorResponse("操作太频繁，请稍后再试"))
    return false
}
