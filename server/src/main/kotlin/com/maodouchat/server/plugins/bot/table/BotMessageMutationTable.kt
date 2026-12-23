package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotDeleteMessageFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotReactionFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotStarMessageFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotDeleteMessageFields
import com.maodouchat.server.plugins.bot.parse.parseBotEditMessage
import com.maodouchat.server.plugins.bot.parse.parseBotReactionFields
import com.maodouchat.server.plugins.bot.parse.parseBotStarMessageFields

import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.messaging.v2.ServiceMessagingV2Event
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isMessageEditEnabled
import com.maodouchat.server.service.isMessageStarringEnabled
import com.maodouchat.server.service.isReactionsEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_MESSAGE_MUTATION_PREFIX = "/api/bot/"

/** 可选的运行时功能开关预检（在读取请求体之前执行，逐字保留原处理器顺序）。 */
internal data class BotMessageMutationFeatureGate(
    val isEnabled: () -> Boolean,
    val disabledError: String,
) {
    init {
        require(disabledError.isNotBlank()) {
            "Bot message mutation disabledError must not be blank"
        }
    }
}

/** 归一化后的 Bot 消息变更请求字段（纯数据，便于单测直接断言）。 */
internal data class BotMessageMutationFields(
    val messageId: String,
    val chatId: String? = null,
    val emoji: String? = null,
    val text: String? = null,
    val keyboardRows: List<List<Map<String, String>>>? = null,
    val forceReply: Boolean = false,
)

/** 声明式解析结果：成功携带归一化字段，失败携带原处理器对应的 400 文案。 */
internal sealed interface BotMessageMutationParseResult {
    data class Ok(val fields: BotMessageMutationFields) : BotMessageMutationParseResult
    data class Invalid(val error: String) : BotMessageMutationParseResult {
        init {
            require(error.isNotBlank()) {
                "Bot message mutation parse error must not be blank"
            }
        }
    }
}

/** 单次 Bot 消息变更请求的执行上下文（共享前缀校验完成后传给 spec 的 execute）。 */
internal class BotMessageMutationContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val fields: BotMessageMutationFields,
    val serviceMessageRepo: ServiceMessageRepository,
    val conversationParticipantRepo: ConversationParticipantRepository,
    val userRepo: UserRepository? = null,
    val starMessageRepo: StarMessageRepository? = null,
    val json: Json? = null,
    val messagingV2Repository: MessagingV2Repository? = null,
) {
    val messageId: String get() = fields.messageId
}

/** 共享前缀的 Bot 消息变更（POST）路由声明式规格。 */
internal data class BotMessageMutationSpec(
    val path: String,
    val command: String,
    val featureGate: BotMessageMutationFeatureGate? = null,
    val parse: (JsonObject) -> BotMessageMutationParseResult,
    val requiresStarMessageRepo: Boolean = false,
    val requiresFanoutDeps: Boolean = false,
    val execute: suspend (BotMessageMutationContext) -> Unit,
) {
    init {
        require(path.startsWith(BOT_MESSAGE_MUTATION_PREFIX)) {
            "Bot message mutation path must start with $BOT_MESSAGE_MUTATION_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot message mutation command must not be blank: $path"
        }
    }
}

internal fun validateBotMessageMutationSpecs(specs: List<BotMessageMutationSpec>) {
    val paths = specs.map(BotMessageMutationSpec::path)
    require(paths.size == paths.toSet().size) {
        "Duplicate paths in BotMessageMutationSpec table: $paths"
    }
    val commands = specs.map(BotMessageMutationSpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotMessageMutationSpec table: $commands"
    }
}

