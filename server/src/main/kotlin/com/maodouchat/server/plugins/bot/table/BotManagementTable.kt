package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.plugins.bot.parse.parseBotCreateFields
import com.maodouchat.server.plugins.bot.parse.parseManagementBotEnabled
import com.maodouchat.server.plugins.bot.parse.parseManagementWebhookUrl
import com.maodouchat.server.repository.BotCreateResult
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.InvalidInput
import com.maodouchat.server.repository.MaxBotsReached
import com.maodouchat.server.repository.OwnerInvalid
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.UsernameTaken
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.delete as deleteBot
import com.maodouchat.server.repository.groupChatIdsFor
import com.maodouchat.server.repository.isAllowedWebAppUrl
import com.maodouchat.server.repository.isAllowedWebhookUrl
import com.maodouchat.server.repository.listByOwner
import com.maodouchat.server.repository.parseWebAppUrlBody
import com.maodouchat.server.repository.regenerateToken
import com.maodouchat.server.repository.setEnabled
import com.maodouchat.server.repository.setWebAppUrl
import com.maodouchat.server.repository.setWebhook
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isBotsAllowed
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_MANAGEMENT_ROOT_PATH = "/api/bots"
private const val BOT_MANAGEMENT_PREFIX = "/api/bots/"

internal enum class BotManagementLimiterKind {
    CREATE,
    TOKEN,
}

internal data class BotManagementRateLimitSpec(
    val limiterKind: BotManagementLimiterKind,
    val maxPerMinute: Int,
    val error: String,
) {
    init {
        require(maxPerMinute > 0) {
            "Bot management rate limit maxPerMinute must be positive"
        }
        require(error.isNotBlank()) {
            "Bot management rate limit error must not be blank"
        }
    }
}

internal class BotManagementContext(
    val call: ApplicationCall,
    val userId: String,
    val botId: String? = null,
    val conversationParticipantRepo: ConversationParticipantRepository? = null,
    val json: Json? = null,
)

internal data class BotManagementSpec(
    val method: HttpMethod,
    val path: String,
    val command: String,
    val checkMaintenance: Boolean = true,
    val checkBotsAllowedBeforeAuth: Boolean = false,
    val checkSuspended: Boolean = true,
    val rateLimit: BotManagementRateLimitSpec? = null,
    val missingBotIdError: String? = null,
    val requiresLifecycleDeps: Boolean = false,
    val execute: suspend (BotManagementContext) -> Unit,
) {
    init {
        require(
            path == BOT_MANAGEMENT_ROOT_PATH ||
                (path.startsWith(BOT_MANAGEMENT_PREFIX) && path.removePrefix(BOT_MANAGEMENT_PREFIX).isNotBlank()),
        ) {
            "Bot management path must be $BOT_MANAGEMENT_ROOT_PATH or start with $BOT_MANAGEMENT_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot management command must not be blank: $path"
        }
        require(missingBotIdError == null || missingBotIdError.isNotBlank()) {
            "Bot management missingBotIdError must be null or non-blank: $path"
        }
    }
}

internal fun validateBotManagementSpecs(specs: List<BotManagementSpec>) {
    val endpoints = specs.map { it.method to it.path }
    require(endpoints.size == endpoints.toSet().size) {
        "Duplicate endpoints in BotManagementSpec table: $endpoints"
    }
    val commands = specs.map(BotManagementSpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotManagementSpec table: $commands"
    }
}

