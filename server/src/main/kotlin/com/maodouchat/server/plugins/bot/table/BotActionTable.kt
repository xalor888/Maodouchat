package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotDeleteUpdatesFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotLogEventFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendChatActionFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotDeleteUpdatesFields
import com.maodouchat.server.plugins.bot.parse.parseBotLogEventFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendChatActionFields
import com.maodouchat.server.plugins.bot.parse.parseJsonObjectEnvelopeOrNull

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.blockedEitherWayIds
import com.maodouchat.server.repository.deleteUpdates
import com.maodouchat.server.repository.logCommand
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_ACTION_PREFIX = "/api/bot/"

private val BOT_TYPING_ACTIONS = setOf(
    "typing",
    "upload_photo",
    "record_video",
    "upload_video",
    "record_voice",
    "upload_document",
    "find_location",
)

/** 归一化后的 Bot 动作请求字段（纯数据，便于单测直接断言）。 */
internal data class BotActionFields(
    val chatId: String? = null,
    val userId: String? = null,
    val action: String? = null,
    val event: String? = null,
    val upTo: Long? = null,
)

/** 声明式解析结果：成功携带归一化字段，失败携带原处理器对应的 400 文案。 */
internal sealed interface BotActionParseResult {
    data class Ok(val fields: BotActionFields) : BotActionParseResult
    data class Invalid(val error: String) : BotActionParseResult {
        init {
            require(error.isNotBlank()) {
                "Bot action parse error must not be blank"
            }
        }
    }
}

/** 单次 Bot 动作请求的执行上下文（共享前缀校验完成后传给 spec 的 execute）。 */
internal class BotActionContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val fields: BotActionFields,
    val conversationParticipantRepo: ConversationParticipantRepository? = null,
    val userRepo: UserRepository? = null,
    val json: Json? = null,
)

/** 共享前缀的 Bot 动作（POST）路由声明式规格。 */
internal data class BotActionSpec(
    val path: String,
    val command: String,
    val strictJsonObject: Boolean,
    val parse: (JsonObject?, Parameters) -> BotActionParseResult,
    val requiresParticipantRepo: Boolean = false,
    val requiresTypingFanoutDeps: Boolean = false,
    val execute: suspend (BotActionContext) -> Unit,
) {
    init {
        require(path.startsWith(BOT_ACTION_PREFIX)) {
            "Bot action path must start with $BOT_ACTION_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot action command must not be blank: $path"
        }
    }
}

internal fun validateBotActionSpecs(specs: List<BotActionSpec>) {
    val paths = specs.map(BotActionSpec::path)
    require(paths.size == paths.toSet().size) {
        "Duplicate paths in BotActionSpec table: $paths"
    }
    val commands = specs.map(BotActionSpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotActionSpec table: $commands"
    }
}

/**
 * 共享前缀的 Bot 动作 POST 路由总表（Batch 41，3 条）：
 * `sendChatAction`、`logEvent`、`deleteUpdates`。
 *
 * 共享前缀（逐字保留原行为；3 条均无 `isBotDeliverable` 预检）：
 * `requireRateLimitedBot(botSendRateLimiter)` →
 * `receiveBoundedTextOrEmpty()` →
 * (`strictJsonObject = true` 时 `requireJsonObjectOr400(body)`；`false` 时 `parseJsonObjectEnvelopeOrNull(body)`) →
 * `spec.parse(obj, call.request.queryParameters)`（`Invalid` → 400 `parsed.error`）→
 * `spec.execute(ctx)`。
 *
 * 三条差异摘要（必须逐字保留）：
 * - `sendChatAction`（原 `BotChatActionSendRoutes.kt`）：严格 JSON 对象；`parseBotSendChatActionFields`
 *   （400 `"chatId required"`）；`isParticipant(chatId, bot.id)`（否 → 403 `"bot not in chat"`）；
 *   对非 bot 且非双向拉黑的成员发 WS `USER_TYPING`（吞非取消异常）；
 *   `logCommand(bot.id, chatId, null, "sendChatAction:$action")`；响应键序 `ok`, `action`。
 * - `logEvent`（原 `BotMediaBehaviorRoutes.kt`）：严格 JSON 对象；`parseBotLogEventFields`
 *   （400 `"event, name, chatId and userId must be strings"`）；
 *   `chatId != null && !isParticipant(chatId, bot.id)` → 403 `"bot not in chat"`；
 *   `userId != null && (chatId == null || !isParticipant(chatId, userId))` → 400 `"user is not in chat"`；
 *   `logCommand(bot.id, chatId, userId, "logEvent:$event")`；响应键序 `ok`, `event`。
 * - `deleteUpdates`（原 `BotMediaBehaviorRoutes.kt`）：宽松 JSON 信封（坏/空/非对象 JSON 得 `null` 继续回退 query `upToId`）；
 *   `parseBotDeleteUpdatesFields(obj, parseRawOrNull(queryParameters, "upToId"))`
 *   （400 `"upToId required"`）；无成员校验；`BotRepository.deleteUpdates(bot.id, upTo)`；
 *   `logCommand(bot.id, null, null, "deleteUpdates")`；响应键序 `ok`, `deleted`, `upToId`。
 */
