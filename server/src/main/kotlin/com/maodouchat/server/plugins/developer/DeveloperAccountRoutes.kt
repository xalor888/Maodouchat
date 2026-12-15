package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.LoginAttemptGate
import io.ktor.server.routing.Route

/** 开发者账号路由门面：按域委托给簇。 */
internal fun Route.configureDeveloperAccountRoutes(
    userRepo: UserRepository,
    authTokenRepo: AuthTokenRepository,
    devParticipantRepo: ConversationParticipantRepository,
    loginGate: LoginAttemptGate,
) {
    val developerLoginRateLimiter = BoundedRateLimiter()
    /** 8.131：开发者登录按账号限流（防轮换源 IP 爆破，与主登录 loginEmailRateLimiter 同策略）。 */
    val developerLoginEmailRateLimiter = BoundedRateLimiter()
    val developerBotCreateRateLimiter = BoundedRateLimiter()
    val developerBotTokenRateLimiter = BoundedRateLimiter()
    val developerBotSettingsRateLimiter = BoundedRateLimiter()

    configureDeveloperAccountSessionRoutes(
        userRepo = userRepo,
        authTokenRepo = authTokenRepo,
        developerLoginRateLimiter = developerLoginRateLimiter,
        developerLoginEmailRateLimiter = developerLoginEmailRateLimiter,
        loginGate = loginGate,
    )

    configureDeveloperAccountBotRoutes(
        devParticipantRepo = devParticipantRepo,
        devJson = devJson,
        developerBotCreateRateLimiter = developerBotCreateRateLimiter,
        developerBotTokenRateLimiter = developerBotTokenRateLimiter,
        developerBotSettingsRateLimiter = developerBotSettingsRateLimiter,
        authTokenRepo = authTokenRepo,
    )

    configureDeveloperAccountCommandRoutes(
        developerBotSettingsRateLimiter = developerBotSettingsRateLimiter,
        authTokenRepo = authTokenRepo,
    )
}
