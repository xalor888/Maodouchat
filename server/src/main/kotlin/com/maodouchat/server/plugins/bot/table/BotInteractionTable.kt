package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.plugins.bot.parse.parseAddBotToChatBotId
import com.maodouchat.server.repository.AddOwnedBotResult
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.get
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.isBotDeliverable
import com.maodouchat.server.repository.listCommandsForChat
import com.maodouchat.server.repository.listEnabledBotsInChat
import com.maodouchat.server.service.BotWebhookService
import com.maodouchat.server.service.ConversationCommandService
import com.maodouchat.server.service.GroupMembershipService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isBotsAllowed
import com.maodouchat.server.service.notifyChatEvent
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

private const val BOT_INTERACTION_CHAT_PREFIX = "/api/chats/{chatId}/"
private const val BOT_INTERACTION_BOT_PREFIX = "/api/bots/{botId}/"
private const val ADD_BOT_MAX_BODY_BYTES = 4_096
private const val BOT_DM_MAX_PER_MINUTE = 20

internal enum class BotInteractionGuard {
    MAINTENANCE,
    SUSPENDED,
    BOTS_ALLOWED,
}

internal data class BotInteractionPathParam(
    val name: String,
    val missingError: String,
) {
    init {
        require(name.isNotBlank()) { "Bot interaction path param name must not be blank" }
        require(missingError.isNotBlank()) { "Bot interaction path param missingError must not be blank" }
    }
}

internal class BotInteractionContext(
    val call: ApplicationCall,
    val userId: String,
    val pathParam: String,
    val conversationParticipantRepo: ConversationParticipantRepository? = null,
    val conversationQueryRepo: ConversationQueryRepository? = null,
    val commandService: ConversationCommandService? = null,
    val groupMembershipService: GroupMembershipService? = null,
    val createChatRateLimiter: BoundedRateLimiter? = null,
    val json: Json? = null,
)

internal data class BotInteractionSpec(
    val method: HttpMethod,
    val path: String,
    val command: String,
    val guardsBeforeUserId: List<BotInteractionGuard> = emptyList(),
    val guardsAfterUserId: List<BotInteractionGuard> = emptyList(),
    val pathParam: BotInteractionPathParam,
    val requiresParticipantRepo: Boolean = false,
    val requiresDmDeps: Boolean = false,
    val requiresManageDeps: Boolean = false,
    val execute: suspend (BotInteractionContext) -> Unit,
) {
    init {
        require(method == HttpMethod.Get || method == HttpMethod.Post) {
            "Unsupported method for bot interaction route: $method $path"
        }
        require(path.startsWith(BOT_INTERACTION_CHAT_PREFIX) || path.startsWith(BOT_INTERACTION_BOT_PREFIX)) {
            "Bot interaction path must start with $BOT_INTERACTION_CHAT_PREFIX or $BOT_INTERACTION_BOT_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot interaction command must not be blank: $path"
        }
        require(BotInteractionGuard.SUSPENDED !in guardsBeforeUserId) {
            "SUSPENDED guard requires userId and must be placed in guardsAfterUserId: $path"
        }
    }
}

internal fun validateBotInteractionSpecs(specs: List<BotInteractionSpec>) {
    val endpoints = specs.map { it.method to it.path }
    require(endpoints.size == endpoints.toSet().size) {
        "Duplicate endpoints in BotInteractionSpec table: $endpoints"
    }
    val commands = specs.map(BotInteractionSpec::command)
    require(commands.size == commands.toSet().size) {
        "Duplicate commands in BotInteractionSpec table: $commands"
    }
}

private suspend fun ApplicationCall.rejectIfInteractionGuardFails(
    guard: BotInteractionGuard,
    userRepo: UserRepository,
    userId: String?,
): Boolean = when (guard) {
    BotInteractionGuard.MAINTENANCE -> rejectIfMaintenance()
    BotInteractionGuard.SUSPENDED -> {
        val resolvedUserId = requireNotNull(userId) { "userId required for SUSPENDED guard" }
        rejectIfSuspended(userRepo, resolvedUserId)
    }
    BotInteractionGuard.BOTS_ALLOWED -> {
        if (!RuntimeConfigService.isBotsAllowed()) {
            respond(HttpStatusCode.Forbidden, ErrorResponse("bot platform disabled"))
            true
        } else {
            false
        }
    }
}

