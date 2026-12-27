package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.AdminExportRepository
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.service.AdminExportService
import com.maodouchat.server.service.CsvExport
import com.maodouchat.server.service.blockedUsersCsv
import com.maodouchat.server.service.botCommandStatsCsv
import com.maodouchat.server.service.botsCsv
import com.maodouchat.server.service.chatSettingsCsv
import com.maodouchat.server.service.chatsCsv
import com.maodouchat.server.service.csvCell
import com.maodouchat.server.service.disappearingChatsCsv
import com.maodouchat.server.service.friendshipsCsv
import com.maodouchat.server.service.groupInvitesCsv
import com.maodouchat.server.service.identityUsersCsv
import com.maodouchat.server.service.messageStatsCsv
import com.maodouchat.server.service.moderationAuditCsv
import com.maodouchat.server.service.mutedChatsCsv
import com.maodouchat.server.service.onlinePresenceCsv
import com.maodouchat.server.service.pinnedMessagesCsv
import com.maodouchat.server.service.pollVotesCsv
import com.maodouchat.server.service.pollsCsv
import com.maodouchat.server.service.privacyFlagsCsv
import com.maodouchat.server.service.pushTokensCsv
import com.maodouchat.server.service.reportsCsv
import com.maodouchat.server.service.reportsMetaCsv
import com.maodouchat.server.service.restrictedUsersCsv
import com.maodouchat.server.service.riskEventsCsv
import com.maodouchat.server.service.sessionsSummaryCsv
import com.maodouchat.server.service.totpUsersCsv
import com.maodouchat.server.service.usersCsv
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/** 导出路由的 limit 缺省值与上限约束。 */
internal data class AdminCsvExportLimit(
    val defaultLimit: Int,
    val maxLimit: Int,
) {
    init {
        require(defaultLimit > 0) { "defaultLimit must be positive: $defaultLimit" }
        require(maxLimit >= defaultLimit) { "maxLimit ($maxLimit) must be >= defaultLimit ($defaultLimit)" }
    }
}

/** 表驱动 CSV 导出路由的运行时依赖。 */
internal class AdminCsvExportContext(
    val exportService: AdminExportService,
    val onlineUserIds: () -> List<String> = ConnectionRegistry::onlineUserIds,
)

/** 单条管理后台 CSV 导出路由的声明式定义。 */
internal data class AdminCsvExportSpec(
    val path: String,
    val filenamePrefix: String,
    val forbiddenMessage: String = "forbidden",
    val limit: AdminCsvExportLimit? = AdminCsvExportLimit(5000, 20000),
    val auditAction: String? = null,
    val timestampedFilename: Boolean = false,
    val load: suspend (AdminCsvExportContext, Int?) -> CsvExport,
) {
    init {
        require(path.startsWith("/") && path.endsWith("-export")) {
            "Admin CSV export path must start with '/' and end with '-export': $path"
        }
        require(
            filenamePrefix.isNotBlank() &&
                !filenamePrefix.contains('"') &&
                !filenamePrefix.contains('/') &&
                !filenamePrefix.contains('\\'),
        ) {
            "Invalid CSV export filenamePrefix: $filenamePrefix"
        }
        require(forbiddenMessage.isNotBlank()) { "forbiddenMessage must not be blank for $path" }
        require(auditAction == null || auditAction.isNotBlank()) { "auditAction must not be blank for $path" }
    }
}

/** 校验导出路由表的路径、文件名与审计动作唯一性。 */
internal fun validateAdminCsvExportSpecs(specs: List<AdminCsvExportSpec>) {
    val seenPaths = mutableSetOf<String>()
    val seenFilenames = mutableSetOf<String>()
    val seenAuditActions = mutableSetOf<String>()
    specs.forEach { spec ->
        require(seenPaths.add(spec.path)) { "Duplicate admin CSV export path: ${spec.path}" }
        require(seenFilenames.add(spec.filenamePrefix)) {
            "Duplicate admin CSV export filenamePrefix: ${spec.filenamePrefix}"
        }
        spec.auditAction?.let { action ->
            require(seenAuditActions.add(action)) { "Duplicate admin CSV export auditAction: $action" }
        }
    }
}

