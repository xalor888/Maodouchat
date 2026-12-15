package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.UpdateMemberRoleRequest
import com.maodouchat.server.service.GroupMembershipService
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** HTTP adapters for membership mutations. Domain work lives in GroupMembershipService. */
internal suspend fun ApplicationCall.handleRemoveGroupMember(
    userRepo: UserRepository,
    groupMembershipService: GroupMembershipService,
    json: Json,
) {
    val actorId = requireUserId()
    val chatId = parseRawOrEmpty(parameters, "chatId")
    val targetUserId = parseRawOrEmpty(parameters, "memberId")
    if (rejectIfSuspended(userRepo, actorId)) return

    val commit = groupMembershipService.removeMember(chatId, actorId, targetUserId)
    if (respondGroupMemberMutationFailure(commit.result)) return
    notifyGroupRevisionChangedWithData(
        json = json,
        chatId = chatId,
        reason = "MEMBER_REMOVED",
        actorId = actorId,
        targetUserId = targetUserId,
        memberRevision = commit.memberRevisionAfter ?: 0L,
        recipientIds = commit.recipientsBefore,
    )
    respond(buildJsonObject { put("status", "ok") })
}

internal suspend fun ApplicationCall.handleUpdateGroupMemberRole(
    userRepo: UserRepository,
    groupMembershipService: GroupMembershipService,
    json: Json,
) {
    val actorId = requireUserId()
    val chatId = parseRawOrEmpty(parameters, "chatId")
    val targetUserId = parseRawOrEmpty(parameters, "memberId")
    if (rejectIfSuspended(userRepo, actorId)) return
    val request = receiveJson<UpdateMemberRoleRequest>()
    if (request == null) {
        respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
        return
    }
    if (request.role !in listOf("ADMIN", "MEMBER")) {
        respond(HttpStatusCode.BadRequest, ErrorResponse("角色只能是 ADMIN 或 MEMBER", code = "GROUP_ROLE_INVALID"))
        return
    }
    val commit = groupMembershipService.updateRole(chatId, actorId, targetUserId, request.role)
    if (respondGroupMemberMutationFailure(commit.result)) return
    notifyGroupRevisionChangedWithData(
        json = json,
        chatId = chatId,
        reason = "ROLE_UPDATED",
        actorId = actorId,
        targetUserId = targetUserId,
        memberRevision = commit.memberRevisionAfter ?: 0L,
        recipientIds = commit.recipientsBefore,
    )
    respond(buildJsonObject { put("status", "ok") })
}

internal suspend fun ApplicationCall.handleTransferGroupOwnership(
    userRepo: UserRepository,
    groupMembershipService: GroupMembershipService,
    json: Json,
) {
    val actorId = requireUserId()
    val chatId = parseRawOrEmpty(parameters, "chatId")
    val targetUserId = parseRawOrEmpty(parameters, "memberId")
    if (rejectIfSuspended(userRepo, actorId)) return

    val commit = groupMembershipService.transferOwnership(chatId, actorId, targetUserId)
    when (commit.result) {
        com.maodouchat.server.repository.TransferOwnershipResult.TRANSFERRED -> {
            notifyGroupRevisionChangedWithData(
                json = json,
                chatId = chatId,
                reason = "OWNERSHIP_TRANSFERRED",
                actorId = actorId,
                targetUserId = targetUserId,
                memberRevision = commit.memberRevisionAfter ?: 0L,
                recipientIds = commit.recipientsBefore,
            )
            respond(buildJsonObject { put("status", "ok") })
        }
        com.maodouchat.server.repository.TransferOwnershipResult.CHAT_NOT_FOUND,
        com.maodouchat.server.repository.TransferOwnershipResult.NOT_GROUP ->
            respond(HttpStatusCode.NotFound, ErrorResponse("群聊不存在", code = "GROUP_NOT_FOUND"))
        com.maodouchat.server.repository.TransferOwnershipResult.NOT_OWNER ->
            respond(HttpStatusCode.Forbidden, ErrorResponse("只有群主可以转让群主身份", code = "GROUP_PERMISSION_DENIED"))
        com.maodouchat.server.repository.TransferOwnershipResult.TARGET_NOT_PARTICIPANT ->
            respond(HttpStatusCode.NotFound, ErrorResponse("该用户不是群成员", code = "GROUP_TARGET_NOT_MEMBER"))
        com.maodouchat.server.repository.TransferOwnershipResult.TARGET_DEACTIVATED ->
            respond(HttpStatusCode.Conflict, ErrorResponse("该账号已注销，不能转让群主", code = "GROUP_TARGET_DEACTIVATED"))
        com.maodouchat.server.repository.TransferOwnershipResult.TARGET_IS_BOT ->
            respond(HttpStatusCode.BadRequest, ErrorResponse("不能将群主身份转让给机器人账号", code = "GROUP_TARGET_IS_BOT"))
        com.maodouchat.server.repository.TransferOwnershipResult.SAME_USER ->
            respond(HttpStatusCode.BadRequest, ErrorResponse("不能将群主身份转让给自己", code = "GROUP_SELF_ACTION_NOT_ALLOWED"))
    }
}
