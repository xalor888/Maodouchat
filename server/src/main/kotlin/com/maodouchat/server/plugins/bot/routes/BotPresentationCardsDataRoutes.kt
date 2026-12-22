package com.maodouchat.server.plugins

import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import io.ktor.server.routing.Route
import kotlinx.serialization.json.Json

/** Bot 富卡片·数据：收敛至 `BOT_CARDS_SEND_TABLE` 驱动（JSON 卡片/时间线/指标，零行为改动）。 */
internal fun Route.configureBotPresentationCardsDataRoutes(
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    configureBotCardsSendTableRoutes(
        specs = BOT_CARDS_SEND_TABLE.filter { it.kind in BOT_CARDS_DATA_SEND_KINDS },
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )
}
