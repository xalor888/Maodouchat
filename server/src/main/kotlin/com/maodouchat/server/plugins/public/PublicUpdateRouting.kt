package com.maodouchat.server.plugins

import com.maodouchat.server.service.CacheService
import io.ktor.server.routing.Route

/** Public update and runtime status endpoints. */
internal fun Route.configurePublicUpdateRoutes(cacheService: CacheService) {
    configurePublicAppUpdateRoutes()
    configureInternalAppUpdateRoutes()
    configureServerStatusRoutes(cacheService)
}
