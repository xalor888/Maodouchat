package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AuthTokenRepository
import io.ktor.server.routing.Route

/** 批量处置门面：按域拆为封禁 / 停权 / 消息限制 / 动态限制 / 清除五簇。 */
internal fun Route.configureAdminBulkDispositionRoutes(
    authTokenRepo: AuthTokenRepository,
    userDispositionService: com.maodouchat.server.service.UserDispositionService,
    sessionService: com.maodouchat.server.service.SessionService,
) {
    configureAdminBulkBanRoutes(authTokenRepo, userDispositionService, sessionService)
    configureAdminBulkSuspendRoutes(authTokenRepo, userDispositionService, sessionService)
    configureAdminBulkMessageRestrictRoutes(userDispositionService)
    configureAdminBulkPostRestrictRoutes(userDispositionService)
    configureAdminBulkClearRestrictionsRoutes(userDispositionService)
}
