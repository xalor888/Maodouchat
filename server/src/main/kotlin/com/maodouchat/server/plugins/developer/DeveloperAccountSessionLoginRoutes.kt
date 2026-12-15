package com.maodouchat.server.plugins

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.getAccessTokenVersion
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.loginWithFactors
import com.maodouchat.server.repository.listByOwner
import com.maodouchat.server.service.LoginAttemptGate
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post

/** 开发者账号·会话：登录（IP+账号双限流 + 单账号失败锁定）。 */
internal fun Route.configureDeveloperAccountSessionLoginRoutes(
    userRepo: UserRepository,
    authTokenRepo: AuthTokenRepository,
    developerLoginRateLimiter: BoundedRateLimiter,
    developerLoginEmailRateLimiter: BoundedRateLimiter,
    loginGate: LoginAttemptGate,
) {

    post("/login") {
        if (!developerLoginRateLimiter.acquire(
                call.remoteHost(),
                maxPerMinute = ServerConfig.authRateLimitPerMinute
            )
        ) {
            return@post call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("登录过于频繁，请稍后再试"))
        }
        val body = call.receiveBoundedText().orEmpty()
        val obj = call.requireJsonObjectOr400(body) ?: return@post
        val (email, password, totpCode) = parseDeveloperLoginFields(obj)
        if (email.isBlank() || password.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("邮箱或密码不能为空"))
        }
        // 8.131：与主登录一致补按账号限流——此前仅按 IP 限流，攻击者轮换源 IP
        // 即可对同一开发者账号无限爆破（主登录早有 loginEmailRateLimiter 堵这个洞）
        val emailKey = runCatching { email.normalizedEmail() }.getOrDefault(email)
        if (!developerLoginEmailRateLimiter.acquire(emailKey, maxPerMinute = ServerConfig.authRateLimitPerMinute)) {
            return@post call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("该账号尝试过于频繁，请稍后再试"))
        }
        // P1-SRV-05 缺口2：接入账号级 LoginAttemptGate，与普通登录同一频控口径。
        // 锁定期间直接拒绝，不泄露密码正误。
        val ip = call.remoteHost()
        loginGate.sweep()
        val accountLockKey = loginGate.key(emailKey, ip)
        if (loginGate.isLocked(accountLockKey)) {
            return@post call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("该账号已被临时锁定，请稍后再试", code = "ACCOUNT_LOCKED"))
        }
        loginGate.clearIfExpired(accountLockKey)
        val loginResult = userRepo.loginWithFactors(email, password, totpCode)
        val authed = loginResult.user != null
        // 密码错误 / TOTP 失败均计入连续失败，达阈值即锁定（按 IP 隔离）
        if (!authed) {
            loginGate.recordFailure(emailKey, ip)
        }
        when {
            !loginResult.passwordOk -> {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("邮箱或密码错误", code = "AUTH_INVALID"))
            }
            // P1-SRV-05 缺口2：先过白名单，再返回 requiresTotp。
            // 此前在白名单检查之前返回 requiresTotp，攻击者用正确密码+错误 TOTP 即可
            // 枚举哪些账号开了 TOTP（2FA 预言机）。现在非白名单账号统一 403，不泄露
            // TOTP 是否开启。
            loginResult.userId != null && loginResult.userId !in ServerConfig.developerUserIds -> {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("开发者功能未启用或需要开发者权限"))
                return@post
            }
            loginResult.totpEnabled && !loginResult.totpOk -> {
                // 200 so the console can surface the TOTP step without treating it as a transport error.
                call.respond(
                    DevLoginResponse(
                        requiresTotp = true,
                        token = "",
                        userId = "",
                        email = email,
                        name = "",
                        bots = emptyList()
                    )
                )
            }
            authed -> {
                val user = checkNotNull(loginResult.user)
                // 开发者白名单已在上方校验；此处登录成功：清除失败计数
                loginGate.clear(accountLockKey)
                val tokenVersion = authTokenRepo.getAccessTokenVersion(user.id)
                val devToken = mintDevSessionToken(user.id, tokenVersion)
                val bots = BotRepository.listByOwner(user.id)
                call.respond(
                    DevLoginResponse(
                        requiresTotp = false,
                        token = devToken,
                        userId = user.id,
                        email = user.email,
                        name = user.name,
                        bots = bots
                    )
                )
            }
            else -> {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("邮箱或密码错误", code = "AUTH_INVALID"))
            }
        }
    }
}