internal val BOT_MANAGEMENT_TABLE: List<BotManagementSpec> = listOf(
    BotManagementSpec(
        method = HttpMethod.Get,
        path = "/api/bots",
        command = "listBots",
        checkMaintenance = false,
        checkSuspended = false,
        execute = { ctx ->
            ctx.call.respond(BotRepository.listByOwner(ctx.userId))
        },
    ),
    BotManagementSpec(
        method = HttpMethod.Post,
        path = "/api/bots",
        command = "createBot",
        checkBotsAllowedBeforeAuth = true,
        rateLimit = BotManagementRateLimitSpec(
            limiterKind = BotManagementLimiterKind.CREATE,
            maxPerMinute = 5,
            error = "创建机器人太频繁，请稍后再试",
        ),
        execute = { ctx ->
            val body = ctx.call.receiveBoundedTextOrEmpty()
            val obj = ctx.call.requireJsonObjectOr400(body) ?: return@BotManagementSpec
            val fields = parseBotCreateFields(obj)
            when (val result = BotRepository.create(ctx.userId, fields.name, fields.username, fields.description)) {
                is BotCreateResult.Success ->
                    ctx.call.respond(result.bot)
                UsernameTaken ->
                    ctx.call.respond(HttpStatusCode.Conflict, ErrorResponse("机器人用户名已被占用"))
                MaxBotsReached ->
                    ctx.call.respond(HttpStatusCode.Conflict, ErrorResponse("机器人数量已达上限"))
                InvalidInput ->
                    ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("创建机器人失败（用户名非法）"))
                OwnerInvalid ->
                    ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("账号状态不可用"))
            }
        },
    ),
    BotManagementSpec(
        method = HttpMethod.Delete,
        path = "/api/bots/{botId}",
        command = "deleteBot",
        missingBotIdError = "missing botId",
        requiresLifecycleDeps = true,
        execute = { ctx ->
            val botId = requireNotNull(ctx.botId) { "deleteBot requires botId" }
            val participantRepo = requireNotNull(ctx.conversationParticipantRepo) {
                "conversationParticipantRepo required for deleteBot"
            }
            val json = requireNotNull(ctx.json) {
                "json required for deleteBot"
            }
            val affectedGroupIds = BotRepository.groupChatIdsFor(botId)
            val ok = BotRepository.deleteBot(botId, ctx.userId)
            if (!ok) {
                return@BotManagementSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权操作"))
            }
            val groupSnapshots = participantRepo.groupRevisionAndParticipantIds(affectedGroupIds)
            groupSnapshots.forEach { (chatId, snapshot) ->
                notifyGroupRevisionChangedWithData(
                    json = json,
                    chatId = chatId,
                    reason = "BOT_REMOVED",
                    actorId = ctx.userId,
                    targetUserId = botId,
                    memberRevision = snapshot.first,
                    recipientIds = snapshot.second,
                )
            }
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                },
            )
        },
    ),
    BotManagementSpec(
        method = HttpMethod.Post,
        path = "/api/bots/{botId}/token",
        command = "regenerateToken",
        rateLimit = BotManagementRateLimitSpec(
            limiterKind = BotManagementLimiterKind.TOKEN,
            maxPerMinute = 10,
            error = "操作太频繁，请稍后再试",
        ),
        missingBotIdError = "missing botId",
        execute = { ctx ->
            val botId = requireNotNull(ctx.botId) { "regenerateToken requires botId" }
            val bot = BotRepository.regenerateToken(botId, ctx.userId)
                ?: return@BotManagementSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权操作"))
            ctx.call.respond(bot)
        },
    ),
    BotManagementSpec(
        method = HttpMethod.Put,
        path = "/api/bots/{botId}/webhook",
        command = "setWebhook",
        missingBotIdError = "missing botId",
        execute = { ctx ->
            val botId = requireNotNull(ctx.botId) { "setWebhook requires botId" }
            val body = ctx.call.receiveBoundedTextOrEmpty()
            val url = parseManagementWebhookUrl(body)
            if (!url.isNullOrBlank() && !BotRepository.isAllowedWebhookUrl(url)) {
                return@BotManagementSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("webhook 无效"))
            }
            val bot = BotRepository.setWebhook(botId, ctx.userId, url)
                ?: return@BotManagementSpec ctx.call.respondBotUnavailable()
            ctx.call.respond(bot)
        },
    ),
    BotManagementSpec(
        method = HttpMethod.Put,
        path = "/api/bots/{botId}/webapp-url",
        command = "setWebAppUrl",
        missingBotIdError = "missing botId",
        execute = { ctx ->
            val botId = requireNotNull(ctx.botId) { "setWebAppUrl requires botId" }
            val body = ctx.call.receiveBoundedTextOrEmpty()
            val url = parseWebAppUrlBody(body)
            if (url != null && url.isNotBlank() && !BotRepository.isAllowedWebAppUrl(url)) {
                return@BotManagementSpec ctx.call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("webapp url 无效（需 https 绝对地址）"),
                )
            }
            val bot = BotRepository.setWebAppUrl(botId, ctx.userId, url)
                ?: return@BotManagementSpec ctx.call.respondBotUnavailable()
            ctx.call.respond(bot)
        },
    ),
    BotManagementSpec(
        method = HttpMethod.Put,
        path = "/api/bots/{botId}/enabled",
        command = "setEnabled",
        missingBotIdError = "missing botId",
        execute = { ctx ->
            val botId = requireNotNull(ctx.botId) { "setEnabled requires botId" }
            val body = ctx.call.receiveBoundedTextOrEmpty()
            val enabled = parseManagementBotEnabled(body)
                ?: return@BotManagementSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("enabled required"))
            val bot = BotRepository.setEnabled(botId, ctx.userId, enabled)
                ?: return@BotManagementSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权操作"))
            ctx.call.respond(bot)
        },
    ),
).also(::validateBotManagementSpecs)

