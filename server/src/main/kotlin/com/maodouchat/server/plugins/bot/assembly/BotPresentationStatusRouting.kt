package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*
/** Bot 状态/进度/提醒展示（自 BotPresentationRouting.kt 拆分，B12）。 */
internal fun Route.configureBotPresentationStatusRoutes(
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    configureBotReadProbeTableRoutes(
        specs = BOT_STATUS_META_READ_PROBE_ROUTES,
        botRateLimiter = botRateLimiter,
    )
    configureBotWidgetsStatusSendTableRoutes(
        specs = BOT_WIDGETS_STATUS_SEND_TABLE.filter { it.kind in BOT_STATUS_PUSH_SEND_KINDS },
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )
}
