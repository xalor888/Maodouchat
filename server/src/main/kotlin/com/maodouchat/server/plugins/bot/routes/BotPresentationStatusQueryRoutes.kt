package com.maodouchat.server.plugins

import io.ktor.server.routing.Route

/** Bot 状态查询路由：服务器元信息读探针（getPublicStatus / getFeatureMatrix 已收敛至 BOT_RUNTIME_FLAG_PROJECTION_ROUTES）。 */
internal fun Route.configureBotPresentationStatusQueryRoutes(
    botRateLimiter: BoundedRateLimiter,
) {
    configureBotReadProbeTableRoutes(
        specs = BOT_STATUS_META_READ_PROBE_ROUTES,
        botRateLimiter = botRateLimiter,
    )
}
