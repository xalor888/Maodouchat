package com.maodouchat.server.plugins

import com.maodouchat.server.model.*
import com.maodouchat.server.repository.ReplacePresenceExceptionsResult
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.getPresenceExceptions
import com.maodouchat.server.repository.getPrivacy
import com.maodouchat.server.repository.replacePresenceExceptions
import com.maodouchat.server.repository.updatePrivacyWithTransitions
import io.ktor.http.*
import io.ktor.server.application.call
import io.ktor.server.auth.*
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.serialization.json.Json

/** 例外名单全量替换按用户限流：PUT 会按候选 userId 过滤存在性并回显，需防批量账号枚举。 */
private val presenceExceptionWriteLimiter = BoundedRateLimiter()

/** 隐私设置：读写 /api/users/privacy。 */
internal fun Route.configureAccountPrivacyPolicyRoutes(
    userRepo: UserRepository,
    json: Json,
) {
    authenticate("auth-jwt") {

        get("/api/users/privacy") {
            val userId = call.requireUserId()
            val privacy = userRepo.getPrivacy(userId)
            if (privacy != null) call.respond(privacy)
            else call.respond(HttpStatusCode.NotFound, ErrorResponse("用户不存在"))
        }

        put("/api/users/privacy") {
            val userId = call.requireUserId()
            // 封禁用户不得改隐私（与头像/资料/附近位置一致，防关闭 searchable 逃避检索处置）
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            val req = call.receiveJson<UpdatePrivacyRequest>()
            if (req == null) { call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效")); return@put }
            if (req.defaultPostVisibility != null && !isValidPostVisibility(req.defaultPostVisibility)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("动态可见范围无效"))
                return@put
            }
            val update = userRepo.updatePrivacyWithTransitions(
                userId,
                showOnline = req.showOnline,
                showStatus = req.showStatus,
                searchable = req.searchable,
                defaultPostVisibility = req.defaultPostVisibility,
                onlineVisibility = req.onlineVisibility
            )
            if (update == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("用户不存在"))
                return@put
            }
            if (update.onlineRevoked || update.statusRevoked) {
                broadcastUserVisibilityRevoked(
                    userId = userId,
                    onlineRevoked = update.onlineRevoked,
                    statusRevoked = update.statusRevoked,
                    json = json,
                    userRepo = userRepo
                )
            }
            call.respond(update.privacy)
        }

        get("/api/privacy/presence-exceptions") {
            val userId = call.requireUserId()
            call.respond(userRepo.getPresenceExceptions(userId))
        }

        put("/api/privacy/presence-exceptions") {
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            if (!presenceExceptionWriteLimiter.acquire("presence-exc:$userId", maxPerMinute = 30)) {
                call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("操作太频繁，请稍后再试"))
                return@put
            }
            val req = call.receiveJson<UpdatePresenceExceptionsRequest>()
            if (req == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
                return@put
            }
            when (val result = userRepo.replacePresenceExceptions(userId, req.allow, req.deny)) {
                is ReplacePresenceExceptionsResult.Updated -> call.respond(result.response)
                is ReplacePresenceExceptionsResult.TooMany -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("例外名单单侧上限为 ${result.maxPerList} 人")
                )
                ReplacePresenceExceptionsResult.OwnerNotFound -> call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("用户不存在")
                )
            }
        }
    }
}
