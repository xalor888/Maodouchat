package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import io.ktor.server.routing.Route
import kotlinx.serialization.json.Json

/** Bot 代码/回应/引用消息（自 BotCoreRouting.kt 拆分，B12）。 */
internal fun Route.configureBotReactionRoutes(
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {
    configureBotReadQueryTableRoutes(
        specs = BOT_READ_QUERY_TABLE.filter { it.path == "/api/bot/getCommandStats" },
        botSendRateLimiter = botSendRateLimiter,
    )

    configureBotMiscSendTableRoutes(
        specs = BOT_MISC_SEND_TABLE.filter { it.kind in BOT_MISC_FORMAT_SEND_KINDS },
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )

    configureBotMessageMutationTableRoutes(
        specs = BOT_MESSAGE_MUTATION_TABLE.filter { it.command == "setMessageReaction" },
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        userRepo = userRepo,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )
}
