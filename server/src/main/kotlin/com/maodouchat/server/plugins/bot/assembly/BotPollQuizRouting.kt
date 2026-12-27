package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import io.ktor.server.routing.Route
import kotlinx.serialization.json.Json

/** Bot 投票测验/骰子（自 BotCoreRouting.kt 拆分，B12；getWebhookInfo 已并入 BotReadProbeTable 并由 BotInfoRouting.kt 统一注册）。 */
internal fun Route.configureBotPollQuizRoutes(
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {

    configureBotPollContentTableRoutes(
        specs = BOT_POLL_CONTENT_TABLE.filter { it.command == "sendPollQuiz" },
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )

    configureBotDiceSendTableRoutes(
        specs = BOT_DICE_SEND_TABLE.filter { it.kind == BotDiceSendKind.DICE_CUSTOM },
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )
}
