package com.maodouchat.server.plugins

import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.countPendingUpdates
import com.maodouchat.server.repository.getMyCommands
import com.maodouchat.server.repository.getUpdates
import com.maodouchat.server.repository.listCommandLogs
import com.maodouchat.server.repository.logCommand
import io.ktor.http.Parameters
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_READ_QUERY_PREFIX = "/api/bot/"

/** 单次 Bot 只读查询请求的执行上下文（共享前缀鉴权限流完成后传给 spec 的 execute）。 */
internal class BotReadQueryContext(
    val bot: BotDto,
    val queryParameters: Parameters,
    val conversationParticipantRepo: ConversationParticipantRepository? = null,
)

/**
 * 共享前缀的 Bot 无实体校验只读查询（GET）路由声明式规格。
 *
 * [command] 为 `null` 时不调用 `BotRepository.logCommand`（逐字保留 `/api/bot/chats`、
 * `/api/bot/getMyCommands` 原行为）；非空时在 `execute` 完成后、`call.respond` 之前记录命令日志。
 */
internal data class BotReadQuerySpec(
    val path: String,
    val command: String?,
    val requiresParticipantRepo: Boolean = false,
    val execute: suspend (BotReadQueryContext) -> JsonObject,
) {
    init {
        require(path.startsWith(BOT_READ_QUERY_PREFIX) && path.removePrefix(BOT_READ_QUERY_PREFIX).isNotBlank()) {
            "Bot read query path must start with $BOT_READ_QUERY_PREFIX and be non-empty: $path"
        }
        require(command == null || command.isNotBlank()) {
            "Bot read query command must be null or non-blank: $path"
        }
    }
}

internal fun validateBotReadQuerySpecs(specs: List<BotReadQuerySpec>) {
    val paths = specs.map(BotReadQuerySpec::path)
    require(paths.size == paths.toSet().size) {
        "Duplicate paths in BotReadQuerySpec table: $paths"
    }
    val commands = specs.mapNotNull(BotReadQuerySpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotReadQuerySpec table: $commands"
    }
}

/**
 * 共享前缀的 Bot 只读查询 GET 路由总表（7 条）：
 * `getUpdates`、`getChatIds`、`chats`、`getMyCommands`、`getMyCommandsCount`、`getCommandStats`、`getMyStats`。
 *
 * 共享前缀（逐字保留原行为）：
 * `requireRateLimitedBot(botSendRateLimiter)` →
 * `spec.execute(ctx)` →
 * （可选）`BotRepository.logCommand(bot.id, null, null, spec.command)` →
 * `call.respond(payload)`。
 */
