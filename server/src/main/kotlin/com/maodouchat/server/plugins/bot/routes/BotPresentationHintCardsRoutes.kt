package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import io.ktor.server.routing.Route
import kotlinx.serialization.json.*

/** Bot 提示·卡片路由：收敛至 `BOT_CARDS_SEND_TABLE` 驱动（提及提醒/联系人卡片，零行为改动）。 */
internal fun Route.configureBotPresentationHintCardsRoutes(
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    configureBotCardsSendTableRoutes(
        specs = BOT_CARDS_SEND_TABLE.filter { it.kind in BOT_HINT_CARDS_SEND_KINDS },
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )
}
