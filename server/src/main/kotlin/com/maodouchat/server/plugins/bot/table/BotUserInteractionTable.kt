package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotChatCallbackFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotChatCallbackFields
import com.maodouchat.server.plugins.bot.parse.parseBotInboxFields

import com.maodouchat.server.bot.BotCommandPolicy
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.enqueueCallbackIfAuthorized
import com.maodouchat.server.repository.enqueueUserCommand
import com.maodouchat.server.repository.get
import com.maodouchat.server.service.BotWebhookService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isBotsAllowed
import com.maodouchat.server.service.notifyBotDirect
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

private const val BOT_USER_INTERACTION_PREFIX = "/api/chats/{chatId}/"
private const val BOT_USER_INTERACTION_MAX_PER_MINUTE = 60

/**
 * 共享前缀之后、`chatId` 路径参数校验之前按声明顺序执行的额外管道守卫。
 *
 * - `MESSAGE_RESTRICTED`：`call.rejectIfMessageRestricted(userRepo, userId)`
 * - `BOTS_ALLOWED`：`!RuntimeConfigService.isBotsAllowed()` → 403 `"bot platform disabled"`
 */
internal enum class BotUserInteractionGuard {
    MESSAGE_RESTRICTED,
    BOTS_ALLOWED,
}

/** 用户侧 Bot 交互路由单次请求的执行上下文（共享前缀校验与 body 解析完成后传给 spec 的 execute）。 */
internal class BotUserInteractionContext(
    val call: ApplicationCall,
    val userId: String,
    val chatId: String,
    val body: JsonObject,
    val botCreateRateLimiter: BoundedRateLimiter,
)

/** 共享前缀的用户侧 Bot 交互（POST）路由声明式规格。 */
internal data class BotUserInteractionSpec(
    val path: String,
    val limiterKeyPrefix: String,
    val maxBodyBytes: Int,
    val extraGuards: List<BotUserInteractionGuard> = emptyList(),
    val execute: suspend (BotUserInteractionContext) -> Unit,
) {
    init {
        require(path.startsWith(BOT_USER_INTERACTION_PREFIX)) {
            "Bot user interaction path must start with $BOT_USER_INTERACTION_PREFIX: $path"
        }
        require(limiterKeyPrefix.isNotBlank()) {
            "Bot user interaction limiterKeyPrefix must not be blank: $path"
        }
        require(maxBodyBytes > 0) {
            "Bot user interaction maxBodyBytes must be positive: $path ($maxBodyBytes)"
        }
    }
}

private suspend fun ApplicationCall.rejectIfExtraGuardFails(
    guard: BotUserInteractionGuard,
    userRepo: UserRepository,
    userId: String,
): Boolean = when (guard) {
    BotUserInteractionGuard.MESSAGE_RESTRICTED -> rejectIfMessageRestricted(userRepo, userId)
    BotUserInteractionGuard.BOTS_ALLOWED -> {
        if (!RuntimeConfigService.isBotsAllowed()) {
            respond(HttpStatusCode.Forbidden, ErrorResponse("bot platform disabled"))
            true
        } else {
            false
        }
    }
}

/**
 * 共享前缀的用户侧 Bot 交互路由总表（2 条：`bot-inbox` / `bot-callback`）。
 *
 * 共享前缀（顺序逐字保留）：
 * `rejectIfMaintenance()` → `requireUserId()` → `rejectIfSuspended(userRepo, userId)` →
 * 按序执行 `spec.extraGuards` → `requirePathParamOr400("chatId", "缺少聊天 ID")` →
 * `isParticipant(chatId, userId)`（否 → 403 `"无权访问该聊天"`）→
 * `botCreateRateLimiter.acquire("${spec.limiterKeyPrefix}:$userId", maxPerMinute = 60)`（否 → 429 `"操作过于频繁，请稍后再试"`）→
 * `receiveBoundedTextOrEmpty(spec.maxBodyBytes)` → `requireJsonObjectOr400(body)` → `spec.execute(ctx)`。
 *
 * 两条差异摘要（必须逐字保留）：
 * - `bot-inbox`：额外守卫 `[MESSAGE_RESTRICTED, BOTS_ALLOWED]`（均在 path 参数之前），
 *   限流前缀 `"bot-inbox"`，body 上限 `8_192`；解析 `parseBotInboxFields` → `BotCommandPolicy.sanitizeInboxText`
 *   （null → 400 `"命令无效或不能是密文"`）→ `enqueueUserCommand`（空 → 403 `"该会话没有可接收命令的机器人"`）→
 *   逐 bot `notifyBotDirect`（吞非取消异常）→ `{ok: true, delivered: delivered.size}`。
 * - `bot-callback`：无额外守卫（当前不检查 `isBotsAllowed` / `rejectIfMessageRestricted`，保持现状），
 *   限流前缀 `"bot-callback"`，body 上限 `16_384`；解析 `parseBotChatCallbackFields`
 *   （`Invalid` → 400 `"messageId/botUserId/callbackData required"`）→ `BotRepository.get(botUserId)`
 *   （不存在/禁用 → 403 `"bot unavailable"`）→ 生成 `cbq_<16hex>` 与 `callback_query` payload →
 *   `enqueueCallbackIfAuthorized`（失败 → 403 `"回调按钮无效或已不可用"`）→
 *   `notifyBotDirect`（吞非取消异常）→ `{ok: true, callbackQueryId: updateId}`。
 */
