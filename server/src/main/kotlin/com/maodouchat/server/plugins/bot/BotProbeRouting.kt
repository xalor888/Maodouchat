package com.maodouchat.server.plugins

import io.ktor.server.routing.Route

/** Registers compatibility probes from the unified declarative bot route table. */
internal fun Route.configureBotProbeRoutes(botRateLimiter: BoundedRateLimiter) {
    configureBotRouteTable(BOT_PROBE_ROUTES, botRateLimiter)
}
