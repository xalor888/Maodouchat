package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.logCommand
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * Bot 侧 Inline Query 应答路由（`POST /api/bot/answerInlineQuery`，仅 full 档位注册）。
 *
 * 将结果写入单实例内存注册表 [BotInlineQueryRegistry] 并将状态从 PENDING 置为 READY。
 */
internal fun Route.configureBotInlineQueryAnswerRoutes(
    botSendRateLimiter: BoundedRateLimiter,
) {
    post("/api/bot/answerInlineQuery") {
        val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
        val body = call.receiveBoundedTextOrEmpty()
        val obj = call.requireJsonObjectOr400(body) ?: return@post

        val idElem = obj["inlineQueryId"]
        val inlineQueryId = (idElem as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        if (inlineQueryId.isEmpty()) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("inlineQueryId required"))
        }

        val cacheTimeElem = obj["cacheTime"]
        val cacheTime = when {
            cacheTimeElem == null || cacheTimeElem is JsonNull -> 0
            cacheTimeElem is JsonPrimitive && !cacheTimeElem.isString ->
                cacheTimeElem.intOrNull ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid cacheTime"))
            else -> return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid cacheTime"))
        }

        // `nextOffset`（可选）：给了就原样回给客户端，客户端据此发起下一页查询。
        val nextOffsetElem = obj["nextOffset"]
        val nextOffset: String? = when {
            nextOffsetElem == null || nextOffsetElem is JsonNull -> null
            nextOffsetElem is JsonPrimitive && nextOffsetElem.isString -> nextOffsetElem.content.trim()
            else -> return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid nextOffset"))
        }
        if (nextOffset != null && nextOffset.length > BotInlineQueryRegistry.MAX_OFFSET_CHARS) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("nextOffset too long"))
        }

        val parsedResults = parseInlineQueryResults(obj["results"])
        when (val outcome = BotInlineQueryRegistry.answer(inlineQueryId, bot.id, parsedResults, cacheTime, nextOffset)) {
            is BotInlineQueryRegistry.AnswerOutcome.Ok -> {
                BotRepository.logCommand(bot.id, null, null, "answerInlineQuery")
                call.respond(
                    buildJsonObject {
                        put("ok", true)
                        put("inlineQueryId", inlineQueryId)
                        put("count", outcome.count)
                    }
                )
            }
            BotInlineQueryRegistry.AnswerOutcome.NotFound ->
                call.respond(HttpStatusCode.NotFound, ErrorResponse("inline query not found"))
            BotInlineQueryRegistry.AnswerOutcome.Forbidden ->
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
            BotInlineQueryRegistry.AnswerOutcome.AlreadyAnswered ->
                call.respond(HttpStatusCode.Conflict, ErrorResponse("inline query already answered"))
            is BotInlineQueryRegistry.AnswerOutcome.InvalidResults ->
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(outcome.message))
        }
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
