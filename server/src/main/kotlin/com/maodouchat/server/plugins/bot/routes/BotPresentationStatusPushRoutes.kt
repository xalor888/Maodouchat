package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import io.ktor.server.routing.Route
import kotlinx.serialization.json.*

/** Bot 状态推送路由：收敛至 `BOT_WIDGETS_STATUS_SEND_TABLE` 驱动（零行为改动）。 */
internal fun Route.configureBotPresentationStatusPushRoutes(
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    configureBotWidgetsStatusSendTableRoutes(
        specs = BOT_WIDGETS_STATUS_SEND_TABLE.filter { it.kind in BOT_STATUS_PUSH_SEND_KINDS },
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )
}
