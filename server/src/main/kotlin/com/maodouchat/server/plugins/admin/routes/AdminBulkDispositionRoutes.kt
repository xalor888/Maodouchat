package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AuthTokenRepository
import io.ktor.server.routing.Route

/** 批量处置门面：定时/按天（AdminBulkTimedRoutes）与清除（AdminBulkClearRoutes）两张表驱动注册。 */
internal fun Route.configureAdminBulkDispositionRoutes(
    authTokenRepo: AuthTokenRepository,
    userDispositionService: com.maodouchat.server.service.UserDispositionService,
    sessionService: com.maodouchat.server.service.SessionService,
) {
    configureAdminBulkTimedRoutes(userDispositionService, sessionService)
    configureAdminBulkClearRoutes(userDispositionService)
}
