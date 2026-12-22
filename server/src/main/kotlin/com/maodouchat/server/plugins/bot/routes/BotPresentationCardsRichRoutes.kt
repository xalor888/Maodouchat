package com.maodouchat.server.plugins

import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import io.ktor.http.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 富卡片门面：引用横幅 / 步骤对比收敛至 `BOT_CARDS_SEND_TABLE`，数据簇委托原装配（零行为改动）。 */
internal fun Route.configureBotPresentationCardsRichRoutes(
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {

    configureBotCardsSendTableRoutes(
        specs = BOT_CARDS_SEND_TABLE.filter { it.kind in BOT_CARDS_QUOTE_SEND_KINDS },
        userRepository = userRepository,
        participantRepository = participantRepository,
        serviceMessageRepository = serviceMessageRepository,
        botRateLimiter = botRateLimiter,
        json = json,
    )

    configureBotPresentationCardsDataRoutes(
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
