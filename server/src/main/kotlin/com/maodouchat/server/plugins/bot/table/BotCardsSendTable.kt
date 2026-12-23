package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotBannerFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotJsonCardFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotMentionNudgeFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotMetricCompareFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotQuoteCardFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendContactCardFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendStepsFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendTimelineFieldsResult
import com.maodouchat.server.plugins.bot.parse.buildBotBannerContent
import com.maodouchat.server.plugins.bot.parse.buildBotCompareContent
import com.maodouchat.server.plugins.bot.parse.buildBotContactCardContent
import com.maodouchat.server.plugins.bot.parse.buildBotJsonCardContent
import com.maodouchat.server.plugins.bot.parse.buildBotMentionNudgeContent
import com.maodouchat.server.plugins.bot.parse.buildBotMetricContent
import com.maodouchat.server.plugins.bot.parse.buildBotQuoteCardContent
import com.maodouchat.server.plugins.bot.parse.buildBotTimelineContent
import com.maodouchat.server.plugins.bot.parse.parseBotBannerFields
import com.maodouchat.server.plugins.bot.parse.parseBotJsonCardFields
import com.maodouchat.server.plugins.bot.parse.parseBotMentionNudgeFields
import com.maodouchat.server.plugins.bot.parse.parseBotMetricCompareFields
import com.maodouchat.server.plugins.bot.parse.parseBotQuoteCardFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendContactCardFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendStepsFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendTimelineFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isContactCardEnabled
import com.maodouchat.server.service.isMarkdownEnabled
import com.maodouchat.server.service.isMentionsEnabled
import com.maodouchat.server.service.isNudgeEnabled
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

private const val BOT_CARDS_SEND_PREFIX = "/api/bot/"

private const val BOT_CARDS_MARKDOWN_DISABLED_CODE = "markdown_disabled"
private const val BOT_CARDS_MARKDOWN_DISABLED_ADMIN = "markdown disabled by admin"
private const val BOT_CARDS_CONTACT_CARD_DISABLED = "contact_card_disabled"
private const val BOT_CARDS_MENTIONS_DISABLED = "mentions_disabled"
private const val BOT_CARDS_NUDGE_DISABLED = "nudge_disabled"

/** 本表 10 条卡片发送路由统一发布为 `MARKDOWN` 消息类型。 */
internal const val BOT_CARDS_SEND_MESSAGE_TYPE = "MARKDOWN"

/** 本表 10 条卡片发送路由统一响应键序（无额外键）。 */
internal val BOT_CARDS_SEND_RESPONSE_KEYS: List<String> = listOf("ok", "messageId", "type")

/** Bot 剩余展示卡片发送路由种类（10 条）。 */
internal enum class BotCardsSendKind {
    STEPS,
    COMPARE,
    JSON_CARD,
    METRIC,
    QUOTE_CARD,
    BANNER,
    TIMELINE,
    CONTACT_CARD,
    MENTION_CARD,
    NUDGE_CARD,
}

/** 属于 `BotPresentationCardsRichRoutes` 引用横幅簇的种类（保持原注册顺序）。 */
internal val BOT_CARDS_QUOTE_SEND_KINDS: Set<BotCardsSendKind> = setOf(
    BotCardsSendKind.QUOTE_CARD,
    BotCardsSendKind.BANNER,
)

/** 属于 `BotPresentationCardsDataRoutes` 数据卡片簇的种类（保持原注册顺序）。 */
internal val BOT_CARDS_DATA_SEND_KINDS: Set<BotCardsSendKind> = setOf(
    BotCardsSendKind.JSON_CARD,
    BotCardsSendKind.TIMELINE,
    BotCardsSendKind.METRIC,
)

/** 属于 `BotPresentationCardsRichRoutes` 步骤对比簇的种类（保持原注册顺序）。 */
internal val BOT_CARDS_FLOW_SEND_KINDS: Set<BotCardsSendKind> = setOf(
    BotCardsSendKind.STEPS,
    BotCardsSendKind.COMPARE,
)

/** 属于 `BotPresentationHintCardsRoutes` 提示卡片簇的种类（保持原注册顺序）。 */
internal val BOT_HINT_CARDS_SEND_KINDS: Set<BotCardsSendKind> = setOf(
    BotCardsSendKind.MENTION_CARD,
    BotCardsSendKind.NUDGE_CARD,
    BotCardsSendKind.CONTACT_CARD,
)

