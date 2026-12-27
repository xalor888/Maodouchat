package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import com.maodouchat.server.service.GroupMembershipService
import com.maodouchat.server.service.GroupInvitationService
import io.ktor.server.routing.Route
import kotlinx.serialization.json.*

/** Bot 成员解封与角色调整（限制/晋升拆为独立簇，本函数只做委托）。 */
internal fun Route.configureBotMemberPromotionRoutes(
    groupMembershipService: GroupMembershipService,
    groupModerationRepo: GroupModerationRepository,
    groupInvitationService: GroupInvitationService,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    configureBotMemberModerationTableRoutes(
        specs = BOT_MEMBER_MODERATION_TABLE.filter {
            it.command == "restrictChatMember" || it.command == "unbanChatMember"
        },
        conversationParticipantRepo = conversationParticipantRepo,
        conversationQueryRepo = conversationQueryRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
        groupMembershipService = groupMembershipService,
        groupModerationRepo = groupModerationRepo,
        groupInvitationService = groupInvitationService,
    )
    configureBotMemberRoleTableRoutes(
        specs = BOT_MEMBER_ROLE_TABLE,
        groupMembershipService = groupMembershipService,
        conversationParticipantRepo = conversationParticipantRepo,
        botSendRateLimiter = botSendRateLimiter,
        json = json,
    )
}
