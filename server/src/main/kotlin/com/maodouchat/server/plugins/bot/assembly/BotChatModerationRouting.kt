package com.maodouchat.server.plugins

import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.ConversationCommandService
import io.ktor.server.routing.Route
import kotlinx.serialization.json.Json

/** Bot 会话生命周期与消息删除（已收敛至 `BOT_JSON_ACTION_TABLE` / `BOT_MESSAGE_MUTATION_TABLE`）。 */
internal fun Route.configureBotChatModerationRoutes(
    commandService: ConversationCommandService,
    serviceMessageRepo: ServiceMessageRepository,
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {
    configureBotJsonActionTableRoutes(
        specs = BOT_JSON_ACTION_TABLE.filter { it.path == "/api/bot/leaveChat" },
        botSendRateLimiter = botSendRateLimiter,
        commandService = commandService,
        json = json,
    )
    configureBotMessageMutationTableRoutes(
        specs = BOT_MESSAGE_MUTATION_TABLE.filter { it.command == "deleteMessage" },
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        userRepo = userRepo,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )
}
