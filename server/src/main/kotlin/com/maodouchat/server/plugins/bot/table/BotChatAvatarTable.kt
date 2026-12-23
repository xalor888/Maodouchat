package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotDeleteChatPhotoFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSetChatPhotoFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotDeleteChatPhotoFields
import com.maodouchat.server.plugins.bot.parse.parseBotSetChatPhotoFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.GroupMemberMutationResult
import com.maodouchat.server.repository.GroupProfileRepository
import com.maodouchat.server.repository.clearAvatar
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.repository.updateAvatar
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.deleteGroupAvatarUrl
import com.maodouchat.server.service.saveGroupAvatar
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

private const val BOT_CHAT_AVATAR_PREFIX = "/api/bot/"

/** 归一化后的 Bot 群头像解析结果（纯数据，便于单测直接断言）。 */
internal data class BotChatAvatarFields(
    val chatId: String,
    val base64: String? = null,
)

/** 群头像路由单次请求的执行上下文（共享前缀完成后传给 spec 的 execute）。 */
internal class BotChatAvatarContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val fields: BotChatAvatarFields,
    val groupProfileRepo: GroupProfileRepository,
    val conversationParticipantRepo: ConversationParticipantRepository,
    val conversationQueryRepo: ConversationQueryRepository,
    val json: Json,
)

/** 共享前缀的 Bot 群头像（POST）路由声明式规格。 */
internal data class BotChatAvatarSpec(
    val path: String,
    val command: String,
    val missingRequiredError: String,
    val parse: (JsonObject) -> BotChatAvatarFields?,
    val execute: suspend (BotChatAvatarContext) -> Unit,
) {
    init {
        require(path.startsWith(BOT_CHAT_AVATAR_PREFIX)) {
            "Bot chat avatar path must start with $BOT_CHAT_AVATAR_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot chat avatar command must not be blank: $path"
        }
        require(missingRequiredError.isNotBlank()) {
            "Bot chat avatar missingRequiredError must not be blank: $path"
        }
    }
}

/**
 * 共享前缀的 Bot 群头像路由总表（2 条：setChatPhoto / deleteChatPhoto）。
 *
 * 共享前缀（逐字保留）：
 * `requireRateLimitedBot` → `receiveBoundedTextOrEmpty` → `requireJsonObjectOr400` →
 * `spec.parse`（空 → 400 `spec.missingRequiredError`）→
 * `isParticipant(chatId, bot.id)`（否 → 403 `"bot not in chat"`）→ `spec.execute(ctx)`。
 *
 * 两条差异摘要（必须逐字保留）：
 * - `setChatPhoto`：缺失文案 `"chatId/photoBase64 required"`；`saveGroupAvatar` 抛
 *   `IllegalArgumentException` → 400 `error.message ?: "invalid photo"`（此时不记 logCommand）；
 *   `updateAvatar(..., requireBotDeliverable = true)`；`logCommand(..., "setChatPhoto")`；
 *   非 `UPDATED` → 403 `"set photo failed: ${mutation.result}"`；成功删旧头像、通知
 *   `"AVATAR_UPDATED"`、响应 `{ok, chatId, avatarUrl}`；`finally` 中未提交则回滚删新头像。
 * - `deleteChatPhoto`：缺失文案 `"chatId required"`；
 *   `clearAvatar(..., requireBotDeliverable = true)`；`logCommand(..., "deleteChatPhoto")`；
 *   非 `UPDATED` → 403 `"delete photo failed: ${mutation.result}"`；成功删旧头像、通知
 *   `"AVATAR_CLEARED"`、响应 `{ok, chatId, cleared: true}`。
 */
