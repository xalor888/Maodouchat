package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotClosePollFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotClosePollFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.closePoll
import com.maodouchat.server.repository.isBotDeliverable
import com.maodouchat.server.repository.logCommand
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_POLL_CLOSE_PREFIX = "/api/bot/"

/** 同构 Bot 投票关闭（POST）路由的声明式规格。 */
internal data class BotPollCloseSpec(
    val path: String,
    val command: String,
    val failureError: String,
    val includeAlias: Boolean,
) {
    init {
        require(path.startsWith(BOT_POLL_CLOSE_PREFIX)) {
            "Bot poll close path must start with $BOT_POLL_CLOSE_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot poll close command must not be blank: $path"
        }
        require(failureError.isNotBlank()) {
            "Bot poll close failureError must not be blank: $path"
        }
    }
}

/**
 * 同构 Bot 投票关闭路由总表（2 条：closePoll / stopPoll）。
 *
 * 差异摘要（必须逐字保留）：
 * - `closePoll`：command = `"closePoll"`，403 文案 = `"close failed (creator only)"`，响应 `{ok, poll}`。
 * - `stopPoll`：command = `"stopPoll"`，403 文案 = `"stop failed (creator only)"`，响应 `{ok, poll, alias: "closePoll"}`。
 */
internal val BOT_POLL_CLOSE_TABLE: List<BotPollCloseSpec> = listOf(
    // 原 BotPollVoteRoutes.kt
    BotPollCloseSpec(
        path = "/api/bot/closePoll",
        command = "closePoll",
        failureError = "close failed (creator only)",
        includeAlias = false,
    ),
    // 原 BotPollEditOpsRoutes.kt（closePoll 的 Telegram 兼容别名）
    BotPollCloseSpec(
        path = "/api/bot/stopPoll",
        command = "stopPoll",
        failureError = "stop failed (creator only)",
        includeAlias = true,
    ),
)

/** 统一注册 [specs] 声明的 Bot 投票关闭路由（处理体逐字照抄 closePoll，按 spec 渲染差异）。 */
internal fun Route.configureBotPollCloseTableRoutes(
    specs: List<BotPollCloseSpec>,
    botSendRateLimiter: BoundedRateLimiter,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            if (!com.maodouchat.server.repository.BotRepository.isBotDeliverable(bot.id)) {
                return@post call.respondBotUnavailable()
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val pollId = when (val parsed = parseBotClosePollFields(obj)) {
                is BotClosePollFieldsResult.Ok -> parsed.fields.pollId
                BotClosePollFieldsResult.Invalid ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("pollId required"))
            }
            val poll = com.maodouchat.server.repository.PollRepository.closePoll(
                pollId = pollId,
                userId = bot.id,
                requireBotDeliverable = true,
            )
                ?: return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(spec.failureError))
            com.maodouchat.server.repository.BotRepository.logCommand(bot.id, poll.chatId, pollId, spec.command)
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    putJsonElement("poll", poll)
                    if (spec.includeAlias) {
                        put("alias", "closePoll")
                    }
                },
            )
        }
    }
}
