package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotKeyValueFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendNoticeFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendToastFieldsResult
import com.maodouchat.server.plugins.bot.parse.buildBotKeyValueContent
import com.maodouchat.server.plugins.bot.parse.buildBotNoticeContent
import com.maodouchat.server.plugins.bot.parse.buildBotToastContent
import com.maodouchat.server.plugins.bot.parse.parseBotKeyValueFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendNoticeFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendToastFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isMarkdownEnabled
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

private const val BOT_SIMPLE_SEND_PREFIX = "/api/bot/"

/** Bot 简单发送路由种类。 */
internal enum class BotSimpleSendKind {
    KEY_VALUE,
    NOTICE,
    TOAST,
}

/** 单条运行时开关守卫：[predicate] 返回 false 时返回 403 `[disabledError]`。 */
internal data class BotSimpleSendGuard(
    val predicate: () -> Boolean,
    val disabledError: String,
)

/**
 * 归一化后的简单发送解析结果（纯数据，便于单测直接断言）。
 *
 * 对于 [BotSimpleSendKind.KEY_VALUE]：`text` 承载 `key`，`value` 承载 `value`；
 * 对于 [BotSimpleSendKind.NOTICE] / [BotSimpleSendKind.TOAST]：`text` 承载 `text`，`value` 为空串。
 */
internal data class BotSimpleSendFields(
    val chatId: String,
    val text: String,
    val value: String = "",
)

/** 同构 Bot 简单发送（POST）路由的声明式规格。 */
internal data class BotSimpleSendSpec(
    val path: String,
    val command: String,
    val kind: BotSimpleSendKind,
    val guard: BotSimpleSendGuard?,
    val missingRequiredError: String,
    val messageType: String,
    val parse: (JsonObject) -> BotSimpleSendFields?,
    val buildContent: (BotSimpleSendFields) -> String,
) {
    init {
        require(path.startsWith(BOT_SIMPLE_SEND_PREFIX)) {
            "Bot simple send path must start with $BOT_SIMPLE_SEND_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot simple send command must not be blank: $path"
        }
        require(guard == null || guard.disabledError.isNotBlank()) {
            "Bot simple send disabledError must not be blank: $path"
        }
        require(missingRequiredError.isNotBlank()) {
            "Bot simple send missingRequiredError must not be blank: $path"
        }
        require(messageType.isNotBlank()) {
            "Bot simple send messageType must not be blank: $path"
        }
    }
}

/**
 * 同构 Bot 简单发送路由总表（3 条：sendToast / sendKeyValue / sendNotice，保持原注册顺序）。
 *
 * 差异摘要：
 * - `sendToast`：无守卫，`chatId/text required`，`TOAST: $text`，`type = "SYSTEM"`。
 * - `sendKeyValue`：Markdown 开关守卫（`markdown disabled by admin`），`chatId required`，
 *   `` `$key` = **$value** ``，`type = "MARKDOWN"`。
 * - `sendNotice`：无守卫，`chatId/text required`，`NOTICE: $text`，`type = "SYSTEM"`。
 */
internal val BOT_SIMPLE_SEND_TABLE: List<BotSimpleSendSpec> = listOf(
    // 原 BotPresentationSimpleSendToastRoutes.kt
    BotSimpleSendSpec(
        path = "/api/bot/sendToast",
        command = "sendToast",
        kind = BotSimpleSendKind.TOAST,
        guard = null,
        missingRequiredError = "chatId/text required",
        messageType = "SYSTEM",
        parse = { obj ->
            when (val parsed = parseBotSendToastFields(obj)) {
                is BotSendToastFieldsResult.Ok -> BotSimpleSendFields(
                    chatId = parsed.fields.chatId,
                    text = parsed.fields.text,
                )
                BotSendToastFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotToastContent(fields.text) },
    ),
    // 原 BotPresentationSimpleSendKeyValueRoutes.kt
    BotSimpleSendSpec(
        path = "/api/bot/sendKeyValue",
        command = "sendKeyValue",
        kind = BotSimpleSendKind.KEY_VALUE,
        guard = BotSimpleSendGuard(
            predicate = { RuntimeConfigService.isMarkdownEnabled() },
            disabledError = "markdown disabled by admin",
        ),
        missingRequiredError = "chatId required",
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotKeyValueFields(obj)) {
                is BotKeyValueFieldsResult.Ok -> BotSimpleSendFields(
                    chatId = parsed.fields.chatId,
                    text = parsed.fields.key,
                    value = parsed.fields.value,
                )
                BotKeyValueFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotKeyValueContent(fields.text, fields.value) },
    ),
    // 原 BotPresentationSimpleSendNoticeRoutes.kt
    BotSimpleSendSpec(
        path = "/api/bot/sendNotice",
        command = "sendNotice",
        kind = BotSimpleSendKind.NOTICE,
        guard = null,
        missingRequiredError = "chatId/text required",
        messageType = "SYSTEM",
        parse = { obj ->
            when (val parsed = parseBotSendNoticeFields(obj)) {
                is BotSendNoticeFieldsResult.Ok -> BotSimpleSendFields(
                    chatId = parsed.fields.chatId,
                    text = parsed.fields.text,
                )
                BotSendNoticeFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotNoticeContent(fields.text) },
    ),
)

/** 统一注册 [specs] 声明的 Bot 简单发送路由（处理体以 BotPresentationSimpleSendNoticeRoutes 为模板，逐字保留行为）。 */
internal fun Route.configureBotSimpleSendTableRoutes(
    specs: List<BotSimpleSendSpec>,
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botRateLimiter) ?: return@post
            val guard = spec.guard
            if (guard != null && !guard.predicate()) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(guard.disabledError))
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = spec.parse(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingRequiredError))
            val chatId = fields.chatId
            if (!participantRepository.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val content = spec.buildContent(fields)
            val msgId = "bot_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val now = System.currentTimeMillis()
            val published = runCatchingBotPublish {
                publishBotServiceMessage(
                    userRepository = userRepository,
                    participantRepository = participantRepository,
                    serviceMessageRepository = serviceMessageRepository,
                    json = json,
                    botId = bot.id,
                    chatId = chatId,
                    messageId = msgId,
                    content = content,
                    timestamp = now,
                    type = spec.messageType,
                )
            }.getOrNull()
            if (published == null) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("send failed"))
            }
            BotRepository.logCommand(bot.id, chatId, null, spec.command)
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("messageId", msgId)
                    put("type", spec.messageType)
                },
            )
        }
    }
}
