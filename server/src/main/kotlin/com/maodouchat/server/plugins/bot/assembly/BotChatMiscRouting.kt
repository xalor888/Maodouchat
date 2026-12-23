package com.maodouchat.server.plugins

import com.maodouchat.server.db.*
import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 会话 ID/星标/清单（自 BotCoreRouting.kt 拆分，B12；clearCommands 已收敛至 `BOT_COMMANDS_WRITE_TABLE`，starMessage 已收敛至 `BOT_MESSAGE_MUTATION_TABLE`）。 */
internal fun Route.configureBotChatMiscRoutes(
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    starMessageRepo: StarMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {
    configureBotChatMiscQueryRoutes(conversationParticipantRepo, botSendRateLimiter)
    configureBotMessageMutationTableRoutes(
        specs = BOT_MESSAGE_MUTATION_TABLE.filter { it.command == "starMessage" },
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        starMessageRepo = starMessageRepo,
    )
    configureBotMiscSendTableRoutes(
        specs = BOT_MISC_SEND_TABLE.filter { it.kind in BOT_MISC_CHECKLIST_SEND_KINDS },
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )
}
