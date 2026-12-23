package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotBanChatMemberFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotKickChatMemberFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotBanChatMemberFields
import com.maodouchat.server.plugins.bot.parse.parseBotKickChatMemberFields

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

private const val BOT_MEMBER_REMOVE_PREFIX = "/api/bot/"

/** 归一化后的 Bot 成员移除解析结果（纯数据，便于单测直接断言）。 */
internal data class BotMemberRemoveFields(
    val chatId: String,
    val userId: String,
)

/** 同构 Bot 成员移除（POST）路由的声明式规格。 */
internal data class BotMemberRemoveSpec(
    val path: String,
    val command: String,
    val parse: (JsonObject) -> BotMemberRemoveFields?,
    val failurePrefix: String,
    val resultKey: String,
) {
    init {
        require(path.startsWith(BOT_MEMBER_REMOVE_PREFIX)) {
            "Bot member remove path must start with $BOT_MEMBER_REMOVE_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot member remove command must not be blank: $path"
        }
        require(failurePrefix.isNotBlank()) {
            "Bot member remove failurePrefix must not be blank: $path"
        }
        require(resultKey.isNotBlank()) {
            "Bot member remove resultKey must not be blank: $path"
        }
    }
}

/**
 * 同构 Bot 成员移除路由总表（2 条：banChatMember / kickChatMember）。
 *
 * 差异摘要：
 * - `banChatMember`：command = `"banChatMember"`，失败前缀 = `"ban"`（`"ban failed: ..."`），结果键 = `"removed"`。
 * - `kickChatMember`：command = `"kickChatMember"`，失败前缀 = `"kick"`（`"kick failed: ..."`），结果键 = `"kicked"`。
 */
internal val BOT_MEMBER_REMOVE_TABLE: List<BotMemberRemoveSpec> = listOf(
    // 原 BotMemberRestrictBanRoutes.kt
    BotMemberRemoveSpec(
        path = "/api/bot/banChatMember",
        command = "banChatMember",
        parse = { obj ->
            when (val parsed = parseBotBanChatMemberFields(obj)) {
                is BotBanChatMemberFieldsResult.Ok -> BotMemberRemoveFields(
                    chatId = parsed.fields.chatId,
                    userId = parsed.fields.userId,
                )
                BotBanChatMemberFieldsResult.Invalid -> null
            }
        },
        failurePrefix = "ban",
        resultKey = "removed",
    ),
    // 原 BotMessagingMemberRoutes.kt（banChatMember 的 Telegram 兼容别名）
    BotMemberRemoveSpec(
        path = "/api/bot/kickChatMember",
        command = "kickChatMember",
        parse = { obj ->
            when (val parsed = parseBotKickChatMemberFields(obj)) {
                is BotKickChatMemberFieldsResult.Ok -> BotMemberRemoveFields(
                    chatId = parsed.fields.chatId,
                    userId = parsed.fields.userId,
                )
                BotKickChatMemberFieldsResult.Invalid -> null
            }
        },
        failurePrefix = "kick",
        resultKey = "kicked",
    ),
)

/** 统一注册 [specs] 声明的 Bot 成员移除路由（处理体逐字照抄 banChatMember，按 spec 渲染 command / failurePrefix / resultKey）。 */
internal fun Route.configureBotMemberRemoveTableRoutes(
    specs: List<BotMemberRemoveSpec>,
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
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val commit = groupMembershipService.removeMember(
                chatId = chatId,
                actorId = bot.id,
                targetUserId = userId,
                requireBotDeliverable = true,
            )
            BotRepository.logCommand(bot.id, chatId, userId, spec.command)
            if (commit.result != GroupMemberMutationResult.UPDATED) {
                return@post call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("${spec.failurePrefix} failed: ${commit.result}"),
                )
            }
            notifyGroupRevisionChangedWithData(
                json = json,
                chatId = chatId,
                reason = "MEMBER_REMOVED",
                actorId = bot.id,
                targetUserId = userId,
                memberRevision = commit.memberRevisionAfter ?: 0L,
                recipientIds = commit.recipientsBefore,
            )
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("userId", userId)
                    put(spec.resultKey, true)
                },
            )
        }
    }
}
