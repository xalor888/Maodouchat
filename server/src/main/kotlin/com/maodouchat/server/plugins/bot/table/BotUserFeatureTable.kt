package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.enqueueUpdate
import com.maodouchat.server.repository.get
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.util.UUID
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_USER_CHAT_PREFIX = "/api/chats/{chatId}/"
private const val BOT_USER_BOT_PREFIX = "/api/bots/{botId}/"
private const val MAX_INLINE_QUERY_UPDATE_JSON_CHARS = 16_000
private const val BOT_USER_FEATURE_MAX_PER_MINUTE = 30
private const val BOT_USER_FEATURE_MAX_BODY_BYTES = 16_384

internal data class BotUserFeaturePathParam(
    val name: String,
    val missingError: String,
) {
    init {
        require(name.isNotBlank()) { "Bot user feature path param name must not be blank" }
        require(missingError.isNotBlank()) { "Bot user feature path param missingError must not be blank" }
    }
}

internal data class BotUserFeatureRateLimitSpec(
    val keyPrefix: String,
    val maxPerMinute: Int = BOT_USER_FEATURE_MAX_PER_MINUTE,
    val error: String = "操作过于频繁，请稍后再试",
) {
    init {
        require(keyPrefix.isNotBlank()) { "Bot user feature rate limit keyPrefix must not be blank" }
        require(maxPerMinute > 0) { "Bot user feature rate limit maxPerMinute must be positive" }
        require(error.isNotBlank()) { "Bot user feature rate limit error must not be blank" }
    }
}

internal sealed interface OptionalBotStringResult {
    data class Ok(val value: String?) : OptionalBotStringResult
    data class Invalid(val error: String) : OptionalBotStringResult
}

internal fun parseOptionalBotStringField(
    obj: JsonObject,
    key: String,
    invalidError: String,
    maxLength: Int,
    tooLongError: String,
): OptionalBotStringResult {
    val elem = obj[key]
    val value = when {
        elem == null || elem is JsonNull -> ""
        elem is JsonPrimitive && elem.isString -> elem.content
        else -> return OptionalBotStringResult.Invalid(invalidError)
    }
    if (value.length > maxLength) {
        return OptionalBotStringResult.Invalid(tooLongError)
    }
    return OptionalBotStringResult.Ok(value)
}

internal fun parseOptionalWebAppChatId(obj: JsonObject): OptionalBotStringResult {
    return when (val chatIdElem = obj["chatId"]) {
        null, is JsonNull -> OptionalBotStringResult.Ok(null)
        is JsonPrimitive -> {
            if (!chatIdElem.isString) {
                OptionalBotStringResult.Invalid("invalid chatId")
            } else {
                val trimmed = chatIdElem.content.trim()
                if (trimmed.isEmpty()) {
                    OptionalBotStringResult.Invalid("invalid chatId")
                } else {
                    OptionalBotStringResult.Ok(trimmed)
                }
            }
        }
        else -> OptionalBotStringResult.Invalid("invalid chatId")
    }
}

internal class BotUserFeatureContext(
    val call: ApplicationCall,
    val userId: String,
    val primaryParam: String,
    val secondaryParam: String? = null,
    val bodyObj: JsonObject? = null,
    val conversationParticipantRepo: ConversationParticipantRepository,
)

internal data class BotUserFeatureSpec(
    val method: HttpMethod,
    val path: String,
    val command: String,
    val primaryPathParam: BotUserFeaturePathParam,
    val secondaryPathParam: BotUserFeaturePathParam? = null,
    val requireParticipantBeforeRateLimit: Boolean = false,
    val rateLimit: BotUserFeatureRateLimitSpec? = null,
    val requireJsonBodyMaxBytes: Int? = null,
    val execute: suspend (BotUserFeatureContext) -> Unit,
) {
    init {
        require(method == HttpMethod.Get || method == HttpMethod.Post) {
            "Unsupported method for bot user feature route: $method $path"
        }
        require(path.startsWith(BOT_USER_CHAT_PREFIX) || path.startsWith(BOT_USER_BOT_PREFIX)) {
            "Bot user feature path must start with $BOT_USER_CHAT_PREFIX or $BOT_USER_BOT_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot user feature command must not be blank: $path"
        }
        require(requireJsonBodyMaxBytes == null || requireJsonBodyMaxBytes > 0) {
            "Bot user feature requireJsonBodyMaxBytes must be positive: $path"
        }
        require(!requireParticipantBeforeRateLimit || primaryPathParam.name == "chatId") {
            "requireParticipantBeforeRateLimit requires chatId as primaryPathParam: $path"
        }
    }
}

internal fun validateBotUserFeatureSpecs(specs: List<BotUserFeatureSpec>) {
    val endpoints = specs.map { it.method to it.path }
    require(endpoints.size == endpoints.toSet().size) {
        "Duplicate endpoints in BotUserFeatureSpec table: $endpoints"
    }
    val commands = specs.map(BotUserFeatureSpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotUserFeatureSpec table: $commands"
    }
}

