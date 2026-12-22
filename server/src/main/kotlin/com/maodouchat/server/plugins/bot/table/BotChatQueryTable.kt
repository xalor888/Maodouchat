package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.PinnedMessageRepository
import com.maodouchat.server.repository.PollRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.list
import com.maodouchat.server.repository.listChatPolls
import com.maodouchat.server.repository.logCommand
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_CHAT_QUERY_PREFIX = "/api/bot/"

/** 只读会话查询路由除 `chatId` 外的必填查询参数声明（如 `getChatMember` 的 `userId`）。 */
internal data class ExtraParam(
    val name: String,
    val missingError: String,
) {
    init {
        require(name.isNotBlank()) {
            "Bot chat query extraParam name must not be blank"
        }
        require(missingError.isNotBlank()) {
            "Bot chat query extraParam missingError must not be blank: $name"
        }
    }
}

/** 只读会话查询路由单次请求的执行上下文（共享前缀校验完成后传给 spec 的 execute）。 */
internal class BotChatQueryContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val chatId: String,
    val extraValue: String?,
    val conversationParticipantRepo: ConversationParticipantRepository,
    val pinnedMessageRepo: PinnedMessageRepository? = null,
    val serviceMessageRepo: ServiceMessageRepository? = null,
)

/**
 * 共享前缀的 Bot 只读会话查询（GET）路由声明式规格。
 *
 * `execute` 返回非空 [JsonObject] 时，共享注册器会按 [logUserId] 决定 `logCommand` 第 3 参数
 * （`true` 传 [extraParam] 解析出的值，`false` 传 `null`），然后回写 200 JSON 响应；
 * 返回 `null` 表示 `execute` 已自行响应错误（例如 `getChatMember` 非成员 404），此时**不**调用 `logCommand`。
 */
internal data class BotChatQuerySpec(
    val path: String,
    val command: String,
    val missingChatIdError: String,
    val extraParam: ExtraParam? = null,
    val logUserId: Boolean,
    val execute: suspend (BotChatQueryContext) -> JsonObject?,
) {
    init {
        require(path.startsWith(BOT_CHAT_QUERY_PREFIX)) {
            "Bot chat query path must start with $BOT_CHAT_QUERY_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot chat query command must not be blank: $path"
        }
        require(missingChatIdError.isNotBlank()) {
            "Bot chat query missingChatIdError must not be blank: $path"
        }
        require(!logUserId || extraParam != null) {
            "Bot chat query logUserId=true requires extraParam: $path"
        }
    }
}

/**
 * Bot 只读会话查询 GET 路由总表（Batch 35，5 条）：
 * `getChatAdministrators`、`getChatPins`、`getChatHistory`、`listChatPolls`、`getChatMember`。
 *
 * 共享前缀（逐字保留原行为）：
 * `requireRateLimitedBot(botSendRateLimiter)` →
 * `requireNonBlankParamOr400("chatId", spec.missingChatIdError)` →
 * （可选）`requireNonBlankParamOr400(extra.name, extra.missingError)` →
 * `isParticipant(chatId, bot.id)`（否 → 403 `"bot not in chat"`）→
 * `spec.execute(ctx)`（返回 `null` 时已回 404 且不记日志）→
 * `BotRepository.logCommand(bot.id, chatId, if (spec.logUserId) extraValue else null, spec.command)` →
 * `call.respond(payload)`。
 *
 * 说明：`getChatMember` 原实现在 `isParticipant(chatId, bot.id)` 之前同时校验 `chatId` 与 `userId`
 * （任一空白均回 400 `"chatId/userId required"`），且在非成员 404 `"member not found"` 分支不调用
 * `logCommand`，仅在两条 200 成员分支调用 `logCommand(bot.id, chatId, userId, "getChatMember")`。
 */
