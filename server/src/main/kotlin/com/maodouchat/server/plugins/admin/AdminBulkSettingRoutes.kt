package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.UserSettingsField
import com.maodouchat.server.service.UserDispositionService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 批量用户布尔开关路由的取值模式。 */
internal enum class AdminBulkSettingMode {
    FIXED_TRUE,
    FIXED_FALSE,
    PARAMETERIZED,
}

/** 单条管理后台批量布尔开关路由的声明式定义。 */
internal data class AdminBulkSettingSpec(
    val path: String,
    val field: UserSettingsField,
    val mode: AdminBulkSettingMode,
    val paramName: String?,
    val auditAction: String,
)

/** 管理后台批量布尔开关路由表（5 条，覆盖 UserSettingsField 全部枚举值）。 */
internal val ADMIN_BULK_SETTING_ROUTES: List<AdminBulkSettingSpec> = listOf(
    AdminBulkSettingSpec(
        path = "/users/bulk-set-searchable-false",
        field = UserSettingsField.SEARCHABLE,
        mode = AdminBulkSettingMode.FIXED_FALSE,
        paramName = null,
        auditAction = "bulk_set_searchable_false",
    ),
    AdminBulkSettingSpec(
        path = "/users/bulk-set-searchable-true",
        field = UserSettingsField.SEARCHABLE,
        mode = AdminBulkSettingMode.FIXED_TRUE,
        paramName = null,
        auditAction = "bulk_set_searchable_true",
    ),
    AdminBulkSettingSpec(
        path = "/users/bulk-set-searchable",
        field = UserSettingsField.SEARCHABLE,
        mode = AdminBulkSettingMode.PARAMETERIZED,
        paramName = "searchable",
        auditAction = "bulk_set_searchable",
    ),
    AdminBulkSettingSpec(
        path = "/users/bulk-set-show-status",
        field = UserSettingsField.SHOW_STATUS,
        mode = AdminBulkSettingMode.PARAMETERIZED,
        paramName = "showStatus",
        auditAction = "bulk_set_show_status",
    ),
    AdminBulkSettingSpec(
        path = "/users/bulk-set-show-online",
        field = UserSettingsField.SHOW_ONLINE,
        mode = AdminBulkSettingMode.PARAMETERIZED,
        paramName = "showOnline",
        auditAction = "bulk_set_show_online",
    ),
)

/** 统一注册管理后台批量布尔开关路由，按 spec.mode 逐字保持原有行为与审计格式。 */
internal fun Route.configureAdminBulkSettingRoutes(
    userDispositionService: UserDispositionService,
    specs: List<AdminBulkSettingSpec> = ADMIN_BULK_SETTING_ROUTES,
) {
    specs.forEach { spec ->
        val paramName = when (spec.mode) {
            AdminBulkSettingMode.PARAMETERIZED ->
                requireNotNull(spec.paramName?.takeIf { it.isNotBlank() }) {
                    "paramName required for PARAMETERIZED bulk setting route ${spec.path}"
                }
            AdminBulkSettingMode.FIXED_TRUE, AdminBulkSettingMode.FIXED_FALSE -> {
                require(spec.paramName == null) {
                    "paramName must be null for ${spec.mode} bulk setting route ${spec.path}"
                }
                null
            }
        }
        post(spec.path) {
            if (!call.isAdminUser()) return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
            val actorId = call.requireUserId()
            val body = runCatching { call.receiveBoundedText(MAX_ADMIN_JSON_BODY_CHARS) }.getOrNull().orEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val value = when (spec.mode) {
                AdminBulkSettingMode.FIXED_TRUE -> true
                AdminBulkSettingMode.FIXED_FALSE -> false
                AdminBulkSettingMode.PARAMETERIZED -> {
                    val key = requireNotNull(paramName)
                    parseAdminBulkBooleanSetting(obj, key)
                        ?: return@post call.respond(
                            HttpStatusCode.BadRequest,
                            ErrorResponse("$key must be a boolean"),
                        )
                }
            }
            val ids = parseAdminIds(obj)
            if (ids.isEmpty()) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("userIds required"))
            val result = userDispositionService.bulkSetUserSettings(actorId, ids, spec.field, value)
            val updated = result.updated
            val skipped = result.skipped
            val detail = if (paramName != null) {
                "count=${updated.size};$paramName=$value"
            } else {
                "count=${updated.size}"
            }
            recordAdminAudit(actorId = actorId, action = spec.auditAction, detail = detail)
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    putJsonElement("updated", updated)
                    putJsonElement("skipped", skipped)
                    put("count", updated.size)
                    if (paramName != null) {
                        put(paramName, value)
                    }
                }
            )
        }
    }
}
