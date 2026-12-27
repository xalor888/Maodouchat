package com.maodouchat.server.plugins

import com.maodouchat.server.db.*
import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 会话 ID/星标/清单（已收敛至 `BOT_READ_QUERY_TABLE` / `BOT_MESSAGE_MUTATION_TABLE` / `BOT_MISC_SEND_TABLE`）。 */
internal fun Route.configureBotChatMiscRoutes(
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    starMessageRepo: StarMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {
    configureBotReadQueryTableRoutes(
        specs = BOT_READ_QUERY_TABLE.filter { it.path == "/api/bot/getChatIds" },
        botSendRateLimiter = botSendRateLimiter,
        conversationParticipantRepo = conversationParticipantRepo,
    )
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
