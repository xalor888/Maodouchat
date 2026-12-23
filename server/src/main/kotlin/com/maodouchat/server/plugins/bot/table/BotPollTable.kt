package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotVotePollFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotVotePollFields

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.PollDto
import com.maodouchat.server.repository.PollRepository
import com.maodouchat.server.repository.getPoll
import com.maodouchat.server.repository.isBotDeliverable
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.repository.vote
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_POLL_PREFIX = "/api/bot/"

/** Bot 投票操作/查询路由的原始解析输入（POST 为 JSON 对象，GET 为请求参数）。 */
internal sealed interface BotPollParseInput {
    data class Body(val obj: JsonObject) : BotPollParseInput
    data class Query(val params: Parameters) : BotPollParseInput
}

/** 归一化后的 Bot 投票请求字段（纯数据，便于单测直接断言）。 */
internal data class BotPollInput(
    val pollId: String,
    val optionIndexes: List<Int> = emptyList(),
)

/** Bot 投票请求解析结果（逐字保留 POST 两处 400 文案与 GET 单参 400 文案）。 */
internal sealed interface BotPollParseResult {
    data class Ok(val input: BotPollInput) : BotPollParseResult
    data class Invalid(val error: String) : BotPollParseResult
}

/** 单次 Bot 投票请求的执行上下文（共享前缀与 parse 校验通过后传给 execute / respond）。 */
internal class BotPollContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val input: BotPollInput,
    val conversationParticipantRepo: ConversationParticipantRepository? = null,
    val json: Json? = null,
)

/** 单次 Bot 投票操作/查询的执行结果（返回 Ok 才写 logCommand 并调用 respond）。 */
internal sealed interface BotPollExecuteResult {
    data class Ok(val poll: PollDto) : BotPollExecuteResult
    data class Failed(val status: HttpStatusCode, val error: String) : BotPollExecuteResult
}

/** 共享前缀的 Bot 投票操作/查询（POST / GET）路由声明式规格。 */
internal data class BotPollSpec(
    val method: HttpMethod,
    val path: String,
    val command: String,
    val requireDeliverableBeforeParse: Boolean,
    val parse: (BotPollParseInput) -> BotPollParseResult,
    val execute: suspend (BotPollContext) -> BotPollExecuteResult,
    val respond: suspend (BotPollContext, PollDto) -> Unit = { ctx, poll ->
        ctx.call.respond(
            buildJsonObject {
                put("ok", true)
                putJsonElement("poll", poll)
            },
        )
    },
) {
    init {
        require(method == HttpMethod.Get || method == HttpMethod.Post) {
            "Bot poll method must be GET or POST: $method $path"
        }
        require(path.startsWith(BOT_POLL_PREFIX) && path.removePrefix(BOT_POLL_PREFIX).isNotBlank()) {
            "Bot poll path must start with $BOT_POLL_PREFIX and be non-empty: $path"
        }
        require(command.isNotBlank()) {
            "Bot poll command must not be blank: $path"
        }
    }
}

/** 校验投票路由表内 `(method, path)` 与 `command` 均非空且唯一。 */
internal fun validateBotPollSpecs(specs: List<BotPollSpec>) {
    val seenMethodPaths = mutableSetOf<Pair<HttpMethod, String>>()
    val seenCommands = mutableSetOf<String>()
    specs.forEach { spec ->
        require(seenMethodPaths.add(spec.method to spec.path)) {
            "Duplicate Bot poll route: ${spec.method.value} ${spec.path}"
        }
        require(seenCommands.add(spec.command)) {
            "Duplicate Bot poll command: ${spec.command}"
        }
    }
}