internal val BOT_CHAT_AVATAR_TABLE: List<BotChatAvatarSpec> = listOf(
    // 原 BotChatAvatarRoutes.kt
    BotChatAvatarSpec(
        path = "/api/bot/setChatPhoto",
        command = "setChatPhoto",
        missingRequiredError = "chatId/photoBase64 required",
        parse = { obj ->
            when (val parsed = parseBotSetChatPhotoFields(obj)) {
                is BotSetChatPhotoFieldsResult.Ok -> BotChatAvatarFields(
                    chatId = parsed.fields.chatId,
                    base64 = parsed.fields.base64,
                )
                BotSetChatPhotoFieldsResult.MissingRequired -> null
            }
        },
        execute = execute@{ ctx ->
            val chatId = ctx.fields.chatId
            val base64 = requireNotNull(ctx.fields.base64) {
                "Bot setChatPhoto missing base64 for chatId=$chatId"
            }
            val avatarUrl = try {
                FileStorageService.saveGroupAvatar(base64, chatId)
            } catch (error: IllegalArgumentException) {
                return@execute ctx.call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse(error.message ?: "invalid photo"),
                )
            }
            var committed = false
            try {
                val mutation = ctx.groupProfileRepo.updateAvatar(
                    chatId = chatId,
                    actorId = ctx.bot.id,
                    avatarUrl = avatarUrl,
                    requireBotDeliverable = true,
                )
                BotRepository.logCommand(ctx.bot.id, chatId, null, "setChatPhoto")
                if (mutation.result != GroupMemberMutationResult.UPDATED) {
                    return@execute ctx.call.respond(
                        HttpStatusCode.Forbidden,
                        ErrorResponse("set photo failed: ${mutation.result}"),
                    )
                }
                committed = true
                FileStorageService.deleteGroupAvatarUrl(mutation.previousAvatarUrl, chatId)
                notifyGroupRevisionChanged(
                    ctx.conversationQueryRepo,
                    ctx.conversationParticipantRepo,
                    ctx.json,
                    chatId,
                    "AVATAR_UPDATED",
                    ctx.bot.id,
                )
                ctx.call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("chatId", chatId)
                        put("avatarUrl", avatarUrl)
                    },
                )
            } finally {
                if (!committed) {
                    FileStorageService.deleteGroupAvatarUrl(avatarUrl, chatId)
                }
            }
        },
    ),
    // 原 BotChatAvatarRoutes.kt
    BotChatAvatarSpec(
        path = "/api/bot/deleteChatPhoto",
        command = "deleteChatPhoto",
        missingRequiredError = "chatId required",
        parse = { obj ->
            when (val parsed = parseBotDeleteChatPhotoFields(obj)) {
                is BotDeleteChatPhotoFieldsResult.Ok -> BotChatAvatarFields(
                    chatId = parsed.fields.chatId,
                    base64 = null,
                )
                BotDeleteChatPhotoFieldsResult.MissingRequired -> null
            }
        },
        execute = execute@{ ctx ->
            val chatId = ctx.fields.chatId
            val mutation = ctx.groupProfileRepo.clearAvatar(
                chatId = chatId,
                actorId = ctx.bot.id,
                requireBotDeliverable = true,
            )
            BotRepository.logCommand(ctx.bot.id, chatId, null, "deleteChatPhoto")
            if (mutation.result != GroupMemberMutationResult.UPDATED) {
                return@execute ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("delete photo failed: ${mutation.result}"),
                )
            }
            FileStorageService.deleteGroupAvatarUrl(mutation.previousAvatarUrl, chatId)
            notifyGroupRevisionChanged(
                ctx.conversationQueryRepo,
                ctx.conversationParticipantRepo,
                ctx.json,
                chatId,
                "AVATAR_CLEARED",
                ctx.bot.id,
            )
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("chatId", chatId)
                    put("cleared", true)
                },
            )
        },
    ),
)

/** 统一注册 [specs] 声明的 Bot 群头像路由（共享前缀逐字保留原行为，写入与回滚由 spec 承载）。 */
internal fun Route.configureBotChatAvatarTableRoutes(
    specs: List<BotChatAvatarSpec>,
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
            val fields = spec.parse(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingRequiredError))
            val chatId = fields.chatId
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val ctx = BotChatAvatarContext(
                call = call,
                bot = bot,
                fields = fields,
                groupProfileRepo = groupProfileRepo,
                conversationParticipantRepo = conversationParticipantRepo,
                conversationQueryRepo = conversationQueryRepo,
                json = json,
            )
            spec.execute(ctx)
        }
    }
}