private suspend fun ApplicationCall.handleBotManagementRequest(
    spec: BotManagementSpec,
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository?,
    botCreateRateLimiter: BoundedRateLimiter?,
    botTokenRateLimiter: BoundedRateLimiter?,
    json: Json?,
) {
    if (spec.checkMaintenance && rejectIfMaintenance()) return
    if (spec.checkBotsAllowedBeforeAuth && !RuntimeConfigService.isBotsAllowed()) {
        respond(HttpStatusCode.Forbidden, ErrorResponse("bot platform disabled"))
        return
    }
    val userId = requireUserId()
    if (spec.checkSuspended && rejectIfSuspended(userRepo, userId)) return
    spec.rateLimit?.let { rateLimit ->
        val limiter = when (rateLimit.limiterKind) {
            BotManagementLimiterKind.CREATE -> requireNotNull(botCreateRateLimiter) {
                "botCreateRateLimiter required for ${spec.path}"
            }
            BotManagementLimiterKind.TOKEN -> requireNotNull(botTokenRateLimiter) {
                "botTokenRateLimiter required for ${spec.path}"
            }
        }
        if (!limiter.acquire(userId, maxPerMinute = rateLimit.maxPerMinute)) {
            respond(HttpStatusCode.TooManyRequests, ErrorResponse(rateLimit.error))
            return
        }
    }
    val botId = spec.missingBotIdError?.let { errorMessage ->
        requirePathParamOr400("botId", errorMessage) ?: return
    }
    spec.execute(
        BotManagementContext(
            call = this,
            userId = userId,
            botId = botId,
            conversationParticipantRepo = conversationParticipantRepo,
            json = json,
        ),
    )
}

internal fun Route.configureBotManagementTableRoutes(
    specs: List<BotManagementSpec>,
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository? = null,
    botCreateRateLimiter: BoundedRateLimiter? = null,
    botTokenRateLimiter: BoundedRateLimiter? = null,
    json: Json? = null,
) {
    validateBotManagementSpecs(specs)
    specs.forEach { spec ->
        if (spec.requiresLifecycleDeps) {
            requireNotNull(conversationParticipantRepo) {
                "conversationParticipantRepo required for ${spec.path}"
            }
            requireNotNull(json) {
                "json required for ${spec.path}"
            }
        }
        when (spec.rateLimit?.limiterKind) {
            BotManagementLimiterKind.CREATE -> requireNotNull(botCreateRateLimiter) {
                "botCreateRateLimiter required for ${spec.path}"
            }
            BotManagementLimiterKind.TOKEN -> requireNotNull(botTokenRateLimiter) {
                "botTokenRateLimiter required for ${spec.path}"
            }
            null -> Unit
        }
        when (spec.method) {
            HttpMethod.Get -> get(spec.path) {
                call.handleBotManagementRequest(
                    spec = spec,
                    userRepo = userRepo,
                    conversationParticipantRepo = conversationParticipantRepo,
                    botCreateRateLimiter = botCreateRateLimiter,
                    botTokenRateLimiter = botTokenRateLimiter,
                    json = json,
                )
            }
            HttpMethod.Post -> post(spec.path) {
                call.handleBotManagementRequest(
                    spec = spec,
                    userRepo = userRepo,
                    conversationParticipantRepo = conversationParticipantRepo,
                    botCreateRateLimiter = botCreateRateLimiter,
                    botTokenRateLimiter = botTokenRateLimiter,
                    json = json,
                )
            }
            HttpMethod.Put -> put(spec.path) {
                call.handleBotManagementRequest(
                    spec = spec,
                    userRepo = userRepo,
                    conversationParticipantRepo = conversationParticipantRepo,
                    botCreateRateLimiter = botCreateRateLimiter,
                    botTokenRateLimiter = botTokenRateLimiter,
                    json = json,
                )
            }
            HttpMethod.Delete -> delete(spec.path) {
                call.handleBotManagementRequest(
                    spec = spec,
                    userRepo = userRepo,
                    conversationParticipantRepo = conversationParticipantRepo,
                    botCreateRateLimiter = botCreateRateLimiter,
                    botTokenRateLimiter = botTokenRateLimiter,
                    json = json,
                )
            }
            else -> error("Unsupported method for bot management route: ${spec.method} ${spec.path}")
        }
    }
}