/**
 * 共享前缀的 Bot 投票操作/查询路由总表（Batch 38，2 条）：
 * `POST /api/bot/votePoll`、`GET /api/bot/getPoll`。
 *
 * 差异摘要（必须逐字保留）：
 * - `POST /api/bot/votePoll`：
 *   - 有路由层 `BotRepository.isBotDeliverable(bot.id)` 预检（否 → `respondBotUnavailable()`）；
 *   - `receiveBoundedTextOrEmpty()` → `requireJsonObjectOr400(body)` → `parseBotVotePollFields(obj)`：
 *     `InvalidOptionIndexes` → 400 `"invalid optionIndexes"`，`Required` → 400 `"pollId/optionIndexes required"`；
 *   - `PollRepository.vote(pollId, userId = bot.id, optionIndexes, requireBotDeliverable = true)`，
 *     返回 `null` → 400 `"vote failed"`；
 *   - 无路由层 `conversationParticipantRepo.isParticipant` 检查；
 *   - `BotRepository.logCommand(bot.id, poll.chatId, pollId, "votePoll")`；
 *   - 响应键序：`ok`, `poll`（仍使用 `putJsonElement`，走默认 `Json` 而非注入的 `json`）。
 * - `GET /api/bot/getPoll`：
 *   - 无 `isBotDeliverable` 预检，且 `getPoll` 不传 `requireBotDeliverable`；
 *   - `parseNonBlankOrNull(call.parameters, "pollId")`（缺省/全空白 → 400 `"pollId required"`，无 trim）；
 *   - `PollRepository.getPoll(pollId, bot.id)`，返回 `null` → 404 `"poll not found"`；
 *   - `!conversationParticipantRepo.isParticipant(poll.chatId, bot.id)` → 403 `"bot not in chat"`；
 *   - `BotRepository.logCommand(bot.id, poll.chatId, pollId, "getPoll")`；
 *   - 响应键序：`ok`, `poll`（仍使用 `putJsonElement`，走默认 `Json` 而非注入的 `json`）。
 */
internal val BOT_POLL_TABLE: List<BotPollSpec> = listOf(
    // 原 BotPollVoteRoutes.kt
    BotPollSpec(
        method = HttpMethod.Post,
        path = "/api/bot/votePoll",
        command = "votePoll",
        requireDeliverableBeforeParse = true,
        parse = { raw ->
            val obj = (raw as? BotPollParseInput.Body)?.obj
                ?: return@BotPollSpec BotPollParseResult.Invalid("pollId/optionIndexes required")
            when (val parsed = parseBotVotePollFields(obj)) {
                is BotVotePollFieldsResult.Ok ->
                    BotPollParseResult.Ok(
                        BotPollInput(
                            pollId = parsed.fields.pollId,
                            optionIndexes = parsed.fields.optionIndexes,
                        ),
                    )
                BotVotePollFieldsResult.InvalidOptionIndexes ->
                    BotPollParseResult.Invalid("invalid optionIndexes")
                BotVotePollFieldsResult.Required ->
                    BotPollParseResult.Invalid("pollId/optionIndexes required")
            }
        },
        execute = { ctx ->
            val poll = PollRepository.vote(
                pollId = ctx.input.pollId,
                userId = ctx.bot.id,
                optionIndexes = ctx.input.optionIndexes,
                requireBotDeliverable = true,
            ) ?: return@BotPollSpec BotPollExecuteResult.Failed(HttpStatusCode.BadRequest, "vote failed")
            BotPollExecuteResult.Ok(poll)
        },
    ),
    // 原 BotPollVoteRoutes.kt
    BotPollSpec(
        method = HttpMethod.Get,
        path = "/api/bot/getPoll",
        command = "getPoll",
        requireDeliverableBeforeParse = false,
        parse = { raw ->
            val params = (raw as? BotPollParseInput.Query)?.params
                ?: return@BotPollSpec BotPollParseResult.Invalid("pollId required")
            val pollId = parseNonBlankOrNull(params, "pollId")
                ?: return@BotPollSpec BotPollParseResult.Invalid("pollId required")
            BotPollParseResult.Ok(BotPollInput(pollId = pollId))
        },
        execute = { ctx ->
            val participantRepo = requireNotNull(ctx.conversationParticipantRepo) {
                "conversationParticipantRepo required for getPoll"
            }
            val poll = PollRepository.getPoll(ctx.input.pollId, ctx.bot.id)
                ?: return@BotPollSpec BotPollExecuteResult.Failed(HttpStatusCode.NotFound, "poll not found")
            if (!participantRepo.isParticipant(poll.chatId, ctx.bot.id)) {
                return@BotPollSpec BotPollExecuteResult.Failed(HttpStatusCode.Forbidden, "bot not in chat")
            }
            BotPollExecuteResult.Ok(poll)
        },
    ),
).also(::validateBotPollSpecs)

