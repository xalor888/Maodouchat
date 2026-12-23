package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotSendAlertFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendBadgeFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendCountdownFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendDividerFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendHrFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendProgressFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendRemindFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendStatusFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendTableFieldsResult
import com.maodouchat.server.plugins.bot.parse.buildBotAlertContent
import com.maodouchat.server.plugins.bot.parse.buildBotBadgeContent
import com.maodouchat.server.plugins.bot.parse.buildBotCountdownContent
import com.maodouchat.server.plugins.bot.parse.buildBotDividerContent
import com.maodouchat.server.plugins.bot.parse.buildBotHrContent
import com.maodouchat.server.plugins.bot.parse.buildBotProgressContent
import com.maodouchat.server.plugins.bot.parse.buildBotRemindContent
import com.maodouchat.server.plugins.bot.parse.buildBotTableContent
import com.maodouchat.server.plugins.bot.parse.parseBotSendAlertFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendBadgeFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendCountdownFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendDividerFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendHrFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendProgressFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendRemindFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendStatusFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendTableFields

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

private const val BOT_WIDGETS_STATUS_PREFIX = "/api/bot/"

private const val BOT_MARKDOWN_DISABLED_ERROR = "markdown disabled by admin"

private val ALLOWED_BOT_WIDGETS_STATUS_RESPONSE_KEYS = setOf(
    "ok",
    "messageId",
    "type",
    "rows",
    "percent",
    "seconds",
    "level",
)

/** Bot 展示卡片与状态推送路由种类。 */
internal enum class BotWidgetsStatusKind {
    HR,
    TABLE,
    BADGE,
    STATUS,
    DIVIDER,
    PROGRESS,
    COUNTDOWN,
    ALERT,
    REMIND,
}

/** 属于 `BotPresentationWidgetsRouting` 装配簇的种类（保持原注册顺序）。 */
internal val BOT_WIDGETS_SEND_KINDS: Set<BotWidgetsStatusKind> = setOf(
    BotWidgetsStatusKind.STATUS,
    BotWidgetsStatusKind.HR,
    BotWidgetsStatusKind.TABLE,
    BotWidgetsStatusKind.BADGE,
)

/** 属于 `BotPresentationStatusPushRoutes` 装配簇的种类（保持原注册顺序）。 */
internal val BOT_STATUS_PUSH_SEND_KINDS: Set<BotWidgetsStatusKind> = setOf(
    BotWidgetsStatusKind.PROGRESS,
    BotWidgetsStatusKind.COUNTDOWN,
    BotWidgetsStatusKind.ALERT,
    BotWidgetsStatusKind.REMIND,
    BotWidgetsStatusKind.DIVIDER,
)

/** 单条运行时开关守卫：[predicate] 返回 false 时返回 403 `[error]`。 */
internal data class BotWidgetsStatusGuard(
    val predicate: () -> Boolean,
    val error: String,
)

/**
 * 归一化后的展示卡片/状态推送解析结果（纯数据，便于单测直接断言）。
 *
 * 各 [BotWidgetsStatusKind] 实际使用字段：
 * - [BotWidgetsStatusKind.HR]：`text` = `note`。
 * - [BotWidgetsStatusKind.TABLE]：`headers` = `headers`，`rows` = `rows`。
 * - [BotWidgetsStatusKind.BADGE]：`label` = `label`，`value` = `value`。
 * - [BotWidgetsStatusKind.STATUS]：`text` = `text`。
 * - [BotWidgetsStatusKind.DIVIDER]：`label` = `label`。
 * - [BotWidgetsStatusKind.PROGRESS]：`label` = `title`，`percent` = `percent`。
 * - [BotWidgetsStatusKind.COUNTDOWN]：`label` = `title`，`seconds` = `seconds`。
 * - [BotWidgetsStatusKind.ALERT]：`text` = `text`，`level` = `level`。
 * - [BotWidgetsStatusKind.REMIND]：`text` = `text`。
 */