internal val BOT_READ_QUERY_TABLE: List<BotReadQuerySpec> = listOf(
    BotReadQuerySpec(
        path = "/api/bot/getUpdates",
        command = "getUpdates",
        execute = { ctx ->
            val offset = parseAdminListOffset(ctx.queryParameters)
            val limit = parseAdminListLimit(ctx.queryParameters, maxLimit = 100)
            val rows = BotRepository.getUpdates(ctx.bot.id, offset, limit)
            val updatesArray = buildJsonArray {
                rows.forEach { (id, jsonStr) ->
                    add(
                        buildJsonObject {
                            put("update_id", id)
                            put(
                                "payload",
                                runCatching { Json.parseToJsonElement(jsonStr) }
                                    .getOrElse { JsonPrimitive(jsonStr) },
                            )
                        },
                    )
                }
            }
            val nextOffset = rows.lastOrNull()?.first?.plus(1) ?: offset
            buildJsonObject {
                put("ok", true)
                put("updates", updatesArray)
                put("nextOffset", nextOffset)
            }
        },
    ),
    BotReadQuerySpec(
        path = "/api/bot/getChatIds",
        command = "getChatIds",
        requiresParticipantRepo = true,
        execute = { ctx ->
            val repo = requireNotNull(ctx.conversationParticipantRepo) {
                "conversationParticipantRepo required for getChatIds"
            }
            val chats = repo.chatIdsForUser(ctx.bot.id)
            buildJsonObject {
                put("ok", true)
                putJsonElement("chatIds", chats)
                put("count", chats.size)
            }
        },
    ),
    BotReadQuerySpec(
        path = "/api/bot/chats",
        command = null,
        requiresParticipantRepo = true,
        execute = { ctx ->
            val repo = requireNotNull(ctx.conversationParticipantRepo) {
                "conversationParticipantRepo required for chats"
            }
            val chats = repo.chatIdsForUser(ctx.bot.id)
            buildJsonObject {
                putJsonElement("chatIds", chats)
                put("count", chats.size)
            }
        },
    ),
    BotReadQuerySpec(
        path = "/api/bot/getMyCommands",
        command = null,
        execute = { ctx ->
            val commands = BotRepository.getMyCommands(ctx.bot.id)
            buildJsonObject {
                putJsonElement("commands", commands)
                put("count", commands.size)
            }
        },
    ),
    BotReadQuerySpec(
        path = "/api/bot/getMyCommandsCount",
        command = "getMyCommandsCount",
        execute = { ctx ->
            val commands = BotRepository.getMyCommands(ctx.bot.id)
            buildJsonObject {
                put("botId", ctx.bot.id)
                put("count", commands.size)
                putJsonElement("commands", commands)
            }
        },
    ),
    BotReadQuerySpec(
        path = "/api/bot/getCommandStats",
        command = "getCommandStats",
        execute = { ctx ->
            val limit = parseAdminListLimit(ctx.queryParameters)
            val logs = BotRepository.listCommandLogs(ctx.bot.id, limit)
            val counts = linkedMapOf<String, Int>()
            logs.forEach { row ->
                val cmd = row.command.ifBlank { "?" }
                counts[cmd] = (counts[cmd] ?: 0) + 1
            }
            buildJsonObject {
                put("ok", true)
                put("botId", ctx.bot.id)
                put("totalSampled", logs.size)
                putJsonElement("byCommand", counts)
                put(
                    "recent",
                    buildJsonArray {
                        logs.take(20).forEach { entry ->
                            add(
                                buildJsonObject {
                                    put("id", entry.id)
                                    put("command", entry.command)
                                    put("chatId", entry.chatId ?: "")
                                    put("createdAt", entry.createdAt)
                                },
                            )
                        }
                    },
                )
            }
        },
    ),
    BotReadQuerySpec(
        path = "/api/bot/getMyStats",
        command = "getMyStats",
        requiresParticipantRepo = true,
        execute = { ctx ->
            val repo = requireNotNull(ctx.conversationParticipantRepo) {
                "conversationParticipantRepo required for getMyStats"
            }
            val chatCount = repo.chatIdsForUser(ctx.bot.id).size
            val pending = BotRepository.countPendingUpdates(ctx.bot.id)
            val cmds = BotRepository.getMyCommands(ctx.bot.id)
            buildJsonObject {
                put("ok", true)
                put("botId", ctx.bot.id)
                put("enabled", ctx.bot.enabled)
                put("chatCount", chatCount)
                put("pendingUpdateCount", pending)
                put("commandCount", cmds.size)
                put("webhookConfigured", !ctx.bot.webhookUrl.isNullOrBlank())
            }
        },
    ),
).also(::validateBotReadQuerySpecs)

/** 统一注册 [specs] 声明的 Bot 只读查询 GET 路由。 */
internal fun Route.configureBotReadQueryTableRoutes(
    specs: List<BotReadQuerySpec>,
    botSendRateLimiter: BoundedRateLimiter,
    conversationParticipantRepo: ConversationParticipantRepository? = null,
) {
    validateBotReadQuerySpecs(specs)
    specs.forEach { spec ->
        if (spec.requiresParticipantRepo) {
            requireNotNull(conversationParticipantRepo) {
                "conversationParticipantRepo required for ${spec.path}"
            }
        }
        get(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@get
            val payload = spec.execute(
                BotReadQueryContext(
                    bot = bot,
                    queryParameters = call.request.queryParameters,
                    conversationParticipantRepo = conversationParticipantRepo,
                ),
            )
            if (spec.command != null) {
                BotRepository.logCommand(bot.id, null, null, spec.command)
            }
            call.respond(payload)
        }
    }
}
