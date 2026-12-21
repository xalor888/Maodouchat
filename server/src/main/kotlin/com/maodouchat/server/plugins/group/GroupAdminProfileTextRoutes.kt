package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.RenameGroupRequest
import com.maodouchat.server.model.UpdateGroupAnnouncementRequest
import com.maodouchat.server.repository.ChannelUsernameUpdateResult
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.GroupProfileRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.getById
import com.maodouchat.server.service.ChannelSubscriptionService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isChannelsEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.put
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.maodouchat.server.repository.updateAnnouncement
import com.maodouchat.server.repository.updateName

@Serializable
private data class UpdateChannelUsernameRequest(val username: String? = null)

/** 群资料：改名/公告/频道公开用户名。 */
internal fun Route.configureGroupAdminProfileTextRoutes(
    userRepo: UserRepository,
    profileRepository: GroupProfileRepository,
    queryRepository: ConversationQueryRepository,
    participantRepository: ConversationParticipantRepository,
    json: Json,
    channelSubscriptionService: ChannelSubscriptionService = ChannelSubscriptionService(),
) {
    authenticate("auth-jwt") {

        put("/api/chats/{chatId}/name") {
            val userId = call.requireUserId()
            val chatId = parseRawOrEmpty(call.parameters, "chatId")
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            val name = call.receiveBoundedText()
                ?.let { parseJson<RenameGroupRequest>(it) }
                ?.groupName
                .orEmpty()
                .trim()
            if (name.isEmpty() || name.length > 50) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("群名长度需 1-50 字符", code = "GROUP_NAME_INVALID"),
                )
                return@put
            }
            val result = profileRepository.updateName(chatId, userId, name)
            if (call.respondGroupMemberMutationFailure(result)) return@put
            notifyGroupRevisionChanged(queryRepository, participantRepository, json, chatId, "GROUP_RENAMED", userId)
            call.respondUpdatedGroup(queryRepository, chatId)
        }


        put("/api/chats/{chatId}/announcement") {
            val userId = call.requireUserId()
            val chatId = parseRawOrEmpty(call.parameters, "chatId")
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            val request = call.receiveJson<UpdateGroupAnnouncementRequest>()
                ?: run {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                    return@put
                }
            val announcement = request.announcement.trim().takeIf(String::isNotEmpty)
            if ((announcement?.length ?: 0) > 1200) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("群公告不能超过 1200 字符", code = "GROUP_ANNOUNCEMENT_TOO_LONG"),
                )
                return@put
            }
            val result = profileRepository.updateAnnouncement(chatId, userId, announcement)
            if (call.respondGroupMemberMutationFailure(result)) return@put
            notifyGroupRevisionChanged(queryRepository, participantRepository, json, chatId, "ANNOUNCEMENT_UPDATED", userId)
            call.respondUpdatedGroup(queryRepository, chatId)
        }

        put("/api/chats/{chatId}/username") {
            if (!RuntimeConfigService.isChannelsEnabled()) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("频道功能已关闭，请联系管理员", code = "CHANNELS_DISABLED"),
                )
                return@put
            }
            val userId = call.requireUserId()
            val chatId = parseRawOrEmpty(call.parameters, "chatId")
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            val request = call.receiveJson<UpdateChannelUsernameRequest>()
                ?: run {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                    return@put
                }
            val normalized = request.username
                ?.trim()
                ?.lowercase()
                ?.removePrefix("@")
                ?.takeIf(String::isNotEmpty)
            if (normalized != null && !channelSubscriptionService.isValidUsername(normalized)) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("频道用户名格式无效（3-50 位字母/数字/_/-）", code = "CHANNEL_USERNAME_INVALID"),
                )
                return@put
            }
            when (val result = channelSubscriptionService.updateChannelUsername(chatId, userId, normalized)) {
                is ChannelUsernameUpdateResult.Updated -> {
                    if (result.changed) {
                        notifyGroupRevisionChanged(queryRepository, participantRepository, json, chatId, "CHANNEL_USERNAME_UPDATED", userId)
                    }
                    call.respond(
                        buildJsonObject {
                            put("ok", true)
                            put("username", result.username)
                        }
                    )
                }
                ChannelUsernameUpdateResult.ChatNotFound,
                ChannelUsernameUpdateResult.NotChannel ->
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在", code = "CHANNEL_NOT_FOUND"))
                ChannelUsernameUpdateResult.ActorNotParticipant ->
                    call.respond(HttpStatusCode.Forbidden, ErrorResponse("操作者不是频道成员", code = "GROUP_ACTOR_NOT_MEMBER"))
                ChannelUsernameUpdateResult.Forbidden ->
                    call.respond(HttpStatusCode.Forbidden, ErrorResponse("当前角色无权执行该操作", code = "GROUP_PERMISSION_DENIED"))
                ChannelUsernameUpdateResult.Taken ->
                    call.respond(HttpStatusCode.Conflict, ErrorResponse("频道用户名已被占用", code = "CHANNEL_USERNAME_TAKEN"))
            }
        }
    }
}


private suspend fun io.ktor.server.application.ApplicationCall.respondUpdatedGroup(
    queryRepository: ConversationQueryRepository,
    chatId: String,
) {
    val chat = queryRepository.getById(chatId)
    if (chat == null) respond(HttpStatusCode.InternalServerError, ErrorResponse("群聊状态异常，请刷新"))
    else respond(chat)
}
