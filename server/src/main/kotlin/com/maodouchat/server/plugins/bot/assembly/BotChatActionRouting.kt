package com.maodouchat.server.plugins

import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import io.ktor.http.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 聊天动作与置顶（sendChatAction / pinChatMessage / getChatPins）。 */
internal fun Route.configureBotChatActionRoutes(
    userRepo: UserRepository,
    pinnedMessageRepo: PinnedMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    configureBotActionTableRoutes(
        specs = BOT_ACTION_TABLE.filter { it.command == "sendChatAction" },
        botSendRateLimiter = botSendRateLimiter,
        conversationParticipantRepo = conversationParticipantRepo,
        userRepo = userRepo,
        json = json,
    )
    configureBotPinTableRoutes(
        specs = BOT_PIN_TABLE,
        userRepo = userRepo,
        pinnedMessageRepo = pinnedMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        conversationQueryRepo = conversationQueryRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
    )
    configureBotChatQueryTableRoutes(
        specs = BOT_CHAT_QUERY_TABLE.filter { it.command == "getChatPins" },
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        pinnedMessageRepo = pinnedMessageRepo,
    )
}
