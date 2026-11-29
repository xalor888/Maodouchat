package com.maodouchat.server.plugins

import com.maodouchat.server.service.DeveloperAnalyticsService
import io.ktor.server.routing.Route

internal fun Route.configureDeveloperPortalRoutes(
    developerAnalyticsService: DeveloperAnalyticsService,
) {
    configureDeveloperPortalCapabilitiesRoutes()
    configureDeveloperPortalHealthRoutes(
        developerAnalyticsService = developerAnalyticsService,
    )
}
