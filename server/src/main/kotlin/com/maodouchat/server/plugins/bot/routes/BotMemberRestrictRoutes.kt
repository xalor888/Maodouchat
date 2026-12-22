package com.maodouchat.server.plugins
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.GroupInvitationService
import com.maodouchat.server.service.GroupMembershipService
import io.ktor.http.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 群成员限制（禁言 / 解封已收敛至 BOT_MEMBER_MODERATION_TABLE，本函数只做委托）。 */
internal fun Route.configureBotMemberRestrictRoutes(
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
}
