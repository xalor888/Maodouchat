package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotRestrictChatMemberFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSetChatPermissionsFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotUnbanChatMemberFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotRestrictChatMemberFields
import com.maodouchat.server.plugins.bot.parse.parseBotSetChatPermissionsFields
import com.maodouchat.server.plugins.bot.parse.parseBotUnbanChatMemberFields

import com.maodouchat.server.model.ChatType
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.GroupInvitationService
import com.maodouchat.server.service.GroupMembershipService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.maxGroupSize
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_MEMBER_MODERATION_PREFIX = "/api/bot/"

/** 归一化后的 Bot 成员处置请求字段（纯数据，便于单测直接断言）。 */
internal data class BotMemberModerationFields(
    val chatId: String,
    val userId: String? = null,
    val canSend: Boolean? = null,
    val until: Long = 0L,
)

/** 单次 Bot 成员处置变动的返回结果，供共享前缀 `logCommand` 之后的 `respond` 使用。 */
internal data class BotMemberModerationOutcome(
    val result: GroupMemberMutationResult,
    val effectiveUntil: Long = 0L,
    val chatType: String? = null,
    val addedUserIds: List<String> = emptyList(),
    val membersUpdated: Int = 0,
)

/** 单次 Bot 成员处置请求的执行上下文（共享前缀校验完成后传给 spec 的 mutate / respond）。 */
internal class BotMemberModerationContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val fields: BotMemberModerationFields,
    val groupMembershipService: GroupMembershipService? = null,
    val groupModerationRepo: GroupModerationRepository? = null,
    val groupInvitationService: GroupInvitationService? = null,
    val conversationParticipantRepo: ConversationParticipantRepository,
    val conversationQueryRepo: ConversationQueryRepository,
    val json: Json,
) {
    val chatId: String get() = fields.chatId
}

/** 共享前缀的 Bot 成员处置（POST）路由声明式规格。 */
internal data class BotMemberModerationSpec(
    val path: String,
    val command: String,
    val parse: (JsonObject) -> BotMemberModerationFields?,
    val missingError: String,
    val mutate: suspend (BotMemberModerationContext) -> BotMemberModerationOutcome,
    val respond: suspend (BotMemberModerationContext, BotMemberModerationOutcome) -> Unit,
) {
    init {
        require(path.startsWith(BOT_MEMBER_MODERATION_PREFIX)) {
            "Bot member moderation path must start with $BOT_MEMBER_MODERATION_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot member moderation command must not be blank: $path"
        }
        require(missingError.isNotBlank()) {
            "Bot member moderation missingError must not be blank: $path"
        }
    }
}

/**
 * 共享前缀的 Bot 成员处置 POST 路由总表（Batch 36，3 条）：
 * `restrictChatMember`、`unbanChatMember`、`setChatPermissions`。
 *
 * 共享前缀（逐字保留原行为；3 条均无路由层 `isBotDeliverable` 预检，而是在仓储/服务调用时按原口径传参）：
 * `requireRateLimitedBot(botSendRateLimiter)` →
 * `receiveBoundedTextOrEmpty()` →
 * `requireJsonObjectOr400(body)` →
 * `spec.parse(obj)`（失败 → 400 `spec.missingError`）→
 * `isParticipant(fields.chatId, bot.id)`（否 → 403 `"bot not in chat"`）→
 * `spec.mutate(ctx)` →
 * `BotRepository.logCommand(bot.id, fields.chatId, fields.userId, spec.command)` →
 * `spec.respond(ctx, outcome)`。
 *
 * 差异摘要（必须逐字保留）：
 * - `restrictChatMember`：400 `"chatId/userId required"`；`until` 钳位至 `[0, now+30d]`；
 *   `updateMemberMute(..., requireBotDeliverable = true)`；logCommand 传 `userId`；
 *   失败 403 `"restrict failed: $mutation"`；通知 `"MEMBER_MUTED"`；
 *   响应键序 `ok`, `userId`, `mutedUntil`。
 * - `unbanChatMember`：400 `"chatId/userId required"`；CHANNEL 调 `addMembers(..., requireBotDeliverable = true)`，
 *   其余调 `inviteMembers(...)`（无 `requireBotDeliverable` 参数）；logCommand 传 `userId`；
 *   失败 403 `"unban failed: $mutation"`；仅 CHANNEL 通知 `"MEMBER_ADDED"`；
 *   响应键序 `ok`, `userId`, `readded`, `invited`, `added`。
 * - `setChatPermissions`：400 `"chatId/canSendMessages required"`；过滤掉 `bot.id` 后非空则
 *   `updateMembersMute(..., requireBotDeliverable = true)`；logCommand 第 3 参传 `null`；
 *   失败 403 `"set permissions failed: ${bulkMutation.result}"`；仅 `changed > 0` 通知 `"CHAT_PERMISSIONS"`；
 *   响应键序 `ok`, `chatId`, `canSendMessages`, `muteUntil`, `membersUpdated`。
 */
