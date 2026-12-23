package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotMarkdownFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendMessageSilentFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendNudgeFieldsResult
import com.maodouchat.server.plugins.bot.parse.buildBotNudgeContent
import com.maodouchat.server.plugins.bot.parse.parseBotMarkdownFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendMessage
import com.maodouchat.server.plugins.bot.parse.parseBotSendMessageSilentFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendNudgeFields

import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.MessageResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.insert
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isMarkdownEnabled
import com.maodouchat.server.service.isNudgeEnabled
import com.maodouchat.server.service.isSilentSendEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_SEND_VARIANT_PREFIX = "/api/bot/"

/** Bot 消息发送变体种类。 */
internal enum class BotSendVariantKind {
    SILENT,
    MARKDOWN,
    NUDGE,
}

/** 单条运行时开关守卫：[predicate] 返回 false 时返回 403 `[disabledError]`。 */
internal data class BotSendVariantGuard(
    val predicate: () -> Boolean,
    val disabledError: String,
)

/** 解析并规范化后的发送变体请求载荷（纯数据，便于单测直接断言）。 */
internal data class BotSendVariantParsed(
    val chatId: String,
    val content: String,
    val messageType: String,
    val silentRequested: Boolean = false,
)

/** 同构 Bot 消息发送变体（POST）路由的声明式规格。 */
internal data class BotSendVariantSpec(
    val kind: BotSendVariantKind,
    val path: String,
    val command: String,
    val guard: BotSendVariantGuard,
    val missingRequiredError: String,
    val fixedMessageType: String? = null,
    val responseKeys: List<String>,
    val parse: (JsonObject) -> BotSendVariantParsed?,
    val resolveSilent: ((BotSendVariantParsed) -> Boolean)? = null,
    val buildResponse: (messageId: String, parsed: BotSendVariantParsed, silent: Boolean) -> JsonObject,
) {
    init {
        require(path.startsWith(BOT_SEND_VARIANT_PREFIX)) {
            "Bot send variant path must start with $BOT_SEND_VARIANT_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot send variant command must not be blank: $path"
        }
        require(guard.disabledError.isNotBlank()) {
            "Bot send variant disabledError must not be blank: $path"
        }
        require(missingRequiredError.isNotBlank()) {
            "Bot send variant missingRequiredError must not be blank: $path"
        }
        require(responseKeys.isNotEmpty()) {
            "Bot send variant responseKeys must not be empty: $path"
        }
        require(responseKeys.size == responseKeys.toSet().size) {
            "Bot send variant responseKeys must be unique: $path"
        }
    }
}

/**
 * 同构 Bot 消息发送变体路由总表（3 条：sendMessageSilent / sendMarkdown / sendNudge）。
 *
 * 未入表说明：
 * - `POST /api/bot/sendMessage`（BotCoreSendRoutes.kt）：使用 `requireBot()` + 显式 30/min 限流、
 *   `parseBotSendMessage`、条件性 Markdown 开关、replyTo/inlineKeyboard/forceReply meta 拼接、
 *   `publishBotServiceMessage`、写库前 `logCommand` 及 `BotWebhookService.notifyChatEvent`，形态差异过大。
 * - `BotMessagingMemberRoutes.kt`（kickChatMember / getChatInviteLink）与 `BotMessagingCommandRoutes.kt`
 *   （getMyCommandsCount）：分别为群成员写操作/只读邀请链接/命令数 GET 查询，不属于消息发送变体。
 */
