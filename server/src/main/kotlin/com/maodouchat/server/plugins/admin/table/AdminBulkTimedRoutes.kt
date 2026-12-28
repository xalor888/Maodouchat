package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BulkDispositionResult
import com.maodouchat.server.repository.UserDispositionField
import com.maodouchat.server.service.DispositionService
import com.maodouchat.server.service.SessionService
import com.maodouchat.server.service.UserDispositionService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 定时/按天批量处置路由的参数来源模式。 */
internal enum class AdminBulkTimedMode {
    DAYS,
    UNTIL,
}

/** 参数解析与校验顺序（影响 400 / 解析失败的先后）。 */
internal enum class AdminBulkTimedParseOrder {
    DAYS_THEN_IDS,
    IDS_THEN_DAYS,
    IDS_THEN_UNTIL,
    UNTIL_THEN_IDS,
}

/** 落库调用的仓储模式（extend vs set）。 */
internal enum class AdminBulkTimedServiceOp {
    EXTEND,
    SET,
}

/** 响应 JSON 的字段布局（逐字保留原有键名与键顺序）。 */
internal enum class AdminBulkTimedResponseShape {
    /** `{ok, updated, skipped, until, days, count}` */
    UPDATED_WITH_UNTIL_AND_DAYS,

    /** `{ok, updated, skipped, until, count}` */
    UPDATED_WITH_UNTIL,

    /** `{ok, updated, skipped, count, suspendedUntil}` */
    UPDATED_WITH_COUNT_AND_SUSPENDED_UNTIL,

    /** `{ok, banned, skipped, until, count}` */
    BANNED_WITH_UNTIL,
}

/** 定时批量处置解析完成后的参数上下文，供 detail / apply / afterApply / response 使用。 */
internal data class AdminBulkTimedContext(
    val ids: List<String>,
    val days: Int? = null,
    val until: Long,
    val now: Long,
    val reasonCode: String? = null,
)

/** 按天模式的参数上下限与附加字段解析规则。 */
internal data class AdminBulkDaysRule(
    val minDays: Int,
    val maxDays: Int,
    val parseReasonCode: Boolean = false,
)

/** 按截止时间模式的参数别名、负数处理与合法性校验规则。 */
internal data class AdminBulkUntilRule(
    val keys: List<String>,
    val coerceNegativeToZero: Boolean,
    val maxOffsetMs: Long,
    val errorMessage: String,
    val isInvalid: (until: Long, now: Long, maxOffsetMs: Long) -> Boolean,
)

/** 落库后的会话吊销与断连副作用定义。 */
internal data class AdminBulkRevokeEffect(
    val disconnectReason: String,
    val shouldRevoke: (AdminBulkTimedContext) -> Boolean = { true },
)

/**
 * 单条管理后台定时/按天批量处置路由的声明式定义。
 *
 * 逐字保留原 7 条路由的：天数上下限、参数解析顺序、时间戳参数别名与校验条件/错误文案、
 * service 操作（bulkExtend vs bulkSet）、auditAction、detail 分隔符与格式、
 * 吊销会话副作用与断连原因、以及响应 JSON 键名与顺序。
 */
internal data class AdminBulkTimedSpec(
    val path: String,
    val mode: AdminBulkTimedMode,
    val parseOrder: AdminBulkTimedParseOrder,
    val field: UserDispositionField,
    val serviceOp: AdminBulkTimedServiceOp,
    val auditAction: String,
    val daysRule: AdminBulkDaysRule? = null,
    val untilRule: AdminBulkUntilRule? = null,
    val detailBuilder: (context: AdminBulkTimedContext, effective: Long) -> String,
    val apply: suspend (
        service: UserDispositionService,
        actorId: String,
        context: AdminBulkTimedContext,
        detailFor: (Long) -> String,
    ) -> BulkDispositionResult,
    val revokeEffect: AdminBulkRevokeEffect? = null,
    val afterApply: suspend (
        sessionService: SessionService,
        updated: List<String>,
        context: AdminBulkTimedContext,
    ) -> Unit = { _, _, _ -> },
    val responseShape: AdminBulkTimedResponseShape,
)