/** 生成导出响应的 CSV 文件名，逐字保持是否附带时间戳的原有契约。 */
internal fun buildAdminCsvExportFilename(
    spec: AdminCsvExportSpec,
    nowMs: Long = System.currentTimeMillis(),
): String = if (spec.timestampedFilename) {
    "${spec.filenamePrefix}-$nowMs.csv"
} else {
    "${spec.filenamePrefix}.csv"
}

private fun buildOnlineUsersCsv(onlineUserIds: () -> List<String>): CsvExport {
    val online = try {
        onlineUserIds()
    } catch (_: Exception) {
        emptyList()
    }
    val body = buildString {
        appendLine("userId,online")
        online.forEach { appendLine(listOf(csvCell(it), csvCell(1)).joinToString(",")) }
    }
    return CsvExport(body = body, rowCount = online.size)
}

private fun limitedCsvSpec(
    path: String,
    filenamePrefix: String,
    forbiddenMessage: String = "forbidden",
    defaultLimit: Int = 5000,
    maxLimit: Int = 20000,
    auditAction: String? = null,
    timestampedFilename: Boolean = false,
    load: suspend (AdminExportService, Int) -> CsvExport,
): AdminCsvExportSpec = AdminCsvExportSpec(
    path = path,
    filenamePrefix = filenamePrefix,
    forbiddenMessage = forbiddenMessage,
    limit = AdminCsvExportLimit(defaultLimit = defaultLimit, maxLimit = maxLimit),
    auditAction = auditAction,
    timestampedFilename = timestampedFilename,
    load = { ctx, limit -> load(ctx.exportService, requireNotNull(limit)) },
)

