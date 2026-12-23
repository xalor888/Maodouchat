package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotDemoteChatMemberFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotPromoteChatMemberFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotDemoteChatMemberFields
import com.maodouchat.server.plugins.bot.parse.parseBotPromoteChatMemberFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.GroupMemberMutationResult
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.GroupMembershipService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_MEMBER_ROLE_PREFIX = "/api/bot/"

/** 归一化后的 Bot 成员升降权解析结果（纯数据，便于单测直接断言）。 */
internal data class BotMemberRoleFields(
    val chatId: String,
    val userId: String,
    val role: String? = null,
)

/** 同构 Bot 成员升降权（POST）路由的声明式规格。 */
internal data class BotMemberRoleSpec(
    val path: String,
    val command: String,
    val parse: (JsonObject) -> BotMemberRoleFields?,
    val resolveRole: (BotMemberRoleFields) -> String,
    val failureError: (GroupMemberMutationResult) -> String,
    val notifyReason: String,
) {
    init {
        require(path.startsWith(BOT_MEMBER_ROLE_PREFIX)) {
            "Bot member role path must start with $BOT_MEMBER_ROLE_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot member role command must not be blank: $path"
        }
        require(notifyReason.isNotBlank()) {
            "Bot member role notifyReason must not be blank: $path"
        }
    }
}

/**
 * 同构 Bot 成员升降权路由总表（2 条：promoteChatMember / demoteChatMember）。
 *
 * 差异摘要（必须逐字保留）：
 * - `promoteChatMember`：command = `"promoteChatMember"`，role 来自 parse（`fields.role`），
 *   失败 403 文案 = `"role update failed: $result"`，通知 reason = `"ROLE_UPDATED"`。
 * - `demoteChatMember`：command = `"demoteChatMember"`，role 固定 `"MEMBER"`，
 *   失败 403 文案 = `"demote failed: $result"`，通知 reason = `"MEMBER_ROLE_CHANGED"`。
 */
internal val BOT_MEMBER_ROLE_TABLE: List<BotMemberRoleSpec> = listOf(
    // 原 BotMemberPromoteRoutes.kt
    BotMemberRoleSpec(
        path = "/api/bot/promoteChatMember",
        command = "promoteChatMember",
        parse = { obj ->
            when (val parsed = parseBotPromoteChatMemberFields(obj)) {
                is BotPromoteChatMemberFieldsResult.Ok -> BotMemberRoleFields(
                    chatId = parsed.fields.chatId,
                    userId = parsed.fields.userId,
                    role = parsed.fields.role,
                )
                BotPromoteChatMemberFieldsResult.Invalid -> null
            }
        },
        resolveRole = { fields ->
            requireNotNull(fields.role) { "promoteChatMember requires parsed role" }
        },
        failureError = { result -> "role update failed: $result" },
        notifyReason = "ROLE_UPDATED",
    ),
    // 原 BotMediaGroupMemberRoleRoutes.kt
    BotMemberRoleSpec(
        path = "/api/bot/demoteChatMember",
        command = "demoteChatMember",
        parse = { obj ->
            when (val parsed = parseBotDemoteChatMemberFields(obj)) {
                is BotDemoteChatMemberFieldsResult.Ok -> BotMemberRoleFields(
                    chatId = parsed.fields.chatId,
                    userId = parsed.fields.userId,
                )
                BotDemoteChatMemberFieldsResult.Invalid -> null
            }
        },
        resolveRole = { "MEMBER" },
        failureError = { result -> "demote failed: $result" },
        notifyReason = "MEMBER_ROLE_CHANGED",
    ),
)

/** 统一注册 [specs] 声明的 Bot 成员升降权路由（处理体逐字保留原行为，按 spec 渲染差异）。 */
internal fun Route.configureBotMemberRoleTableRoutes(
    specs: List<BotMemberRoleSpec>,
    groupMembershipService: GroupMembershipService,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = spec.parse(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("chatId/userId required"))
            val chatId = fields.chatId
            val userId = fields.userId
            val role = spec.resolveRole(fields)
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            // Only OWNER can change roles; bots invited as ADMIN cannot promote — require owner bot or use updateGroupMemberRoleAsOwner
            val commit = groupMembershipService.updateRole(
                chatId = chatId,
                ownerId = bot.id,
                targetUserId = userId,
                role = role,
                requireBotDeliverable = true,
            )
            BotRepository.logCommand(bot.id, chatId, userId, spec.command)
            if (commit.result != GroupMemberMutationResult.UPDATED) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(spec.failureError(commit.result)))
            }
            notifyGroupRevisionChangedWithData(
                json = json,
                chatId = chatId,
                reason = spec.notifyReason,
                actorId = bot.id,
                targetUserId = userId,
                memberRevision = commit.memberRevisionAfter ?: 0L,
                recipientIds = commit.recipientsBefore,
            )
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("userId", userId)
                    put("role", role)
                },
            )
        }
    }
}
