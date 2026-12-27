package com.maodouchat.server.plugins

import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.messaging.v2.ServiceMessagingV2Event
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.MessageResponse
import com.maodouchat.server.plugins.bot.parse.BotEditMessageCaptionFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendPollFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendPollQuizFieldsResult
import com.maodouchat.server.plugins.bot.parse.buildBotEditCaptionContent
import com.maodouchat.server.plugins.bot.parse.buildBotPollQuizContent
import com.maodouchat.server.plugins.bot.parse.buildBotPollSummary
import com.maodouchat.server.plugins.bot.parse.isPeerE2eeContent
import com.maodouchat.server.plugins.bot.parse.parseBotEditMessageCaptionFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendPollFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendPollQuizFields
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ChannelPublishForbiddenException
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.PollRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createPoll
import com.maodouchat.server.repository.editOwn
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.insert
import com.maodouchat.server.repository.isBotDeliverable
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isGroupPlayEnabled
import com.maodouchat.server.service.isMessageEditEnabled
import com.maodouchat.server.service.isPollsEnabled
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
import java.util.UUID

private const val BOT_POLL_CONTENT_PREFIX = "/api/bot/"

/** 归一化后的 Bot 投票/标题编辑请求字段（纯数据，便于单测直接断言）。 */
internal data class BotPollContentFields(
    val chatId: String? = null,
    val messageId: String? = null,
    val caption: String? = null,
    val question: String? = null,
    val options: List<String> = emptyList(),
    val correctOptionIndex: Int = 0,
    val multi: Boolean = false,
    val anonymous: Boolean = false,
    val closesAt: Long? = null,
)

/** 声明式解析结果：成功携带归一化字段，失败携带原处理器对应的 400 文案。 */
internal sealed interface BotPollContentParseResult {
    data class Ok(val fields: BotPollContentFields) : BotPollContentParseResult
    data class Invalid(val error: String) : BotPollContentParseResult {
        init {
            require(error.isNotBlank()) {
                "Bot poll content parse error must not be blank"
            }
        }
    }
}

/** 单次 Bot 投票/标题编辑请求的执行上下文。 */
internal class BotPollContentContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val fields: BotPollContentFields,
    val userRepo: UserRepository,
    val serviceMessageRepo: ServiceMessageRepository,
    val conversationParticipantRepo: ConversationParticipantRepository,
    val json: Json,
    val messagingV2Repository: MessagingV2Repository,
)

/** 共享运行时开关守卫与严格 JSON 前缀的 Bot 投票/标题编辑 POST 路由规格。 */
internal data class BotPollContentSpec(
    val path: String,
    val command: String,
    val requireDeliverableBeforeFlag: Boolean,
    val featureEnabled: () -> Boolean,
    val disabledError: String,
    val parse: (JsonObject) -> BotPollContentParseResult,
    val execute: suspend (BotPollContentContext) -> Unit,
) {
    init {
        require(path.startsWith(BOT_POLL_CONTENT_PREFIX) && path.removePrefix(BOT_POLL_CONTENT_PREFIX).isNotBlank()) {
            "Bot poll content path must start with $BOT_POLL_CONTENT_PREFIX and be non-empty: $path"
        }
        require(command.isNotBlank()) {
            "Bot poll content command must not be blank: $path"
        }
        require(disabledError.isNotBlank()) {
            "Bot poll content disabledError must not be blank: $path"
        }
    }
}

internal fun validateBotPollContentSpecs(specs: List<BotPollContentSpec>) {
    val paths = specs.map(BotPollContentSpec::path)
    require(paths.size == paths.toSet().size) {
        "Duplicate paths in BotPollContentSpec table: $paths"
    }
    val commands = specs.map(BotPollContentSpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotPollContentSpec table: $commands"
    }
}

/**
 * 共享开关前置校验的 Bot 投票/标题编辑 POST 路由总表（3 条）：
 * `editMessageCaption`、`sendPollQuiz`、`sendPoll`。
 *
 * 共享前缀（逐字保留原行为）：
 * `requireRateLimitedBot(botSendRateLimiter)` →
 * （可选）`isBotDeliverable(bot.id)`（否 → `respondBotUnavailable()`）→
 * `featureEnabled()`（否 → 403 `disabledError`）→
 * `receiveBoundedTextOrEmpty()` →
 * `requireJsonObjectOr400(body)` →
 * `spec.parse(obj)`（`Invalid` → 400）→
 * `spec.execute(ctx)`。
 */
