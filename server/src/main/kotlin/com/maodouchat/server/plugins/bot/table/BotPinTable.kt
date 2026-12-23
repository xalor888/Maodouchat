package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotPinChatMessageFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotUnpinAllChatMessagesFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotUnpinChatMessageFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotPinChatMessageFields
import com.maodouchat.server.plugins.bot.parse.parseBotUnpinAllChatMessagesFields
import com.maodouchat.server.plugins.bot.parse.parseBotUnpinChatMessageFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.PinnedMessageResponse
import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.PinResult
import com.maodouchat.server.repository.PinnedMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.blockedEitherWayIds
import com.maodouchat.server.repository.clearAll
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.isBotDeliverable
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.repository.toggle
import com.maodouchat.server.repository.unpin
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isMessagePinEnabled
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

private const val BOT_PIN_PREFIX = "/api/bot/"

/** 归一化后的 Bot 置顶解析结果（纯数据，便于单测直接断言）。 */
internal data class BotPinFields(
    val chatId: String,
    val messageId: String? = null,
)

/** 置顶路由可选特性开关守卫（在 isBotDeliverable 之后、读 body 之前执行）。 */
internal data class BotPinGuard(
    val disabledError: String,
    val isEnabled: () -> Boolean,
) {
    init {
        require(disabledError.isNotBlank()) {
            "Bot pin guard disabledError must not be blank"
        }
    }
}

/** 归一化的置顶仓储结果，覆盖 ToggleOutcome 与 UnpinOutcome。 */
internal data class BotPinMutationOutcome(
    val result: PinResult,
    val pins: List<PinnedMessageResponse> = emptyList(),
    val alreadyUnpinned: Boolean = false,
)

/** 置顶路由单次请求的执行上下文（共享前缀完成后传给 spec 的 mutate / handleResult）。 */
internal class BotPinContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val fields: BotPinFields,
    val actorIsManager: Boolean,
    val pinnedMessageRepo: PinnedMessageRepository,
    val conversationParticipantRepo: ConversationParticipantRepository,
    val userRepo: UserRepository,
    val json: Json,
)

/** 共享前缀的 Bot 消息置顶（POST）路由声明式规格。 */
internal data class BotPinSpec(
    val path: String,
    val command: String,
    val guard: BotPinGuard? = null,
    val missingRequiredError: String,
    val parse: (JsonObject) -> BotPinFields?,
    val mutate: suspend (BotPinContext) -> BotPinMutationOutcome,
    val handleResult: suspend (BotPinContext, BotPinMutationOutcome) -> Unit,
) {
    init {
        require(path.startsWith(BOT_PIN_PREFIX)) {
            "Bot pin path must start with $BOT_PIN_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot pin command must not be blank: $path"
        }
        require(missingRequiredError.isNotBlank()) {
            "Bot pin missingRequiredError must not be blank: $path"
        }
    }
}

/** pinChatMessage 结果到响应 `pinned` 字段的纯映射（仅 PINNED 为 true）。 */
internal fun resolvePinToggleState(result: PinResult): Boolean = result == PinResult.PINNED

/** 向会话成员扇出 PINNED_MESSAGES_UPDATED（排除与 bot 双向拉黑的接收者，异常兜底空集）。 */
private suspend fun fanoutPinnedMessagesUpdated(
    ctx: BotPinContext,
    pins: List<PinnedMessageResponse>,
) {
    val chatId = ctx.fields.chatId
    val botId = ctx.bot.id
    val payload = PinnedMessagesUpdatedPayload(chatId, botId, pins)
    val pinJson = ctx.json.encodeToString(
        WsMessage.serializer(),
        WsMessage(
            "PINNED_MESSAGES_UPDATED",
            ctx.json.encodeToString(PinnedMessagesUpdatedPayload.serializer(), payload),
        ),
    )
    val fanoutPids = ctx.conversationParticipantRepo.participantIds(chatId)
    val botBlockedIds = try {
        ctx.userRepo.blockedEitherWayIds(botId, fanoutPids)
    } catch (_: Exception) {
        emptySet()
    }
    fanoutPids.forEach { pid ->
        if (pid in botBlockedIds) return@forEach
        LocalRealtimeBus.publish(pid, pinJson)
    }
}

