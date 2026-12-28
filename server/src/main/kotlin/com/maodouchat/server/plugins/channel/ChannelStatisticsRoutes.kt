package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ChannelStatisticsRepository
import com.maodouchat.server.repository.ChannelStatisticsResult
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import java.time.ZoneId

private const val MAX_CHANNEL_ID_LENGTH = 50
private const val MAX_TIMEZONE_LENGTH = 64
private const val STATS_RATE_LIMIT_PER_MIN = 120

internal fun Route.configureChannelStatisticsRoutes(
    channelStatisticsRepo: ChannelStatisticsRepository,
    rateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
) {
    authenticate("auth-jwt") {
        get("/api/channels/{chatId}/stats") {
            val userId = call.requireUserId()
            if (!rateLimiter.acquire("channel-stats:$userId", maxPerMinute = STATS_RATE_LIMIT_PER_MIN)) {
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
            val zoneId = parseStatsTimezone(call.request.queryParameters["timezone"])
            if (zoneId == null) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("timezone 参数无效", code = "INVALID_TIMEZONE"),
                )
                return@get
            }
            when (val result = channelStatisticsRepo.getStats(channelId = chatId, userId = userId, zoneId = zoneId)) {
                is ChannelStatisticsResult.Ok -> call.respond(result.stats)
                ChannelStatisticsResult.ChannelNotFound -> call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"),
                )
                ChannelStatisticsResult.NotMember -> call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("非频道成员无权访问", code = "CHANNEL_NOT_MEMBER"),
                )
                ChannelStatisticsResult.NotAChannel -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("仅频道支持频道统计", code = "NOT_A_CHANNEL"),
                )
            }
        }
    }
}

private fun parseStatsTimezone(raw: String?): ZoneId? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return ZoneId.of("UTC")
    if (trimmed.length > MAX_TIMEZONE_LENGTH) return null
    return runCatching { ZoneId.of(trimmed) }.getOrNull()
}
