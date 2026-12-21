package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.JoinGroupInviteRequest
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.ChannelSubscriptionService
import com.maodouchat.server.service.ConversationQueryService
import com.maodouchat.server.service.GroupInvitationService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isChannelsEnabled
import com.maodouchat.server.service.isGroupInvitesEnabled
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.Route
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json

private val INVITE_TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{32,80}$")

/** 会话邀请加入：消费邀请 token；频道 @username 自助订阅。 */
internal fun Route.configureConversationJoinRoutes(
    userRepo: UserRepository,
    queryService: ConversationQueryService,
    invitationService: GroupInvitationService,
    json: Json,
    channelSubscriptionService: ChannelSubscriptionService = ChannelSubscriptionService(),
) {
    authenticate("auth-jwt") {
        post("/api/chats/join-by-invite") {
            if (!RuntimeConfigService.isGroupInvitesEnabled()) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("群邀请功能已关闭，请联系管理员", code = "GROUP_INVITES_DISABLED"),
                )
                return@post
            }
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val request = call.receiveJsonOr400<JoinGroupInviteRequest>(message = "邀请参数无效") ?: return@post
            val token = request.token.trim()
            if (!INVITE_TOKEN_REGEX.matches(token)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("邀请二维码无效"))
                return@post
            }
            val consumed = invitationService.consumeToken(token, userId, maxGroupMembers()) ?: run {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("群邀请不存在或已失效"))
                return@post
            }
            when {
                consumed.channelRejected -> {
                    call.respond(HttpStatusCode.Forbidden, ErrorResponse("频道不支持邀请加入"))
                    return@post
                }
                consumed.blocked -> {
                    call.respond(
                        HttpStatusCode.Forbidden,
                        ErrorResponse("无法加入含已屏蔽用户的群聊", code = "GROUP_INVITE_BLOCKED"),
                    )
                    return@post
                }
                consumed.limitExceeded -> {
                    call.respond(
                        HttpStatusCode.Conflict,
                        ErrorResponse("群成员已达上限", code = "GROUP_MEMBER_LIMIT_EXCEEDED"),
                    )
                    return@post
                }
            }
            if (consumed.newlyJoined) {
                notifyGroupRevisionChangedWithData(
                    json = json,
                    chatId = consumed.chatId,
                    reason = "MEMBER_ADDED",
                    actorId = userId,
                    targetUserId = userId,
                    memberRevision = consumed.memberRevisionAfter ?: 0L,
                    recipientIds = consumed.recipientsAfter,
                )
            }
            val chat = queryService.getForParticipant(consumed.chatId, userId) ?: run {
                call.respond(HttpStatusCode.InternalServerError, ErrorResponse("群聊状态异常，请刷新"))
                return@post
            }
            call.respond(chat)
        }

        post("/api/channels/{username}/join") {
            if (!RuntimeConfigService.isChannelsEnabled()) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("频道功能已关闭，请联系管理员", code = "CHANNELS_DISABLED"),
                )
                return@post
            }
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val username = parseProfileUsername(call.parameters, "username")
            if (!channelSubscriptionService.isValidUsername(username)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("用户名无效"))
                return@post
            }
            val joined = channelSubscriptionService.joinChannel(username, userId, MAX_CHANNEL_SUBSCRIBERS) ?: run {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在"))
                return@post
            }
            when {
                joined.blocked -> {
                    call.respond(
                        HttpStatusCode.Forbidden,
                        ErrorResponse("无法加入含已屏蔽用户的频道", code = "CHANNEL_JOIN_BLOCKED"),
                    )
                    return@post
                }
                joined.limitExceeded -> {
                    call.respond(
                        HttpStatusCode.Conflict,
                        ErrorResponse("频道订阅人数已达上限", code = "CHANNEL_MEMBER_LIMIT_EXCEEDED"),
                    )
                    return@post
                }
            }
            if (joined.newlyJoined) {
                notifyGroupRevisionChangedWithData(
                    json = json,
                    chatId = joined.chatId,
                    reason = "MEMBER_ADDED",
                    actorId = userId,
                    targetUserId = userId,
                    memberRevision = joined.memberRevisionAfter ?: 0L,
                    recipientIds = joined.recipientsAfter,
                )
            }
            val chat = queryService.getForParticipant(joined.chatId, userId) ?: run {
                call.respond(HttpStatusCode.InternalServerError, ErrorResponse("频道状态异常，请刷新"))
                return@post
            }
            call.respond(chat)
        }
    }
}