internal val BOT_SEND_VARIANT_TABLE: List<BotSendVariantSpec> = listOf(
    // 原 BotMessagingSendSilentRoutes.kt
    BotSendVariantSpec(
        kind = BotSendVariantKind.SILENT,
        path = "/api/bot/sendMessageSilent",
        command = "sendMessageSilent",
        guard = BotSendVariantGuard(
            predicate = { RuntimeConfigService.isSilentSendEnabled() },
            disabledError = "silent_send_disabled",
        ),
        missingRequiredError = "chatId/text required",
        fixedMessageType = null,
        responseKeys = listOf("ok", "messageId", "silent", "type"),
        parse = { obj ->
            when (val parsed = parseBotSendMessageSilentFields(obj)) {
                is BotSendMessageSilentFieldsResult.Ok -> BotSendVariantParsed(
                    chatId = parsed.fields.chatId,
                    content = parsed.fields.text,
                    messageType = parsed.fields.msgType,
                )
                BotSendMessageSilentFieldsResult.MissingRequired -> null
            }
        },
        buildResponse = { msgId, parsed, _ ->
            buildJsonObject {
                put("ok", true)
                put("messageId", msgId)
                put("silent", true)
                put("type", parsed.messageType)
            }
        },
    ),
    // 原 BotMessagingSendMarkdownRoutes.kt
    BotSendVariantSpec(
        kind = BotSendVariantKind.MARKDOWN,
        path = "/api/bot/sendMarkdown",
        command = "sendMarkdown",
        guard = BotSendVariantGuard(
            predicate = { RuntimeConfigService.isMarkdownEnabled() },
            disabledError = "markdown disabled by admin",
        ),
        missingRequiredError = "chatId/text required",
        fixedMessageType = "MARKDOWN",
        responseKeys = listOf("ok", "messageId", "type", "silent"),
        parse = { obj ->
            when (val parsed = parseBotMarkdownFields(obj)) {
                is BotMarkdownFieldsResult.Ok -> BotSendVariantParsed(
                    chatId = parsed.fields.chatId,
                    content = parsed.fields.text,
                    messageType = "MARKDOWN",
                    silentRequested = parsed.fields.silentRequested,
                )
                BotMarkdownFieldsResult.MissingRequired -> null
            }
        },
        resolveSilent = { parsed ->
            parsed.silentRequested && RuntimeConfigService.isSilentSendEnabled()
        },
        buildResponse = { msgId, _, silent ->
            buildJsonObject {
                put("ok", true)
                put("messageId", msgId)
                put("type", "MARKDOWN")
                put("silent", silent)
            }
        },
    ),
    // 原 BotMessagingSendNudgeRoutes.kt
    BotSendVariantSpec(
        kind = BotSendVariantKind.NUDGE,
        path = "/api/bot/sendNudge",
        command = "sendNudge",
        guard = BotSendVariantGuard(
            predicate = { RuntimeConfigService.isNudgeEnabled() },
            disabledError = "nudge_disabled",
        ),
        missingRequiredError = "chatId required",
        fixedMessageType = "NUDGE",
        responseKeys = listOf("ok", "messageId", "type"),
        parse = { obj ->
            when (val result = parseBotSendNudgeFields(obj)) {
                is BotSendNudgeFieldsResult.Ok -> BotSendVariantParsed(
                    chatId = result.fields.chatId,
                    content = buildBotNudgeContent(result.fields.note),
                    messageType = "NUDGE",
                )
                BotSendNudgeFieldsResult.MissingRequired -> null
            }
        },
        buildResponse = { msgId, _, _ ->
            buildJsonObject {
                put("ok", true)
                put("messageId", msgId)
                put("type", "NUDGE")
            }
        },
    ),
)

/** 统一注册 [specs] 声明的 Bot 消息发送变体路由（处理体以 BotMessagingSendSilentRoutes 为模板，逐字保留行为）。 */
internal fun Route.configureBotSendVariantTableRoutes(
    specs: List<BotSendVariantSpec>,
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: MessagingV2Repository,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            if (!spec.guard.predicate()) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(spec.guard.disabledError))
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val parsed = spec.parse(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingRequiredError))
            val silent = spec.resolveSilent?.invoke(parsed) ?: false
            val chatId = parsed.chatId
            val contentOut = parsed.content
            val msgType = parsed.messageType
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val msgId = "bot_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val now = System.currentTimeMillis()
            val ok = runCatchingBotPublish {
                serviceMessageRepo.insert(msgId, chatId, bot.id, contentOut, now, msgType)
            }.getOrDefault(false)
            if (!ok) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("send failed"))
            BotRepository.logCommand(bot.id, chatId, null, spec.command)
            val botMessage = MessageResponse(
                id = msgId,
                chatId = chatId,
                senderId = bot.id,
                content = contentOut,
                type = msgType,
                timestamp = now,
                status = "SENT",
            )
            fanoutBotMessage(
                userRepo,
                conversationParticipantRepo,
                json,
                bot.id,
                chatId,
                botMessage,
                messagingV2Repository = messagingV2Repository,
            )
            call.respond(spec.buildResponse(msgId, parsed, silent))
        }
    }
}