internal val BOT_POLL_CONTENT_TABLE: List<BotPollContentSpec> = listOf(
    BotPollContentSpec(
        path = "/api/bot/editMessageCaption",
        command = "editMessageCaption",
        requireDeliverableBeforeFlag = false,
        featureEnabled = { RuntimeConfigService.isMessageEditEnabled() },
        disabledError = "message_edit_disabled",
        parse = { obj ->
            when (val parsed = parseBotEditMessageCaptionFields(obj)) {
                is BotEditMessageCaptionFieldsResult.Ok -> BotPollContentParseResult.Ok(
                    BotPollContentFields(
                        messageId = parsed.fields.messageId,
                        caption = parsed.fields.caption,
                    ),
                )
                BotEditMessageCaptionFieldsResult.MissingMessageId ->
                    BotPollContentParseResult.Invalid("messageId required")
            }
        },
        execute = { ctx ->
            val messageId = requireNotNull(ctx.fields.messageId) {
                "editMessageCaption requires messageId"
            }
            val caption = ctx.fields.caption.orEmpty()
            val existing = ctx.serviceMessageRepo.getById(messageId)
                ?: return@BotPollContentSpec ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("message not found"))
            if (existing.senderId != ctx.bot.id) {
                return@BotPollContentSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("not your message"))
            }
            if (!ctx.conversationParticipantRepo.isParticipant(existing.chatId, ctx.bot.id)) {
                return@BotPollContentSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val body0 = existing.content.orEmpty()
            if (isPeerE2eeContent(body0)) {
                return@BotPollContentSpec ctx.call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("cannot edit peer E2EE message"),
                )
            }
            val newBody = buildBotEditCaptionContent(body0, caption)
            val editedAt = System.currentTimeMillis()
            val edited = runCatching {
                ctx.serviceMessageRepo.editOwn(messageId, ctx.bot.id, newBody, editedAt)
            }.getOrNull()
            if (edited == null) {
                return@BotPollContentSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("edit failed"))
            }
            BotRepository.logCommand(ctx.bot.id, existing.chatId, messageId, "editMessageCaption")
            fanoutBotEvent(
                userRepo = ctx.userRepo,
                participantRepository = ctx.conversationParticipantRepo,
                json = ctx.json,
                botId = ctx.bot.id,
                chatId = existing.chatId,
                event = ServiceMessagingV2Event(
                    action = "EDIT",
                    targetMessageId = messageId,
                    content = newBody,
                    editedAt = editedAt,
                ),
                messagingV2Repository = ctx.messagingV2Repository,
            )
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("messageId", messageId)
                    put("caption", caption.take(200))
                },
            )
        },
    ),
    BotPollContentSpec(
        path = "/api/bot/sendPollQuiz",
        command = "sendPollQuiz",
        requireDeliverableBeforeFlag = false,
        featureEnabled = { RuntimeConfigService.isGroupPlayEnabled() },
        disabledError = "group_play_disabled",
        parse = { obj ->
            when (val result = parseBotSendPollQuizFields(obj)) {
                is BotSendPollQuizFieldsResult.Ok -> BotPollContentParseResult.Ok(
                    BotPollContentFields(
                        chatId = result.fields.chatId,
                        question = result.fields.question,
                        options = result.fields.options,
                        correctOptionIndex = result.fields.correctOptionIndex,
                    ),
                )
                BotSendPollQuizFieldsResult.MissingRequired ->
                    BotPollContentParseResult.Invalid("chatId/question/options required")
            }
        },
        execute = { ctx ->
            val chatId = requireNotNull(ctx.fields.chatId) { "sendPollQuiz requires chatId" }
            val question = requireNotNull(ctx.fields.question) { "sendPollQuiz requires question" }
            if (!ctx.conversationParticipantRepo.isParticipant(chatId, ctx.bot.id)) {
                return@BotPollContentSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val safeIdx = ctx.fields.correctOptionIndex.coerceIn(0, ctx.fields.options.lastIndex)
            val content = buildBotPollQuizContent(question, ctx.fields.options, safeIdx)
            val msgId = "bot_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val now = System.currentTimeMillis()
            val ok = runCatchingBotPublish {
                ctx.serviceMessageRepo.insert(msgId, chatId, ctx.bot.id, content, now, "TEXT")
            }.getOrDefault(false)
            if (!ok) {
                return@BotPollContentSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("send failed"))
            }
            BotRepository.logCommand(ctx.bot.id, chatId, null, "sendPollQuiz")
            val botMessage = MessageResponse(
                id = msgId,
                chatId = chatId,
                senderId = ctx.bot.id,
                content = content,
                type = "TEXT",
                timestamp = now,
                status = "SENT",
            )
            fanoutBotMessage(
                ctx.userRepo,
                ctx.conversationParticipantRepo,
                ctx.json,
                ctx.bot.id,
                chatId,
                botMessage,
                messagingV2Repository = ctx.messagingV2Repository,
            )
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("messageId", msgId)
                    put("correctOptionIndex", safeIdx)
                },
            )
        },
    ),
    BotPollContentSpec(
        path = "/api/bot/sendPoll",
        command = "sendPoll",
        requireDeliverableBeforeFlag = true,
        featureEnabled = { RuntimeConfigService.isPollsEnabled() },
        disabledError = "polls_disabled",
        parse = { obj ->
            when (val parsed = parseBotSendPollFields(obj)) {
                is BotSendPollFieldsResult.Ok -> BotPollContentParseResult.Ok(
                    BotPollContentFields(
                        chatId = parsed.fields.chatId,
                        question = parsed.fields.question,
                        options = parsed.fields.options,
                        multi = parsed.fields.multi,
                        anonymous = parsed.fields.anonymous,
                        closesAt = parsed.fields.closesAt,
                    ),
                )
                BotSendPollFieldsResult.MissingRequired ->
                    BotPollContentParseResult.Invalid("chatId/question/options(>=2) required")
            }
        },
        execute = { ctx ->
            val chatId = requireNotNull(ctx.fields.chatId) { "sendPoll requires chatId" }
            val question = requireNotNull(ctx.fields.question) { "sendPoll requires question" }
            if (!ctx.conversationParticipantRepo.isParticipant(chatId, ctx.bot.id)) {
                return@BotPollContentSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            if (!RuntimeConfigService.isGroupPlayEnabled()) {
                return@BotPollContentSpec ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("group play disabled"),
                )
            }
            if (ctx.conversationParticipantRepo.chatType(chatId) == ChatType.CHANNEL &&
                !ctx.conversationParticipantRepo.isOwnerOrAdmin(chatId, ctx.bot.id)
            ) {
                throw ChannelPublishForbiddenException()
            }
            val poll = PollRepository.createPoll(
                chatId = chatId,
                creatorId = ctx.bot.id,
                question = question,
                options = ctx.fields.options,
                multi = ctx.fields.multi,
                anonymous = ctx.fields.anonymous,
                closesAt = ctx.fields.closesAt,
                requireBotDeliverable = true,
            ) ?: return@BotPollContentSpec ctx.call.respond(
                HttpStatusCode.BadRequest,
                ErrorResponse("poll create failed"),
            )
            val msgId = "bot_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val now = System.currentTimeMillis()
            val summary = buildBotPollSummary(poll.question, poll.options, poll.id)
            runCatchingBotPublish {
                ctx.serviceMessageRepo.insert(msgId, chatId, ctx.bot.id, summary, now, "TEXT")
            }
            val botMessage = MessageResponse(
                id = msgId,
                chatId = chatId,
                senderId = ctx.bot.id,
                content = summary,
                type = "TEXT",
                timestamp = now,
                status = "SENT",
            )
            fanoutBotMessage(
                ctx.userRepo,
                ctx.conversationParticipantRepo,
                ctx.json,
                ctx.bot.id,
                chatId,
                botMessage,
                messagingV2Repository = ctx.messagingV2Repository,
            )
            BotRepository.logCommand(ctx.bot.id, chatId, poll.id, "sendPoll")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    putJsonElement("poll", poll)
                    put("messageId", msgId)
                },
            )
        },
    ),
).also(::validateBotPollContentSpecs)

/** 统一注册 [specs] 声明的 Bot 投票/标题编辑 POST 路由。 */
internal fun Route.configureBotPollContentTableRoutes(
    specs: List<BotPollContentSpec>,
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: MessagingV2Repository,
) {
    validateBotPollContentSpecs(specs)
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            if (spec.requireDeliverableBeforeFlag && !BotRepository.isBotDeliverable(bot.id)) {
                return@post call.respondBotUnavailable()
            }
            if (!spec.featureEnabled()) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(spec.disabledError))
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = when (val parsed = spec.parse(obj)) {
                is BotPollContentParseResult.Ok -> parsed.fields
                is BotPollContentParseResult.Invalid ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
            }
            spec.execute(
                BotPollContentContext(
                    call = call,
                    bot = bot,
                    fields = fields,
                    userRepo = userRepo,
                    serviceMessageRepo = serviceMessageRepo,
                    conversationParticipantRepo = conversationParticipantRepo,
                    json = json,
                    messagingV2Repository = messagingV2Repository,
                ),
            )
        }
    }
}
