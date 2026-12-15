package com.maodouchat.server.plugins

import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.SignalKeyRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.AccountSecurityActionGate
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.Route

/** Signal 密钥路由门面：保留原签名，按域委托给簇。 */
internal fun Route.configureSignalKeyMaterialRoutes(
    signalKeyRepository: SignalKeyRepository,
    conversationQueryRepository: ConversationQueryRepository,
    preKeyFetchLimiter: BoundedRateLimiter,
    userRepo: UserRepository,
    accountSecurityActionGate: AccountSecurityActionGate,
) {
    authenticate("auth-jwt") {
        configureSignalKeyUploadRoutes(signalKeyRepository)
        configureSignalKeyFetchRoutes(
            signalKeyRepository = signalKeyRepository,
            conversationQueryRepository = conversationQueryRepository,
            preKeyFetchLimiter = preKeyFetchLimiter,
        )
        configureSignalKeyDeviceRoutes(
            signalKeyRepository = signalKeyRepository,
            conversationQueryRepository = conversationQueryRepository,
            preKeyFetchLimiter = preKeyFetchLimiter,
            userRepo = userRepo,
            actionGate = accountSecurityActionGate,
        )
    }
}
