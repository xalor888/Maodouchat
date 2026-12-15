package com.maodouchat.server.plugins

import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.AccountDeletionOrchestrator
import com.maodouchat.server.service.AccountSecurityActionGate
import com.maodouchat.server.service.SessionService
import io.ktor.http.*
import io.ktor.server.application.call
import io.ktor.server.auth.*
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

/** 账号安全：注销（P1-SRV-05 缺口3：账号级低阈值频控）。 */
internal fun Route.configureAccountSecurityDeleteRoutes(
    userRepo: UserRepository,
    postRepo: PostRepository,
    sessionService: SessionService,
    groupMediaReferenceRepo: GroupMediaReferenceRepository,
    encryptedAttachmentRepo: EncryptedAttachmentRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    json: Json,
    actionGate: AccountSecurityActionGate,
) {
    // B02：注销提交后的磁盘/会话/广播清理走可重试编排器（失败按退避重试，崩溃由维护循环续跑）。
    val orchestrator = AccountDeletionOrchestrator(
        sessionService = sessionService,
        encryptedAttachmentRepo = encryptedAttachmentRepo,
        postRepo = postRepo,
        groupMediaReferenceRepo = groupMediaReferenceRepo,
        disconnectSessions = { id, reason -> disconnectUserSessions(id, reason, userRepo) },
        broadcastGroupRevision = { actorId, chatId, recipientIds ->
            notifyGroupRevisionChanged(
                queryRepository = conversationQueryRepo,
                participantRepository = conversationParticipantRepo,
                json = json,
                chatId = chatId,
                reason = "MEMBER_REMOVED",
                actorId = actorId,
                targetUserId = actorId,
                recipientIds = recipientIds,
            )
        },
    )
    authenticate("auth-jwt") {

        delete("/api/users/me") {
            val userId = call.requireUserId()
            // P1-SRV-05 缺口3：账号级低阈值频控。超限返回统一错误，不泄露具体哪一步被限。
            actionGate.sweep()
            if (actionGate.isLocked(userId)) {
                call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("操作过于频繁，请稍后再试", code = "ACCOUNT_ACTION_LOCKED"))
                return@delete
            }
            actionGate.clearIfExpired(userId)
            val req = call.receiveJsonOr400<DeleteAccountRequest>() ?: return@delete
            if (req.password.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("请输入当前密码"))
                return@delete
            }
            val deactivation = userRepo.deleteAccount(userId, req.password)
            if (deactivation == null) {
                actionGate.recordFailure(userId)
                // 403：凭证错误，非 access token 失效
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("密码错误或账号已注销", code = "WRONG_PASSWORD"))
            } else {
                actionGate.clear(userId)
                // 注销 DB 事务已与清理作业同提交：立即跑一轮（快路径），失败由维护循环按退避重试。
                runCatching { orchestrator.run(userId) }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        LoggerFactory.getLogger("AccountSecurityDelete").warn(
                            "account deletion cleanup run failed for user $userId", error
                        )
                    }
                call.respond(DeleteAccountResponse(deletedAt = deactivation.deletedAt))
            }
        }
    }
}