internal val BOT_MEMBER_MODERATION_TABLE: List<BotMemberModerationSpec> = listOf(
    // 原 BotMemberRestrictMuteRoutes.kt
    BotMemberModerationSpec(
        path = "/api/bot/restrictChatMember",
        command = "restrictChatMember",
        parse = { obj ->
            when (val parsed = parseBotRestrictChatMemberFields(obj)) {
                is BotRestrictChatMemberFieldsResult.Ok -> BotMemberModerationFields(
                    chatId = parsed.fields.chatId,
                    userId = parsed.fields.userId,
                    until = parsed.fields.until,
                )
                BotRestrictChatMemberFieldsResult.Invalid -> null
            }
        },
        missingError = "chatId/userId required",
        mutate = { ctx ->
            val groupModerationRepo = requireNotNull(ctx.groupModerationRepo) {
                "groupModerationRepo required for restrictChatMember"
            }
            val userId = requireNotNull(ctx.fields.userId) {
                "restrictChatMember requires parsed userId"
            }
            // 与用户端 mute 路由一致，禁言时长上限 30 天（此前 bot 可无限期禁言）
            var until = ctx.fields.until
            val nowMs = System.currentTimeMillis()
            if (until > 0L) {
                if (until <= nowMs) until = 0L
                else if (until > nowMs + MAX_MUTE_DURATION_MS) until = nowMs + MAX_MUTE_DURATION_MS
            }
            // Promote bot role temporarily for mute: treat bot as ADMIN if owner invited as member
            // Use owner path: if bot role is MEMBER, still try mute only when bot is elevated — promote on invite.
            val mutation = groupModerationRepo.updateMemberMute(
                chatId = ctx.chatId,
                actorId = ctx.bot.id,
                targetUserId = userId,
                mutedUntil = until,
                requireBotDeliverable = true,
            )
            BotMemberModerationOutcome(
                result = mutation,
                effectiveUntil = until,
            )
        },
        respond = { ctx, outcome ->
            val userId = requireNotNull(ctx.fields.userId) {
                "restrictChatMember requires parsed userId"
            }
            if (outcome.result != GroupMemberMutationResult.UPDATED) {
                ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("restrict failed: ${outcome.result}"))
            } else {
                notifyGroupRevisionChanged(
                    ctx.conversationQueryRepo,
                    ctx.conversationParticipantRepo,
                    ctx.json,
                    ctx.chatId,
                    "MEMBER_MUTED",
                    ctx.bot.id,
                    userId,
                )
                ctx.call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("userId", userId)
                        put("mutedUntil", outcome.effectiveUntil)
                    },
                )
            }
        },
    ),
    // 原 BotMemberRestrictBanRoutes.kt
    BotMemberModerationSpec(
        path = "/api/bot/unbanChatMember",
        command = "unbanChatMember",
        parse = { obj ->
            when (val parsed = parseBotUnbanChatMemberFields(obj)) {
                is BotUnbanChatMemberFieldsResult.Ok -> BotMemberModerationFields(
                    chatId = parsed.fields.chatId,
                    userId = parsed.fields.userId,
                )
                BotUnbanChatMemberFieldsResult.Invalid -> null
            }
        },
        missingError = "chatId/userId required",
        mutate = { ctx ->
            val groupMembershipService = requireNotNull(ctx.groupMembershipService) {
                "groupMembershipService required for unbanChatMember"
            }
            val groupInvitationService = requireNotNull(ctx.groupInvitationService) {
                "groupInvitationService required for unbanChatMember"
            }
            val userId = requireNotNull(ctx.fields.userId) {
                "unbanChatMember requires parsed userId"
            }
            val maxMembers = try {
                RuntimeConfigService.maxGroupSize()
            } catch (_: Exception) { 200 }
            val chatType = ctx.conversationParticipantRepo.chatType(ctx.chatId)
            val addedUserIds: List<String>
            val mutation: GroupMemberMutationResult
            if (chatType == ChatType.CHANNEL) {
                val addCommit = groupMembershipService.addMembers(
                    chatId = ctx.chatId,
                    actorId = ctx.bot.id,
                    requestedUserIds = listOf(userId),
                    maxMembers = maxMembers,
                    requireBotDeliverable = true,
                )
                mutation = addCommit.result.result
                addedUserIds = addCommit.result.addedUserIds
            } else {
                val inviteResult = groupInvitationService.inviteMembers(
                    chatId = ctx.chatId,
                    actorId = ctx.bot.id,
                    requestedUserIds = listOf(userId),
                    maxMembers = maxMembers,
                )
                mutation = inviteResult.result
                addedUserIds = inviteResult.invitedUserIds
            }
            BotMemberModerationOutcome(
                result = mutation,
                chatType = chatType,
                addedUserIds = addedUserIds,
            )
        },
        respond = { ctx, outcome ->
            val userId = requireNotNull(ctx.fields.userId) {
                "unbanChatMember requires parsed userId"
            }
            if (outcome.result != GroupMemberMutationResult.UPDATED) {
                ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("unban failed: ${outcome.result}"))
            } else {
                if (outcome.chatType == ChatType.CHANNEL) {
                    notifyGroupRevisionChanged(
                        queryRepository = ctx.conversationQueryRepo,
                        participantRepository = ctx.conversationParticipantRepo,
                        json = ctx.json,
                        chatId = ctx.chatId,
                        reason = "MEMBER_ADDED",
                        actorId = ctx.bot.id,
                        targetUserId = userId,
                    )
                }
                ctx.call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("userId", userId)
                        put("readded", outcome.chatType == ChatType.CHANNEL)
                        put("invited", outcome.chatType != ChatType.CHANNEL)
                        putJsonElement("added", outcome.addedUserIds)
                    },
                )
            }
        },
    ),
    // 原 BotMediaGroupMemberRoleRoutes.kt
    BotMemberModerationSpec(
        path = "/api/bot/setChatPermissions",
        command = "setChatPermissions",
        parse = { obj ->
            when (val parsed = parseBotSetChatPermissionsFields(obj)) {
                is BotSetChatPermissionsFieldsResult.Ok -> BotMemberModerationFields(
                    chatId = parsed.fields.chatId,
                    canSend = parsed.fields.canSend,
                    until = parsed.fields.until,
                )
                BotSetChatPermissionsFieldsResult.Invalid -> null
            }
        },
        missingError = "chatId/canSendMessages required",
        mutate = { ctx ->
            val groupModerationRepo = requireNotNull(ctx.groupModerationRepo) {
                "groupModerationRepo required for setChatPermissions"
            }
            val canSend = requireNotNull(ctx.fields.canSend) {
                "setChatPermissions requires parsed canSend"
            }
            val until = ctx.fields.until
            // Group default: mute-all via member mute of non-admins is not stored as a single flag.
            // Approximate Telegram setChatPermissions by muting all non-admin members when canSend=false.
            val members = ctx.conversationParticipantRepo.participantIds(ctx.chatId)
            val now = System.currentTimeMillis()
            val muteUntil = if (canSend) 0L else {
                if (until > now) until.coerceAtMost(now + MAX_MUTE_DURATION_MS)
                else now + 24L * 3600_000L
            }
            // 一次事务批量静音非管理员成员（此前逐成员 isOwnerOrAdmin +
            // 独立事务静音 ≈5 次查询/人，500 人群 ≈2500 次）
            val nonBotMembers = members.filter { it != ctx.bot.id }
            val bulkMutation = if (nonBotMembers.isEmpty()) {
                GroupBulkMuteResult(GroupMemberMutationResult.UPDATED)
            } else {
                groupModerationRepo.updateMembersMute(
                    chatId = ctx.chatId,
                    actorId = ctx.bot.id,
                    targetUserIds = nonBotMembers,
                    mutedUntil = muteUntil,
                    requireBotDeliverable = true,
                )
            }
            BotMemberModerationOutcome(
                result = bulkMutation.result,
                effectiveUntil = muteUntil,
                membersUpdated = bulkMutation.updatedCount,
            )
        },
        respond = { ctx, outcome ->
            val canSend = requireNotNull(ctx.fields.canSend) {
                "setChatPermissions requires parsed canSend"
            }
            if (outcome.result != GroupMemberMutationResult.UPDATED) {
                ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("set permissions failed: ${outcome.result}"),
                )
            } else {
                val changed = outcome.membersUpdated
                if (changed > 0) {
                    notifyGroupRevisionChanged(
                        ctx.conversationQueryRepo,
                        ctx.conversationParticipantRepo,
                        ctx.json,
                        ctx.chatId,
                        "CHAT_PERMISSIONS",
                        ctx.bot.id,
                    )
                }
                ctx.call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("chatId", ctx.chatId)
                        put("canSendMessages", canSend)
                        put("muteUntil", outcome.effectiveUntil)
                        put("membersUpdated", changed)
                    },
                )
            }
        },
    ),
)