internal fun AdminBulkTimedResponseShape.buildResponse(
    updated: List<String>,
    skipped: List<String>,
    context: AdminBulkTimedContext,
): JsonObject = buildJsonObject {
    put("ok", true)
    when (this@buildResponse) {
        AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL_AND_DAYS -> {
            putJsonElement("updated", updated)
            putJsonElement("skipped", skipped)
            put("until", context.until)
            put("days", requireNotNull(context.days))
            put("count", updated.size)
        }
        AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL -> {
            putJsonElement("updated", updated)
            putJsonElement("skipped", skipped)
            put("until", context.until)
            put("count", updated.size)
        }
        AdminBulkTimedResponseShape.UPDATED_WITH_COUNT_AND_SUSPENDED_UNTIL -> {
            putJsonElement("updated", updated)
            putJsonElement("skipped", skipped)
            put("count", updated.size)
            put("suspendedUntil", context.until)
        }
        AdminBulkTimedResponseShape.BANNED_WITH_UNTIL -> {
            putJsonElement("banned", updated)
            putJsonElement("skipped", skipped)
            put("until", context.until)
            put("count", updated.size)
        }
    }
}

private fun defaultApply(
    serviceOp: AdminBulkTimedServiceOp,
    field: UserDispositionField,
    auditAction: String,
): suspend (UserDispositionService, String, AdminBulkTimedContext, (Long) -> String) -> BulkDispositionResult =
    when (serviceOp) {
        AdminBulkTimedServiceOp.EXTEND -> { service, actorId, ctx, detailFor ->
            service.bulkExtend(actorId, ctx.ids, field, ctx.until, auditAction, detailFor)
        }
        AdminBulkTimedServiceOp.SET -> { service, actorId, ctx, detailFor ->
            service.bulkSet(actorId, ctx.ids, field, ctx.until, auditAction, detailFor)
        }
    }

private fun defaultAfterApply(
    revokeEffect: AdminBulkRevokeEffect?,
): suspend (SessionService, List<String>, AdminBulkTimedContext) -> Unit =
    if (revokeEffect == null) {
        { _, _, _ -> }
    } else {
        { sessionService, updated, ctx ->
            if (revokeEffect.shouldRevoke(ctx)) {
                updated.forEach { id ->
                    sessionService.revokeAllUserSessions(id)
                    bestEffortAdminDisconnect { disconnectUserSessions(id, revokeEffect.disconnectReason) }
                }
            }
        }
    }

private fun timedSpec(
    path: String,
    mode: AdminBulkTimedMode,
    parseOrder: AdminBulkTimedParseOrder,
    field: UserDispositionField,
    serviceOp: AdminBulkTimedServiceOp,
    auditAction: String,
    daysRule: AdminBulkDaysRule? = null,
    untilRule: AdminBulkUntilRule? = null,
    detailBuilder: (AdminBulkTimedContext, Long) -> String,
    revokeEffect: AdminBulkRevokeEffect? = null,
    responseShape: AdminBulkTimedResponseShape,
): AdminBulkTimedSpec = AdminBulkTimedSpec(
    path = path,
    mode = mode,
    parseOrder = parseOrder,
    field = field,
    serviceOp = serviceOp,
    auditAction = auditAction,
    daysRule = daysRule,
    untilRule = untilRule,
    detailBuilder = detailBuilder,
    apply = defaultApply(serviceOp, field, auditAction),
    revokeEffect = revokeEffect,
    afterApply = defaultAfterApply(revokeEffect),
    responseShape = responseShape,
)