/** 单条运行时开关守卫：[predicate] 返回 false 时返回 403 `[error]`。 */
internal data class BotCardsSendGuard(
    val predicate: () -> Boolean,
    val error: String,
)

/**
 * 归一化后的展示卡片解析结果（最小公共承载，纯数据便于单测直接断言）。
 *
 * 各 [BotCardsSendKind] 实际使用字段：
 * - [BotCardsSendKind.STEPS]：`title` = `title`，`items` = `steps`。
 * - [BotCardsSendKind.COMPARE]：`title` = `first`（`left`），`text` = `second`（`right`）。
 * - [BotCardsSendKind.JSON_CARD]：`text` = `payload`。
 * - [BotCardsSendKind.METRIC]：`title` = `first`（`label`），`text` = `second`（`value`），`secondary` = `third`（`unit`）。
 * - [BotCardsSendKind.QUOTE_CARD]：`text` = `quote`，`secondary` = `by`。
 * - [BotCardsSendKind.BANNER]：`title` = `title`，`text` = `text`。
 * - [BotCardsSendKind.TIMELINE]：`title` = `title`，`items` = `items`。
 * - [BotCardsSendKind.CONTACT_CARD]：`title` = `name`。
 * - [BotCardsSendKind.MENTION_CARD]：`title` = `label`。
 * - [BotCardsSendKind.NUDGE_CARD]：`title` = `label`。
 */
internal data class BotCardsSendFields(
    val chatId: String,
    val title: String = "",
    val text: String = "",
    val secondary: String = "",
    val items: List<String> = emptyList(),
)

/** 同构 Bot 展示卡片发送（POST）路由的声明式规格。 */
internal data class BotCardsSendSpec(
    val path: String,
    val command: String,
    val kind: BotCardsSendKind,
    val guards: List<BotCardsSendGuard>,
    val missingRequiredError: String,
    val parse: (JsonObject) -> BotCardsSendFields?,
    val buildContent: (BotCardsSendFields) -> String,
) {
    init {
        require(path.startsWith(BOT_CARDS_SEND_PREFIX)) {
            "Bot cards send path must start with $BOT_CARDS_SEND_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot cards send command must not be blank: $path"
        }
        require(guards.all { it.error.isNotBlank() }) {
            "Bot cards send guard error must not be blank: $path"
        }
        require(missingRequiredError.isNotBlank()) {
            "Bot cards send missingRequiredError must not be blank: $path"
        }
    }
}

private val MARKDOWN_CODE_GUARD = BotCardsSendGuard(
    predicate = { RuntimeConfigService.isMarkdownEnabled() },
    error = BOT_CARDS_MARKDOWN_DISABLED_CODE,
)

private val MARKDOWN_ADMIN_GUARD = BotCardsSendGuard(
    predicate = { RuntimeConfigService.isMarkdownEnabled() },
    error = BOT_CARDS_MARKDOWN_DISABLED_ADMIN,
)

private val CONTACT_CARD_ENABLED_GUARD = BotCardsSendGuard(
    predicate = { RuntimeConfigService.isContactCardEnabled() },
    error = BOT_CARDS_CONTACT_CARD_DISABLED,
)

private val MENTIONS_ENABLED_GUARD = BotCardsSendGuard(
    predicate = { RuntimeConfigService.isMentionsEnabled() },
    error = BOT_CARDS_MENTIONS_DISABLED,
)

private val NUDGE_ENABLED_GUARD = BotCardsSendGuard(
    predicate = { RuntimeConfigService.isNudgeEnabled() },
    error = BOT_CARDS_NUDGE_DISABLED,
)