/**
 * Bot 消息置顶路由总表（3 条：pinChatMessage / unpinChatMessage / unpinAllChatMessages）。
 *
 * 差异摘要（必须逐字保留）：
 * - `pinChatMessage`：守卫 `message_pin_disabled`；缺失文案 `"chatId/messageId required"`；
 *   调 `toggle(...)`；`PINNED`/`UNPINNED` 扇出 WS 并返回 `{ok, pinned, pins, count}`；
 *   `NOT_FOUND`→404 `"message not found"`；`FORBIDDEN`→403 `"forbidden"`；
 *   `LIMIT`→400 `"pin limit reached"`；`NOT_PINNABLE`→400 `"message not pinnable"`。
 * - `unpinChatMessage`：无守卫；缺失文案 `"chatId/messageId required"`；调 `unpin(...)`；
 *   `UNPINNED` 且 `alreadyUnpinned` 时跳过 WS 直接返回 `{ok, pinned:false, messageId, alreadyUnpinned:true}`，
 *   否则扇出 WS 并返回 `{ok, pinned:false, pins, count}`；`NOT_FOUND`→404 `"message not found"`；
 *   `FORBIDDEN`→403 `"forbidden"`；`else`→400 `"unpin failed: ${outcome.result}"`。
 * - `unpinAllChatMessages`：无守卫；仅取 `chatId`，缺失文案 `"chatId required"`；调 `clearAll(...)`；
 *   `FORBIDDEN`→403 `"forbidden"`；`NOT_FOUND`→404 `"chat not found"`；
 *   其余扇出 WS 并返回 `{ok, chatId, pins, count:0}`。
 */
internal val BOT_PIN_TABLE: List<BotPinSpec> = listOf(
    // 原 BotChatActionPinRoutes.kt
    BotPinSpec(
        path = "/api/bot/pinChatMessage",
        command = "pinChatMessage",
        guard = BotPinGuard(
            disabledError = "message_pin_disabled",
            isEnabled = { RuntimeConfigService.isMessagePinEnabled() },
        ),
        missingRequiredError = "chatId/messageId required",
        parse = { obj ->
            when (val parsed = parseBotPinChatMessageFields(obj)) {
                is BotPinChatMessageFieldsResult.Ok -> BotPinFields(
                    chatId = parsed.fields.chatId,
                    messageId = parsed.fields.messageId,
                )
                BotPinChatMessageFieldsResult.MissingRequired -> null
            }
        },
        mutate = { ctx ->
            val messageId = requireNotNull(ctx.fields.messageId) {
                "pinChatMessage requires parsed messageId"
            }
            val outcome = ctx.pinnedMessageRepo.toggle(
                chatId = ctx.fields.chatId,
                messageId = messageId,
                actorId = ctx.bot.id,
                actorIsManager = ctx.actorIsManager,
                requireBotDeliverable = true,
            )
            BotPinMutationOutcome(result = outcome.result, pins = outcome.pins)
        },
        handleResult = { ctx, outcome ->
            when (outcome.result) {
                PinResult.PINNED,
                PinResult.UNPINNED -> {
                    val pinned = resolvePinToggleState(outcome.result)
                    fanoutPinnedMessagesUpdated(ctx, outcome.pins)
                    ctx.call.respond(
                        buildJsonObject {
                            put("ok", true)
                            put("pinned", pinned)
                            putJsonElement("pins", outcome.pins)
                            put("count", outcome.pins.size)
                        },
                    )
                }
                PinResult.NOT_FOUND ->
                    ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("message not found"))
                PinResult.FORBIDDEN ->
                    ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
                PinResult.LIMIT ->
                    ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("pin limit reached"))
                PinResult.NOT_PINNABLE ->
                    ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("message not pinnable"))
            }
        },
    ),
    // 原 BotGeoMiscPinRoutes.kt
    BotPinSpec(
        path = "/api/bot/unpinChatMessage",
        command = "unpinChatMessage",
        guard = null,
        missingRequiredError = "chatId/messageId required",
        parse = { obj ->
            when (val parsed = parseBotUnpinChatMessageFields(obj)) {
                is BotUnpinChatMessageFieldsResult.Ok -> BotPinFields(
                    chatId = parsed.fields.chatId,
                    messageId = parsed.fields.messageId,
                )
                BotUnpinChatMessageFieldsResult.MissingRequired -> null
            }
        },
        mutate = { ctx ->
            val messageId = requireNotNull(ctx.fields.messageId) {
                "unpinChatMessage requires parsed messageId"
            }
            val outcome = ctx.pinnedMessageRepo.unpin(
                chatId = ctx.fields.chatId,
                messageId = messageId,
                actorId = ctx.bot.id,
                actorIsManager = ctx.actorIsManager,
                requireBotDeliverable = true,
            )
            BotPinMutationOutcome(
                result = outcome.result,
                pins = outcome.pins,
                alreadyUnpinned = outcome.alreadyUnpinned,
            )
        },
        handleResult = { ctx, outcome ->
            val messageId = requireNotNull(ctx.fields.messageId) {
                "unpinChatMessage requires parsed messageId"
            }
            when (outcome.result) {
                PinResult.UNPINNED -> {
                    if (outcome.alreadyUnpinned) {
                        ctx.call.respond(
                            buildJsonObject {
                                put("ok", true)
                                put("pinned", false)
                                put("messageId", messageId)
                                put("alreadyUnpinned", true)
                            },
                        )
                    } else {
                        fanoutPinnedMessagesUpdated(ctx, outcome.pins)
                        ctx.call.respond(
                            buildJsonObject {
                                put("ok", true)
                                put("pinned", false)
                                putJsonElement("pins", outcome.pins)
                                put("count", outcome.pins.size)
                            },
                        )
                    }
                }
                PinResult.NOT_FOUND ->
                    ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("message not found"))
                PinResult.FORBIDDEN ->
                    ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
                else ->
                    ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("unpin failed: ${outcome.result}"))
            }
        },
    ),
    // 原 BotChatPinRoutes.kt
    BotPinSpec(
        path = "/api/bot/unpinAllChatMessages",
        command = "unpinAllChatMessages",
        guard = null,
        missingRequiredError = "chatId required",
        parse = { obj ->
            when (val parsed = parseBotUnpinAllChatMessagesFields(obj)) {
                is BotUnpinAllChatMessagesFieldsResult.Ok -> BotPinFields(
                    chatId = parsed.fields.chatId,
                    messageId = null,
                )
                BotUnpinAllChatMessagesFieldsResult.MissingRequired -> null
            }
        },
        mutate = { ctx ->
            val outcome = ctx.pinnedMessageRepo.clearAll(
                chatId = ctx.fields.chatId,
                actorId = ctx.bot.id,
                actorIsManager = ctx.actorIsManager,
                requireBotDeliverable = true,
            )
            BotPinMutationOutcome(result = outcome.result, pins = outcome.pins)
        },
        handleResult = { ctx, outcome ->
            when (outcome.result) {
                PinResult.FORBIDDEN ->
                    ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
                PinResult.NOT_FOUND ->
                    ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("chat not found"))
                else -> {
                    fanoutPinnedMessagesUpdated(ctx, outcome.pins)
                    ctx.call.respond(
                        buildJsonObject {
                            put("ok", true)
                            put("chatId", ctx.fields.chatId)
                            putJsonElement("pins", outcome.pins)
                            put("count", 0)
                        },
                    )
                }
            }
        },
    ),
)