internal val BOT_INTERACTION_TABLE: List<BotInteractionSpec> = listOf(
    BotInteractionSpec(
        method = HttpMethod.Get,
        path = "/api/chats/{chatId}/bot-commands",
        command = "getChatBotCommands",
        pathParam = BotInteractionPathParam("chatId", "缺少聊天 ID"),
        requiresParticipantRepo = true,
        execute = { ctx ->
            val participantRepo = requireNotNull(ctx.conversationParticipantRepo) {
                "conversationParticipantRepo required for getChatBotCommands"
            }
            if (!participantRepo.isParticipant(ctx.pathParam, ctx.userId)) {
                return@BotInteractionSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该聊天"))
            }
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    putJsonArray("bots") {
                        BotRepository.listEnabledBotsInChat(ctx.pathParam).forEach { bot ->
                            add(
                                buildJsonObject {
                                    put("id", bot.id)
                                    put("username", bot.username)
                                    put("name", bot.name)
                                },
                            )
                        }
                    }
                    putJsonArray("commands") {
                        BotRepository.listCommandsForChat(ctx.pathParam).forEach { item ->
                            add(
                                buildJsonObject {
                                    put("botId", item.botId)
                                    put("username", item.username)
                                    put("name", item.name)
                                    put("command", item.command)
                                    put("description", item.description)
                                },
                            )
                        }
                    }
                },
            )
        },
    ),
    BotInteractionSpec(
        method = HttpMethod.Post,
        path = "/api/bots/{botId}/dm",
        command = "createBotDm",
        guardsBeforeUserId = listOf(BotInteractionGuard.MAINTENANCE),
        guardsAfterUserId = listOf(
            BotInteractionGuard.SUSPENDED,
            BotInteractionGuard.BOTS_ALLOWED,
        ),
        pathParam = BotInteractionPathParam("botId", "缺少机器人 ID"),
        requiresDmDeps = true,
        execute = { ctx ->
            val conversationQueryRepo = requireNotNull(ctx.conversationQueryRepo) {
                "conversationQueryRepo required for createBotDm"
            }
            val commandService = requireNotNull(ctx.commandService) {
                "commandService required for createBotDm"
            }
            val createChatRateLimiter = requireNotNull(ctx.createChatRateLimiter) {
                "createChatRateLimiter required for createBotDm"
            }
            val botId = ctx.pathParam
            val bot = BotRepository.get(botId)
            if (bot == null || !bot.enabled) {
                return@BotInteractionSpec ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("bot not found"))
            }
            if (!BotRepository.isBotDeliverable(botId)) {
                return@BotInteractionSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot unavailable"))
            }
            if (!createChatRateLimiter.acquire(ctx.userId, maxPerMinute = BOT_DM_MAX_PER_MINUTE)) {
                return@BotInteractionSpec ctx.call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("创建会话过于频繁，请稍后再试"),
                )
            }
            val created = try {
                commandService.getOrCreateDirect(ctx.userId, botId)
            } catch (_: IllegalArgumentException) {
                return@BotInteractionSpec ctx.call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("无法与该机器人创建私聊"),
                )
            }
            val chat = conversationQueryRepo.getById(created.id, ctx.userId)
                ?: return@BotInteractionSpec ctx.call.respond(
                    HttpStatusCode.InternalServerError,
                    ErrorResponse("会话创建成功但读取失败，请刷新"),
                )
            ctx.call.respond(HttpStatusCode.Created, chat)
        },
    ),
    BotInteractionSpec(
        method = HttpMethod.Post,
        path = "/api/chats/{chatId}/bots",
        command = "addBotToChat",
        guardsAfterUserId = listOf(
            BotInteractionGuard.MAINTENANCE,
            BotInteractionGuard.BOTS_ALLOWED,
            BotInteractionGuard.SUSPENDED,
        ),
        pathParam = BotInteractionPathParam("chatId", "missing chatId"),
        requiresManageDeps = true,
        execute = { ctx ->
            val participantRepo = requireNotNull(ctx.conversationParticipantRepo) {
                "conversationParticipantRepo required for addBotToChat"
            }
            val conversationQueryRepo = requireNotNull(ctx.conversationQueryRepo) {
                "conversationQueryRepo required for addBotToChat"
            }
            val groupMembershipService = requireNotNull(ctx.groupMembershipService) {
                "groupMembershipService required for addBotToChat"
            }
            val json = requireNotNull(ctx.json) {
                "json required for addBotToChat"
            }
            val chatId = ctx.pathParam
            val body = ctx.call.receiveBoundedTextOrEmpty(ADD_BOT_MAX_BODY_BYTES)
            val botId = parseAddBotToChatBotId(body)
            if (botId.isBlank() || botId.length > 80) {
                return@BotInteractionSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("botId required"))
            }
            val addCommit = groupMembershipService.addOwnedBot(chatId, ctx.userId, botId, maxGroupMembers())
            val addResult = addCommit.result
            when (addResult) {
                AddOwnedBotResult.ADDED ->
                    notifyGroupRevisionChanged(
                        conversationQueryRepo,
                        participantRepo,
                        json,
                        chatId,
                        "BOT_ADDED",
                        ctx.userId,
                        botId,
                    )
                AddOwnedBotResult.ALREADY_MEMBER -> Unit
                AddOwnedBotResult.CHAT_NOT_FOUND ->
                    return@BotInteractionSpec ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("群聊不存在"))
                AddOwnedBotResult.NOT_GROUP ->
                    return@BotInteractionSpec ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("只能向群聊邀请机器人"))
                AddOwnedBotResult.FORBIDDEN ->
                    return@BotInteractionSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("仅群主或管理员可邀请机器人"))
                AddOwnedBotResult.BOT_NOT_FOUND ->
                    return@BotInteractionSpec ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("bot not found"))
                AddOwnedBotResult.BOT_NOT_OWNED ->
                    return@BotInteractionSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("只能邀请自己的机器人"))
                AddOwnedBotResult.BOT_DISABLED ->
                    return@BotInteractionSpec ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot disabled"))
                AddOwnedBotResult.MEMBER_LIMIT_EXCEEDED ->
                    return@BotInteractionSpec ctx.call.respond(HttpStatusCode.Conflict, ErrorResponse("群成员已达上限"))
            }
            val bot = BotRepository.get(botId)
                ?: return@BotInteractionSpec ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("bot not found"))
            if (addResult == AddOwnedBotResult.ADDED) {
                BotWebhookService.notifyChatEvent(
                    chatId = chatId,
                    event = "bot_added",
                    senderId = ctx.userId,
                    type = "SYSTEM",
                    textPreview = "bot ${bot.username} added",
                )
            }
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("botId", botId)
                },
            )
        },
    ),
).also(::validateBotInteractionSpecs)

