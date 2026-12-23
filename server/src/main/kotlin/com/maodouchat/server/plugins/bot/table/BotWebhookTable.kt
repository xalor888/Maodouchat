package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotSetWebhookFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotSetWebhookFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.isAllowedWebhookUrl
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.repository.setWebhookByToken
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_WEBHOOK_PREFIX = "/api/bot/"

/** 单次 Bot Webhook 写请求的执行上下文（共享前缀鉴权限流完成后传给 spec 的 resolveUrl）。 */
internal class BotWebhookContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val isUrlAllowed: (String) -> Boolean,
)

/** Webhook 目标 URL 的声明式解析结果：继续写入，或已在内部完成 400 响应/中止请求。 */
internal sealed interface BotWebhookUrlResolution {
    data class Proceed(val url: String?) : BotWebhookUrlResolution
    data object Handled : BotWebhookUrlResolution
}

/** 共享前缀的 Bot Webhook 写（POST）路由声明式规格。 */
internal data class BotWebhookSpec(
    val path: String,
    val command: String,
    val readsBody: Boolean,
    val resolveUrl: suspend (BotWebhookContext) -> BotWebhookUrlResolution,
    val responseUrl: (BotDto) -> String,
) {
    init {
        require(path.startsWith(BOT_WEBHOOK_PREFIX)) {
            "Bot webhook path must start with $BOT_WEBHOOK_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot webhook command must not be blank: $path"
        }
    }
}

internal fun validateBotWebhookSpecs(specs: List<BotWebhookSpec>) {
    val paths = specs.map(BotWebhookSpec::path)
    require(paths.size == paths.toSet().size) {
        "Duplicate paths in BotWebhookSpec table: $paths"
    }
    val commands = specs.map(BotWebhookSpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotWebhookSpec table: $commands"
    }
}

/**
 * 共享前缀的 Bot Webhook 写 POST 路由总表（Batch 40，2 条）：
 * `setWebhook`、`deleteWebhook`。
 *
 * 注：`GET /api/bot/getWebhookInfo` 与 `GET /api/bot/webhookInfo` 已于 Batch 31 收敛至
 * `BOT_WEBHOOK_INFO_READ_PROBE_ROUTES`（`BotReadProbeTable.kt`），本表不包含只读探针。
 * 两条写入路由均无运行时功能开关预检（仓库内不存在 `isWebhooksEnabled` 类开关）。
 *
 * 共享前缀（逐字保留原行为）：
 * `requireRateLimitedBot(botSendRateLimiter)` →
 * `spec.resolveUrl(ctx)` →
 * `BotRepository.setWebhookByToken(bot.id, url)`（null → `respondBotUnavailable()`）→
 * `BotRepository.logCommand(bot.id, null, null, spec.command)` →
 * `call.respond({ "ok": true, "url": spec.responseUrl(updated) })`。
 *
 * 两条差异摘要（必须逐字保留）：
 * - `setWebhook`：读取 body → `requireJsonObjectOr400(body)` → `parseBotSetWebhookFields(obj, isUrlAllowed)`
 *   （`InvalidUrl` → 400 `"invalid webhook url"`；缺失 `url` 为 `null`、空/空白原样透传、显式 JSON `null`
 *   取字面量 `"null"` 走校验失败、`trim().take(500)` 在白名单校验之前）；响应 `url = updated.webhookUrl ?: ""`。
 * - `deleteWebhook`：不读取 body，直接以 `url = null` 调 `setWebhookByToken(bot.id, null)`；响应 `url = ""`。
 */
internal val BOT_WEBHOOK_TABLE: List<BotWebhookSpec> = listOf(
    BotWebhookSpec(
        path = "/api/bot/setWebhook",
        command = "setWebhook",
        readsBody = true,
        resolveUrl = resolve@{ ctx ->
            val body = ctx.call.receiveBoundedTextOrEmpty()
            val obj = ctx.call.requireJsonObjectOr400(body)
                ?: return@resolve BotWebhookUrlResolution.Handled
            when (val parsed = parseBotSetWebhookFields(obj, ctx.isUrlAllowed)) {
                is BotSetWebhookFieldsResult.Ok -> BotWebhookUrlResolution.Proceed(parsed.fields.url)
                BotSetWebhookFieldsResult.InvalidUrl -> {
                    ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid webhook url"))
                    BotWebhookUrlResolution.Handled
                }
            }
        },
        responseUrl = { updated -> updated.webhookUrl ?: "" },
    ),
    BotWebhookSpec(
        path = "/api/bot/deleteWebhook",
        command = "deleteWebhook",
        readsBody = false,
        resolveUrl = { BotWebhookUrlResolution.Proceed(null) },
        responseUrl = { "" },
    ),
).also(::validateBotWebhookSpecs)

/** 统一注册 [specs] 声明的 Bot Webhook 写 POST 路由（共享前缀逐字保留原行为）。 */
internal fun Route.configureBotWebhookTableRoutes(
    specs: List<BotWebhookSpec>,
    botSendRateLimiter: BoundedRateLimiter,
    isUrlAllowed: (String) -> Boolean = { BotRepository.isAllowedWebhookUrl(it) },
) {
    validateBotWebhookSpecs(specs)
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            val ctx = BotWebhookContext(call = call, bot = bot, isUrlAllowed = isUrlAllowed)
            val url = when (val resolved = spec.resolveUrl(ctx)) {
                is BotWebhookUrlResolution.Proceed -> resolved.url
                BotWebhookUrlResolution.Handled -> return@post
            }
            val updated = BotRepository.setWebhookByToken(bot.id, url)
                ?: return@post call.respondBotUnavailable()
            BotRepository.logCommand(bot.id, null, null, spec.command)
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("url", spec.responseUrl(updated))
                },
            )
        }
    }
}
