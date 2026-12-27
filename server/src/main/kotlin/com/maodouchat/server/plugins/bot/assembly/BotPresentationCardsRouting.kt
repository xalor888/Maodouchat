package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*
/** Bot 卡片展示（自 BotPresentationRouting.kt 拆分，B12；提示与探针已另立文件）。 */
internal fun Route.configureBotPresentationCardsRoutes(
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    configureBotJsonActionTableRoutes(
        specs = BOT_JSON_ACTION_TABLE.filter { it.path == "/api/bot/echo" },
        botSendRateLimiter = botRateLimiter,
    )
    configureBotSimpleSendTableRoutes(
        specs = BOT_SIMPLE_SEND_TABLE,
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )
    configureBotCardsSendTableRoutes(
        specs = BOT_CARDS_SEND_TABLE.filter { it.kind in BOT_CARDS_QUOTE_SEND_KINDS },
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )
    configureBotCardsSendTableRoutes(
        specs = BOT_CARDS_SEND_TABLE.filter { it.kind in BOT_CARDS_DATA_SEND_KINDS },
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )
    configureBotCardsSendTableRoutes(
        specs = BOT_CARDS_SEND_TABLE.filter { it.kind in BOT_CARDS_FLOW_SEND_KINDS },
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )
}