/** 管理后台定时/按天批量处置路由表（7 条）。 */
internal val ADMIN_BULK_TIMED_ROUTES: List<AdminBulkTimedSpec> = listOf(
    // 1. 批量禁发消息（按天）：先解析 days 再解析 ids；detail 使用空格分隔。
    timedSpec(
        path = "/users/bulk-message-restrict-days",
        mode = AdminBulkTimedMode.DAYS,
        parseOrder = AdminBulkTimedParseOrder.DAYS_THEN_IDS,
        field = UserDispositionField.MESSAGE,
        serviceOp = AdminBulkTimedServiceOp.EXTEND,
        auditAction = "ADMIN_BULK_MSG_RESTRICT_DAYS",
        daysRule = AdminBulkDaysRule(
            minDays = 1,
            maxDays = DispositionService.MAX_MESSAGE_RESTRICT_DAYS,
        ),
        detailBuilder = { ctx, e -> "days=${requireNotNull(ctx.days)} until=$e" },
        responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL_AND_DAYS,
    ),
    // 2. 批量禁发消息（按截止时间）：先解析 ids 再解析 until/untilMs，负数钳制为 0 后校验。
    timedSpec(
        path = "/users/bulk-set-message-restrict-until",
        mode = AdminBulkTimedMode.UNTIL,
        parseOrder = AdminBulkTimedParseOrder.IDS_THEN_UNTIL,
        field = UserDispositionField.MESSAGE,
        serviceOp = AdminBulkTimedServiceOp.SET,
        auditAction = "ADMIN_BULK_SET_MSG_RESTRICT_UNTIL",
        untilRule = AdminBulkUntilRule(
            keys = listOf("until", "untilMs"),
            coerceNegativeToZero = true,
            maxOffsetMs = DispositionService.MAX_MESSAGE_RESTRICT_DAYS * 86_400_000L,
            errorMessage = "禁发消息截止时间无效",
            isInvalid = { until, now, max -> until > now + max || (until in 1..now) },
        ),
        detailBuilder = { ctx, _ -> "until=${ctx.until}" },
        responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL,
    ),
    // 3. 批量停权（按天）：上限保持原硬编码 365；先解析 ids 再解析 days；无条件吊销会话。
    timedSpec(
        path = "/users/bulk-suspend-days",
        mode = AdminBulkTimedMode.DAYS,
        parseOrder = AdminBulkTimedParseOrder.IDS_THEN_DAYS,
        field = UserDispositionField.SUSPEND,
        serviceOp = AdminBulkTimedServiceOp.EXTEND,
        auditAction = "ADMIN_BULK_SUSPEND_DAYS",
        daysRule = AdminBulkDaysRule(
            minDays = 1,
            maxDays = 365,
        ),
        detailBuilder = { ctx, e -> "days=${requireNotNull(ctx.days)};until=$e" },
        revokeEffect = AdminBulkRevokeEffect(disconnectReason = "admin bulk suspend days"),
        responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL_AND_DAYS,
    ),
    // 4. 批量停权（按截止时间）：先解析 suspendedUntil/until 并校验，再解析 ids；仅 until > now 时吊销会话。
    timedSpec(
        path = "/users/bulk-set-suspend-until",
        mode = AdminBulkTimedMode.UNTIL,
        parseOrder = AdminBulkTimedParseOrder.UNTIL_THEN_IDS,
        field = UserDispositionField.SUSPEND,
        serviceOp = AdminBulkTimedServiceOp.SET,
        auditAction = "ADMIN_BULK_SET_SUSPEND_UNTIL",
        untilRule = AdminBulkUntilRule(
            keys = listOf("suspendedUntil", "until"),
            coerceNegativeToZero = false,
            maxOffsetMs = MAX_ADMIN_SUSPEND_MS,
            errorMessage = "suspendedUntil invalid",
            isInvalid = { until, now, max -> until < 0L || until > now + max || (until in 1..now) },
        ),
        detailBuilder = { ctx, _ -> "until=${ctx.until}" },
        revokeEffect = AdminBulkRevokeEffect(
            disconnectReason = "admin bulk suspend until",
            shouldRevoke = { ctx -> ctx.until > ctx.now },
        ),
        responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_COUNT_AND_SUSPENDED_UNTIL,
    ),
    // 5. 批量禁发动态（按天，允许 0 天解除）。
    timedSpec(
        path = "/users/bulk-post-restrict",
        mode = AdminBulkTimedMode.DAYS,
        parseOrder = AdminBulkTimedParseOrder.IDS_THEN_DAYS,
        field = UserDispositionField.POST,
        serviceOp = AdminBulkTimedServiceOp.EXTEND,
        auditAction = "ADMIN_BULK_POST_RESTRICT",
        daysRule = AdminBulkDaysRule(
            minDays = 0,
            maxDays = DispositionService.MAX_POST_RESTRICT_DAYS,
        ),
        detailBuilder = { ctx, e -> "days=${requireNotNull(ctx.days)};until=$e" },
        responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL_AND_DAYS,
    ),
    // 6. 批量禁发消息（按天，允许 0 天解除；响应不含 days）。
    timedSpec(
        path = "/users/bulk-message-restrict",
        mode = AdminBulkTimedMode.DAYS,
        parseOrder = AdminBulkTimedParseOrder.IDS_THEN_DAYS,
        field = UserDispositionField.MESSAGE,
        serviceOp = AdminBulkTimedServiceOp.EXTEND,
        auditAction = "ADMIN_BULK_MESSAGE_RESTRICT",
        daysRule = AdminBulkDaysRule(
            minDays = 0,
            maxDays = DispositionService.MAX_MESSAGE_RESTRICT_DAYS,
        ),
        detailBuilder = { ctx, e -> "days=${requireNotNull(ctx.days)};until=$e" },
        responseShape = AdminBulkTimedResponseShape.UPDATED_WITH_UNTIL,
    ),
    // 7. 批量封禁（按天）：含 reasonCode 解析；detail 写 days+reason；无条件吊销会话；响应键用 banned。
    timedSpec(
        path = "/users/bulk-ban",
        mode = AdminBulkTimedMode.DAYS,
        parseOrder = AdminBulkTimedParseOrder.IDS_THEN_DAYS,
        field = UserDispositionField.SUSPEND,
        serviceOp = AdminBulkTimedServiceOp.EXTEND,
        auditAction = "ADMIN_BULK_BAN",
        daysRule = AdminBulkDaysRule(
            minDays = 1,
            maxDays = DispositionService.MAX_BAN_DAYS,
            parseReasonCode = true,
        ),
        detailBuilder = { ctx, _ -> "days=${requireNotNull(ctx.days)};reason=${requireNotNull(ctx.reasonCode)}" },
        revokeEffect = AdminBulkRevokeEffect(disconnectReason = "admin bulk ban"),
        responseShape = AdminBulkTimedResponseShape.BANNED_WITH_UNTIL,
    ),
)

