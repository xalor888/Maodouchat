package com.maodouchat.server.plugins

import com.maodouchat.server.model.ChatResponse
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.MessageResponse
import com.maodouchat.server.plugins.bot.parse.parseBotGetFileId
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.logCommand
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_ENTITY_READ_PREFIX = "/api/bot/"

/** 单次实体查询请求的执行上下文。 */
internal class BotEntityReadContext(
    val bot: BotDto,
    val conversationParticipantRepo: ConversationParticipantRepository,
    val conversationQueryRepo: ConversationQueryRepository? = null,
    val serviceMessageRepo: ServiceMessageRepository? = null,
)

/** 实体存在性查找结果：先于成员校验返回 404，保留原路由错误顺序。 */
internal sealed interface BotEntityLookupResult {
    data class Found(val chatId: String, val entity: Any) : BotEntityLookupResult
    data class NotFound(val error: String) : BotEntityLookupResult
}

/** 实体读取授权与载荷构造结果。 */
internal sealed interface BotEntityPayloadResult {
    data class Ok(val payload: JsonObject) : BotEntityPayloadResult
    data class Forbidden(val error: String) : BotEntityPayloadResult
}

/**
 * 先查实体（404）再校验 `isParticipant(chatId, bot.id)`（403）的 Bot 只读 GET 路由规格。
 *
 * 与 `BOT_CHAT_QUERY_TABLE`（先判成员再执行）顺序不同，因此独立建表以逐字保留 404/403 优先级。
 */
internal data class BotEntityReadSpec(
    val path: String,
    val command: String?,
    val missingIdError: String,
    val parseId: (Parameters) -> String?,
    val requiresConversationQueryRepo: Boolean = false,
    val requiresServiceMessageRepo: Boolean = false,
    val resolveEntity: suspend (BotEntityReadContext, String) -> BotEntityLookupResult,
    val authorizeAndBuild: suspend (BotEntityReadContext, Any) -> BotEntityPayloadResult,
) {
    init {
        require(path.startsWith(BOT_ENTITY_READ_PREFIX) && path.removePrefix(BOT_ENTITY_READ_PREFIX).isNotBlank()) {
            "Bot entity read path must start with $BOT_ENTITY_READ_PREFIX and be non-empty: $path"
        }
        require(command == null || command.isNotBlank()) {
            "Bot entity read command must be null or non-blank: $path"
        }
        require(missingIdError.isNotBlank()) {
            "Bot entity read missingIdError must not be blank: $path"
        }
    }
}

internal fun validateBotEntityReadSpecs(specs: List<BotEntityReadSpec>) {
    val paths = specs.map(BotEntityReadSpec::path)
    require(paths.size == paths.toSet().size) {
        "Duplicate paths in BotEntityReadSpec table: $paths"
    }
    val commands = specs.mapNotNull(BotEntityReadSpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotEntityReadSpec table: $commands"
    }
}

/**
 * 先查实体再判成员的 Bot 只读 GET 路由总表（2 条）：`getChat`、`getFile`。
 *
 * 共享前缀（逐字保留原行为）：
 * `requireRateLimitedBot(botSendRateLimiter)` →
 * `parseId(queryParameters)`（null → 400 `missingIdError`）→
 * `resolveEntity(ctx, id)`（`NotFound` → 404）→
 * `isParticipant(chatId, bot.id)`（否 → 403 `"bot not in chat"`）→
 * `authorizeAndBuild(ctx, entity)`（`Forbidden` → 403）→
 * （可选）`BotRepository.logCommand(bot.id, chatId, null, spec.command)` →
 * `call.respond(payload)`。
 */
