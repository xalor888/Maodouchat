package com.maodouchat.server.plugins

import com.maodouchat.server.db.*
import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.isGroupInvitesEnabled
import io.ktor.http.*
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 消息变体·成员：仅保留邀请链接（kickChatMember 已收敛至 BOT_MEMBER_REMOVE_TABLE）。 */
internal fun Route.configureBotMessagingMemberRoutes(
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
) {
        get("/api/bot/getChatInviteLink") {
            // Alias of getInviteLink
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@get
            if (!com.maodouchat.server.service.RuntimeConfigService.isGroupInvitesEnabled()) {
                return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("group_invites_disabled"))
            }
            val chatId = call.requireNonBlankParamOr400("chatId", "chatId required") ?: return@get
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            // 同 getInviteLink，邀请 token 仅管理者可读
            if (!conversationParticipantRepo.isOwnerOrAdmin(chatId, bot.id)) {
                return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot is not a manager of this chat"))
            }
            val chat = conversationQueryRepo.getById(chatId)
                ?: return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("chat not found"))
            val tokenState = conversationQueryRepo.getGroupInviteTokenState(chatId)
            val invite = tokenState?.token.orEmpty()
            val expiresAt = tokenState?.expiresAt ?: 0L
            val maxUses = tokenState?.maxUses ?: 0
            val used = tokenState?.usedCount ?: 0
            com.maodouchat.server.repository.BotRepository.logCommand(bot.id, chatId, null, "getChatInviteLink")
            call.respond(
            buildJsonObject {
    put("chatId", chatId)
    put("title", (chat.groupName ?: ""))
    put("inviteToken", invite)
    put("inviteLink", if (invite.isNotBlank()) "maodouchat:chat-invite:v1:$invite" else "")
    put("expiresAt", expiresAt)
    put("maxUses", maxUses)
    put("usedCount", used)
    put("hasInvite", invite.isNotBlank())
            }
        )
        }
}
