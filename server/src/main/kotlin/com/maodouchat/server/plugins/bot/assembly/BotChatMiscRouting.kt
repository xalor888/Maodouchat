package com.maodouchat.server.plugins

import com.maodouchat.server.db.*
import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 会话 ID/命令/星标/清单（自 BotCoreRouting.kt 拆分，B12）。 */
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
    configureBotChatMiscWriteRoutes(serviceMessageRepo, starMessageRepo, conversationParticipantRepo, botSendRateLimiter)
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
