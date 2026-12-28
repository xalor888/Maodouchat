package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.UserDispositionField
import com.maodouchat.server.service.UserDispositionService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 批量清除处置路由的语义类别。 */
internal enum class AdminBulkClearKind {
    MESSAGE_UNRESTRICT,
    CLEAR_MESSAGE_RESTRICT,
    POST_UNRESTRICT,
    CLEAR_POST_RESTRICT,
    CLEAR_ALL_RESTRICTIONS,
    CLEAR_MESSAGE_AND_POST_RESTRICT,
    CLEAR_SUSPEND,
    UNBAN,
}

/** 批量清除处置路由的归一化返回结果。 */
internal data class AdminBulkClearOutcome(
    val updated: List<String>,
    val skipped: List<String>,
)

/**
 * 单条管理后台批量清除处置路由的声明式定义。
 *
 * 注：原 8 条路由均不额外调用 `recordAdminAudit(...)`，而是把 [auditAction] 与固定 [auditDetail]
 * 传给 `UserDispositionService.bulkClear`，由 `UserRepository.applyBulkDisposition` 在同一事务中
 * 为每个更新用户写入 `ModerationAuditLog`。
 */
internal data class AdminBulkClearSpec(
    val path: String,
    val kind: AdminBulkClearKind,
    val field: UserDispositionField,
    val auditAction: String,
    val auditDetail: (Int) -> String,
    val apply: suspend (UserDispositionService, String, List<String>) -> AdminBulkClearOutcome,
)

private fun bulkClearSpec(
    path: String,
    kind: AdminBulkClearKind,
    field: UserDispositionField,
    auditAction: String,
    detail: String,
): AdminBulkClearSpec = AdminBulkClearSpec(
    path = path,
    kind = kind,
    field = field,
    auditAction = auditAction,
    auditDetail = { detail },
    apply = { service, actorId, ids ->
        val result = service.bulkClear(actorId, ids, field, auditAction, detail)
        AdminBulkClearOutcome(updated = result.updated, skipped = result.skipped)
    },
)

/** 管理后台批量清除处置路由表（8 条同构路由）。 */
internal val ADMIN_BULK_CLEAR_ROUTES: List<AdminBulkClearSpec> = listOf(
    bulkClearSpec(
        path = "/users/bulk-message-unrestrict",
        kind = AdminBulkClearKind.MESSAGE_UNRESTRICT,
        field = UserDispositionField.MESSAGE,
        auditAction = "ADMIN_BULK_MESSAGE_UNRESTRICT",
        detail = "cleared",
    ),
    bulkClearSpec(
        path = "/users/bulk-clear-message-restrict",
        kind = AdminBulkClearKind.CLEAR_MESSAGE_RESTRICT,
        field = UserDispositionField.MESSAGE,
        auditAction = "ADMIN_BULK_CLEAR_MSG_RESTRICT",
        detail = "cleared",
    ),
    bulkClearSpec(
        path = "/users/bulk-post-unrestrict",
        kind = AdminBulkClearKind.POST_UNRESTRICT,
        field = UserDispositionField.POST,
        auditAction = "ADMIN_BULK_POST_UNRESTRICT",
        detail = "cleared",
    ),
    bulkClearSpec(
        path = "/users/bulk-clear-post-restrict",
        kind = AdminBulkClearKind.CLEAR_POST_RESTRICT,
        field = UserDispositionField.POST,
        auditAction = "ADMIN_BULK_CLEAR_POST_RESTRICT",
        detail = "cleared",
    ),
    bulkClearSpec(
        path = "/users/bulk-clear-all-restrictions",
        kind = AdminBulkClearKind.CLEAR_ALL_RESTRICTIONS,
        field = UserDispositionField.ALL,
        auditAction = "ADMIN_BULK_CLEAR_ALL_RESTRICTIONS",
        detail = "cleared msg+post+suspend",
    ),
    bulkClearSpec(
        path = "/users/bulk-clear-message-and-post-restrict",
        kind = AdminBulkClearKind.CLEAR_MESSAGE_AND_POST_RESTRICT,
        field = UserDispositionField.MESSAGE_AND_POST,
        auditAction = "ADMIN_BULK_CLEAR_MSG_AND_POST_RESTRICT",
        detail = "cleared",
    ),
    bulkClearSpec(
        path = "/users/bulk-clear-suspend",
        kind = AdminBulkClearKind.CLEAR_SUSPEND,
        field = UserDispositionField.SUSPEND,
        auditAction = "ADMIN_BULK_CLEAR_SUSPEND",
        detail = "cleared",
    ),
    bulkClearSpec(
        path = "/users/bulk-unban",
        kind = AdminBulkClearKind.UNBAN,
        field = UserDispositionField.SUSPEND,
        auditAction = "ADMIN_BULK_UNBAN",
        detail = "cleared suspension",
    ),
)

/** 统一注册管理后台批量清除处置路由，逐字保持原有校验、审计写入与响应结构。 */
internal fun Route.configureAdminBulkClearRoutes(
    userDispositionService: UserDispositionService,
    specs: List<AdminBulkClearSpec> = ADMIN_BULK_CLEAR_ROUTES,
) {
    specs.forEach { spec ->
        post(spec.path) {
            if (!call.isAdminUser()) return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
            val actorId = call.requireUserId()
            val body = runCatching { call.receiveBoundedText(MAX_ADMIN_JSON_BODY_CHARS) }.getOrNull().orEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val ids = parseAdminIds(obj)
            if (ids.isEmpty()) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("userIds required"))
            val result = spec.apply(userDispositionService, actorId, ids)
            val updated = result.updated
            val skipped = result.skipped
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    putJsonElement("updated", updated)
                    putJsonElement("skipped", skipped)
                    put("count", updated.size)
                }
            )
        }
    }
}
