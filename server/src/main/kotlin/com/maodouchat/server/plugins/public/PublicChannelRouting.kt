package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.service.ChannelSubscriptionService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Anonymous public channel metadata discovery endpoint. */
internal fun Route.configurePublicChannelRoutes(
    rateLimiter: BoundedRateLimiter,
    channelSubscriptionService: ChannelSubscriptionService = ChannelSubscriptionService(),
) {
    get("/api/public/channel/{username}") {
        if (!rateLimiter.acquire("channel:${call.remoteHost()}", maxPerMinute = 60)) {
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("请求过于频繁，请稍后再试"))
            return@get
        }
        val username = parseProfileUsername(call.parameters, "username")
        if (!channelSubscriptionService.isValidUsername(username)) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("用户名无效"))
            return@get
        }
        val channel = channelSubscriptionService.findPublicChannel(username)
        if (channel == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在"))
            return@get
        }
        call.respond(buildJsonObject {
            put("ok", true)
            put("channel", buildJsonObject {
                put("id", channel.id)
                put("username", channel.username)
                put("name", channel.name)
                put("description", channel.description)
                put("avatar", channel.avatar)
                put("subscriberCount", channel.subscriberCount)
                put("isEncrypted", channel.isEncrypted)
            })
        })
    }
}
