package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.service.DeveloperAnalyticsService
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/** 开发者面板：综合健康检查。 */
internal fun Route.configureDeveloperPortalHealthRoutes(
    developerAnalyticsService: DeveloperAnalyticsService,
    authTokenRepo: AuthTokenRepository,
) {
// ─── Comprehensive health check ───────
get("/health") {
    val bot = authenticateDeveloperBot(call, authTokenRepo) ?: return@get
    val health = developerAnalyticsService.health(bot.id)
    call.respond(health)
}
}
