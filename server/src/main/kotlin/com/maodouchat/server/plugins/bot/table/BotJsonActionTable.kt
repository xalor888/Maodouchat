package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.plugins.bot.parse.BotLeaveChatFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSetMyNameFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotAnswerCallbackQueryFields
import com.maodouchat.server.plugins.bot.parse.parseBotEchoFields
import com.maodouchat.server.plugins.bot.parse.parseBotLeaveChatFields
import com.maodouchat.server.plugins.bot.parse.parseBotSetMyNameFields
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.LeaveConversationResult
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.repository.setMyName
import com.maodouchat.server.service.BlobStore
import com.maodouchat.server.service.ConversationCommandService
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.deleteGroupAvatarUrl
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private const val BOT_JSON_ACTION_PREFIX = "/api/bot/"
private const val WEBAPP_VERIFY_MAX_BODY_BYTES = 16_384

/** 归一化后的 Bot 严格 JSON POST 请求字段（纯数据，便于单测直接断言）。 */
internal data class BotJsonActionFields(
    val callbackQueryId: String? = null,
    val text: String? = null,
    val name: String? = null,
    val chatId: String? = null,
    val inlineQueryId: String? = null,
    val cacheTime: Int = 0,
    val nextOffset: String? = null,
    val inlineResults: List<BotInlineQueryRegistry.ResultItem>? = null,
    val initData: String? = null,
)

/** 声明式解析结果：成功携带归一化字段，失败携带原处理器对应的 400 文案。 */
internal sealed interface BotJsonActionParseResult {
    data class Ok(val fields: BotJsonActionFields) : BotJsonActionParseResult
    data class Invalid(val error: String) : BotJsonActionParseResult {
        init {
            require(error.isNotBlank()) {
                "Bot json action parse error must not be blank"
            }
        }
    }
}

/** 单次 Bot 严格 JSON POST 请求的执行上下文。 */
internal class BotJsonActionContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val fields: BotJsonActionFields,
    val commandService: ConversationCommandService? = null,
    val json: Json? = null,
)

/** 共享 `requireRateLimitedBot` → 有界 body → `requireJsonObjectOr400` → `parse` 前缀的 POST 路由规格。 */
internal data class BotJsonActionSpec(
    val path: String,
    val command: String,
    val maxBodyBytes: Int? = null,
    val requiresLeaveDeps: Boolean = false,
    val parse: (JsonObject) -> BotJsonActionParseResult,
    val execute: suspend (BotJsonActionContext) -> Unit,
) {
    init {
        require(path.startsWith(BOT_JSON_ACTION_PREFIX) && path.removePrefix(BOT_JSON_ACTION_PREFIX).isNotBlank()) {
            "Bot json action path must start with $BOT_JSON_ACTION_PREFIX and be non-empty: $path"
        }
        require(command.isNotBlank()) {
            "Bot json action command must not be blank: $path"
        }
        require(maxBodyBytes == null || maxBodyBytes > 0) {
            "Bot json action maxBodyBytes must be positive: $path"
        }
    }
}

internal fun validateBotJsonActionSpecs(specs: List<BotJsonActionSpec>) {
    val paths = specs.map(BotJsonActionSpec::path)
    require(paths.size == paths.toSet().size) {
        "Duplicate paths in BotJsonActionSpec table: $paths"
    }
    val commands = specs.map(BotJsonActionSpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotJsonActionSpec table: $commands"
    }
}

