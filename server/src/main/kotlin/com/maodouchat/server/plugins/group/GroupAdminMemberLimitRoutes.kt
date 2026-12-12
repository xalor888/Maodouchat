package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.UpdateGroupMemberLimitRequest
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.GroupProfileRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.updateMemberLimit
import com.maodouchat.server.service.RuntimeConfigService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.put
import kotlinx.serialization.json.Json

/** 群治理：每群独立成员上限（owner/admin 可改，范围 [2, 全局有效上限]）。 */
internal fun Route.configureGroupAdminMemberLimitRoutes(
    userRepo: UserRepository,
    profileRepository: GroupProfileRepository,
    queryRepository: ConversationQueryRepository,
    participantRepository: ConversationParticipantRepository,
    json: Json,
) {
    authenticate("auth-jwt") {
        put("/api/chats/{chatId}/member-limit") {
            val userId = call.requireUserId()
            val chatId = call.requireNonBlankParamOr400("chatId", "群聊 ID 无效") ?: return@put
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            val request = call.receiveJsonOr400<UpdateGroupMemberLimitRequest>("成员上限参数无效") ?: return@put
            val globalMax = RuntimeConfigService.effectiveGroupMaxMembers()
            if (request.memberLimit !in GROUP_MEMBER_LIMIT_MIN..globalMax) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse(
                        "成员上限需在 $GROUP_MEMBER_LIMIT_MIN–$globalMax 人之间",
                        code = "GROUP_MEMBER_LIMIT_INVALID",
                    ),
                )
                return@put
            }
            val result = profileRepository.updateMemberLimit(chatId, userId, request.memberLimit)
            if (call.respondGroupMemberMutationFailure(result)) return@put
            notifyGroupRevisionChanged(
                queryRepository = queryRepository,
                participantRepository = participantRepository,
                json = json,
                chatId = chatId,
                reason = "MEMBER_LIMIT_UPDATED",
                actorId = userId,
            )
            val chat = queryRepository.getById(chatId)
            if (chat == null) {
                call.respond(HttpStatusCode.InternalServerError, ErrorResponse("群聊状态异常，请刷新"))
            } else {
                call.respond(chat)
            }
        }
    }
}

private const val GROUP_MEMBER_LIMIT_MIN = 2
