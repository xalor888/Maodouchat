package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.service.DeveloperAnalyticsService
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/** 开发者面板：Bot 概览看板（从 DeveloperBotInsightsRoutes 按域拆出）。 */
internal fun Route.configureDeveloperDashboardRoutes(
    developerAnalyticsService: DeveloperAnalyticsService,
    authTokenRepo: AuthTokenRepository,
) {

get("/dashboard") {
    val bot = authenticateDeveloperBot(call, authTokenRepo) ?: return@get
    val dashboard = developerAnalyticsService.dashboard(bot.id)
    call.respond(dashboard)
}
}