internal data class BotWidgetsStatusFields(
    val chatId: String,
    val text: String = "",
    val label: String = "",
    val value: String = "",
    val headers: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
    val percent: Int = 0,
    val seconds: Int = 0,
    val level: String = "",
)

/** 同构 Bot 展示卡片与状态推送（POST）路由的声明式规格。 */
internal data class BotWidgetsStatusSpec(
    val path: String,
    val command: String,
    val kind: BotWidgetsStatusKind,
    val guards: List<BotWidgetsStatusGuard>,
    val missingRequiredError: String,
    val messageType: String,
    val parse: (JsonObject) -> BotWidgetsStatusFields?,
    val buildContent: (BotWidgetsStatusFields) -> String,
    val responseKeys: List<String>,
) {
    init {
        require(path.startsWith(BOT_WIDGETS_STATUS_PREFIX)) {
            "Bot widgets/status send path must start with $BOT_WIDGETS_STATUS_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot widgets/status send command must not be blank: $path"
        }
        require(guards.all { it.error.isNotBlank() }) {
            "Bot widgets/status send guard error must not be blank: $path"
        }
        require(missingRequiredError.isNotBlank()) {
            "Bot widgets/status send missingRequiredError must not be blank: $path"
        }
        require(messageType.isNotBlank()) {
            "Bot widgets/status send messageType must not be blank: $path"
        }
        require(responseKeys.isNotEmpty()) {
            "Bot widgets/status send responseKeys must not be empty: $path"
        }
        require(responseKeys.all { it in ALLOWED_BOT_WIDGETS_STATUS_RESPONSE_KEYS }) {
            "Bot widgets/status send contains unknown response key in $responseKeys: $path"
        }
        require(responseKeys.size == responseKeys.toSet().size) {
            "Bot widgets/status send responseKeys must not contain duplicates: $path"
        }
    }
}

private val MARKDOWN_ENABLED_GUARD = BotWidgetsStatusGuard(
    predicate = { RuntimeConfigService.isMarkdownEnabled() },
    error = BOT_MARKDOWN_DISABLED_ERROR,
)

/**
 * 同构 Bot 展示卡片与状态推送路由总表（9 条，保持各装配簇原注册顺序）。
 *
 * 差异摘要（必须逐字保留）：
 * - 守卫：`sendHr`/`sendTable`/`sendBadge`/`sendDivider`/`sendProgress`/`sendCountdown`
 *   检查 `isMarkdownEnabled()`（403 `"markdown disabled by admin"`）；
 *   `sendStatus`/`sendAlert`/`sendRemind` 无守卫。
 * - 内容截断：`sendTable` 发布前对 `buildBotTableContent` 结果执行 `.take(4000)`；
 *   其余 8 条无额外发布截断；`sendStatus` 内容为内联 `"STATUS: $text"`。
 * - 消息类型：6 条 MARKDOWN，3 条 SYSTEM（`sendStatus`/`sendAlert`/`sendRemind`）。
 * - 响应键序：
 *   - `sendStatus`/`sendHr`/`sendBadge`/`sendDivider`/`sendRemind`：`["ok", "messageId", "type"]`
 *   - `sendTable`：`["ok", "messageId", "type", "rows"]`
 *   - `sendProgress`：`["ok", "messageId", "percent"]`（不含 `type`）
 *   - `sendCountdown`：`["ok", "messageId", "seconds"]`（不含 `type`）
 *   - `sendAlert`：`["ok", "messageId", "type", "level"]`
 */