private suspend fun ApplicationCall.handleBotInteractionRequest(
    spec: BotInteractionSpec,
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository?,
    conversationQueryRepo: ConversationQueryRepository?,
    commandService: ConversationCommandService?,
    groupMembershipService: GroupMembershipService?,
    createChatRateLimiter: BoundedRateLimiter?,
    json: Json?,
) {
    for (guard in spec.guardsBeforeUserId) {
        if (rejectIfInteractionGuardFails(guard, userRepo, userId = null)) return
    }
    val userId = requireUserId()
    for (guard in spec.guardsAfterUserId) {
        if (rejectIfInteractionGuardFails(guard, userRepo, userId = userId)) return
    }
    val pathParam = requirePathParamOr400(spec.pathParam.name, spec.pathParam.missingError) ?: return
    spec.execute(
        BotInteractionContext(
            call = this,
            userId = userId,
            pathParam = pathParam,
            conversationParticipantRepo = conversationParticipantRepo,
            conversationQueryRepo = conversationQueryRepo,
            commandService = commandService,
            groupMembershipService = groupMembershipService,
            createChatRateLimiter = createChatRateLimiter,
            json = json,
        ),
    )
}

internal fun Route.configureBotInteractionTableRoutes(
    specs: List<BotInteractionSpec>,
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository? = null,
    conversationQueryRepo: ConversationQueryRepository? = null,
    commandService: ConversationCommandService? = null,
    groupMembershipService: GroupMembershipService? = null,
    createChatRateLimiter: BoundedRateLimiter? = null,
    json: Json? = null,
) {
    validateBotInteractionSpecs(specs)
    specs.forEach { spec ->
        if (spec.requiresParticipantRepo) {
            requireNotNull(conversationParticipantRepo) {
                "conversationParticipantRepo required for ${spec.path}"
            }
        }
        if (spec.requiresDmDeps) {
            requireNotNull(conversationQueryRepo) {
                "conversationQueryRepo required for ${spec.path}"
            }
            requireNotNull(commandService) {
                "commandService required for ${spec.path}"
            }
            requireNotNull(createChatRateLimiter) {
                "createChatRateLimiter required for ${spec.path}"
            }
        }
        if (spec.requiresManageDeps) {
            requireNotNull(conversationParticipantRepo) {
                "conversationParticipantRepo required for ${spec.path}"
            }
            requireNotNull(conversationQueryRepo) {
                "conversationQueryRepo required for ${spec.path}"
            }
            requireNotNull(groupMembershipService) {
                "groupMembershipService required for ${spec.path}"
            }
            requireNotNull(json) {
                "json required for ${spec.path}"
            }
        }
        when (spec.method) {
            HttpMethod.Get -> get(spec.path) {
                call.handleBotInteractionRequest(
                    spec = spec,
                    userRepo = userRepo,
                    conversationParticipantRepo = conversationParticipantRepo,
                    conversationQueryRepo = conversationQueryRepo,
                    commandService = commandService,
                    groupMembershipService = groupMembershipService,
                    createChatRateLimiter = createChatRateLimiter,
                    json = json,
                )
            }
            HttpMethod.Post -> post(spec.path) {
                call.handleBotInteractionRequest(
                    spec = spec,
                    userRepo = userRepo,
                    conversationParticipantRepo = conversationParticipantRepo,
                    conversationQueryRepo = conversationQueryRepo,
                    commandService = commandService,
                    groupMembershipService = groupMembershipService,
                    createChatRateLimiter = createChatRateLimiter,
                    json = json,
                )
            }
            else -> error("Unsupported method for bot interaction route: ${spec.method} ${spec.path}")
        }
    }
}
