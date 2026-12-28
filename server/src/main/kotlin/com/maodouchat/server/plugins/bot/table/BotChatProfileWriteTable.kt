package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotSetChatDescriptionFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSetChatTitleFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotSetChatDescriptionFields
import com.maodouchat.server.plugins.bot.parse.parseBotSetChatTitleFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.GroupMemberMutationResult
import com.maodouchat.server.repository.GroupProfileRepository
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.repository.updateAnnouncement
import com.maodouchat.server.repository.updateName
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_CHAT_PROFILE_WRITE_PREFIX = "/api/bot/"

/**
 * 归一化后的 Bot 群资料写解析结果（纯数据，便于单测直接断言）。
 *
 * - `setChatTitle`：仅返回 [Ok] 或 [Invalid]（永不返回 [TooLong]）。
 * - `setChatDescription`：返回 [Ok]、[Invalid] 或 [TooLong]。
 */
internal sealed interface BotChatProfileParseResult {
    data class Ok(val chatId: String, val value: String) : BotChatProfileParseResult
    data object Invalid : BotChatProfileParseResult
    data object TooLong : BotChatProfileParseResult
}

/** 同构 Bot 群资料写（POST）路由的声明式规格。 */
internal data class BotChatProfileWriteSpec(
    val path: String,
    val command: String,
    val parse: (JsonObject) -> BotChatProfileParseResult,
    val apply: suspend (GroupProfileRepository, String, String, String) -> GroupMemberMutationResult,
    val failureMessage: (GroupMemberMutationResult) -> String,
    val notifyReason: String,
    val responseField: String,
    val responseValue: (String) -> String,
    val invalidError: String,
    val tooLongError: String? = null,
) {
    init {
        require(path.startsWith(BOT_CHAT_PROFILE_WRITE_PREFIX)) {
            "Bot chat profile write path must start with $BOT_CHAT_PROFILE_WRITE_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot chat profile write command must not be blank: $path"
        }
        require(notifyReason.isNotBlank()) {
            "Bot chat profile write notifyReason must not be blank: $path"
        }
        require(responseField.isNotBlank()) {
            "Bot chat profile write responseField must not be blank: $path"
        }
        require(invalidError.isNotBlank()) {
            "Bot chat profile write invalidError must not be blank: $path"
        }
        require(tooLongError == null || tooLongError.isNotBlank()) {
            "Bot chat profile write tooLongError must be null or non-blank: $path"
        }
    }
}

/**
 * 同构 Bot 群资料写路由总表（2 条：setChatTitle / setChatDescription）。
 *
 * 差异摘要（必须逐字保留）：
 * - `setChatTitle`：parse 仅 Ok / Invalid（永不 TooLong），400 文案 `"chatId/title required (1-50)"`，
 *   仓储 `updateName(chatId, actorId, name = title, requireBotDeliverable = true)`，
 *   失败 403 文案 `"set title failed: $mutation"`，通知 `"GROUP_RENAMED"`，
 *   响应键序 `ok, chatId, title`。
 * - `setChatDescription`：parse 为 Ok / Invalid / TooLong，400 文案 `"chatId required"` 与
 *   `"description too long"`，仓储 `updateAnnouncement(chatId, actorId, announcement = description.takeIf { it.isNotBlank() }, requireBotDeliverable = true)`，
 *   失败 403 文案 `"set description failed: $mutation"`，通知 `"ANNOUNCEMENT_UPDATED"`，
 *   响应键序 `ok, chatId, description`（值为 `announcement ?: ""`）。
 */
internal val BOT_CHAT_PROFILE_WRITE_TABLE: List<BotChatProfileWriteSpec> = listOf(
    // 原 BotChatAdminWriteRoutes.kt
    BotChatProfileWriteSpec(
        path = "/api/bot/setChatTitle",
        command = "setChatTitle",
        parse = { obj ->
            when (val parsed = parseBotSetChatTitleFields(obj)) {
                is BotSetChatTitleFieldsResult.Ok -> BotChatProfileParseResult.Ok(
                    chatId = parsed.fields.chatId,
                    value = parsed.fields.title,
                )
                BotSetChatTitleFieldsResult.Invalid -> BotChatProfileParseResult.Invalid
            }
        },
        apply = { groupProfileRepo, chatId, actorId, title ->
            groupProfileRepo.updateName(
                chatId = chatId,
                actorId = actorId,
                name = title,
                requireBotDeliverable = true,
            )
        },
        failureMessage = { mutation -> "set title failed: $mutation" },
        notifyReason = "GROUP_RENAMED",
        responseField = "title",
        responseValue = { title -> title },
        invalidError = "chatId/title required (1-50)",
        tooLongError = null,
    ),
    // 原 BotChatAdminWriteRoutes.kt
    BotChatProfileWriteSpec(
        path = "/api/bot/setChatDescription",
        command = "setChatDescription",
        parse = { obj ->
            when (val parsed = parseBotSetChatDescriptionFields(obj)) {
                is BotSetChatDescriptionFieldsResult.Ok -> BotChatProfileParseResult.Ok(
                    chatId = parsed.fields.chatId,
                    value = parsed.fields.description,
                )
                BotSetChatDescriptionFieldsResult.Invalid -> BotChatProfileParseResult.Invalid
                BotSetChatDescriptionFieldsResult.TooLong -> BotChatProfileParseResult.TooLong
            }
        },
        apply = { groupProfileRepo, chatId, actorId, description ->
            groupProfileRepo.updateAnnouncement(
                chatId = chatId,
                actorId = actorId,
                announcement = description.takeIf { it.isNotBlank() },
                requireBotDeliverable = true,
            )
        },
        failureMessage = { mutation -> "set description failed: $mutation" },
        notifyReason = "ANNOUNCEMENT_UPDATED",
        responseField = "description",
        responseValue = { description -> description.takeIf { it.isNotBlank() } ?: "" },
        invalidError = "chatId required",
        tooLongError = "description too long",
    ),
)

/** 统一注册 [specs] 声明的 Bot 群资料写路由（处理体逐字照抄 setChatTitle，按 spec 渲染差异）。 */
internal fun Route.configureBotChatProfileWriteTableRoutes(
    specs: List<BotChatProfileWriteSpec>,
    groupProfileRepo: GroupProfileRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val chatId: String
            val value: String
            when (val parsed = spec.parse(obj)) {
                is BotChatProfileParseResult.Ok -> {
                    chatId = parsed.chatId
                    value = parsed.value
                }
                BotChatProfileParseResult.Invalid ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.invalidError))
                BotChatProfileParseResult.TooLong ->
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse(requireNotNull(spec.tooLongError) { "Unexpected TooLong for ${spec.path}" }),
                    )
            }
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val mutation = spec.apply(groupProfileRepo, chatId, bot.id, value)
            BotRepository.logCommand(bot.id, chatId, null, spec.command)
            if (mutation != GroupMemberMutationResult.UPDATED) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(spec.failureMessage(mutation)))
            }
            notifyGroupRevisionChanged(
                conversationQueryRepo,
                conversationParticipantRepo,
                json,
                chatId,
                spec.notifyReason,
                bot.id,
            )
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("chatId", chatId)
                    put(spec.responseField, spec.responseValue(value))
                },
            )
        }
    }
}