private suspend fun ApplicationCall.resolveEnabledBotOrRespond(botId: String): BotDto? {
    val bot = BotRepository.get(botId)
    if (bot == null) {
        respond(HttpStatusCode.NotFound, ErrorResponse("bot not found"))
        return null
    }
    if (!bot.enabled) {
        respond(HttpStatusCode.Forbidden, ErrorResponse("bot disabled"))
        return null
    }
    return bot
}

internal val BOT_USER_FEATURE_TABLE: List<BotUserFeatureSpec> = listOf(
    BotUserFeatureSpec(
        method = HttpMethod.Post,
        path = "/api/chats/{chatId}/inline-query",
        command = "startInlineQuery",
        primaryPathParam = BotUserFeaturePathParam("chatId", "缺少聊天 ID"),
        requireParticipantBeforeRateLimit = true,
        rateLimit = BotUserFeatureRateLimitSpec(keyPrefix = "inline-query"),
        requireJsonBodyMaxBytes = BOT_USER_FEATURE_MAX_BODY_BYTES,
        execute = { ctx ->
            val obj = requireNotNull(ctx.bodyObj) { "bodyObj required for startInlineQuery" }
            val botIdElem = obj["botId"]
            val botId = (botIdElem as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (botId.isEmpty()) {
                return@BotUserFeatureSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("botId required"))
            }

            val query = when (
                val parsed = parseOptionalBotStringField(
                    obj = obj,
                    key = "query",
                    invalidError = "invalid query",
                    maxLength = BotInlineQueryRegistry.MAX_QUERY_CHARS,
                    tooLongError = "query too long",
                )
            ) {
                is OptionalBotStringResult.Ok -> parsed.value.orEmpty()
                is OptionalBotStringResult.Invalid ->
                    return@BotUserFeatureSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
            }

            val offset = when (
                val parsed = parseOptionalBotStringField(
                    obj = obj,
                    key = "offset",
                    invalidError = "invalid offset",
                    maxLength = BotInlineQueryRegistry.MAX_OFFSET_CHARS,
                    tooLongError = "offset too long",
                )
            ) {
                is OptionalBotStringResult.Ok -> parsed.value.orEmpty()
                is OptionalBotStringResult.Invalid ->
                    return@BotUserFeatureSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
            }

            val bot = ctx.call.resolveEnabledBotOrRespond(botId) ?: return@BotUserFeatureSpec

            val inlineQueryId = "iq_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val updateJson = buildJsonObject {
                put("update_type", JsonPrimitive("inline_query"))
                put("inline_query", buildJsonObject {
                    put("id", JsonPrimitive(inlineQueryId))
                    put("from", JsonPrimitive(ctx.userId))
                    put("chatId", JsonPrimitive(ctx.primaryParam))
                    put("query", JsonPrimitive(query))
                    if (offset.isNotEmpty()) put("offset", JsonPrimitive(offset))
                })
            }.toString()
            if (updateJson.length > MAX_INLINE_QUERY_UPDATE_JSON_CHARS) {
                return@BotUserFeatureSpec ctx.call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("inline query payload too large"),
                )
            }

            BotInlineQueryRegistry.record(
                id = inlineQueryId,
                botId = bot.id,
                chatId = ctx.primaryParam,
                userId = ctx.userId,
                query = query,
            )
            BotRepository.enqueueUpdate(bot.id, updateJson)

            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("inlineQueryId", inlineQueryId)
                },
            )
        },
    ),
    BotUserFeatureSpec(
        method = HttpMethod.Get,
        path = "/api/chats/{chatId}/inline-query/{inlineQueryId}",
        command = "getInlineQueryResult",
        primaryPathParam = BotUserFeaturePathParam("chatId", "缺少聊天 ID"),
        secondaryPathParam = BotUserFeaturePathParam("inlineQueryId", "缺少查询 ID"),
        execute = { ctx ->
            val chatId = ctx.primaryParam
            val inlineQueryId = requireNotNull(ctx.secondaryParam) {
                "inlineQueryId required for getInlineQueryResult"
            }

            val entry = BotInlineQueryRegistry.get(inlineQueryId)
                ?: return@BotUserFeatureSpec ctx.call.respond(
                    HttpStatusCode.NotFound,
                    ErrorResponse("inline query not found"),
                )
            if (entry.userId != ctx.userId || entry.chatId != chatId) {
                return@BotUserFeatureSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
            }
            if (!ctx.conversationParticipantRepo.isParticipant(chatId, ctx.userId)) {
                return@BotUserFeatureSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该聊天"))
            }

            if (entry.status == BotInlineQueryRegistry.Status.PENDING) {
                ctx.call.respond(
                    buildJsonObject {
                        put("status", "PENDING")
                        put("results", buildJsonArray {})
                    },
                )
                return@BotUserFeatureSpec
            }

            val items = entry.results.orEmpty()
            val resultsArray = buildJsonArray {
                items.forEach { item ->
                    add(
                        buildJsonObject {
                            put("id", item.id)
                            put("title", item.title)
                            if (item.description != null) {
                                put("description", item.description)
                            }
                            put("inputMessageText", item.inputMessageText)
                        },
                    )
                }
            }
            ctx.call.respond(
                buildJsonObject {
                    put("status", "READY")
                    put("results", resultsArray)
                    put("count", items.size)
                    entry.nextOffset?.let { put("nextOffset", it) }
                },
            )
        },
    ),
    BotUserFeatureSpec(
        method = HttpMethod.Post,
        path = "/api/bots/{botId}/webapp-session",
        command = "issueWebAppSession",
        primaryPathParam = BotUserFeaturePathParam("botId", "缺少 Bot ID"),
        rateLimit = BotUserFeatureRateLimitSpec(keyPrefix = "webapp-session"),
        execute = { ctx ->
            val body = ctx.call.receiveBoundedTextOrEmpty(BOT_USER_FEATURE_MAX_BODY_BYTES)
            val chatId = if (body.isBlank()) {
                null
            } else {
                val obj = ctx.call.requireJsonObjectOr400(body) ?: return@BotUserFeatureSpec
                when (val parsed = parseOptionalWebAppChatId(obj)) {
                    is OptionalBotStringResult.Ok -> parsed.value
                    is OptionalBotStringResult.Invalid ->
                        return@BotUserFeatureSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
                }
            }

            if (chatId != null && !ctx.conversationParticipantRepo.isParticipant(chatId, ctx.userId)) {
                return@BotUserFeatureSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该聊天"))
            }

            val bot = ctx.call.resolveEnabledBotOrRespond(ctx.primaryParam) ?: return@BotUserFeatureSpec

            val issued = try {
                WebAppInitData.issue(
                    botId = bot.id,
                    userId = ctx.userId,
                    chatId = chatId,
                )
            } catch (_: IllegalStateException) {
                return@BotUserFeatureSpec ctx.call.respond(
                    HttpStatusCode.InternalServerError,
                    ErrorResponse("webapp initData secret unavailable"),
                )
            }

            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("initData", issued.initData)
                    put("expiresAt", issued.payload.exp)
                    put("botId", issued.payload.botId)
                    put("userId", issued.payload.userId)
                    put("webAppUrl", bot.webAppUrl)
                },
            )
        },
    ),
).also(::validateBotUserFeatureSpecs)