/**
 * 统一注册 [specs] 声明的 Bot 投票 POST/GET 路由（共享前缀逐字保留原行为）。
 *
 * 注：`json` 参数按装配签名保留传入；但两条原实现均通过 `putJsonElement`（默认 `Json`）序列化 `poll`，
 * 为避免改变序列化行为，响应体仍沿用 `putJsonElement`。
 */
internal fun Route.configureBotPollTableRoutes(
    specs: List<BotPollSpec>,
    botSendRateLimiter: BoundedRateLimiter,
    conversationParticipantRepo: ConversationParticipantRepository? = null,
    json: Json? = null,
) {
    validateBotPollSpecs(specs)
    specs.forEach { spec ->
        if (spec.command == "getPoll") {
            requireNotNull(conversationParticipantRepo) {
                "conversationParticipantRepo required for ${spec.path}"
            }
        }
        when (spec.method) {
            HttpMethod.Post -> post(spec.path) {
                val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
                if (spec.requireDeliverableBeforeParse && !BotRepository.isBotDeliverable(bot.id)) {
                    return@post call.respondBotUnavailable()
                }
                val body = call.receiveBoundedTextOrEmpty()
                val obj = call.requireJsonObjectOr400(body) ?: return@post
                val input = when (val parsed = spec.parse(BotPollParseInput.Body(obj))) {
                    is BotPollParseResult.Ok -> parsed.input
                    is BotPollParseResult.Invalid ->
                        return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
                }
                val ctx = BotPollContext(
                    call = call,
                    bot = bot,
                    input = input,
                    conversationParticipantRepo = conversationParticipantRepo,
                    json = json,
                )
                val poll = when (val outcome = spec.execute(ctx)) {
                    is BotPollExecuteResult.Ok -> outcome.poll
                    is BotPollExecuteResult.Failed ->
                        return@post call.respond(outcome.status, ErrorResponse(outcome.error))
                }
                BotRepository.logCommand(bot.id, poll.chatId, input.pollId, spec.command)
                spec.respond(ctx, poll)
            }
            HttpMethod.Get -> get(spec.path) {
                val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@get
                if (spec.requireDeliverableBeforeParse && !BotRepository.isBotDeliverable(bot.id)) {
                    return@get call.respondBotUnavailable()
                }
                val input = when (val parsed = spec.parse(BotPollParseInput.Query(call.parameters))) {
                    is BotPollParseResult.Ok -> parsed.input
                    is BotPollParseResult.Invalid ->
                        return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
                }
                val ctx = BotPollContext(
                    call = call,
                    bot = bot,
                    input = input,
                    conversationParticipantRepo = conversationParticipantRepo,
                    json = json,
                )
                val poll = when (val outcome = spec.execute(ctx)) {
                    is BotPollExecuteResult.Ok -> outcome.poll
                    is BotPollExecuteResult.Failed ->
                        return@get call.respond(outcome.status, ErrorResponse(outcome.error))
                }
                BotRepository.logCommand(bot.id, poll.chatId, input.pollId, spec.command)
                spec.respond(ctx, poll)
            }
            else -> error("Unsupported method for bot poll route: ${spec.method} ${spec.path}")
        }
    }
}
