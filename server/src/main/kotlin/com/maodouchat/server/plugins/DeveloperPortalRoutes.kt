package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.service.DeveloperAnalyticsService
import io.ktor.server.routing.Route

internal fun Route.configureDeveloperPortalRoutes(
    developerAnalyticsService: DeveloperAnalyticsService,
    authTokenRepo: AuthTokenRepository,
) {
    configureDeveloperPortalCapabilitiesRoutes(authTokenRepo)
    configureDeveloperPortalHealthRoutes(
        developerAnalyticsService = developerAnalyticsService,
        authTokenRepo = authTokenRepo,
    )
}
