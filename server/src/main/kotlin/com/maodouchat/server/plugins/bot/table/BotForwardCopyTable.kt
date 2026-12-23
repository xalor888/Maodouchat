package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotForwardCopyFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotForwardCopyFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.blockedEitherWayIds
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.insert
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.repository.stripInlineMeta
import com.maodouchat.server.service.isMessageForwardingEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_FORWARD_COPY_PREFIX = "/api/bot/"

/** 同构 Bot 消息复制/转发（POST）路由的声明式规格。 */
internal data class BotForwardCopySpec(
    val path: String,
    val command: String,
    val unsupportedTypeError: String,
    val encryptedContentError: String,
    val publishFailedError: String,
    val stripInlineMeta: Boolean,
    val appendForwardedFrom: Boolean,
) {
    init {
        require(path.startsWith(BOT_FORWARD_COPY_PREFIX)) {
            "Bot forward/copy path must start with $BOT_FORWARD_COPY_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot forward/copy command must not be blank: $path"
        }
        require(unsupportedTypeError.isNotBlank()) {
            "Bot forward/copy unsupportedTypeError must not be blank: $path"
        }
        require(encryptedContentError.isNotBlank()) {
            "Bot forward/copy encryptedContentError must not be blank: $path"
        }
        require(publishFailedError.isNotBlank()) {
            "Bot forward/copy publishFailedError must not be blank: $path"
        }
    }
}

/**
 * 同构 Bot 消息复制/转发路由总表（2 条：copyMessage / forwardMessage）。
 *
 * 差异摘要（必须逐字保留）：
 * - `copyMessage`：command = `"copyMessage"`，调用 `stripInlineMeta(src.content)`，不追加来源标记，
 *   三条错误文案分别为 `"only TEXT/MARKDOWN copy supported for bots"` / `"cannot copy encrypted content"` / `"copy failed"`。
 * - `forwardMessage`：command = `"forwardMessage"`，保留 `src.content` 原样，
 *   写入内容追加 `"\n[forwardedFrom:" + fromChatId + ":" + messageId + "]"`，
 *   三条错误文案分别为 `"only TEXT/MARKDOWN forward supported for bots"` / `"cannot forward encrypted content"` / `"forward failed"`。
 */
internal val BOT_FORWARD_COPY_TABLE: List<BotForwardCopySpec> = listOf(
    // 原 BotCopyMessageRoutes.kt
    BotForwardCopySpec(
        path = "/api/bot/copyMessage",
        command = "copyMessage",
        unsupportedTypeError = "only TEXT/MARKDOWN copy supported for bots",
        encryptedContentError = "cannot copy encrypted content",
        publishFailedError = "copy failed",
        stripInlineMeta = true,
        appendForwardedFrom = false,
    ),
    // 原 BotForwardMessageRoutes.kt
    BotForwardCopySpec(
        path = "/api/bot/forwardMessage",
        command = "forwardMessage",
        unsupportedTypeError = "only TEXT/MARKDOWN forward supported for bots",
        encryptedContentError = "cannot forward encrypted content",
        publishFailedError = "forward failed",
        stripInlineMeta = false,
        appendForwardedFrom = true,
    ),
)

/** 统一注册 [specs] 声明的 Bot 消息复制/转发路由（处理体逐字保留原行为，按 spec 渲染差异）。 */
internal fun Route.configureBotForwardCopyTableRoutes(
    specs: List<BotForwardCopySpec>,
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: com.maodouchat.server.messaging.v2.MessagingV2Repository,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            if (!com.maodouchat.server.service.RuntimeConfigService.isMessageForwardingEnabled()) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("forwarding_disabled"))
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = when (val result = parseBotForwardCopyFields(obj)) {
                is BotForwardCopyFieldsResult.Ok -> result.fields
                BotForwardCopyFieldsResult.MissingRequired ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("fromChatId/chatId/messageId required"))
            }
            val fromChatId = fields.fromChatId
            val toChatId = fields.toChatId
            val messageId = fields.messageId
            if (!conversationParticipantRepo.isParticipant(fromChatId, bot.id) || !conversationParticipantRepo.isParticipant(toChatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot must be in both chats"))
            }
            val src = serviceMessageRepo.getById(messageId)
                ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("message not found"))
            if (src.chatId != fromChatId) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("message not in fromChatId"))
            }
            // Bot plaintext channel only — refuse E2EE ciphertext / attachment blobs.
            val t = src.type.uppercase()
            if (t !in setOf("TEXT", "MARKDOWN", "SYSTEM")) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.unsupportedTypeError))
            }
            val content = if (spec.stripInlineMeta) stripInlineMeta(src.content) else src.content
            if (content.contains("ENC:") || content.startsWith("SK:") || content.length > 4000) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.encryptedContentError))
            }
            val newId = "bot_" + java.util.UUID.randomUUID().toString().replace("-", "").take(16)
            val now = System.currentTimeMillis()
            val outgoingContent = if (spec.appendForwardedFrom) {
                content + "\n[forwardedFrom:" + fromChatId + ":" + messageId + "]"
            } else {
                content
            }
            val ok = runCatchingBotPublish {
                serviceMessageRepo.insert(newId, toChatId, bot.id, outgoingContent, now, if (t == "MARKDOWN") "MARKDOWN" else "TEXT")
            }.getOrDefault(false)
            if (!ok) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.publishFailedError))
            com.maodouchat.server.repository.BotRepository.logCommand(bot.id, toChatId, messageId, spec.command)
            val botMessage = com.maodouchat.server.model.MessageResponse(
                id = newId, chatId = toChatId, senderId = bot.id, content = outgoingContent,
                type = if (t == "MARKDOWN") "MARKDOWN" else "TEXT", timestamp = now, status = "SENT"
            )
            val participants = conversationParticipantRepo.participantIds(toChatId)
            val sourceBlockedIds = try {
                userRepo.blockedEitherWayIds(src.senderId, participants)
            } catch (_: Exception) { emptySet() }
            fanoutBotMessage(
                userRepo,
                conversationParticipantRepo,
                json,
                bot.id,
                toChatId,
                botMessage,
                excludedRecipientIds = sourceBlockedIds,
                messagingV2Repository = messagingV2Repository,
            )
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("messageId", newId)
                    put("fromChatId", fromChatId)
                    put("chatId", toChatId)
                }
            )
        }
    }
}
