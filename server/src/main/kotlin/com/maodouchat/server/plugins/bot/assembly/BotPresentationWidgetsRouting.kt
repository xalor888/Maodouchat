package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 展示组件（自 BotPresentationRouting.kt 拆分，B12）。 */
internal fun Route.configureBotPresentationWidgetsRoutes(
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    configureBotReadProbeTableRoutes(
        specs = BOT_WIDGET_PING_READ_PROBE_ROUTES,
        botRateLimiter = botRateLimiter,
    )
    configureBotReadQueryTableRoutes(
        specs = BOT_READ_QUERY_TABLE.filter { it.path == "/api/bot/getMyStats" },
        botSendRateLimiter = botRateLimiter,
        conversationParticipantRepo = participantRepository,
    )
    configureBotWidgetsStatusSendTableRoutes(
        specs = BOT_WIDGETS_STATUS_SEND_TABLE.filter { it.kind in BOT_WIDGETS_SEND_KINDS },
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )
}