/**
 * 共享前缀的 Bot 消息变更 POST 路由总表（Batch 39，4 条）：
 * `setMessageReaction`、`editMessage`、`deleteMessage`、`starMessage`。
 *
 * 共享前缀（逐字保留原行为；4 条均无路由层 `isBotDeliverable` 预检，均在仓储事务内检查）：
 * `requireRateLimitedBot(botSendRateLimiter)` →
 * （可选）`spec.featureGate`（关 → 403 `gate.disabledError`，位于读请求体之前）→
 * `receiveBoundedTextOrEmpty()` →
 * `requireJsonObjectOr400(body)` →
 * `spec.parse(obj)`（失败 → 400 `result.error`）→
 * `spec.execute(ctx)`。
 *
 * 差异摘要（必须逐字保留）：
 * - `setMessageReaction`：开关 `isReactionsEnabled()` 403 `"reactions_disabled"`；
 *   解析 400 `"messageId/emoji required"` / `"unsupported emoji"`；
 *   `metadata(messageId)` 404 `"message not found"`；
 *   `isParticipant(msg.chatId, bot.id)` 403 `"bot not in chat"`；
 *   `setReaction` 失败 400 `"cannot react"`；
 *   `logCommand(bot.id, msg.chatId, messageId, "setMessageReaction")`（先于 fanout）；
 *   fanout `"REACTION_SET"`；响应键序 `ok`, `messageId`, `emoji`, `reactions`。
 * - `editMessage`：开关 `isMessageEditEnabled()` 403 `"message_edit_disabled"`；
 *   解析 400 `"messageId/text required"`；无路由层 404 与前置 `isParticipant` 校验；
 *   构造 `<meta>` 附加 `inlineKeyboard` / `forceReply`；
 *   `editOwn` 失败 400 `"edit failed"`（仓储层无 48h 限制）；
 *   `logCommand(bot.id, null, messageId, "editMessage")`（第 2 参 `null`）；
 *   仅当 `edited.chatId` 非空且 `isParticipant` 时 fanout `"EDIT"`；
 *   响应键序 `status`, `messageId`。
 * - `deleteMessage`：无开关；解析 400 `"chatId/messageId required"`；
 *   `getById(messageId)` 为空或 `chatId` 不匹配 404 `"message not found"`；
 *   `msg.senderId != bot.id` 403 `"can only delete own bot messages"`；
 *   `deleteOwn` 失败不报 400，跳过 fanout 并回 200 `"status": "failed"`；
 *   成功 fanout `"DELETE"` 后再 `logCommand(bot.id, chatId, messageId, "deleteMessage")`；
 *   响应键序 `status`, `messageId`。
 * - `starMessage`：开关 `isMessageStarringEnabled()` 403 `"starring_disabled"`；
 *   解析 400 `"messageId required"`；
 *   `metadata(messageId)` 404 `"message not found"`；
 *   `isParticipant(msg.chatId, bot.id)` 403 `"bot not in chat"`；
 *   `toggleStar(..., requireBotDeliverable = true)` 失败 400 `"cannot star"`（非幂等翻转）；
 *   `logCommand(bot.id, msg.chatId, messageId, "starMessage")`；无 fanout；
 *   响应键序 `ok`, `messageId`, `starred`。
 */