private fun validateTimedSpec(spec: AdminBulkTimedSpec) {
    when (spec.mode) {
        AdminBulkTimedMode.DAYS -> {
            requireNotNull(spec.daysRule) { "daysRule required for DAYS bulk timed route ${spec.path}" }
            require(spec.untilRule == null) { "untilRule must be null for DAYS bulk timed route ${spec.path}" }
            require(
                spec.parseOrder == AdminBulkTimedParseOrder.DAYS_THEN_IDS ||
                    spec.parseOrder == AdminBulkTimedParseOrder.IDS_THEN_DAYS
            ) { "invalid parseOrder ${spec.parseOrder} for DAYS bulk timed route ${spec.path}" }
        }
        AdminBulkTimedMode.UNTIL -> {
            requireNotNull(spec.untilRule) { "untilRule required for UNTIL bulk timed route ${spec.path}" }
            require(spec.daysRule == null) { "daysRule must be null for UNTIL bulk timed route ${spec.path}" }
            require(
                spec.parseOrder == AdminBulkTimedParseOrder.IDS_THEN_UNTIL ||
                    spec.parseOrder == AdminBulkTimedParseOrder.UNTIL_THEN_IDS
            ) { "invalid parseOrder ${spec.parseOrder} for UNTIL bulk timed route ${spec.path}" }
        }
    }
}

