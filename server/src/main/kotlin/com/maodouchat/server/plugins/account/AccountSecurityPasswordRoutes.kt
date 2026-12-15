package com.maodouchat.server.plugins

import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.AccountSecurityActionGate
import io.ktor.http.*
import io.ktor.server.application.call
import io.ktor.server.auth.*
import io.ktor.server.response.respond
import io.ktor.server.routing.*

/** 账号安全：改密（P1-SRV-05 缺口3：账号级低阈值频控）。 */
internal fun Route.configureAccountSecurityPasswordRoutes(
    userRepo: UserRepository,
    sessionService: com.maodouchat.server.service.SessionService,
    actionGate: AccountSecurityActionGate,
) {
    authenticate("auth-jwt") {

        post("/api/users/change-password") {
            val userId = call.requireUserId()
            // P1-SRV-05 缺口3：账号级低阈值频控。超限返回统一错误，不泄露具体哪一步被限。
            actionGate.sweep()
            if (actionGate.isLocked(userId)) {
                call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("操作过于频繁，请稍后再试", code = "ACCOUNT_ACTION_LOCKED"))
                return@post
            }
            actionGate.clearIfExpired(userId)
            val req = call.receiveJsonOr400<ChangePasswordRequest>() ?: return@post
            if (req.oldPassword.isBlank() || !isValidPassword(req.newPassword)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("新密码至少 6 位"))
                return@post
            }
            val ok = userRepo.changePassword(userId, req.oldPassword, req.newPassword)
            if (ok) {
                actionGate.clear(userId)
                sessionService.revokeAllUserSessions(userId)
                // 与 logout-all 一致：旧设备会话已废，推送 token 必须清掉，否则仍收消息/来电推送
                disconnectUserSessions(userId, "密码已修改，请重新登录", userRepo)
                call.respondOk()
            } else {
                actionGate.recordFailure(userId)
                // 403：勿用 401 — 客户端 executeWithRefresh 会把带 Authorization 的 401 当会话过期并清库
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("原密码错误", code = "WRONG_PASSWORD"))
            }
        }
    }
}
