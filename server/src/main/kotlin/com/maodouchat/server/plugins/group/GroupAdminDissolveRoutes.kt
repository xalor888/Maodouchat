package com.maodouchat.server.plugins

import com.maodouchat.server.model.DissolveGroupRequest
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.DissolveGroupOutcome
import com.maodouchat.server.repository.GroupProfileRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.dissolveGroup
import com.maodouchat.server.service.BlobStore
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.deleteGroupAvatarUrl
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 群治理：群主解散群聊（owner-only，二次确认，整会话级联删除）。 */
internal fun Route.configureGroupAdminDissolveRoutes(
    userRepo: UserRepository,
    profileRepository: GroupProfileRepository,
    json: Json,
) {
    authenticate("auth-jwt") {
        post("/api/chats/{chatId}/dissolve") {
            val userId = call.requireUserId()
            val chatId = call.requireNonBlankParamOr400("chatId", "群聊 ID 无效") ?: return@post
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val body = call.receiveBoundedText()
            val request = body?.takeIf(String::isNotBlank)?.let { parseJson<DissolveGroupRequest>(it) }
                ?: DissolveGroupRequest(confirm = false)
            if (!request.confirm) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("需要二次确认才能解散群聊", code = "GROUP_DISSOLVE_CONFIRMATION_REQUIRED"),
                )
                return@post
            }
            when (val outcome = profileRepository.dissolveGroup(chatId, userId)) {
                DissolveGroupOutcome.CHAT_NOT_FOUND,
                DissolveGroupOutcome.NOT_GROUP ->
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("群聊不存在", code = "GROUP_NOT_FOUND"))
                DissolveGroupOutcome.ACTOR_NOT_MEMBER ->
                    call.respond(
                        HttpStatusCode.Forbidden,
                        ErrorResponse("操作者已不是群成员", code = "GROUP_ACTOR_NOT_MEMBER"),
                    )
                DissolveGroupOutcome.NOT_OWNER ->
                    call.respond(
                        HttpStatusCode.Forbidden,
                        ErrorResponse("只有群主可以解散群聊", code = "GROUP_PERMISSION_DENIED"),
                    )
                is DissolveGroupOutcome.DISSOLVED -> {
                    outcome.deletedAttachmentIds.forEach(BlobStore::delete)
                    FileStorageService.deleteGroupAvatarUrl(outcome.deletedGroupAvatarUrl, chatId)
                    notifyGroupRevisionChangedWithData(
                        json = json,
                        chatId = chatId,
                        reason = "GROUP_DISSOLVED",
                        actorId = userId,
                        memberRevision = outcome.memberRevisionAfter,
                        recipientIds = outcome.recipientIds,
                    )
                    call.respond(buildJsonObject { put("status", "dissolved") })
                }
            }
        }
    }
}
