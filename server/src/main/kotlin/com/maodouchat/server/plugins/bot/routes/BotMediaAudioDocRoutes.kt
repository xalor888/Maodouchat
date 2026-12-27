package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import io.ktor.server.routing.Route
import kotlinx.serialization.json.Json

/** Bot 媒体·音频文档：sendVoice/sendAudio/sendDocument 已收敛至 BOT_MEDIA_SEND_TABLE，getFile 已收敛至 BOT_ENTITY_READ_TABLE。 */
internal fun Route.configureBotMediaAudioDocRoutes(
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {
    configureBotEntityReadTableRoutes(
        specs = BOT_ENTITY_READ_TABLE.filter { it.path == "/api/bot/getFile" },
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        serviceMessageRepo = serviceMessageRepo,
    )
}
