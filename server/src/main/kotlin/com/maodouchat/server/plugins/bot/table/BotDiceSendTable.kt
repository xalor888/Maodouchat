package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotSendDiceCustomFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendDiceFieldsResult
import com.maodouchat.server.plugins.bot.parse.buildBotDiceContent
import com.maodouchat.server.plugins.bot.parse.buildBotDiceCustomContent
import com.maodouchat.server.plugins.bot.parse.parseBotSendDiceCustomFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendDiceFields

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
import com.maodouchat.server.service.isGroupPlayEnabled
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

private const val BOT_DICE_SEND_PREFIX = "/api/bot/"
private val BOT_DICE_RESPONSE_KEY_SET = setOf("ok", "messageId", "value", "sides")

/** Bot 骰子发送路由种类。 */
internal enum class BotDiceSendKind {
    DICE,
    DICE_CUSTOM,
}

/**
 * 归一化后的骰子发送解析结果（纯数据，便于单测直接断言）。
 *
 * 对于 [BotDiceSendKind.DICE]：`diceEmoji` 保留原样值（空白/缺省为 null）；
 * 对于 [BotDiceSendKind.DICE_CUSTOM]：`diceEmoji` 固定为 null。
 */
internal data class BotDiceSendFields(
    val chatId: String,
    val diceEmoji: String?,
    val sides: Int,
)

/** 同构 Bot 骰子发送（POST）路由的声明式规格。 */
internal data class BotDiceSendSpec(
    val path: String,
    val command: String,
    val kind: BotDiceSendKind,
    val guardBeforeParse: Boolean,
    val guardError: String,
    val missingRequiredError: String,
    val parse: (JsonObject) -> BotDiceSendFields?,
    val buildContent: (BotDiceSendFields, Int) -> String,
    val responseKeys: List<String>,
) {
    init {
        require(path.startsWith(BOT_DICE_SEND_PREFIX)) {
            "Bot dice send path must start with $BOT_DICE_SEND_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot dice send command must not be blank: $path"
        }
        require(guardError.isNotBlank()) {
            "Bot dice send guardError must not be blank: $path"
        }
        require(missingRequiredError.isNotBlank()) {
            "Bot dice send missingRequiredError must not be blank: $path"
        }
        require(responseKeys.isNotEmpty()) {
            "Bot dice send responseKeys must not be empty: $path"
        }
        require(responseKeys.size == responseKeys.toSet().size) {
            "Bot dice send responseKeys must be unique: $path"
        }
        require(responseKeys.toSet() == BOT_DICE_RESPONSE_KEY_SET) {
            "Bot dice send responseKeys must match $BOT_DICE_RESPONSE_KEY_SET: $path ($responseKeys)"
        }
    }
}

/**
 * 同构 Bot 骰子发送路由总表（2 条：sendDice / sendDiceCustom）。
 *
 * 差异摘要（必须逐字保留）：
 * - `sendDice`（原 BotPollSendRoutes.kt）：groupPlay 守卫在成员校验之后（`"group play disabled"`），
 *   `msgId/now` 在 `content` 之前生成，内容 `"{emoji ?: 🎲} {value}/{sides}"`，
 *   响应键序 `ok, messageId, value, sides`。
 * - `sendDiceCustom`（原 BotPollQuizSendRoutes.kt）：groupPlay 守卫在 parse 之前（`"group_play_disabled"`），
 *   `content` 在 `msgId/now` 之前生成，内容 `"DICE:$sides|$value|bot dice roll"`，
 *   响应键序 `ok, messageId, sides, value`。
 */
