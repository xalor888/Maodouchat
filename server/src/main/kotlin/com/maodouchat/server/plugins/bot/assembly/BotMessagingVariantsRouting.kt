package com.maodouchat.server.plugins

import com.maodouchat.server.db.*
import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.GroupMembershipService
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 消息变体门面：发送变体 / 成员移除表 / 邀请链接 / 命令（零行为改动）。 */
internal fun Route.configureBotMessagingVariantsRoutes(
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    groupMembershipService: GroupMembershipService,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {

    configureBotMemberRemoveTableRoutes(
        specs = BOT_MEMBER_REMOVE_TABLE,
        groupMembershipService = groupMembershipService,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
    )

    configureBotInviteLinkTableRoutes(
        specs = BOT_INVITE_LINK_TABLE.filter { it.command == "getChatInviteLink" },
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        conversationQueryRepo = conversationQueryRepo,
    )

    configureBotSendVariantTableRoutes(
        specs = BOT_SEND_VARIANT_TABLE,
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )

    configureBotReadQueryTableRoutes(
        specs = BOT_READ_QUERY_TABLE.filter { it.path == "/api/bot/getMyCommandsCount" },
        botSendRateLimiter = botSendRateLimiter,
    )
}
