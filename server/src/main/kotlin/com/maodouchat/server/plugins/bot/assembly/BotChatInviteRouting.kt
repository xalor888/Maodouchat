package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import com.maodouchat.server.service.GroupInvitationService
import io.ktor.server.routing.Route
import kotlinx.serialization.json.Json

/** Bot 邀请链接/群头像（自 BotCoreRouting.kt 拆分，B12；unpinAllChatMessages 已收敛至 BOT_PIN_TABLE，群头像已收敛至 BOT_CHAT_AVATAR_TABLE）。 */
internal fun Route.configureBotChatInviteRoutes(
    userRepo: UserRepository,
    pinnedMessageRepo: PinnedMessageRepository,
    serviceMessageRepo: ServiceMessageRepository,
    groupProfileRepo: GroupProfileRepository,
    groupInvitationService: GroupInvitationService,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {
    configureBotPollRoutes(
        userRepo = userRepo,
        serviceMessageRepo = serviceMessageRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        messagingV2Repository = messagingV2Repository,
    )

    configureBotInviteLinkTableRoutes(
        specs = BOT_INVITE_LINK_TABLE.filter {
            it.command == "exportChatInviteLink" || it.command == "revokeChatInviteLink"
        },
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        groupInvitationService = groupInvitationService,
        conversationQueryRepo = conversationQueryRepo,
        json = json,
    )

    configureBotChatAvatarTableRoutes(
        specs = BOT_CHAT_AVATAR_TABLE,
        groupProfileRepo = groupProfileRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        conversationQueryRepo = conversationQueryRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
    )
}