/** 统一注册 [specs] 声明的 Bot 消息置顶路由（共享前缀逐字保留原行为，结果处理由 spec 承载）。 */
internal fun Route.configureBotPinTableRoutes(
    specs: List<BotPinSpec>,
    userRepo: UserRepository,
    pinnedMessageRepo: PinnedMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            if (!BotRepository.isBotDeliverable(bot.id)) {
                return@post call.respondBotUnavailable()
            }
            val guard = spec.guard
            if (guard != null && !guard.isEnabled()) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(guard.disabledError))
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = spec.parse(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingRequiredError))
            val chatId = fields.chatId
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val chat = conversationQueryRepo.getById(chatId)
                ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("chat not found"))
            // Bots act as managers for pin in groups where they are members; 1:1 always ok.
            // 与 unpinChatMessage / unpinAllChatMessages 的 isOwnerOrAdmin 口径对齐。
            val actorIsManager = if (chat.isGroup) {
                conversationParticipantRepo.isOwnerOrAdmin(chatId, bot.id)
            } else {
                true
            }
            val ctx = BotPinContext(
                call = call,
                bot = bot,
                fields = fields,
                actorIsManager = actorIsManager,
                pinnedMessageRepo = pinnedMessageRepo,
                conversationParticipantRepo = conversationParticipantRepo,
                userRepo = userRepo,
                json = json,
            )
            val outcome = spec.mutate(ctx)
            BotRepository.logCommand(bot.id, chatId, null, spec.command)
            spec.handleResult(ctx, outcome)
        }
    }
}
