package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ChannelStatisticsGetResult
import com.maodouchat.server.repository.ChannelStatisticsRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

private const val MAX_CHANNEL_STATISTICS_CHAT_ID_LENGTH = 50
private const val CHANNEL_STATISTICS_GET_LIMIT_PER_MIN = 120

/** Server-side channel statistics over transport metadata, views and comments only. */
internal fun Route.configureChannelStatisticsRoutes(
    channelStatisticsRepo: ChannelStatisticsRepository,
    rateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
) {
    authenticate("auth-jwt") {
        get("/api/channels/{chatId}/statistics") {
            val userId = call.requireUserId()
            if (
                !rateLimiter.acquire(
                    "channel-statistics:$userId",
                    maxPerMinute = CHANNEL_STATISTICS_GET_LIMIT_PER_MIN,
                )
            ) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@get
            }
            val chatId = call.requirePathParamOr400("chatId", "缺少频道 ID")?.trim() ?: return@get
            if (chatId.isEmpty() || chatId.length > MAX_CHANNEL_STATISTICS_CHAT_ID_LENGTH) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@get
            }
            when (val result = channelStatisticsRepo.get(chatId, userId)) {
                is ChannelStatisticsGetResult.Ok -> call.respond(result.statistics)
                ChannelStatisticsGetResult.ChannelNotFound -> call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"),
                )
                ChannelStatisticsGetResult.NotMember -> call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("非频道成员无权访问", code = "CHANNEL_NOT_MEMBER"),
                )
                ChannelStatisticsGetResult.NotAChannel -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("仅频道支持统计", code = "NOT_A_CHANNEL"),
                )
            }
        }
    }
}
