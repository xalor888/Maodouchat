package com.maodouchat.server.plugins

import com.maodouchat.server.repository.ConversationParticipantRepository
import io.ktor.server.routing.Route

/** Bot API 身份与信息探针（me / getMe / health / getWebhookInfo / webhookInfo / chats）。 */
internal fun Route.configureBotInfoRoutes(
    botSendRateLimiter: BoundedRateLimiter,
    conversationParticipantRepo: ConversationParticipantRepository,
) {
    configureBotReadProbeTableRoutes(
        specs = BOT_WEBHOOK_INFO_READ_PROBE_ROUTES,
        botRateLimiter = botSendRateLimiter,
    )
    configureBotSelfInfoTableRoutes(
        specs = BOT_SELF_INFO_TABLE,
        botSendRateLimiter = botSendRateLimiter,
    )
    configureBotReadQueryTableRoutes(
        specs = BOT_READ_QUERY_TABLE.filter { it.path == "/api/bot/chats" },
        botSendRateLimiter = botSendRateLimiter,
        conversationParticipantRepo = conversationParticipantRepo,
    )
}
