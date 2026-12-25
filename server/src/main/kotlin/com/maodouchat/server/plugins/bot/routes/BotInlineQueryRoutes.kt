package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.enqueueUpdate
import com.maodouchat.server.repository.get
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

// 与 repository.MAX_UPDATE_JSON_CHARS (16_000) 对齐，避免超长 payload 被收件箱静默丢弃。
private const val MAX_INLINE_QUERY_UPDATE_JSON_CHARS = 16_000
private const val INLINE_QUERY_MAX_PER_MINUTE = 30

/**
 * 用户侧 Bot Inline Query 路由（在 `full` 与 `lite` 档位下均注册）：
 * - `POST /api/chats/{chatId}/inline-query`：发起 inline 查询并入队至 bot 收件箱。
 * - `GET /api/chats/{chatId}/inline-query/{inlineQueryId}`：轮询查询结果（PENDING / READY）。
 *
 * 结果存储在单实例有界内存注册表 [BotInlineQueryRegistry]（TTL 120s，上限 4096 条），无 DB 迁移。
 */
internal fun Route.configureBotInlineQueryRoutes(
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    rateLimiter: BoundedRateLimiter,
) {
    authenticate("auth-jwt") {
        post("/api/chats/{chatId}/inline-query") {
            if (call.rejectIfMaintenance()) return@post
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val chatId = call.requirePathParamOr400("chatId", "缺少聊天 ID") ?: return@post
            if (!conversationParticipantRepo.isParticipant(chatId, userId)) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该聊天"))
                return@post
            }
            if (!rateLimiter.acquire("inline-query:$userId", maxPerMinute = INLINE_QUERY_MAX_PER_MINUTE)) {
                call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("操作过于频繁，请稍后再试"))
                return@post
            }
            val body = call.receiveBoundedTextOrEmpty(16_384)
            val obj = call.requireJsonObjectOr400(body) ?: return@post

            val botIdElem = obj["botId"]
            val botId = (botIdElem as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (botId.isEmpty()) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("botId required"))
            }

            val queryElem = obj["query"]
            val query = when {
                queryElem == null || queryElem is JsonNull -> ""
                queryElem is JsonPrimitive && queryElem.isString -> queryElem.content
                else -> return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid query"))
            }
            if (query.length > BotInlineQueryRegistry.MAX_QUERY_CHARS) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("query too long"))
            }

            // `offset`（可选）：上一页 bot 给的 `nextOffset`，原样带给 bot 决定下一页取哪段。
            val offsetElem = obj["offset"]
            val offset: String = when {
                offsetElem == null || offsetElem is JsonNull -> ""
                offsetElem is JsonPrimitive && offsetElem.isString -> offsetElem.content
                else -> return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid offset"))
            }
            if (offset.length > BotInlineQueryRegistry.MAX_OFFSET_CHARS) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("offset too long"))
            }

            val bot = BotRepository.get(botId)
                ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("bot not found"))
            if (!bot.enabled) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot disabled"))
            }

            val inlineQueryId = "iq_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val updateJson = buildJsonObject {
                put("update_type", JsonPrimitive("inline_query"))
                put("inline_query", buildJsonObject {
                    put("id", JsonPrimitive(inlineQueryId))
                    put("from", JsonPrimitive(userId))
                    put("chatId", JsonPrimitive(chatId))
                    put("query", JsonPrimitive(query))
                    // 只有非空才带 `offset`：老 bot 的解析器不认识这个键时不会被空串干扰。
                    if (offset.isNotEmpty()) put("offset", JsonPrimitive(offset))
                })
            }.toString()
            if (updateJson.length > MAX_INLINE_QUERY_UPDATE_JSON_CHARS) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("inline query payload too large"))
            }

            BotInlineQueryRegistry.record(
                id = inlineQueryId,
                botId = bot.id,
                chatId = chatId,
                userId = userId,
                query = query,
            )
            BotRepository.enqueueUpdate(bot.id, updateJson)

            call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("inlineQueryId", inlineQueryId)
                }
            )
        }

        get("/api/chats/{chatId}/inline-query/{inlineQueryId}") {
            if (call.rejectIfMaintenance()) return@get
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@get
            val chatId = call.requirePathParamOr400("chatId", "缺少聊天 ID") ?: return@get
            val inlineQueryId = call.requirePathParamOr400("inlineQueryId", "缺少查询 ID") ?: return@get

            val entry = BotInlineQueryRegistry.get(inlineQueryId)
                ?: return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("inline query not found"))
            if (entry.userId != userId || entry.chatId != chatId) {
                return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden"))
            }
            if (!conversationParticipantRepo.isParticipant(chatId, userId)) {
                return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该聊天"))
            }

            if (entry.status == BotInlineQueryRegistry.Status.PENDING) {
                call.respond(
                    buildJsonObject {
                        put("status", "PENDING")
                        put("results", buildJsonArray {})
                    }
                )
                return@get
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
                        }
                    )
                }
            }
            call.respond(
                buildJsonObject {
                    put("status", "READY")
                    put("results", resultsArray)
                    put("count", items.size)
                    // 有下一页才带 `nextOffset`；没有时客户端不应显示"加载更多"。
                    entry.nextOffset?.let { put("nextOffset", it) }
                }
            )
        }
    }
}