/** 统一注册管理后台定时/按天批量处置路由，逐条按 spec 保持原有行为与副作用。 */
internal fun Route.configureAdminBulkTimedRoutes(
    userDispositionService: UserDispositionService,
    sessionService: SessionService,
    specs: List<AdminBulkTimedSpec> = ADMIN_BULK_TIMED_ROUTES,
) {
    specs.forEach { spec ->
        validateTimedSpec(spec)
        post(spec.path) {
            if (!call.isAdminUser()) return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
            val actorId = call.requireUserId()
            val body = runCatching { call.receiveBoundedText(MAX_ADMIN_JSON_BODY_CHARS) }.getOrNull().orEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val context = when (spec.parseOrder) {
                AdminBulkTimedParseOrder.DAYS_THEN_IDS -> {
                    val rule = requireNotNull(spec.daysRule)
                    val days = parseAdminBulkDays(obj, rule.minDays, rule.maxDays)
                    val ids = parseAdminIds(obj)
                    val reasonCode = if (rule.parseReasonCode) parseAdminBulkReasonCode(obj) else null
                    if (ids.isEmpty()) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("userIds required"))
                    val now = System.currentTimeMillis()
                    val until = if (days <= 0) 0L else now + days * 86_400_000L
                    AdminBulkTimedContext(ids = ids, days = days, until = until, now = now, reasonCode = reasonCode)
                }
                AdminBulkTimedParseOrder.IDS_THEN_DAYS -> {
                    val rule = requireNotNull(spec.daysRule)
                    val ids = parseAdminIds(obj)
                    val days = parseAdminBulkDays(obj, rule.minDays, rule.maxDays)
                    val reasonCode = if (rule.parseReasonCode) parseAdminBulkReasonCode(obj) else null
                    if (ids.isEmpty()) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("userIds required"))
                    val now = System.currentTimeMillis()
                    val until = if (days <= 0) 0L else now + days * 86_400_000L
                    AdminBulkTimedContext(ids = ids, days = days, until = until, now = now, reasonCode = reasonCode)
                }
                AdminBulkTimedParseOrder.IDS_THEN_UNTIL -> {
                    val rule = requireNotNull(spec.untilRule)
                    val ids = parseAdminIds(obj)
                    val rawUntil = parseAdminBulkTimestampMs(obj, *rule.keys.toTypedArray())
                    val until = if (rule.coerceNegativeToZero) rawUntil.coerceAtLeast(0L) else rawUntil
                    val now = System.currentTimeMillis()
                    if (rule.isInvalid(until, now, rule.maxOffsetMs)) {
                        return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(rule.errorMessage))
                    }
                    if (ids.isEmpty()) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("userIds required"))
                    AdminBulkTimedContext(ids = ids, until = until, now = now)
                }
                AdminBulkTimedParseOrder.UNTIL_THEN_IDS -> {
                    val rule = requireNotNull(spec.untilRule)
                    val rawUntil = parseAdminBulkTimestampMs(obj, *rule.keys.toTypedArray())
                    val until = if (rule.coerceNegativeToZero) rawUntil.coerceAtLeast(0L) else rawUntil
                    val now = System.currentTimeMillis()
                    if (rule.isInvalid(until, now, rule.maxOffsetMs)) {
                        return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(rule.errorMessage))
                    }
                    val ids = parseAdminIds(obj)
                    if (ids.isEmpty()) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("userIds required"))
                    AdminBulkTimedContext(ids = ids, until = until, now = now)
                }
            }
            val result = spec.apply(userDispositionService, actorId, context) { effective ->
                spec.detailBuilder(context, effective)
            }
            val updated = result.updated
            val skipped = result.skipped
            spec.afterApply(sessionService, updated, context)
            call.respond(spec.responseShape.buildResponse(updated, skipped, context))
        }
    }
}