private suspend fun ApplicationCall.handleBotUserFeatureRequest(
    spec: BotUserFeatureSpec,
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    rateLimiter: BoundedRateLimiter,
) {
    if (rejectIfMaintenance()) return
    val userId = requireUserId()
    if (rejectIfSuspended(userRepo, userId)) return
    val primary = requirePathParamOr400(spec.primaryPathParam.name, spec.primaryPathParam.missingError) ?: return
    val secondary = spec.secondaryPathParam?.let { param ->
        requirePathParamOr400(param.name, param.missingError) ?: return
    }
    if (spec.requireParticipantBeforeRateLimit && !conversationParticipantRepo.isParticipant(primary, userId)) {
        respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该聊天"))
        return
    }
    spec.rateLimit?.let { rateLimit ->
        if (!rateLimiter.acquire("${rateLimit.keyPrefix}:$userId", maxPerMinute = rateLimit.maxPerMinute)) {
            respond(HttpStatusCode.TooManyRequests, ErrorResponse(rateLimit.error))
            return
        }
    }
    val bodyObj = spec.requireJsonBodyMaxBytes?.let { maxBytes ->
        val body = receiveBoundedTextOrEmpty(maxBytes)
        requireJsonObjectOr400(body) ?: return
    }
    spec.execute(
        BotUserFeatureContext(
            call = this,
            userId = userId,
            primaryParam = primary,
            secondaryParam = secondary,
            bodyObj = bodyObj,
            conversationParticipantRepo = conversationParticipantRepo,
        ),
    )
}

internal fun Route.configureBotUserFeatureTableRoutes(
    specs: List<BotUserFeatureSpec>,
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    rateLimiter: BoundedRateLimiter,
) {
    validateBotUserFeatureSpecs(specs)
    authenticate("auth-jwt") {
        specs.forEach { spec ->
            when (spec.method) {
                HttpMethod.Get -> get(spec.path) {
                    call.handleBotUserFeatureRequest(
                        spec = spec,
                        userRepo = userRepo,
                        conversationParticipantRepo = conversationParticipantRepo,
                        rateLimiter = rateLimiter,
                    )
                }
                HttpMethod.Post -> post(spec.path) {
                    call.handleBotUserFeatureRequest(
                        spec = spec,
                        userRepo = userRepo,
                        conversationParticipantRepo = conversationParticipantRepo,
                        rateLimiter = rateLimiter,
                    )
                }
                else -> error("Unsupported method for bot user feature route: ${spec.method} ${spec.path}")
            }
        }
    }
}