internal val BOT_MESSAGE_MUTATION_TABLE: List<BotMessageMutationSpec> = listOf(
    // 原 BotReactionCoreRoutes.kt
    BotMessageMutationSpec(
        path = "/api/bot/setMessageReaction",
        command = "setMessageReaction",
        featureGate = BotMessageMutationFeatureGate(
            isEnabled = { RuntimeConfigService.isReactionsEnabled() },
            disabledError = "reactions_disabled",
        ),
        parse = { obj ->
            when (val parsed = parseBotReactionFields(obj)) {
                is BotReactionFieldsResult.Ok -> BotMessageMutationParseResult.Ok(
                    BotMessageMutationFields(
                        messageId = parsed.fields.messageId,
                        emoji = parsed.fields.emoji,
                    ),
                )
                BotReactionFieldsResult.MissingRequired ->
                    BotMessageMutationParseResult.Invalid("messageId/emoji required")
                BotReactionFieldsResult.UnsupportedEmoji ->
                    BotMessageMutationParseResult.Invalid("unsupported emoji")
            }
        },
        requiresFanoutDeps = true,
        execute = { ctx ->
            val userRepo = requireNotNull(ctx.userRepo) { "userRepo required for setMessageReaction" }
            val json = requireNotNull(ctx.json) { "json required for setMessageReaction" }
            val messagingV2Repository = requireNotNull(ctx.messagingV2Repository) {
                "messagingV2Repository required for setMessageReaction"
            }
            val emoji = requireNotNull(ctx.fields.emoji) { "setMessageReaction requires parsed emoji" }
            val messageId = ctx.messageId
            val msg = ctx.serviceMessageRepo.metadata(messageId)
                ?: return@BotMessageMutationSpec ctx.call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("message not found"),
                )
            if (!ctx.conversationParticipantRepo.isParticipant(msg.chatId, ctx.bot.id)) {
                return@BotMessageMutationSpec ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("bot not in chat"),
                )
            }
            val botReactions = ctx.serviceMessageRepo.setReaction(messageId, ctx.bot.id, emoji)
                ?: return@BotMessageMutationSpec ctx.call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("cannot react"),
                )
            BotRepository.logCommand(ctx.bot.id, msg.chatId, messageId, "setMessageReaction")
            fanoutBotEvent(
                userRepo = userRepo,
                participantRepository = ctx.conversationParticipantRepo,
                json = json,
                botId = ctx.bot.id,
                chatId = msg.chatId,
                event = ServiceMessagingV2Event(
                    action = "REACTION_SET",
                    targetMessageId = messageId,
                    reactionEmoji = emoji,
                ),
                messagingV2Repository = messagingV2Repository,
            )
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("messageId", messageId)
                    put("emoji", emoji)
                    putJsonElement("reactions", botReactions)
                },
            )
        },
    ),
    // 原 BotCoreEditRoutes.kt
    BotMessageMutationSpec(
        path = "/api/bot/editMessage",
        command = "editMessage",
        featureGate = BotMessageMutationFeatureGate(
            isEnabled = { RuntimeConfigService.isMessageEditEnabled() },
            disabledError = "message_edit_disabled",
        ),
        parse = { obj ->
            val parsed = parseBotEditMessage(obj)
            if (parsed.messageId.isBlank() || parsed.text.isBlank()) {
                BotMessageMutationParseResult.Invalid("messageId/text required")
            } else {
                BotMessageMutationParseResult.Ok(
                    BotMessageMutationFields(
                        messageId = parsed.messageId,
                        text = parsed.text,
                        keyboardRows = parsed.keyboardRows,
                        forceReply = parsed.forceReply,
                    ),
                )
            }
        },
        requiresFanoutDeps = true,
        execute = { ctx ->
            val userRepo = requireNotNull(ctx.userRepo) { "userRepo required for editMessage" }
            val json = requireNotNull(ctx.json) { "json required for editMessage" }
            val messagingV2Repository = requireNotNull(ctx.messagingV2Repository) {
                "messagingV2Repository required for editMessage"
            }
            val messageId = ctx.messageId
            val text = requireNotNull(ctx.fields.text) { "editMessage requires parsed text" }
            var contentOut = text
            val keyboardRows = ctx.fields.keyboardRows
            val forceReplyFlag = ctx.fields.forceReply
            if (!keyboardRows.isNullOrEmpty() || forceReplyFlag) {
                val metaObj = buildJsonObject {
                    if (!keyboardRows.isNullOrEmpty()) {
                        put(
                            "inlineKeyboard",
                            JsonArray(
                                keyboardRows.map { row ->
                                    JsonArray(
                                        row.map { btn ->
                                            buildJsonObject {
                                                put("text", JsonPrimitive(btn["text"].orEmpty()))
                                                put("callbackData", JsonPrimitive(btn["callbackData"].orEmpty()))
                                            }
                                        },
                                    )
                                },
                            ),
                        )
                    }
                    if (forceReplyFlag) put("forceReply", JsonPrimitive(true))
                }
                contentOut = contentOut + "<meta>" + metaObj.toString() + "</meta>"
            }
            val editedAt = System.currentTimeMillis()
            val edited = runCatching {
                ctx.serviceMessageRepo.editOwn(messageId, ctx.bot.id, contentOut, editedAt)
            }.getOrNull()
                ?: return@BotMessageMutationSpec ctx.call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("edit failed"),
                )
            BotRepository.logCommand(ctx.bot.id, null, messageId, "editMessage")
            val chatIdForEdit = edited.chatId
            if (!chatIdForEdit.isNullOrBlank()) {
                // 被移出聊天的 bot 不应再向其历史消息广播编辑给当前成员
                if (!ctx.conversationParticipantRepo.isParticipant(chatIdForEdit, ctx.bot.id)) {
                    ctx.call.respond(
                        buildJsonObject {
                            put("status", "ok")
                            put("messageId", messageId)
                        },
                    )
                    return@BotMessageMutationSpec
                }
                fanoutBotEvent(
                    userRepo = userRepo,
                    participantRepository = ctx.conversationParticipantRepo,
                    json = json,
                    botId = ctx.bot.id,
                    chatId = chatIdForEdit,
                    event = ServiceMessagingV2Event(
                        action = "EDIT",
                        targetMessageId = messageId,
                        content = contentOut,
                        editedAt = editedAt,
                    ),
                    messagingV2Repository = messagingV2Repository,
                )
            }
            ctx.call.respond(
                buildJsonObject {
                    put("status", "ok")
                    put("messageId", messageId)
                },
            )
        },
    ),
    // 原 BotChatDeleteMessageRoutes.kt
    BotMessageMutationSpec(
        path = "/api/bot/deleteMessage",
        command = "deleteMessage",
        featureGate = null,
        parse = { obj ->
            when (val parsed = parseBotDeleteMessageFields(obj)) {
                is BotDeleteMessageFieldsResult.Ok -> BotMessageMutationParseResult.Ok(
                    BotMessageMutationFields(
                        messageId = parsed.fields.messageId,
                        chatId = parsed.fields.chatId,
                    ),
                )
                BotDeleteMessageFieldsResult.Invalid ->
                    BotMessageMutationParseResult.Invalid("chatId/messageId required")
            }
        },
        requiresFanoutDeps = true,
        execute = { ctx ->
            val userRepo = requireNotNull(ctx.userRepo) { "userRepo required for deleteMessage" }
            val json = requireNotNull(ctx.json) { "json required for deleteMessage" }
            val messagingV2Repository = requireNotNull(ctx.messagingV2Repository) {
                "messagingV2Repository required for deleteMessage"
            }
            val chatId = requireNotNull(ctx.fields.chatId) { "deleteMessage requires parsed chatId" }
            val messageId = ctx.messageId
            val msg = ctx.serviceMessageRepo.getById(messageId)
            if (msg == null || msg.chatId != chatId) {
                return@BotMessageMutationSpec ctx.call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("message not found"),
                )
            }
            if (msg.senderId != ctx.bot.id) {
                return@BotMessageMutationSpec ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("can only delete own bot messages"),
                )
            }
            val deleted = runCatching {
                ctx.serviceMessageRepo.deleteOwn(messageId, ctx.bot.id)
            }.getOrNull()
            if (deleted != null) {
                fanoutBotEvent(
                    userRepo = userRepo,
                    participantRepository = ctx.conversationParticipantRepo,
                    json = json,
                    botId = ctx.bot.id,
                    chatId = chatId,
                    event = ServiceMessagingV2Event(
                        action = "DELETE",
                        targetMessageId = messageId,
                    ),
                    messagingV2Repository = messagingV2Repository,
                )
            }
            BotRepository.logCommand(ctx.bot.id, chatId, messageId, "deleteMessage")
            ctx.call.respond(
                buildJsonObject {
                    put("status", if (deleted != null) "ok" else "failed")
                    put("messageId", messageId)
                },
            )
        },
    ),
    // 原 BotChatMiscWriteRoutes.kt
    BotMessageMutationSpec(
        path = "/api/bot/starMessage",
        command = "starMessage",
        featureGate = BotMessageMutationFeatureGate(
            isEnabled = { RuntimeConfigService.isMessageStarringEnabled() },
            disabledError = "starring_disabled",
        ),
        parse = { obj ->
            when (val parsed = parseBotStarMessageFields(obj)) {
                is BotStarMessageFieldsResult.Ok -> BotMessageMutationParseResult.Ok(
                    BotMessageMutationFields(
                        messageId = parsed.fields.messageId,
                    ),
                )
                BotStarMessageFieldsResult.MissingRequired ->
                    BotMessageMutationParseResult.Invalid("messageId required")
            }
        },
        requiresStarMessageRepo = true,
        execute = { ctx ->
            val starMessageRepo = requireNotNull(ctx.starMessageRepo) {
                "starMessageRepo required for starMessage"
            }
            val messageId = ctx.messageId
            val msg = ctx.serviceMessageRepo.metadata(messageId)
                ?: return@BotMessageMutationSpec ctx.call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("message not found"),
                )
            if (!ctx.conversationParticipantRepo.isParticipant(msg.chatId, ctx.bot.id)) {
                return@BotMessageMutationSpec ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("bot not in chat"),
                )
            }
            val starred = starMessageRepo.toggleStar(
                userId = ctx.bot.id,
                messageId = messageId,
                requireBotDeliverable = true,
            )
                ?: return@BotMessageMutationSpec ctx.call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("cannot star"),
                )
            BotRepository.logCommand(ctx.bot.id, msg.chatId, messageId, "starMessage")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("messageId", messageId)
                    put("starred", starred)
                },
            )
        },
    ),
).also(::validateBotMessageMutationSpecs)