/**
 * 同构 Bot 展示卡片发送路由总表（10 条，保持各装配簇原注册顺序）。
 *
 * 差异摘要（必须逐字保留）：
 * - Markdown 守卫两套文案：
 *   - `"markdown disabled by admin"`（3 条）：`sendQuoteCard`/`sendBanner`/`sendJsonCard`
 *   - `"markdown_disabled"`（7 条）：`sendTimeline`/`sendMetric`/`sendSteps`/`sendCompare`/
 *     `sendMentionCard`/`sendNudgeCard`/`sendContactCard`
 * - 额外功能守卫（均排在 Markdown 守卫之后）：
 *   - `sendMentionCard`：`isMentionsEnabled()` → `"mentions_disabled"`
 *   - `sendNudgeCard`：`isNudgeEnabled()` → `"nudge_disabled"`
 *   - `sendContactCard`：`isContactCardEnabled()` → `"contact_card_disabled"`
 * - 消息类型与响应键序：10 条全部 `type = "MARKDOWN"`，响应键序均为 `["ok", "messageId", "type"]`。
 * - 内容构造：`sendSteps` 保留原处理器内联 `"### $title\n$lines"` 逻辑，其余 9 条复用各自 helper。
 */
internal val BOT_CARDS_SEND_TABLE: List<BotCardsSendSpec> = listOf(
    // 原 BotPresentationCardsQuoteRoutes.kt
    BotCardsSendSpec(
        path = "/api/bot/sendQuoteCard",
        command = "sendQuoteCard",
        kind = BotCardsSendKind.QUOTE_CARD,
        guards = listOf(MARKDOWN_ADMIN_GUARD),
        missingRequiredError = "chatId/quote required",
        parse = { obj ->
            when (val parsed = parseBotQuoteCardFields(obj)) {
                is BotQuoteCardFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    text = parsed.fields.quote,
                    secondary = parsed.fields.by,
                )
                BotQuoteCardFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotQuoteCardContent(fields.text, fields.secondary) },
    ),
    BotCardsSendSpec(
        path = "/api/bot/sendBanner",
        command = "sendBanner",
        kind = BotCardsSendKind.BANNER,
        guards = listOf(MARKDOWN_ADMIN_GUARD),
        missingRequiredError = "chatId/text required",
        parse = { obj ->
            when (val parsed = parseBotBannerFields(obj)) {
                is BotBannerFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    title = parsed.fields.title,
                    text = parsed.fields.text,
                )
                BotBannerFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotBannerContent(fields.title, fields.text) },
    ),
    // 原 BotPresentationCardsJsonCardRoutes.kt
    BotCardsSendSpec(
        path = "/api/bot/sendJsonCard",
        command = "sendJsonCard",
        kind = BotCardsSendKind.JSON_CARD,
        guards = listOf(MARKDOWN_ADMIN_GUARD),
        missingRequiredError = "chatId/json required",
        parse = { obj ->
            when (val parsed = parseBotJsonCardFields(obj)) {
                is BotJsonCardFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    text = parsed.fields.payload,
                )
                BotJsonCardFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotJsonCardContent(fields.text) },
    ),
    // 原 BotPresentationCardsTimelineRoutes.kt
    BotCardsSendSpec(
        path = "/api/bot/sendTimeline",
        command = "sendTimeline",
        kind = BotCardsSendKind.TIMELINE,
        guards = listOf(MARKDOWN_CODE_GUARD),
        missingRequiredError = "chatId/items required",
        parse = { obj ->
            when (val parsed = parseBotSendTimelineFields(obj)) {
                is BotSendTimelineFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    title = parsed.fields.title,
                    items = parsed.fields.items,
                )
                BotSendTimelineFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotTimelineContent(fields.title, fields.items) },
    ),
    // 原 BotPresentationCardsMetricRoutes.kt
    BotCardsSendSpec(
        path = "/api/bot/sendMetric",
        command = "sendMetric",
        kind = BotCardsSendKind.METRIC,
        guards = listOf(MARKDOWN_CODE_GUARD),
        missingRequiredError = "chatId required",
        parse = { obj ->
            when (
                val parsed = parseBotMetricCompareFields(
                    obj,
                    "label", "metric", 40,
                    "value", "0", 40,
                    "unit", "", 20,
                )
            ) {
                is BotMetricCompareFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    title = parsed.fields.first,
                    text = parsed.fields.second,
                    secondary = parsed.fields.third,
                )
                BotMetricCompareFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotMetricContent(fields.title, fields.text, fields.secondary) },
    ),
    // 原 BotPresentationCardsFlowRoutes.kt
    BotCardsSendSpec(
        path = "/api/bot/sendSteps",
        command = "sendSteps",
        kind = BotCardsSendKind.STEPS,
        guards = listOf(MARKDOWN_CODE_GUARD),
        missingRequiredError = "chatId/steps required",
        parse = { obj ->
            when (val parsed = parseBotSendStepsFields(obj)) {
                is BotSendStepsFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    title = parsed.fields.title,
                    items = parsed.fields.steps,
                )
                BotSendStepsFieldsResult.Invalid -> null
            }
        },
        buildContent = { fields ->
            val lines = fields.items.mapIndexed { i, t -> "${i + 1}. $t" }.joinToString("\n")
            "### ${fields.title}\n$lines"
        },
    ),
    BotCardsSendSpec(
        path = "/api/bot/sendCompare",
        command = "sendCompare",
        kind = BotCardsSendKind.COMPARE,
        guards = listOf(MARKDOWN_CODE_GUARD),
        missingRequiredError = "chatId required",
        parse = { obj ->
            when (
                val parsed = parseBotMetricCompareFields(
                    obj,
                    "left", "A", 80,
                    "right", "B", 80,
                    null, "", 0,
                )
            ) {
                is BotMetricCompareFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    title = parsed.fields.first,
                    text = parsed.fields.second,
                )
                BotMetricCompareFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotCompareContent(fields.title, fields.text) },
    ),
    // 原 BotPresentationHintCardsMentionRoutes.kt
    BotCardsSendSpec(
        path = "/api/bot/sendMentionCard",
        command = "sendMentionCard",
        kind = BotCardsSendKind.MENTION_CARD,
        guards = listOf(MARKDOWN_CODE_GUARD, MENTIONS_ENABLED_GUARD),
        missingRequiredError = "chatId required",
        parse = { obj ->
            when (val parsed = parseBotMentionNudgeFields(obj, "mention")) {
                is BotMentionNudgeFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    title = parsed.fields.label,
                )
                BotMentionNudgeFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotMentionNudgeContent("> @", fields.title, "") },
    ),
    BotCardsSendSpec(
        path = "/api/bot/sendNudgeCard",
        command = "sendNudgeCard",
        kind = BotCardsSendKind.NUDGE_CARD,
        guards = listOf(MARKDOWN_CODE_GUARD, NUDGE_ENABLED_GUARD),
        missingRequiredError = "chatId required",
        parse = { obj ->
            when (val parsed = parseBotMentionNudgeFields(obj, "nudge")) {
                is BotMentionNudgeFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    title = parsed.fields.label,
                )
                BotMentionNudgeFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotMentionNudgeContent("> ~nudge:", fields.title, "~") },
    ),
    // 原 BotPresentationHintCardsContactRoutes.kt
    BotCardsSendSpec(
        path = "/api/bot/sendContactCard",
        command = "sendContactCard",
        kind = BotCardsSendKind.CONTACT_CARD,
        guards = listOf(MARKDOWN_CODE_GUARD, CONTACT_CARD_ENABLED_GUARD),
        missingRequiredError = "chatId required",
        parse = { obj ->
            when (val parsed = parseBotSendContactCardFields(obj)) {
                is BotSendContactCardFieldsResult.Ok -> BotCardsSendFields(
                    chatId = parsed.fields.chatId,
                    title = parsed.fields.name,
                )
                BotSendContactCardFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields -> buildBotContactCardContent(fields.title) },
    ),
)

/** 构造统一响应体（键序固定为 `["ok", "messageId", "type"]`）。 */
internal fun buildBotCardsSendResponse(messageId: String): JsonObject = buildJsonObject {
    put("ok", true)
    put("messageId", messageId)
    put("type", BOT_CARDS_SEND_MESSAGE_TYPE)
}

/** 统一注册 [specs] 声明的 Bot 展示卡片发送路由（处理体逐字对齐 `BotWidgetsStatusSendTable.kt`）。 */
internal fun Route.configureBotCardsSendTableRoutes(
    specs: List<BotCardsSendSpec>,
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
                    type = BOT_CARDS_SEND_MESSAGE_TYPE,
                )
            }.getOrNull() ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("send failed"))
            BotRepository.logCommand(bot.id, chatId, null, spec.command)
            call.respond(buildBotCardsSendResponse(msgId))
        }
    }
}
