package com.maodouchat.server.plugins

import com.maodouchat.server.db.*
import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.GroupMembershipService
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 地理路由门面：按域拆为位置 / 查询 / 杂项 3 簇（零行为改动）。 */
internal fun Route.configureBotGeoRoutes(
    userRepo: UserRepository,
    pinnedMessageRepo: PinnedMessageRepository,
    serviceMessageRepo: ServiceMessageRepository,
    groupMembershipService: GroupMembershipService,
    groupModerationRepo: GroupModerationRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {

    configureBotMiscSendTableRoutes(
        specs = BOT_MISC_SEND_TABLE.filter { it.kind in BOT_MISC_GEO_SEND_KINDS },
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )

    configureBotChatQueryTableRoutes(
        specs = BOT_CHAT_QUERY_TABLE.filter { it.command == "listChatPolls" || it.command == "getChatHistory" },
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        serviceMessageRepo = serviceMessageRepo,
    )

    configureBotJsonActionTableRoutes(
        specs = BOT_JSON_ACTION_TABLE.filter { it.path == "/api/bot/setMyName" },
        botSendRateLimiter = botSendRateLimiter,
    )

    configureBotMiscSendTableRoutes(
        specs = BOT_MISC_SEND_TABLE.filter { it.kind in BOT_MISC_CONTACT_SEND_KINDS },
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )
}
