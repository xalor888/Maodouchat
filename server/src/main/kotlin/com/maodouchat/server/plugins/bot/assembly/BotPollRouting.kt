package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import io.ktor.server.routing.Route
import kotlinx.serialization.json.Json

/** Bot 群投票与骰子（自 BotCoreRouting.kt 拆分，B12）。 */
internal fun Route.configureBotPollRoutes(
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {
    configureBotPollSendRoutes(
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )

    configureBotDiceSendTableRoutes(
        specs = BOT_DICE_SEND_TABLE.filter { it.kind == BotDiceSendKind.DICE },
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )

    configureBotPollVoteRoutes(
        botSendRateLimiter = botSendRateLimiter,
        conversationParticipantRepo = conversationParticipantRepo,
    )

    configureBotPollCloseTableRoutes(
        specs = BOT_POLL_CLOSE_TABLE,
        botSendRateLimiter = botSendRateLimiter,
    )
}
