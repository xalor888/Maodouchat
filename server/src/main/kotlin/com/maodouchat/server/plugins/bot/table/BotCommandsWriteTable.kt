package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotSetMyCommandsFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotSetMyCommandsFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.clearMyCommands
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.repository.normalizeCommands
import com.maodouchat.server.repository.setMyCommands
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_COMMANDS_WRITE_PREFIX = "/api/bot/"

/** 命令集写路由单次请求的执行上下文（共享前缀限流鉴权完成后传给 spec 的 execute）。 */
internal class BotCommandsWriteContext(
    val call: ApplicationCall,
    val bot: BotDto,
)

/** 共享前缀的 Bot 命令集写（POST）路由声明式规格。 */
internal data class BotCommandsWriteSpec(
    val path: String,
    val command: String,
    val execute: suspend (BotCommandsWriteContext) -> Unit,
) {
    init {
        require(path.startsWith(BOT_COMMANDS_WRITE_PREFIX)) {
            "Bot commands write path must start with $BOT_COMMANDS_WRITE_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot commands write command must not be blank: $path"
        }
    }
}

/**
 * 共享前缀的 Bot 命令集写路由总表（3 条：setMyCommands / deleteMyCommands / clearCommands）。
 *
 * 共享前缀（逐字保留）：
 * `call.requireRateLimitedBot(botSendRateLimiter) ?: return@post` → `spec.execute(ctx)`。
 *
 * 三条差异摘要（必须逐字保留）：
 * - `setMyCommands`：读 body → `requireJsonObjectOr400` → `parseBotSetMyCommandsFields`（`Invalid` →
 *   400 `"commands array required"`）→ `BotRepository.normalizeCommands(defs)`（null → 400
 *   `"invalid commands (max 100, unique a-z0-9_, description required)"`）→
 *   `BotRepository.setMyCommands(bot.id, normalized)`（null → `respondBotUnavailable()`）→
 *   `logCommand(bot.id, null, null, "setMyCommands")` → 响应 `{ok: true, commands: saved, count: saved.size}`。
 * - `deleteMyCommands`：`BotRepository.clearMyCommands(bot.id)`（false → `respondBotUnavailable()`）→
 *   `logCommand(bot.id, null, null, "deleteMyCommands")` → 响应 `{ok: true, commands: [], count: 0}`。
 * - `clearCommands`：`BotRepository.setMyCommands(bot.id, emptyList())`（null → `respondBotUnavailable()`）→
 *   `logCommand(bot.id, null, null, "clearCommands")` → 响应 `{ok: true, commands: cleared, count: cleared.size}`。
 */
internal val BOT_COMMANDS_WRITE_TABLE: List<BotCommandsWriteSpec> = listOf(
    // 原 BotCommandWriteRoutes.kt
    BotCommandsWriteSpec(
        path = "/api/bot/setMyCommands",
        command = "setMyCommands",
        execute = execute@{ ctx ->
            val body = ctx.call.receiveBoundedTextOrEmpty()
            val obj = ctx.call.requireJsonObjectOr400(body) ?: return@execute
            val defs = when (val parsed = parseBotSetMyCommandsFields(obj)) {
                is BotSetMyCommandsFieldsResult.Ok -> parsed.fields.commands
                BotSetMyCommandsFieldsResult.Invalid ->
                    return@execute ctx.call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse("commands array required"),
                    )
            }
            val normalized = BotRepository.normalizeCommands(defs)
                ?: return@execute ctx.call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("invalid commands (max 100, unique a-z0-9_, description required)"),
                )
            val saved = BotRepository.setMyCommands(ctx.bot.id, normalized)
                ?: return@execute ctx.call.respondBotUnavailable()
            BotRepository.logCommand(ctx.bot.id, null, null, "setMyCommands")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    putJsonElement("commands", saved)
                    put("count", saved.size)
                },
            )
        },
    ),
    // 原 BotCommandWriteRoutes.kt
    BotCommandsWriteSpec(
        path = "/api/bot/deleteMyCommands",
        command = "deleteMyCommands",
        execute = execute@{ ctx ->
            if (!BotRepository.clearMyCommands(ctx.bot.id)) {
                return@execute ctx.call.respondBotUnavailable()
            }
            BotRepository.logCommand(ctx.bot.id, null, null, "deleteMyCommands")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("commands", buildJsonArray { })
                    put("count", 0)
                },
            )
        },
    ),
    // 原 BotChatMiscWriteRoutes.kt
    BotCommandsWriteSpec(
        path = "/api/bot/clearCommands",
        command = "clearCommands",
        execute = execute@{ ctx ->
            val cleared = BotRepository.setMyCommands(ctx.bot.id, emptyList())
                ?: return@execute ctx.call.respondBotUnavailable()
            BotRepository.logCommand(ctx.bot.id, null, null, "clearCommands")
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    putJsonElement("commands", cleared)
                    put("count", cleared.size)
                },
            )
        },
    ),
)

/** 统一注册 [specs] 声明的 Bot 命令集写路由（共享前缀逐字保留原行为，具体写操作由 spec 承载）。 */
internal fun Route.configureBotCommandsWriteTableRoutes(
    specs: List<BotCommandsWriteSpec>,
    botSendRateLimiter: BoundedRateLimiter,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            spec.execute(BotCommandsWriteContext(call = call, bot = bot))
        }
    }
}
