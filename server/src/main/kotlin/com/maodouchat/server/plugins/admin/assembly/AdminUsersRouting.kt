package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.AccountDeletionOrchestrator
import com.maodouchat.server.service.UserDispositionService
import io.ktor.server.routing.Route

/**
 * 管理后台「用户治理」子域路由：用户查询、封禁/禁动态/禁消息、处置模板与注销。
 * 事务与处置校验由 repository / DispositionService 拥有；注销后的清理由
 * [AccountDeletionOrchestrator] 幂等执行并按退避重试，失败不回滚已提交的注销事实。
 */
internal fun Route.configureAdminUsersRoutes(
    userRepo: UserRepository,
    authTokenRepo: AuthTokenRepository,
    sessionService: com.maodouchat.server.service.SessionService,
    userDispositionService: UserDispositionService,
    adminManagementRepo: com.maodouchat.server.repository.AdminManagementRepository,
    accountDeletionOrchestrator: AccountDeletionOrchestrator,
) {
    configureAdminUserQueryRoutes(adminManagementRepo)
    configureAdminUserRestrictionRoutes(sessionService, userDispositionService)
    configureAdminUserDeleteRoutes(userRepo, accountDeletionOrchestrator)
}