internal val BOT_CHAT_QUERY_TABLE: List<BotChatQuerySpec> = listOf(
    // 原 BotChatAdminQueryRoutes.kt
    BotChatQuerySpec(
        path = "/api/bot/getChatAdministrators",
        command = "getChatAdministrators",
        missingChatIdError = "chatId required",
        extraParam = null,
        logUserId = false,
        execute = { ctx ->
            val admins = ctx.conversationParticipantRepo.groupMembers(ctx.chatId)
                .filter { it.role == "OWNER" || it.role == "ADMIN" }
            // 混合类型 List<Map<String,Any>> encodeToString 运行时抛 SerializationException → buildJsonArray
            val adminsArray = buildJsonArray {
                admins.forEach { m ->
                    add(
                        buildJsonObject {
                            put("userId", m.userId)
                            put("name", m.name)
                            put("role", m.role)
                            put("title", m.title ?: "")
                            put("isOnline", m.isOnline)
                        },
                    )
                }
            }
            buildJsonObject {
                put("chatId", ctx.chatId)
                put("administrators", adminsArray)
                put("count", admins.size)
            }
        },
    ),
    // 原 BotChatActionQueryRoutes.kt
    BotChatQuerySpec(
        path = "/api/bot/getChatPins",
        command = "getChatPins",
        missingChatIdError = "chatId required",
        extraParam = null,
        logUserId = false,
        execute = { ctx ->
            val pinnedMessageRepo = requireNotNull(ctx.pinnedMessageRepo) {
                "pinnedMessageRepo required for getChatPins"
            }
            val pins = pinnedMessageRepo.list(ctx.chatId)
            buildJsonObject {
                put("chatId", ctx.chatId)
                putJsonElement("pins", pins)
                put("count", pins.size)
            }
        },
    ),
    // 原 BotGeoQueryRoutes.kt
    BotChatQuerySpec(
        path = "/api/bot/getChatHistory",
        command = "getChatHistory",
        missingChatIdError = "chatId required",
        extraParam = null,
        logUserId = false,
        execute = { ctx ->
            val limit = parseAdminListLimit(ctx.call.request.queryParameters, maxLimit = 100)
            val serviceMessageRepo = requireNotNull(ctx.serviceMessageRepo) {
                "serviceMessageRepo required for getChatHistory"
            }
            // Bot history exposes only server-authored service messages; peer E2EE bodies stay device-local.
            val history = serviceMessageRepo.list(ctx.chatId, limit, ctx.bot.id)
            // 混合类型 List<Map<String,Any>> encodeToString 运行时抛 SerializationException → buildJsonArray
            val historyArray = buildJsonArray {
                history.forEach { m ->
                    add(
                        buildJsonObject {
                            put("messageId", m.id)
                            put("chatId", m.chatId)
                            put("senderId", m.senderId)
                            put("type", m.type)
                            put("timestamp", m.timestamp)
                            put("status", m.status)
                            put("content", m.content.take(4000))
                            put("sealedSender", m.sealedSender)
                        },
                    )
                }
            }
            buildJsonObject {
                put("chatId", ctx.chatId)
                put("messages", historyArray)
                put("count", history.size)
            }
        },
    ),
    // 原 BotGeoQueryRoutes.kt
    BotChatQuerySpec(
        path = "/api/bot/listChatPolls",
        command = "listChatPolls",
        missingChatIdError = "chatId required",
        extraParam = null,
        logUserId = false,
        execute = { ctx ->
            val polls = PollRepository.listChatPolls(ctx.chatId, ctx.bot.id)
            buildJsonObject {
                put("chatId", ctx.chatId)
                putJsonElement("polls", polls)
                put("count", polls.size)
            }
        },
    ),
    // 原 BotMemberQueryRoutes.kt
    BotChatQuerySpec(
        path = "/api/bot/getChatMember",
        command = "getChatMember",
        missingChatIdError = "chatId/userId required",
        extraParam = ExtraParam(name = "userId", missingError = "chatId/userId required"),
        logUserId = true,
        execute = { ctx ->
            val userId = requireNotNull(ctx.extraValue) {
                "userId required for getChatMember"
            }
            val members = ctx.conversationParticipantRepo.groupMembers(ctx.chatId)
            val m = members.firstOrNull { it.userId == userId }
            if (m == null) {
                // 1:1 or non-group: check participant list
                val isMember = ctx.conversationParticipantRepo.isParticipant(ctx.chatId, userId)
                if (!isMember) {
                    ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("member not found"))
                    null
                } else {
                    buildJsonObject {
                        put("userId", userId)
                        put("status", "member")
                        put("role", "MEMBER")
                    }
                }
            } else {
                buildJsonObject {
                    put("userId", m.userId)
                    put("name", m.name)
                    put("role", m.role)
                    put("title", m.title ?: "")
                    put("mutedUntil", m.mutedUntil)
                    put("status", if (m.mutedUntil > System.currentTimeMillis()) "restricted" else "member")
                }
            }
        },
    ),
)

/** 统一注册 [specs] 声明的 Bot 只读会话查询 GET 路由。 */
internal fun Route.configureBotChatQueryTableRoutes(
    specs: List<BotChatQuerySpec>,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    pinnedMessageRepo: PinnedMessageRepository? = null,
    serviceMessageRepo: ServiceMessageRepository? = null,
) {
    specs.forEach { spec ->
        if (spec.command == "getChatPins") {
            requireNotNull(pinnedMessageRepo) { "pinnedMessageRepo required for ${spec.path}" }
        }
        if (spec.command == "getChatHistory") {
            requireNotNull(serviceMessageRepo) { "serviceMessageRepo required for ${spec.path}" }
        }
        get(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@get
            val chatId = call.requireNonBlankParamOr400("chatId", spec.missingChatIdError) ?: return@get
            val extraValue = spec.extraParam?.let { extra ->
                call.requireNonBlankParamOr400(extra.name, extra.missingError) ?: return@get
            }
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val payload = spec.execute(
                BotChatQueryContext(
                    call = call,
                    bot = bot,
                    chatId = chatId,
                    extraValue = extraValue,
                    conversationParticipantRepo = conversationParticipantRepo,
                    pinnedMessageRepo = pinnedMessageRepo,
                    serviceMessageRepo = serviceMessageRepo,
                ),
            ) ?: return@get
            BotRepository.logCommand(
                bot.id,
                chatId,
                if (spec.logUserId) extraValue else null,
                spec.command,
            )
            call.respond(payload)
        }
    }
}