/** 统一注册 [specs] 声明的 Bot 消息变更 POST 路由（共享前缀逐字保留原行为）。 */
internal fun Route.configureBotMessageMutationTableRoutes(
    specs: List<BotMessageMutationSpec>,
    serviceMessageRepo: ServiceMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    userRepo: UserRepository? = null,
    starMessageRepo: StarMessageRepository? = null,
    json: Json? = null,
    messagingV2Repository: MessagingV2Repository? = null,
) {
    validateBotMessageMutationSpecs(specs)
    specs.forEach { spec ->
        if (spec.requiresStarMessageRepo) {
            requireNotNull(starMessageRepo) { "starMessageRepo required for ${spec.path}" }
        }
        if (spec.requiresFanoutDeps) {
            requireNotNull(userRepo) { "userRepo required for ${spec.path}" }
            requireNotNull(json) { "json required for ${spec.path}" }
            requireNotNull(messagingV2Repository) { "messagingV2Repository required for ${spec.path}" }
        }
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            spec.featureGate?.let { gate ->
                if (!gate.isEnabled()) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(gate.disabledError))
                }
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = when (val parsed = spec.parse(obj)) {
                is BotMessageMutationParseResult.Ok -> parsed.fields
                is BotMessageMutationParseResult.Invalid ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
            }
            spec.execute(
                BotMessageMutationContext(
                    call = call,
                    bot = bot,
                    fields = fields,
                    serviceMessageRepo = serviceMessageRepo,
                    conversationParticipantRepo = conversationParticipantRepo,
                    userRepo = userRepo,
                    starMessageRepo = starMessageRepo,
                    json = json,
                    messagingV2Repository = messagingV2Repository,
                ),
            )
        }
    }
}