internal val BOT_USER_INTERACTION_TABLE: List<BotUserInteractionSpec> = listOf(
    // 原 BotInteractionInboxRoutes.kt
    BotUserInteractionSpec(
        path = "/api/chats/{chatId}/bot-inbox",
        limiterKeyPrefix = "bot-inbox",
        maxBodyBytes = 8_192,
        extraGuards = listOf(
            BotUserInteractionGuard.MESSAGE_RESTRICTED,
            BotUserInteractionGuard.BOTS_ALLOWED,
        ),
        execute = execute@{ ctx ->
            val inbox = parseBotInboxFields(ctx.body)
            val text = inbox.text
            val botIdHint = inbox.botIdHint
            val cleaned = BotCommandPolicy.sanitizeInboxText(text)
            if (cleaned == null) {
                ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("命令无效或不能是密文"))
                return@execute
            }
            val delivered = BotRepository.enqueueUserCommand(
                chatId = ctx.chatId,
                userId = ctx.userId,
                text = cleaned,
                botIdHint = botIdHint,
            )
            if (delivered.isEmpty()) {
                ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("该会话没有可接收命令的机器人"))
                return@execute
            }
            delivered.forEach { (botId, payload) ->
                try {
                    BotWebhookService.notifyBotDirect(
                        botId = botId,
                        bodyJson = payload,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("delivered", delivered.size)
                },
            )
        },
    ),
    // 原 BotInteractionCallbackRoutes.kt
    BotUserInteractionSpec(
        path = "/api/chats/{chatId}/bot-callback",
        limiterKeyPrefix = "bot-callback",
        maxBodyBytes = 16_384,
        extraGuards = emptyList(),
        execute = execute@{ ctx ->
            val fields = when (val parsed = parseBotChatCallbackFields(ctx.body)) {
                is BotChatCallbackFieldsResult.Ok -> parsed.fields
                BotChatCallbackFieldsResult.Invalid ->
                    return@execute ctx.call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse("messageId/botUserId/callbackData required"),
                    )
            }
            val messageId = fields.messageId
            val botUserId = fields.botUserId
            val callbackData = fields.callbackData
            val bot = BotRepository.get(botUserId)
            if (bot == null || !bot.enabled) {
                return@execute ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot unavailable"))
            }
            val updateId = "cbq_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val payload = buildJsonObject {
                put("update_type", JsonPrimitive("callback_query"))
                put(
                    "callback_query",
                    buildJsonObject {
                        put("id", JsonPrimitive(updateId))
                        put("from", JsonPrimitive(ctx.userId))
                        put("chatId", JsonPrimitive(ctx.chatId))
                        put("messageId", JsonPrimitive(messageId))
                        put("data", JsonPrimitive(callbackData))
                    },
                )
            }.toString()
            if (!BotRepository.enqueueCallbackIfAuthorized(
                    chatId = ctx.chatId,
                    userId = ctx.userId,
                    botId = bot.id,
                    messageId = messageId,
                    callbackData = callbackData,
                    updateJson = payload,
                )
            ) {
                return@execute ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("回调按钮无效或已不可用"),
                )
            }
            // Targeted webhook for this bot only (avoid fan-out double enqueue).
            try {
                BotWebhookService.notifyBotDirect(
                    botId = bot.id,
                    bodyJson = payload,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("callbackQueryId", updateId)
                },
            )
        },
    ),
)

/** 统一注册 [specs] 声明的用户侧 Bot 交互路由（共享前缀逐字保留原行为，业务逻辑由 spec 承载）。 */
internal fun Route.configureBotUserInteractionTableRoutes(
    specs: List<BotUserInteractionSpec>,
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botCreateRateLimiter: BoundedRateLimiter,
) {
    specs.forEach { spec ->
        post(spec.path) {
            if (call.rejectIfMaintenance()) return@post
            val userId = call.requireUserId()
            // 封禁用户不得触发 bot 交互（收件箱 / 回调面一致收口）
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            for (guard in spec.extraGuards) {
                if (call.rejectIfExtraGuardFails(guard, userRepo, userId)) return@post
            }
            val chatId = call.requirePathParamOr400("chatId", "缺少聊天 ID") ?: return@post
            if (!conversationParticipantRepo.isParticipant(chatId, userId)) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该聊天"))
                return@post
            }
            if (
                !botCreateRateLimiter.acquire(
                    "${spec.limiterKeyPrefix}:$userId",
                    maxPerMinute = BOT_USER_INTERACTION_MAX_PER_MINUTE,
                )
            ) {
                call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("操作过于频繁，请稍后再试"))
                return@post
            }
            val body = call.receiveBoundedTextOrEmpty(spec.maxBodyBytes)
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            spec.execute(
                BotUserInteractionContext(
                    call = call,
                    userId = userId,
                    chatId = chatId,
                    body = obj,
                    botCreateRateLimiter = botCreateRateLimiter,
                ),
            )
        }
    }
}
