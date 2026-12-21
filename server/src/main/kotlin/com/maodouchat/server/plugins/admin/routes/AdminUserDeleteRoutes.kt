package com.maodouchat.server.plugins

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.model.*
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.adminDeactivateAccount
import com.maodouchat.server.service.AccountDeletionOrchestrator
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory

internal fun Route.configureAdminUserDeleteRoutes(
    userRepo: UserRepository,
    accountDeletionOrchestrator: AccountDeletionOrchestrator,
) {
    // 用户注销：DB 注销与清理作业同事务落库；提交后由可重试编排器幂等执行。
    delete("/users/{id}") {
        if (!call.isAdminUser()) return@delete call.respond(HttpStatusCode.Forbidden, ErrorResponse("需要管理员权限"))
        val actorId = call.requireUserId()
        val id = call.requirePathParamOr400("id", "缺少用户 ID") ?: return@delete
        if (id == actorId) return@delete call.respond(HttpStatusCode.BadRequest, ErrorResponse("不能删除自己的管理员账号"))
        if (AdminAccess.isAdmin(id)) return@delete call.respond(HttpStatusCode.Forbidden, ErrorResponse("不能删除其他超级管理员"))
        val deactivation = userRepo.adminDeactivateAccount(id, actorId)
            ?: return@delete call.respond(HttpStatusCode.NotFound, ErrorResponse("用户不存在或已注销"))
        runCatching { accountDeletionOrchestrator.run(id) }
            .onFailure { error ->
                if (error is CancellationException) throw error
                LoggerFactory.getLogger("AdminRouting").warn(
                    "admin delete user $id: cleanup run failed", error
                )
            }
        call.respond(
            AdminAccountDeactivatedResponse(
                status = "deactivated",
                deletedAt = deactivation.deletedAt
            )
        )
    }
}
