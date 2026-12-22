package com.maodouchat.server.plugins
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.service.GroupInvitationService
import io.ktor.server.routing.Route
import kotlinx.serialization.json.Json

/** Bot 群邀请链接（导出 / 撤销已收敛至 BOT_INVITE_LINK_TABLE，本函数只做委托）。 */
internal fun Route.configureBotChatInviteLinkRoutes(
    groupInvitationService: GroupInvitationService,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
) {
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
}
