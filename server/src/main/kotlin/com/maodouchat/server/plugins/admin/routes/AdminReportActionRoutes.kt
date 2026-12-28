package com.maodouchat.server.plugins

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.model.ApplyReportActionRequest
import com.maodouchat.server.model.ErrorResponse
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
import com.maodouchat.server.service.CacheService
import com.maodouchat.server.service.SessionService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 举报处置执行。 */
internal fun Route.configureAdminReportActionRoutes(
    reportRepo: ReportWorkflow,
    postRepo: PostRepository,
    userRepo: UserRepository,
    sessionService: SessionService,
    storyRepo: StoryRepository,
) {
post("/reports/{reportId}/action") {
    if (!call.isAdminUser()) return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("需要管理员权限"))
    val actorId = call.requireUserId()
    val reportId = parseRawOrEmpty(call.parameters, "reportId")
    val req = call.receiveAdminJson<ApplyReportActionRequest>()
        ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
    val action = req.action.trim().uppercase()
    val existingReport = reportRepo.getReport(reportId)
        ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("举报不存在"))
    // 处置对象 userId 在 mark 前冻结，避免 mark 后内容被删导致限制落空
    val frozenRestrictionTargetUserId: String? = when (action) {
        "NO_ACTION" -> null
        "DELETE_CONTENT" -> {
            if (existingReport.targetType !in setOf("POST", "COMMENT", "STORY")) {
                return@post call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("该举报类型不支持从管理面板删除内容，请使用审核员面板处理消息举报")
                )
            }
            null
        }
        "RESTRICT_MESSAGES_24H", "RESTRICT_POSTS_7D", "SUSPEND_24H" -> {
            val targetUserId = when (existingReport.targetType) {
                "USER" -> existingReport.targetId
                "POST" -> postRepo.getPostAuthorId(existingReport.targetId)
                "COMMENT" -> postRepo.getCommentAuthorId(existingReport.targetId)
                "STORY" -> storyRepo.getStoryAuthorId(existingReport.targetId)
                else -> null
            }
            if (targetUserId.isNullOrBlank()) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("无法定位被处置用户"))
            }
            if (targetUserId == actorId) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("不能处置自己"))
            }
            if (AdminAccess.isAdmin(targetUserId)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("不能处置超级管理员"))
            }
            targetUserId
        }
        else -> return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("处置动作无效"))
    }
    // 处置副作用先于 actionTaken 提交：回调失败时举报保持可重试
    val commentPostIdForBroadcast = if (action == "DELETE_CONTENT" && existingReport.targetType == "COMMENT") {
        postRepo.getCommentPostId(existingReport.targetId)
    } else {
        null
    }
    val commentsChangedAudience = commentPostIdForBroadcast?.let { postRepo.getPostBroadcastAudience(it) }
    var broadcastCommentsChangedFor: Pair<String, PostBroadcastAudience>? = null
    // 审核删动态（POST）同样需要广播，避免在线客户端时间线残留已删违规动态。
    val postDeleteAudience = if (action == "DELETE_CONTENT" && existingReport.targetType == "POST") {
        postRepo.getPostBroadcastAudience(existingReport.targetId)
    } else {
        null
    }
    var broadcastPostDeletedFor: Pair<String, PostBroadcastAudience>? = null
    var deletedPostImagesFor: Pair<String, List<String>>? = null
    var deletedStoryFor: StoryModerationDeleteResult.Deleted? = null
    var storyAlreadyGone = false
    when (
        val mark = reportRepo.executeActionAfterBusinessSuccess(
            reportId = reportId,
            reviewerId = actorId,
            action = action,
            resolutionNote = req.resolutionNote,
            auditDetailExtra = { if (storyAlreadyGone) "alreadyGone=true" else "" },
            businessAction = { pending ->
                when (action) {
                    "NO_ACTION" -> true
                    "DELETE_CONTENT" -> when (pending.targetType) {
                        "POST" -> {
                            val claimedImages = postRepo.deletePostForModerationInTx(pending.targetId)
                            val deleted = claimedImages != null
                            if (claimedImages != null) {
                                deletedPostImagesFor = pending.targetId to claimedImages
                                if (postDeleteAudience != null) {
                                    broadcastPostDeletedFor = pending.targetId to postDeleteAudience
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
                        if (targetUserId.isNullOrBlank() || targetUserId == actorId ||
                            AdminAccess.isAdmin(targetUserId)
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
            return@post call.respond(status, ErrorResponse(mark.message))
        }
        is ExecuteActionResult.AlreadyDone ->
            return@post call.respond(
                buildJsonObject {
                    put("status", "resolved")
                    put("action", (mark.report.actionTaken ?: "NO_ACTION"))
                }
            )
        is ExecuteActionResult.BusinessActionFailed ->
            return@post call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("处置执行失败，请稍后重试"))
        is ExecuteActionResult.Completed -> {
            deletedPostImagesFor?.let { (postId, filenames) ->
                postRepo.cleanupDeletedPostImages(postId, filenames)
            }
            broadcastPostDeletedFor?.let { (postId, audience) ->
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
            if (action == "SUSPEND_24H") {
                CacheService.invalidatePublicChannelsIfActive()
                frozenRestrictionTargetUserId?.let { targetUserId ->
                    sessionService.revokeAllUserSessions(targetUserId)
                    disconnectUserSessions(targetUserId, "账号已被临时封禁", userRepo)
                }
            }
            val auditDetail = buildString {
                append("reportId=$reportId; action=$action; targetType=${existingReport.targetType}; targetId=${existingReport.targetId}")
                if (storyAlreadyGone) append("; alreadyGone=true")
            }
            recordAdminAudit(actorId, "REPORT_ACTION_APPLIED", auditDetail)
            call.respond(
                buildJsonObject {
                    put("status", "resolved")
                    put("action", action)
                    if (storyAlreadyGone) put("alreadyGone", true)
                }
            )
        }
    }
}
}