/** 统一注册 [specs] 声明的 Bot 成员处置 POST 路由（共享前缀逐字保留原行为）。 */
internal fun Route.configureBotMemberModerationTableRoutes(
    specs: List<BotMemberModerationSpec>,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    groupMembershipService: GroupMembershipService? = null,
    groupModerationRepo: GroupModerationRepository? = null,
    groupInvitationService: GroupInvitationService? = null,
) {
    specs.forEach { spec ->
        if (spec.command == "restrictChatMember") {
            requireNotNull(groupModerationRepo) { "groupModerationRepo required for ${spec.path}" }
        }
        if (spec.command == "unbanChatMember") {
            requireNotNull(groupMembershipService) { "groupMembershipService required for ${spec.path}" }
            requireNotNull(groupInvitationService) { "groupInvitationService required for ${spec.path}" }
        }
        if (spec.command == "setChatPermissions") {
            requireNotNull(groupModerationRepo) { "groupModerationRepo required for ${spec.path}" }
        }
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = spec.parse(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingError))
            if (!conversationParticipantRepo.isParticipant(fields.chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val ctx = BotMemberModerationContext(
                call = call,
                bot = bot,
                fields = fields,
                groupMembershipService = groupMembershipService,
                groupModerationRepo = groupModerationRepo,
                groupInvitationService = groupInvitationService,
                conversationParticipantRepo = conversationParticipantRepo,
                conversationQueryRepo = conversationQueryRepo,
                json = json,
            )
            val outcome = spec.mutate(ctx)
            BotRepository.logCommand(bot.id, fields.chatId, fields.userId, spec.command)
            spec.respond(ctx, outcome)
        }
    }
}