internal val BOT_WIDGETS_STATUS_SEND_TABLE: List<BotWidgetsStatusSpec> = listOf(
    // 原 BotPresentationWidgetsStatusRoutes.kt
    BotWidgetsStatusSpec(
        path = "/api/bot/sendStatus",
        command = "sendStatus",
        kind = BotWidgetsStatusKind.STATUS,
        guards = emptyList(),
        missingRequiredError = "chatId/text required",
        messageType = "SYSTEM",
        parse = { obj ->
            when (val parsed = parseBotSendStatusFields(obj)) {
                is BotSendStatusFieldsResult.Ok -> BotWidgetsStatusFields(
                    chatId = parsed.fields.chatId,
                    text = parsed.fields.text,
                )
                BotSendStatusFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> "STATUS: ${fields.text}" },
        responseKeys = listOf("ok", "messageId", "type"),
    ),
    // 原 BotPresentationWidgetsRichRoutes.kt
    BotWidgetsStatusSpec(
        path = "/api/bot/sendHr",
        command = "sendHr",
        kind = BotWidgetsStatusKind.HR,
        guards = listOf(MARKDOWN_ENABLED_GUARD),
        missingRequiredError = "chatId required",
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotSendHrFields(obj)) {
                is BotSendHrFieldsResult.Ok -> BotWidgetsStatusFields(
                    chatId = parsed.fields.chatId,
                    text = parsed.fields.note,
                )
                BotSendHrFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotHrContent(fields.text) },
        responseKeys = listOf("ok", "messageId", "type"),
    ),
    BotWidgetsStatusSpec(
        path = "/api/bot/sendTable",
        command = "sendTable",
        kind = BotWidgetsStatusKind.TABLE,
        guards = listOf(MARKDOWN_ENABLED_GUARD),
        missingRequiredError = "chatId/headers/rows required",
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotSendTableFields(obj)) {
                is BotSendTableFieldsResult.Ok -> BotWidgetsStatusFields(
                    chatId = parsed.fields.chatId,
                    headers = parsed.fields.headers,
                    rows = parsed.fields.rows,
                )
                BotSendTableFieldsResult.MissingRequired -> null
            }
        },
        // 与原 BotPresentationWidgetsRichRoutes.kt 逐字一致：发布时截断到 4000 字符。
        buildContent = { fields -> buildBotTableContent(fields.headers, fields.rows).take(4000) },
        responseKeys = listOf("ok", "messageId", "type", "rows"),
    ),
    BotWidgetsStatusSpec(
        path = "/api/bot/sendBadge",
        command = "sendBadge",
        kind = BotWidgetsStatusKind.BADGE,
        guards = listOf(MARKDOWN_ENABLED_GUARD),
        missingRequiredError = "chatId required",
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotSendBadgeFields(obj)) {
                is BotSendBadgeFieldsResult.Ok -> BotWidgetsStatusFields(
                    chatId = parsed.fields.chatId,
                    label = parsed.fields.label,
                    value = parsed.fields.value,
                )
                BotSendBadgeFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotBadgeContent(fields.label, fields.value) },
        responseKeys = listOf("ok", "messageId", "type"),
    ),
    // 原 BotPresentationStatusPushProgressRoutes.kt
    BotWidgetsStatusSpec(
        path = "/api/bot/sendProgress",
        command = "sendProgress",
        kind = BotWidgetsStatusKind.PROGRESS,
        guards = listOf(MARKDOWN_ENABLED_GUARD),
        missingRequiredError = "chatId required",
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotSendProgressFields(obj)) {
                is BotSendProgressFieldsResult.Ok -> BotWidgetsStatusFields(
                    chatId = parsed.fields.chatId,
                    label = parsed.fields.title,
                    percent = parsed.fields.percent,
                )
                BotSendProgressFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotProgressContent(fields.label, fields.percent) },
        responseKeys = listOf("ok", "messageId", "percent"),
    ),
    BotWidgetsStatusSpec(
        path = "/api/bot/sendCountdown",
        command = "sendCountdown",
        kind = BotWidgetsStatusKind.COUNTDOWN,
        guards = listOf(MARKDOWN_ENABLED_GUARD),
        missingRequiredError = "chatId required",
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotSendCountdownFields(obj)) {
                is BotSendCountdownFieldsResult.Ok -> BotWidgetsStatusFields(
                    chatId = parsed.fields.chatId,
                    label = parsed.fields.title,
                    seconds = parsed.fields.seconds,
                )
                BotSendCountdownFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotCountdownContent(fields.label, fields.seconds) },
        responseKeys = listOf("ok", "messageId", "seconds"),
    ),
    // 原 BotPresentationStatusPushNotifyRoutes.kt
    BotWidgetsStatusSpec(
        path = "/api/bot/sendAlert",
        command = "sendAlert",
        kind = BotWidgetsStatusKind.ALERT,
        guards = emptyList(),
        missingRequiredError = "chatId/text required",
        messageType = "SYSTEM",
        parse = { obj ->
            when (val parsed = parseBotSendAlertFields(obj)) {
                is BotSendAlertFieldsResult.Ok -> BotWidgetsStatusFields(
                    chatId = parsed.fields.chatId,
                    text = parsed.fields.text,
                    level = parsed.fields.level,
                )
                BotSendAlertFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotAlertContent(fields.text, fields.level) },
        responseKeys = listOf("ok", "messageId", "type", "level"),
    ),
    BotWidgetsStatusSpec(
        path = "/api/bot/sendRemind",
        command = "sendRemind",
        kind = BotWidgetsStatusKind.REMIND,
        guards = emptyList(),
        missingRequiredError = "chatId/text required",
        messageType = "SYSTEM",
        parse = { obj ->
            when (val parsed = parseBotSendRemindFields(obj)) {
                is BotSendRemindFieldsResult.Ok -> BotWidgetsStatusFields(
                    chatId = parsed.fields.chatId,
                    text = parsed.fields.text,
                )
                BotSendRemindFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotRemindContent(fields.text) },
        responseKeys = listOf("ok", "messageId", "type"),
    ),
    // 原 BotPresentationStatusPushDividerRoutes.kt
    BotWidgetsStatusSpec(
        path = "/api/bot/sendDivider",
        command = "sendDivider",
        kind = BotWidgetsStatusKind.DIVIDER,
        guards = listOf(MARKDOWN_ENABLED_GUARD),
        missingRequiredError = "chatId required",
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotSendDividerFields(obj)) {
                is BotSendDividerFieldsResult.Ok -> BotWidgetsStatusFields(
                    chatId = parsed.fields.chatId,
                    label = parsed.fields.label,
                )
                BotSendDividerFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotDividerContent(fields.label) },
        responseKeys = listOf("ok", "messageId", "type"),
    ),
)