internal val BOT_DICE_SEND_TABLE: List<BotDiceSendSpec> = listOf(
    // 原 BotPollSendRoutes.kt
    BotDiceSendSpec(
        path = "/api/bot/sendDice",
        command = "sendDice",
        kind = BotDiceSendKind.DICE,
        guardBeforeParse = false,
        guardError = "group play disabled",
        missingRequiredError = "chatId required",
        parse = { obj ->
            when (val parsed = parseBotSendDiceFields(obj)) {
                is BotSendDiceFieldsResult.Ok -> BotDiceSendFields(
                    chatId = parsed.fields.chatId,
                    diceEmoji = parsed.fields.diceEmoji,
                    sides = parsed.fields.sides,
                )
                BotSendDiceFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields, value -> buildBotDiceContent(fields.diceEmoji, value, fields.sides) },
        responseKeys = listOf("ok", "messageId", "value", "sides"),
    ),
    // 原 BotPollQuizSendRoutes.kt
    BotDiceSendSpec(
        path = "/api/bot/sendDiceCustom",
        command = "sendDiceCustom",
        kind = BotDiceSendKind.DICE_CUSTOM,
        guardBeforeParse = true,
        guardError = "group_play_disabled",
        missingRequiredError = "chatId required",
        parse = { obj ->
            when (val parsed = parseBotSendDiceCustomFields(obj)) {
                is BotSendDiceCustomFieldsResult.Ok -> BotDiceSendFields(
                    chatId = parsed.fields.chatId,
                    diceEmoji = null,
                    sides = parsed.fields.sides,
                )
                BotSendDiceCustomFieldsResult.MissingRequired -> null
            }
        },
        buildContent = { fields, value -> buildBotDiceCustomContent(fields.sides, value) },
        responseKeys = listOf("ok", "messageId", "sides", "value"),
    ),
)

/** 按 [spec.responseKeys] 声明的顺序构造响应体，逐字保留两条路由的键序差异。 */
internal fun buildBotDiceSendResponse(
    spec: BotDiceSendSpec,
    messageId: String,
    value: Int,
    sides: Int,
): JsonObject = buildJsonObject {
    spec.responseKeys.forEach { key ->
        when (key) {
            "ok" -> put("ok", true)
            "messageId" -> put("messageId", messageId)
            "value" -> put("value", value)
            "sides" -> put("sides", sides)
            else -> error("Unknown BotDiceSendSpec response key: $key (${spec.path})")
        }
    }
}

/** 统一注册 [specs] 声明的 Bot 骰子发送路由（处理体以 BotPollSendRoutes 的 sendDice 为模板，逐字保留两路由差异）。 */
internal fun Route.configureBotDiceSendTableRoutes(
    specs: List<BotDiceSendSpec>,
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
            if (spec.guardBeforeParse && !RuntimeConfigService.isGroupPlayEnabled()) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(spec.guardError))
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = spec.parse(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingRequiredError))
            val chatId = fields.chatId
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            if (!spec.guardBeforeParse && !RuntimeConfigService.isGroupPlayEnabled()) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(spec.guardError))
            }
            val value = (1..fields.sides).random()
            val msgId: String
            val now: Long
            val content: String
            when (spec.kind) {
                BotDiceSendKind.DICE -> {
                    // 保持原 sendDice 顺序：value -> msgId -> now -> content。
                    msgId = "bot_" + UUID.randomUUID().toString().replace("-", "").take(16)
                    now = System.currentTimeMillis()
                    content = spec.buildContent(fields, value)
                }
                BotDiceSendKind.DICE_CUSTOM -> {
                    // 保持原 sendDiceCustom 顺序：value -> content -> msgId -> now。
                    content = spec.buildContent(fields, value)
                    msgId = "bot_" + UUID.randomUUID().toString().replace("-", "").take(16)
                    now = System.currentTimeMillis()
                }
            }
            val ok = runCatchingBotPublish {
                serviceMessageRepo.insert(msgId, chatId, bot.id, content, now, "TEXT")
            }.getOrDefault(false)
            if (!ok) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("send failed"))
            BotRepository.logCommand(bot.id, chatId, null, spec.command)
            val botMessage = MessageResponse(
                id = msgId,
                chatId = chatId,
                senderId = bot.id,
                content = content,
                type = "TEXT",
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
            call.respond(buildBotDiceSendResponse(spec, msgId, value, fields.sides))
        }
    }
}