private fun parseInlineQueryResults(element: JsonElement?): List<BotInlineQueryRegistry.ResultItem>? {
    if (element == null || element !is JsonArray) return null
    if (element.isEmpty() || element.size > BotInlineQueryRegistry.MAX_RESULTS) return null
    val out = ArrayList<BotInlineQueryRegistry.ResultItem>(element.size)
    for ((index, raw) in element.withIndex()) {
        if (raw !is JsonObject) return null
        val idElem = raw["id"]
        val id = when {
            idElem == null || idElem is JsonNull -> "r${index + 1}"
            idElem is JsonPrimitive && idElem.isString -> idElem.content
            else -> return null
        }
        val titleElem = raw["title"]
        val title = (titleElem as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null

        val descElem = raw["description"]
        val description = when {
            descElem == null || descElem is JsonNull -> null
            descElem is JsonPrimitive && descElem.isString -> descElem.content
            else -> return null
        }

        val textElem = raw["inputMessageText"]
        val inputMessageText = (textElem as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null

        out += BotInlineQueryRegistry.ResultItem(
            id = id,
            title = title,
            description = description,
            inputMessageText = inputMessageText,
        )
    }
    return out
}

/**
 * 共享严格 JSON 前缀的 Bot POST 路由总表（6 条）：
 * `answerCallbackQuery`、`answerInlineQuery`、`verifyWebAppInitData`、`leaveChat`、`setMyName`、`echo`。
 */
internal val BOT_JSON_ACTION_TABLE: List<BotJsonActionSpec> = listOf(
    BotJsonActionSpec(
        path = "/api/bot/answerCallbackQuery",
        command = "answerCallbackQuery",
        parse = { obj ->
            val fields = parseBotAnswerCallbackQueryFields(obj)
            BotJsonActionParseResult.Ok(
                BotJsonActionFields(
                    callbackQueryId = fields.callbackQueryId,
                    text = fields.text ?: "",
                ),
            )
        },
        execute = { ctx ->
            BotRepository.logCommand(ctx.bot.id, null, null, "answerCallbackQuery")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("callbackQueryId", ctx.fields.callbackQueryId ?: "")
                    put("text", ctx.fields.text ?: "")
                },
            )
        },
    ),
    BotJsonActionSpec(
        path = "/api/bot/answerInlineQuery",
        command = "answerInlineQuery",
        parse = parse@{ obj ->
            val idElem = obj["inlineQueryId"]
            val inlineQueryId = (idElem as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (inlineQueryId.isEmpty()) {
                return@parse BotJsonActionParseResult.Invalid("inlineQueryId required")
            }
            val cacheTimeElem = obj["cacheTime"]
            val cacheTime = when {
                cacheTimeElem == null || cacheTimeElem is JsonNull -> 0
                cacheTimeElem is JsonPrimitive && !cacheTimeElem.isString ->
                    cacheTimeElem.intOrNull ?: return@parse BotJsonActionParseResult.Invalid("invalid cacheTime")
                else -> return@parse BotJsonActionParseResult.Invalid("invalid cacheTime")
            }
            val nextOffsetElem = obj["nextOffset"]
            val nextOffset: String? = when {
                nextOffsetElem == null || nextOffsetElem is JsonNull -> null
                nextOffsetElem is JsonPrimitive && nextOffsetElem.isString -> nextOffsetElem.content.trim()
                else -> return@parse BotJsonActionParseResult.Invalid("invalid nextOffset")
            }
            if (nextOffset != null && nextOffset.length > BotInlineQueryRegistry.MAX_OFFSET_CHARS) {
                return@parse BotJsonActionParseResult.Invalid("nextOffset too long")
            }
            BotJsonActionParseResult.Ok(
                BotJsonActionFields(
                    inlineQueryId = inlineQueryId,
                    cacheTime = cacheTime,
                    nextOffset = nextOffset,
                    inlineResults = parseInlineQueryResults(obj["results"]),
                ),
            )
        },
        execute = { ctx ->
            val inlineQueryId = requireNotNull(ctx.fields.inlineQueryId) {
                "answerInlineQuery requires inlineQueryId"
            }
            when (
                val outcome = BotInlineQueryRegistry.answer(
                    inlineQueryId,
                    ctx.bot.id,
                    ctx.fields.inlineResults,
                    ctx.fields.cacheTime,
                    ctx.fields.nextOffset,
                )
            ) {
                is BotInlineQueryRegistry.AnswerOutcome.Ok -> {
                    BotRepository.logCommand(ctx.bot.id, null, null, "answerInlineQuery")
                    ctx.call.respond(
                        buildJsonObject {
                            put("ok", true)
                            put("inlineQueryId", inlineQueryId)
                            put("count", outcome.count)
                        },
                    )
                }
                BotInlineQueryRegistry.AnswerOutcome.NotFound ->
                    ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("inline query not found"))
                BotInlineQueryRegistry.AnswerOutcome.Forbidden ->
                    ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
                BotInlineQueryRegistry.AnswerOutcome.AlreadyAnswered ->
                    ctx.call.respond(HttpStatusCode.Conflict, ErrorResponse("inline query already answered"))
                is BotInlineQueryRegistry.AnswerOutcome.InvalidResults ->
                    ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse(outcome.message))
            }
        },
    ),
    BotJsonActionSpec(
        path = "/api/bot/verifyWebAppInitData",
        command = "verifyWebAppInitData",
        maxBodyBytes = WEBAPP_VERIFY_MAX_BODY_BYTES,
        parse = parse@{ obj ->
            val initDataElem = obj["initData"]
            val initData = (initDataElem as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            if (initData.isEmpty()) {
                return@parse BotJsonActionParseResult.Invalid("invalid initData")
            }
            BotJsonActionParseResult.Ok(BotJsonActionFields(initData = initData))
        },
        execute = { ctx ->
            val initData = requireNotNull(ctx.fields.initData) {
                "verifyWebAppInitData requires initData"
            }
            when (val result = WebAppInitData.verify(initData = initData, expectedBotId = ctx.bot.id)) {
                is WebAppInitData.VerifyResult.Valid -> {
                    val payload = result.payload
                    BotRepository.logCommand(ctx.bot.id, null, null, "verifyWebAppInitData")
                    ctx.call.respond(
                        buildJsonObject {
                            put("ok", true)
                            put("userId", payload.userId)
                            if (payload.chatId != null) {
                                put("chatId", payload.chatId)
                            } else {
                                put("chatId", JsonNull)
                            }
                            put("botId", payload.botId)
                            put("issuedAt", payload.iat)
                            put("expiresAt", payload.exp)
                        },
                    )
                }
                WebAppInitData.VerifyResult.Invalid ->
                    ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid initData"))
                WebAppInitData.VerifyResult.Expired ->
                    ctx.call.respond(HttpStatusCode.Gone, ErrorResponse("initData expired"))
                WebAppInitData.VerifyResult.BotMismatch ->
                    ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
            }
        },
    ),
    BotJsonActionSpec(
        path = "/api/bot/leaveChat",
        command = "leaveChat",
        requiresLeaveDeps = true,
        parse = { obj ->
            when (val parsed = parseBotLeaveChatFields(obj)) {
                is BotLeaveChatFieldsResult.Ok ->
                    BotJsonActionParseResult.Ok(BotJsonActionFields(chatId = parsed.fields.chatId))
                BotLeaveChatFieldsResult.MissingRequired ->
                    BotJsonActionParseResult.Invalid("chatId required")
            }
        },
        execute = { ctx ->
            val chatId = requireNotNull(ctx.fields.chatId) {
                "leaveChat requires chatId"
            }
            val commandService = requireNotNull(ctx.commandService) {
                "commandService required for leaveChat"
            }
            val json = requireNotNull(ctx.json) {
                "json required for leaveChat"
            }
            val outcome = runCatching {
                commandService.leave(chatId = chatId, userId = ctx.bot.id, requireBotDeliverable = true)
            }.getOrNull()
            BotRepository.logCommand(ctx.bot.id, chatId, null, "leaveChat")
            if (outcome?.result == LeaveConversationResult.OWNER_TRANSFER_REQUIRED) {
                return@BotJsonActionSpec ctx.call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("群主需先转让群主身份再退出群聊", code = "GROUP_OWNER_TRANSFER_REQUIRED"),
                )
            }
            if (outcome?.result == LeaveConversationResult.LEFT) {
                outcome.deletedAttachmentIds.forEach(BlobStore::delete)
                FileStorageService.deleteGroupAvatarUrl(
                    outcome.deletedGroupAvatarUrl,
                    chatId,
                )
            }
            val revisionAfter = outcome?.memberRevisionAfter
            if (outcome?.wasGroup == true && outcome.result == LeaveConversationResult.LEFT && revisionAfter != null) {
                notifyGroupRevisionChangedWithData(
                    json = json,
                    chatId = chatId,
                    reason = "MEMBER_LEFT",
                    actorId = ctx.bot.id,
                    targetUserId = ctx.bot.id,
                    memberRevision = revisionAfter,
                    recipientIds = outcome.recipientsBefore,
                )
            }
            ctx.call.respond(
                buildJsonObject {
                    put("status", "ok")
                    put("chatId", chatId)
                    put("result", outcome?.result?.name ?: "UNKNOWN")
                },
            )
        },
    ),
    BotJsonActionSpec(
        path = "/api/bot/setMyName",
        command = "setMyName",
        parse = { obj ->
            when (val parsed = parseBotSetMyNameFields(obj)) {
                is BotSetMyNameFieldsResult.Ok ->
                    BotJsonActionParseResult.Ok(BotJsonActionFields(name = parsed.fields.name))
                BotSetMyNameFieldsResult.InvalidName ->
                    BotJsonActionParseResult.Invalid("invalid name")
            }
        },
        execute = { ctx ->
            val name = requireNotNull(ctx.fields.name) {
                "setMyName requires name"
            }
            val updated = BotRepository.setMyName(ctx.bot.id, name)
                ?: return@BotJsonActionSpec ctx.call.respondBotUnavailable()
            BotRepository.logCommand(ctx.bot.id, null, null, "setMyName")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("botId", updated.id)
                    put("name", updated.name)
                },
            )
        },
    ),
    BotJsonActionSpec(
        path = "/api/bot/echo",
        command = "echo",
        parse = { obj ->
            BotJsonActionParseResult.Ok(BotJsonActionFields(text = parseBotEchoFields(obj).text))
        },
        execute = { ctx ->
            BotRepository.logCommand(ctx.bot.id, null, null, "echo")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("botId", ctx.bot.id)
                    put("echo", ctx.fields.text ?: "")
                    put("serverTime", System.currentTimeMillis())
                },
            )
        },
    ),
).also(::validateBotJsonActionSpecs)

/** 统一注册 [specs] 声明的 Bot 严格 JSON POST 路由。 */
internal fun Route.configureBotJsonActionTableRoutes(
    specs: List<BotJsonActionSpec>,
    botSendRateLimiter: BoundedRateLimiter,
    commandService: ConversationCommandService? = null,
    json: Json? = null,
) {
    validateBotJsonActionSpecs(specs)
    specs.forEach { spec ->
        if (spec.requiresLeaveDeps) {
            requireNotNull(commandService) { "commandService required for ${spec.path}" }
            requireNotNull(json) { "json required for ${spec.path}" }
        }
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            val body = if (spec.maxBodyBytes != null) {
                call.receiveBoundedTextOrEmpty(spec.maxBodyBytes)
            } else {
                call.receiveBoundedTextOrEmpty()
            }
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = when (val parsed = spec.parse(obj)) {
                is BotJsonActionParseResult.Ok -> parsed.fields
                is BotJsonActionParseResult.Invalid ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
            }
            spec.execute(
                BotJsonActionContext(
                    call = call,
                    bot = bot,
                    fields = fields,
                    commandService = commandService,
                    json = json,
                ),
            )
        }
    }
}
