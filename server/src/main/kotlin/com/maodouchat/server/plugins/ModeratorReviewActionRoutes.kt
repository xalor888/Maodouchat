package com.maodouchat.server.plugins

import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.model.ApplyReportActionRequest
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ExecuteActionResult
import com.maodouchat.server.repository.PostBroadcastAudience
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.ReportWorkflow
import com.maodouchat.server.repository.StoryModerationDeleteResult
import com.maodouchat.server.repository.StoryRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.applyModerationRestrictionInTx
import com.maodouchat.server.repository.executeActionAfterBusinessSuccess
import com.maodouchat.server.repository.getReport
import com.maodouchat.server.service.BlobStore
import com.maodouchat.server.service.SessionService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json

/** 审核员：举报执行处置。 */
internal fun Route.configureModeratorReviewActionRoutes(
    userRepo: UserRepository,
    postRepo: PostRepository,
    reportRepo: ReportWorkflow,
    sessionService: SessionService,
    conversationParticipantRepo: ConversationParticipantRepository,
    json: Json,
    messagingV2Repository: MessagingV2Repository,
    storyRepo: StoryRepository,
) {
    authenticate("auth-jwt") {
        post("/api/moderator/reports/{reportId}/action") {
            val uid = call.requireUserId()
            if (!hasContentModerationAccess(userRepo, uid)) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("需要审核员权限"))
                return@post
            }
            val reportId = parseRawOrEmpty(call.parameters, "reportId")
            val req = call.receiveJsonOr400<ApplyReportActionRequest>() ?: return@post
            val action = req.action.trim().uppercase()
            val existingReport = reportRepo.getReport(reportId) ?: run {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("举报不存在"))
                return@post
            }
            // 只读校验在标记前完成；处置对象 userId 在此冻结，避免 mark 后内容被删导致限制落空
            val frozenRestrictionTargetUserId: String? = when (action) {
                "NO_ACTION" -> null
                "DELETE_CONTENT" -> {
                    if (existingReport.targetType !in setOf("MESSAGE", "POST", "COMMENT", "STORY")) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("该举报类型不能删除内容"))
                        return@post
                    }
                    null
                }
                "RESTRICT_MESSAGES_24H", "RESTRICT_POSTS_7D", "SUSPEND_24H" -> {
                    val targetUserId = when (existingReport.targetType) {
                        "USER" -> existingReport.targetId
                        "MESSAGE" -> messagingV2Repository
                            .messageMetadata(existingReport.messageId ?: existingReport.targetId)
                            ?.senderUserId
                        "POST" -> postRepo.getPostAuthorId(existingReport.targetId)
                        "COMMENT" -> postRepo.getCommentAuthorId(existingReport.targetId)
                        "STORY" -> storyRepo.getStoryAuthorId(existingReport.targetId)
                        else -> null
                    }
                    if (targetUserId.isNullOrBlank()) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("无法定位被处置用户"))
                        return@post
                    }
                    if (targetUserId == uid) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("不能处置自己"))
                        return@post
                    }
                    if (hasContentModerationAccess(userRepo, targetUserId)) {
                        call.respond(HttpStatusCode.Forbidden, ErrorResponse("不能通过举报处置审核员或超级管理员账号"))
                        return@post
                    }
                    targetUserId
                }
                else -> {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse("处置动作无效"))
                    return@post
                }
            }
            // 处置副作用先于 actionTaken 提交：回调失败时举报保持可重试，
            // 不再出现「已标记已处置但内容仍在」的不可恢复状态。
            val postDeleteAudience = if (action == "DELETE_CONTENT" && existingReport.targetType == "POST") {
                postRepo.getPostBroadcastAudience(existingReport.targetId)
            } else {
                null
            }
            val commentPostIdForBroadcast = if (action == "DELETE_CONTENT" && existingReport.targetType == "COMMENT") {
                postRepo.getCommentPostId(existingReport.targetId)
            } else {
                null
            }
            val commentsChangedAudience = commentPostIdForBroadcast?.let { postRepo.getPostBroadcastAudience(it) }
            var deletedModeration: com.maodouchat.server.messaging.v2.MessagingV2ModerationDeleteResult? = null
            var deletedPostImagesFor: Pair<String, List<String>>? = null
            var broadcastPostDeletionFor: Pair<String, PostBroadcastAudience>? = null
            var broadcastCommentsChangedFor: Pair<String, PostBroadcastAudience>? = null
            var deletedStoryFor: StoryModerationDeleteResult.Deleted? = null
            var storyAlreadyGone = false
            when (
                val mark = reportRepo.executeActionAfterBusinessSuccess(
                    reportId = reportId,
                    reviewerId = uid,
                    action = action,
                    resolutionNote = req.resolutionNote,
                    auditDetailExtra = { if (storyAlreadyGone) "alreadyGone=true" else "" },
                    businessAction = { pending ->
                        when (action) {
                            "NO_ACTION" -> true
                            "DELETE_CONTENT" -> when (pending.targetType) {
                                "MESSAGE" -> {
                                    val messageId = pending.messageId ?: pending.targetId
                                    val repository = messagingV2Repository
                                    val deleted = repository.deleteMessageForModerationInTx(messageId)
                                    if (deleted != null) {
                                        deletedModeration = deleted
                                        true
                                    } else {
                                        // 目标已不存在（重复处置）视作成功，避免审核入口卡死。
                                        repository.messageMetadataInTx(messageId) == null
                                    }
                                }
                                "POST" -> {
                                    val claimedImages = postRepo.deletePostForModerationInTx(pending.targetId)
                                    val deleted = claimedImages != null
                                    if (claimedImages != null) {
                                        deletedPostImagesFor = pending.targetId to claimedImages
                                        if (postDeleteAudience != null) {
                                            broadcastPostDeletionFor = pending.targetId to postDeleteAudience
                                        }
                                    }
                                    deleted
                                }
                                "COMMENT" -> {
                                    val deleted = postRepo.deleteCommentForModerationInTx(pending.targetId)
                                    if (deleted && commentPostIdForBroadcast != null && commentsChangedAudience != null) {
                                        broadcastCommentsChangedFor = commentPostIdForBroadcast to commentsChangedAudience
                                    }
                                    deleted
                                }
                                "STORY" -> when (val deleted = storyRepo.deleteStoryForModerationInTx(pending.targetId)) {
                                    is StoryModerationDeleteResult.Deleted -> {
                                        deletedStoryFor = deleted
                                        true
                                    }
                                    StoryModerationDeleteResult.AlreadyGone -> {
                                        storyAlreadyGone = true
                                        true
                                    }
                                }
                                else -> true
                            }
                            "RESTRICT_MESSAGES_24H", "RESTRICT_POSTS_7D", "SUSPEND_24H" -> {
                                val targetUserId = frozenRestrictionTargetUserId
                                if (targetUserId.isNullOrBlank() || targetUserId == uid ||
                                    hasContentModerationAccessInTx(userRepo, targetUserId)
                                ) {
                                    false
                                } else {
                                    userRepo.applyModerationRestrictionInTx(targetUserId, action) != null
                                }
                            }
                            else -> false
                        }
                    },
                )
            ) {
                is ExecuteActionResult.Failure -> {
                    val status = if (mark.message == "举报不存在") HttpStatusCode.NotFound else HttpStatusCode.BadRequest
                    call.respond(status, ErrorResponse(mark.message))
                    return@post
                }
                is ExecuteActionResult.AlreadyDone -> {
                    call.respond(mark.report)
                    return@post
                }
                is ExecuteActionResult.BusinessActionFailed -> {
                    call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("处置执行失败，请稍后重试"))
                    return@post
                }
                is ExecuteActionResult.Completed -> {
                    val report = mark.report
                    when (action) {
                        "DELETE_CONTENT" -> {
                            deletedPostImagesFor?.let { (postId, filenames) ->
                                postRepo.cleanupDeletedPostImages(postId, filenames)
                            }
                            broadcastPostDeletionFor?.let { (postId, audience) ->
                                broadcastPostDeleted(postId, audience)
                            }
                            broadcastCommentsChangedFor?.let { (postId, audience) ->
                                broadcastPostCommentsChanged(postId, audience)
                            }
                            deletedStoryFor?.let { deleted ->
                                deleted.mediaFilename?.takeIf { it.isNotBlank() }?.let { filename ->
                                    storyRepo.cleanupDeletedStoryMedia(filename)
                                }
                                if (deleted.wasActive) {
                                    broadcastStoriesChangedForAudiences(
                                        authorId = deleted.audience.authorId,
                                        audiences = listOf(deleted.audience),
                                        actorId = null,
                                    )
                                }
                            }
                            deletedModeration?.let { deleted ->
                                deleted.deletedAttachmentIds.forEach(BlobStore::delete)
                                fanoutSystemDelete(
                                    conversationParticipantRepo,
                                    json,
                                    deleted.metadata.conversationId,
                                    report.messageId ?: report.targetId,
                                    messagingV2Repository,
                                )
                            }
                        }
                        "RESTRICT_MESSAGES_24H", "RESTRICT_POSTS_7D", "SUSPEND_24H" -> {
                            val targetUserId = frozenRestrictionTargetUserId
                            if (action == "SUSPEND_24H" && !targetUserId.isNullOrBlank()) {
                                sessionService.revokeAllUserSessions(targetUserId)
                                disconnectUserSessions(targetUserId, "账号已被临时封禁", userRepo)
                            }
                        }
                        else -> Unit
                    }
                    call.respond(report)
                }
            }
        }
    }
}