/** 管理后台同构 CSV 导出路由表（26 条，逐字保持鉴权文案、limit 档位、审计动作与文件名规则）。 */
internal val ADMIN_CSV_EXPORT_ROUTES: List<AdminCsvExportSpec> = listOf(
    AdminCsvExportSpec(
        path = "/message-stats-export",
        filenamePrefix = "maodouchat-message-stats",
        limit = null,
        timestampedFilename = true,
        load = { ctx, _ -> ctx.exportService.messageStatsCsv() },
    ),
    limitedCsvSpec(
        path = "/chats-export",
        filenamePrefix = "maodouchat-chats",
        defaultLimit = 2000,
        maxLimit = 10000,
        timestampedFilename = true,
        load = { service, limit -> service.chatsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/polls-export",
        filenamePrefix = "maodouchat-polls",
        defaultLimit = 2000,
        maxLimit = 10000,
        timestampedFilename = true,
        load = { service, limit -> service.pollsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/poll-votes-export",
        filenamePrefix = "maodouchat-poll-votes",
        auditAction = "poll_votes_export",
        load = { service, limit -> service.pollVotesCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/pinned-messages-export",
        filenamePrefix = "maodouchat-pinned-messages",
        auditAction = "pinned_messages_export",
        load = { service, limit -> service.pinnedMessagesCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/reports-export",
        filenamePrefix = "maodouchat-reports",
        forbiddenMessage = "需要管理员权限",
        defaultLimit = 2000,
        maxLimit = 10000,
        auditAction = "reports_export",
        load = { service, limit -> service.reportsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/reports-meta-export",
        filenamePrefix = "maodouchat-reports-meta",
        auditAction = "reports_meta_export",
        load = { service, limit -> service.reportsMetaCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/risk-events-export",
        filenamePrefix = "maodouchat-risk-events",
        forbiddenMessage = "需要管理员权限",
        defaultLimit = 2000,
        maxLimit = 10000,
        auditAction = "risk_events_export",
        load = { service, limit -> service.riskEventsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/moderation-audit-export",
        filenamePrefix = "maodouchat-moderation-audit",
        forbiddenMessage = "需要管理员权限",
        defaultLimit = 2000,
        maxLimit = 10000,
        auditAction = "moderation_audit_export",
        load = { service, limit -> service.moderationAuditCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/restricted-users-export",
        filenamePrefix = "maodouchat-restricted-users",
        auditAction = "restricted_users_export",
        load = { service, limit -> service.restrictedUsersCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/bot-command-stats-export",
        filenamePrefix = "maodouchat-bot-command-stats",
        auditAction = "bot_command_stats_export",
        load = { service, limit -> service.botCommandStatsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/chat-settings-export",
        filenamePrefix = "maodouchat-chat-settings",
        auditAction = "chat_settings_export",
        load = { service, limit -> service.chatSettingsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/disappearing-chats-export",
        filenamePrefix = "maodouchat-disappearing-chats",
        auditAction = "disappearing_chats_export",
        load = { service, limit -> service.disappearingChatsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/muted-chats-export",
        filenamePrefix = "maodouchat-muted-chats",
        auditAction = "muted_chats_export",
        load = { service, limit -> service.mutedChatsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/group-invites-export",
        filenamePrefix = "maodouchat-group-invites",
        auditAction = "group_invites_export",
        load = { service, limit -> service.groupInvitesCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/push-tokens-export",
        filenamePrefix = "maodouchat-push-tokens",
        forbiddenMessage = "需要管理员权限",
        auditAction = "push_tokens_export",
        load = { service, limit -> service.pushTokensCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/users-export",
        filenamePrefix = "maodouchat-users",
        timestampedFilename = true,
        load = { service, limit -> service.usersCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/bots-export",
        filenamePrefix = "maodouchat-bots",
        defaultLimit = 2000,
        maxLimit = 20000,
        timestampedFilename = true,
        load = { service, limit -> service.botsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/identity-users-export",
        filenamePrefix = "maodouchat-identity-users",
        auditAction = "identity_users_export",
        load = { service, limit -> service.identityUsersCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/totp-users-export",
        filenamePrefix = "maodouchat-totp-users",
        auditAction = "totp_users_export",
        load = { service, limit -> service.totpUsersCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/friends-export",
        filenamePrefix = "maodouchat-friends",
        auditAction = "friends_export",
        load = { service, limit -> service.friendshipsCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/blocks-export",
        filenamePrefix = "maodouchat-blocks",
        auditAction = "blocks_export",
        load = { service, limit -> service.blockedUsersCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/privacy-flags-export",
        filenamePrefix = "maodouchat-privacy-flags",
        auditAction = "privacy_flags_export",
        load = { service, limit -> service.privacyFlagsCsv(limit) },
    ),
    AdminCsvExportSpec(
        path = "/online-export",
        filenamePrefix = "maodouchat-online",
        forbiddenMessage = "需要管理员权限",
        limit = null,
        auditAction = "online_export",
        load = { ctx, _ -> buildOnlineUsersCsv(ctx.onlineUserIds) },
    ),
    limitedCsvSpec(
        path = "/sessions-summary-export",
        filenamePrefix = "maodouchat-sessions-summary",
        forbiddenMessage = "需要管理员权限",
        auditAction = "sessions_summary_export",
        load = { service, limit -> service.sessionsSummaryCsv(limit) },
    ),
    limitedCsvSpec(
        path = "/online-presence-export",
        filenamePrefix = "maodouchat-online-presence",
        auditAction = "online_presence_export",
        load = { service, limit -> service.onlinePresenceCsv(limit) },
    ),
)

/** 统一注册管理后台 CSV 导出路由。 */
internal fun Route.configureAdminCsvExportTableRoutes(
    authTokenRepo: AuthTokenRepository,
    exportService: AdminExportService = AdminExportService(AdminExportRepository(authTokenRepo)),
    specs: List<AdminCsvExportSpec> = ADMIN_CSV_EXPORT_ROUTES,
    onlineUserIds: () -> List<String> = ConnectionRegistry::onlineUserIds,
    recordAudit: suspend (actorId: String, action: String, detail: String) -> Unit = ::recordAdminAudit,
    clock: () -> Long = System::currentTimeMillis,
) {
    validateAdminCsvExportSpecs(specs)
    val context = AdminCsvExportContext(
        exportService = exportService,
        onlineUserIds = onlineUserIds,
    )
    specs.forEach { spec ->
        get(spec.path) {
            if (!call.isAdminUser()) {
                return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse(spec.forbiddenMessage))
            }
            val adminId = if (spec.auditAction != null) call.requireUserId() else null
            val limit = spec.limit?.let { parseExportLimit(call.request.queryParameters, it.defaultLimit, it.maxLimit) }
            val export = spec.load(context, limit)
            if (spec.auditAction != null && adminId != null) {
                recordAudit(adminId, spec.auditAction, "count=${export.rowCount}")
            }
            call.response.header(
                HttpHeaders.ContentDisposition,
                "attachment; filename=\"${buildAdminCsvExportFilename(spec, clock())}\"",
            )
            call.respondText(export.body, ContentType.Text.CSV)
        }
    }
}