internal val BOT_ACTION_TABLE: List<BotActionSpec> = listOf(
    BotActionSpec(
        path = "/api/bot/sendChatAction",
        command = "sendChatAction",
        strictJsonObject = true,
        parse = { obj, _ ->
            val nonNullObj = requireNotNull(obj) { "sendChatAction requires parsed JsonObject" }
            when (val parsed = parseBotSendChatActionFields(nonNullObj)) {
                is BotSendChatActionFieldsResult.Ok -> BotActionParseResult.Ok(
                    BotActionFields(
                        chatId = parsed.fields.chatId,
                        action = parsed.fields.action,
                    ),
                )
                BotSendChatActionFieldsResult.MissingRequired ->
                    BotActionParseResult.Invalid("chatId required")
            }
        },
        requiresParticipantRepo = true,
        requiresTypingFanoutDeps = true,
        execute = { ctx ->
            val chatId = requireNotNull(ctx.fields.chatId) {
                "sendChatAction requires parsed chatId"
            }
            val action = requireNotNull(ctx.fields.action) {
                "sendChatAction requires parsed action"
            }
            val conversationParticipantRepo = requireNotNull(ctx.conversationParticipantRepo) {
                "conversationParticipantRepo required for sendChatAction"
            }
            val userRepo = requireNotNull(ctx.userRepo) {
                "userRepo required for sendChatAction"
            }
            val json = requireNotNull(ctx.json) {
                "json required for sendChatAction"
            }
            if (!conversationParticipantRepo.isParticipant(chatId, ctx.bot.id)) {
                return@BotActionSpec ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("bot not in chat"),
                )
            }
            val isTyping = action in BOT_TYPING_ACTIONS
            val payload = json.encodeToString(
                WsMessage(
                    "USER_TYPING",
                    json.encodeToString(TypingPayload(ctx.bot.id, chatId, isTyping)),
                ),
            )
            try {
                // typing 侧信道同样过滤拉黑 bot 的接收方（与用户 WS TYPING 双向拉黑过滤一致）
                val typingPids = conversationParticipantRepo.participantIds(chatId).filter { it != ctx.bot.id }
                val botBlockedIds = try {
                    userRepo.blockedEitherWayIds(ctx.bot.id, typingPids)
                } catch (_: Exception) {
                    emptySet()
                }
                typingPids.forEach { pid ->
                    if (pid in botBlockedIds) return@forEach
                    LocalRealtimeBus.publish(pid, payload)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            BotRepository.logCommand(ctx.bot.id, chatId, null, "sendChatAction:$action")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("action", action)
                },
            )
        },
    ),
    BotActionSpec(
        path = "/api/bot/logEvent",
        command = "logEvent",
        strictJsonObject = true,
        parse = { obj, _ ->
            val nonNullObj = requireNotNull(obj) { "logEvent requires parsed JsonObject" }
            when (val parsed = parseBotLogEventFields(nonNullObj)) {
                is BotLogEventFieldsResult.Ok -> BotActionParseResult.Ok(
                    BotActionFields(
                        chatId = parsed.fields.chatId,
                        userId = parsed.fields.userId,
                        event = parsed.fields.event,
                    ),
                )
                BotLogEventFieldsResult.InvalidType ->
                    BotActionParseResult.Invalid("event, name, chatId and userId must be strings")
            }
        },
        requiresParticipantRepo = true,
        execute = { ctx ->
            val conversationParticipantRepo = requireNotNull(ctx.conversationParticipantRepo) {
                "conversationParticipantRepo required for logEvent"
            }
            val chatId = ctx.fields.chatId
            val userId = ctx.fields.userId
            val event = requireNotNull(ctx.fields.event) {
                "logEvent requires parsed event"
            }
            if (chatId != null && !conversationParticipantRepo.isParticipant(chatId, ctx.bot.id)) {
                return@BotActionSpec ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("bot not in chat"),
                )
            }
            if (userId != null && (chatId == null || !conversationParticipantRepo.isParticipant(chatId, userId))) {
                return@BotActionSpec ctx.call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("user is not in chat"),
                )
            }
            BotRepository.logCommand(ctx.bot.id, chatId, userId, "logEvent:$event")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("event", event)
                },
            )
        },
    ),
    BotActionSpec(
        path = "/api/bot/deleteUpdates",
        command = "deleteUpdates",
        strictJsonObject = false,
        parse = { obj, queryParams ->
            when (val parsed = parseBotDeleteUpdatesFields(obj, parseRawOrNull(queryParams, "upToId"))) {
                is BotDeleteUpdatesFieldsResult.Ok -> BotActionParseResult.Ok(
                    BotActionFields(upTo = parsed.fields.upTo),
                )
                BotDeleteUpdatesFieldsResult.Invalid ->
                    BotActionParseResult.Invalid("upToId required")
            }
        },
        execute = { ctx ->
            val upTo = requireNotNull(ctx.fields.upTo) {
                "deleteUpdates requires parsed upTo"
            }
            val n = BotRepository.deleteUpdates(ctx.bot.id, upTo)
            BotRepository.logCommand(ctx.bot.id, null, null, "deleteUpdates")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("deleted", n)
                    put("upToId", upTo)
                },
            )
        },
    ),
).also(::validateBotActionSpecs)