/** 按 [spec.responseKeys] 声明的顺序构造响应体，逐字保留各路由的字段与键序差异。 */
internal fun buildBotWidgetsStatusResponse(
    spec: BotWidgetsStatusSpec,
    messageId: String,
    fields: BotWidgetsStatusFields,
): JsonObject = buildJsonObject {
    spec.responseKeys.forEach { key ->
        when (key) {
            "ok" -> put("ok", true)
            "messageId" -> put("messageId", messageId)
            "type" -> put("type", spec.messageType)
            "rows" -> put("rows", fields.rows.size)
            "percent" -> put("percent", fields.percent)
            "seconds" -> put("seconds", fields.seconds)
            "level" -> put("level", fields.level)
            else -> error("Unknown BotWidgetsStatusSpec response key: $key (${spec.path})")
        }
    }
}

/** 统一注册 [specs] 声明的 Bot 展示卡片与状态推送路由（处理体逐字照抄原 sendHr 并按 spec 渲染差异）。 */
internal fun Route.configureBotWidgetsStatusSendTableRoutes(
    specs: List<BotWidgetsStatusSpec>,
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botRateLimiter) ?: return@post
            spec.guards.forEach { guard ->
                if (!guard.predicate()) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(guard.error))
                }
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
            val botMessage = runCatchingBotPublish {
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
            }.getOrNull() ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("send failed"))
            BotRepository.logCommand(bot.id, chatId, null, spec.command)
            call.respond(buildBotWidgetsStatusResponse(spec, msgId, fields))
        }
    }
}