internal val BOT_ENTITY_READ_TABLE: List<BotEntityReadSpec> = listOf(
    BotEntityReadSpec(
        path = "/api/bot/getChat",
        command = null,
        missingIdError = "chatId required",
        parseId = { params -> parseNonBlankOrNull(params, "chatId") },
        requiresConversationQueryRepo = true,
        resolveEntity = { ctx, chatId ->
            val repo = requireNotNull(ctx.conversationQueryRepo) {
                "conversationQueryRepo required for getChat"
            }
            val chat = repo.getById(chatId)
                ?: return@BotEntityReadSpec BotEntityLookupResult.NotFound("chat not found")
            BotEntityLookupResult.Found(chatId = chatId, entity = chat)
        },
        authorizeAndBuild = { ctx, entity ->
            val chat = entity as ChatResponse
            val members = ctx.conversationParticipantRepo.participantIds(chat.id)
            BotEntityPayloadResult.Ok(
                buildJsonObject {
                    put("id", chat.id)
                    put("isGroup", chat.isGroup)
                    put("title", chat.groupName ?: "")
                    put("description", chat.groupAnnouncement ?: "")
                    put("announcement", chat.groupAnnouncement ?: "")
                    put("memberCount", members.size)
                    put("botIsMember", ctx.bot.id in members)
                },
            )
        },
    ),
    BotEntityReadSpec(
        path = "/api/bot/getFile",
        command = "getFile",
        missingIdError = "messageId or fileId required",
        parseId = ::parseBotGetFileId,
        requiresServiceMessageRepo = true,
        resolveEntity = { ctx, id ->
            val repo = requireNotNull(ctx.serviceMessageRepo) {
                "serviceMessageRepo required for getFile"
            }
            val msg = repo.getById(id)
                ?: return@BotEntityReadSpec BotEntityLookupResult.NotFound("message not found")
            BotEntityLookupResult.Found(chatId = msg.chatId, entity = msg)
        },
        authorizeAndBuild = { ctx, entity ->
            val msg = entity as MessageResponse
            val content = msg.content
            val isBotMedia = content.contains("[botFileName:") || content.contains("[botPhotoSize:") ||
                content.startsWith("📎 ") || content.startsWith("🖼 ")
            if (!isBotMedia && msg.senderId != ctx.bot.id) {
                return@BotEntityReadSpec BotEntityPayloadResult.Forbidden(
                    "not a bot media envelope (E2EE peer content is not downloadable)",
                )
            }
            BotEntityPayloadResult.Ok(
                buildJsonObject {
                    put("messageId", msg.id)
                    put("chatId", msg.chatId)
                    put("type", msg.type)
                    put("content", content.take(4000))
                    put("timestamp", msg.timestamp)
                    put("note", "E2EE peer attachments are not exposed; bot plaintext media metadata only")
                },
            )
        },
    ),
).also(::validateBotEntityReadSpecs)

/** 统一注册 [specs] 声明的 Bot 实体读取 GET 路由。 */
internal fun Route.configureBotEntityReadTableRoutes(
    specs: List<BotEntityReadSpec>,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    conversationQueryRepo: ConversationQueryRepository? = null,
    serviceMessageRepo: ServiceMessageRepository? = null,
) {
    validateBotEntityReadSpecs(specs)
    specs.forEach { spec ->
        if (spec.requiresConversationQueryRepo) {
            requireNotNull(conversationQueryRepo) {
                "conversationQueryRepo required for ${spec.path}"
            }
        }
        if (spec.requiresServiceMessageRepo) {
            requireNotNull(serviceMessageRepo) {
                "serviceMessageRepo required for ${spec.path}"
            }
        }
        get(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@get
            val id = spec.parseId(call.request.queryParameters)
                ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingIdError))
            val ctx = BotEntityReadContext(
                bot = bot,
                conversationParticipantRepo = conversationParticipantRepo,
                conversationQueryRepo = conversationQueryRepo,
                serviceMessageRepo = serviceMessageRepo,
            )
            val found = when (val lookup = spec.resolveEntity(ctx, id)) {
                is BotEntityLookupResult.Found -> lookup
                is BotEntityLookupResult.NotFound ->
                    return@get call.respond(HttpStatusCode.NotFound, ErrorResponse(lookup.error))
            }
            if (!conversationParticipantRepo.isParticipant(found.chatId, bot.id)) {
                return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val payload = when (val result = spec.authorizeAndBuild(ctx, found.entity)) {
                is BotEntityPayloadResult.Ok -> result.payload
                is BotEntityPayloadResult.Forbidden ->
                    return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse(result.error))
            }
            if (spec.command != null) {
                BotRepository.logCommand(bot.id, found.chatId, null, spec.command)
            }
            call.respond(payload)
        }
    }
}
