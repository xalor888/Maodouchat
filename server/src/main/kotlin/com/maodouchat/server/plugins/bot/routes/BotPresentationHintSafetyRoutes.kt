package com.maodouchat.server.plugins

import io.ktor.server.routing.Route

/** Bot 安全提示路由：仅保留已下线的 sendSecretHint 墓碑（其余已收敛至 BotPresentationHintTable）。 */
internal fun Route.configureBotPresentationHintSafetyRoutes() {
    configureBotPresentationHintSafetySecretRoutes()
}