/** 统一注册 [specs] 声明的 Bot 动作 POST 路由（共享前缀逐字保留原行为）。 */
internal fun Route.configureBotActionTableRoutes(
    specs: List<BotActionSpec>,
    botSendRateLimiter: BoundedRateLimiter,
    conversationParticipantRepo: ConversationParticipantRepository? = null,
    userRepo: UserRepository? = null,
    json: Json? = null,
) {
    validateBotActionSpecs(specs)
    specs.forEach { spec ->
        if (spec.requiresParticipantRepo) {
            requireNotNull(conversationParticipantRepo) {
                "conversationParticipantRepo required for ${spec.path}"
            }
        }
        if (spec.requiresTypingFanoutDeps) {
            requireNotNull(userRepo) { "userRepo required for ${spec.path}" }
            requireNotNull(json) { "json required for ${spec.path}" }
        }
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            val body = call.receiveBoundedTextOrEmpty()
            val obj = if (spec.strictJsonObject) {
                call.requireJsonObjectOr400(body) ?: return@post
            } else {
                parseJsonObjectEnvelopeOrNull(body)
            }
            val fields = when (val parsed = spec.parse(obj, call.request.queryParameters)) {
                is BotActionParseResult.Ok -> parsed.fields
                is BotActionParseResult.Invalid ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
            }
            spec.execute(
                BotActionContext(
                    call = call,
                    bot = bot,
                    fields = fields,
                    conversationParticipantRepo = conversationParticipantRepo,
                    userRepo = userRepo,
                    json = json,
                ),
            )
        }
    }
}
