package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.ResetDeviceIdentityRequest
import com.maodouchat.server.repository.SignalKeyRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.resetDeviceIdentity
import com.maodouchat.server.repository.verifyPassword
import com.maodouchat.server.service.EmailService
import com.maodouchat.server.service.verifyCode
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post

/**
 * D10：单设备重装死锁的唯一出口——显式身份重置。
 *
 * 语义：清空该账号全部 Signal 设备/密钥/信封，下一次 `/api/keys/upload` 命中首设备
 * 自确认。需要当前密码或邮箱验证码二次确认；当前登录态保留（只解绑 signalDeviceId）。
 *
 * 凭证错误回 403（而非 401）：带 Authorization 的 401 会被客户端
 * `executeWithRefresh` 当成会话过期，触发清本地 E2EE 库——那正是本端点要救的数据。
 */
internal fun Route.configureSignalKeyDeviceResetRoutes(
    signalKeyRepository: SignalKeyRepository,
    userRepo: UserRepository,
) {

    post("/api/keys/devices/reset") {
        val requesterId = call.requireUserId()
        val request = call.receiveJsonOr400<ResetDeviceIdentityRequest>() ?: return@post
        val password = request.password.trim()
        val code = request.code.trim()
        if (password.isEmpty() && code.isEmpty()) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("请输入当前密码或验证码"))
            return@post
        }
        val credentialOk = when {
            password.isNotEmpty() -> userRepo.verifyPassword(requesterId, request.password)
            else -> {
                val email = userRepo.getById(requesterId)?.email.orEmpty()
                email.isNotBlank() &&
                    EmailService.verifyCode(email, code, purpose = EmailService.PURPOSE_RESET)
            }
        }
        if (!credentialOk) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("密码或验证码错误", code = "WRONG_PASSWORD"))
            return@post
        }

        val outcome = signalKeyRepository.deviceRegistry.resetDeviceIdentity(requesterId)
        if (outcome == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
            return@post
        }
        disconnectUserSessionsByAuthSessionIds(
            requesterId,
            outcome.detachedSessionIds,
            "设备身份已重置，请重新登录",
        )
        call.respondOk()
    }
}
