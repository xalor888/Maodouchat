package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotExportChatInviteLinkFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotRevokeChatInviteLinkFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotExportChatInviteLinkFields
import com.maodouchat.server.plugins.bot.parse.parseBotGetInviteLinkChatId
import com.maodouchat.server.plugins.bot.parse.parseBotRevokeChatInviteLinkFields

import com.maodouchat.server.model.ChatType
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.GroupMemberMutationResult
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.getGroupInviteTokenState
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.GroupInvitationService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isGroupInvitesEnabled
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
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

private const val BOT_INVITE_LINK_PREFIX = "/api/bot/"

/** 单次 Bot 群邀请链接请求的执行上下文（共享前缀校验完成后传给 spec 的 execute）。 */
internal class BotInviteLinkContext(
    val call: ApplicationCall,
    val bot: BotDto,
    val chatId: String,
    val body: JsonObject? = null,
    val groupInvitationService: GroupInvitationService? = null,
    val conversationParticipantRepo: ConversationParticipantRepository,
    val conversationQueryRepo: ConversationQueryRepository? = null,
    val json: Json? = null,
)

/** 共享前缀的 Bot 群邀请链接（GET / POST）路由声明式规格。 */
internal data class BotInviteLinkSpec(
    val method: HttpMethod,
    val path: String,
    val command: String,
    val missingChatIdError: String,
    val execute: suspend (BotInviteLinkContext) -> Unit,
) {
    init {
        require(method == HttpMethod.Get || method == HttpMethod.Post) {
            "Bot invite link method must be GET or POST: $method $path"
        }
        require(path.startsWith(BOT_INVITE_LINK_PREFIX)) {
            "Bot invite link path must start with $BOT_INVITE_LINK_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot invite link command must not be blank: $path"
        }
        require(missingChatIdError.isNotBlank()) {
            "Bot invite link missingChatIdError must not be blank: $path"
        }
    }
}

private suspend fun executeGetInviteLink(
    ctx: BotInviteLinkContext,
    command: String,
) {
    val queryRepo = requireNotNull(ctx.conversationQueryRepo) {
        "conversationQueryRepo required for $command"
    }
    // 邀请 token 是管理者级信息（持 token 可拉人入群），与 pin/unpin 的
    // isOwnerOrAdmin 口径对齐（当前 bot 入群即 ADMIN，防御未来成员角色变化）
    if (!ctx.conversationParticipantRepo.isOwnerOrAdmin(ctx.chatId, ctx.bot.id)) {
        ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot is not a manager of this chat"))
        return
    }
    // Read-only invite snapshot; rotation uses exportChatInviteLink
    val chat = queryRepo.getById(ctx.chatId)
    if (chat == null) {
        ctx.call.respond(HttpStatusCode.NotFound, ErrorResponse("chat not found"))
        return
    }
    val tokenState = queryRepo.getGroupInviteTokenState(ctx.chatId)
    val invite = tokenState?.token.orEmpty()
    val expiresAt = tokenState?.expiresAt ?: 0L
    val maxUses = tokenState?.maxUses ?: 0
    val used = tokenState?.usedCount ?: 0
    BotRepository.logCommand(ctx.bot.id, ctx.chatId, null, command)
    ctx.call.respond(
        buildJsonObject {
            put("chatId", ctx.chatId)
            put("title", (chat.groupName ?: ""))
            put("inviteToken", invite)
            put("inviteLink", if (invite.isNotBlank()) "maodouchat:chat-invite:v1:$invite" else "")
            put("expiresAt", expiresAt)
            put("maxUses", maxUses)
            put("usedCount", used)
            put("hasInvite", invite.isNotBlank())
        },
    )
}

/**
 * 共享前缀的 Bot 群邀请链接路由总表（Batch 37，4 条）：
 * `exportChatInviteLink`（POST）、`revokeChatInviteLink`（POST）、
 * `getInviteLink`（GET）、`getChatInviteLink`（GET）。
 *
 * 共享前缀（逐字保留原行为）：
 * `requireRateLimitedBot(botSendRateLimiter)` →
 * `RuntimeConfigService.isGroupInvitesEnabled()`（否 → 403 `"group_invites_disabled"`）→
 * 取 `chatId`（POST 经 `receiveBoundedTextOrEmpty()` → `requireJsonObjectOr400(body)` →
 * `parseBotRevokeChatInviteLinkFields(obj)`；GET 经 `parseBotGetInviteLinkChatId(call.request.queryParameters)`；
 * 缺失 → 400 `spec.missingChatIdError`）→
 * `isParticipant(chatId, bot.id)`（否 → 403 `"bot not in chat"`）→
 * `spec.execute(ctx)`。
 *
 * 差异摘要（必须逐字保留）：
 * - `exportChatInviteLink`（POST）：无 `isOwnerOrAdmin` 路由层预检；拦截 `ChatType.CHANNEL`
 *   （403 `"频道不支持邀请加入"`）；`configureToken(..., requireBotDeliverable = true)`；
 *   先 `logCommand(bot.id, chatId, null, "exportChatInviteLink")` 再判结果；
 *   非 `UPDATED` → 403 `"invite failed: ${mutation.result}"`；`invite == null` → 400 `"invite missing"`；
 *   无 `notifyGroupRevisionChanged`；响应键序 `ok`, `chatId`, `inviteLink`, `token`, `expiresAt`, `maxUses`, `usedCount`。
 *   注：原实现在 `chatId.isBlank()` 与 `isParticipant` 之前解析 `rotate`/`expiresInSeconds`/`maxUses`；
 *   本表在共享前缀先校验 `chatId` 与 `isParticipant`，再在 `execute` 调 `parseBotExportChatInviteLinkFields(obj)`，
 *   仅当 `rotate`/`expiresInSeconds`/`maxUses` 为非法非原始 JSON 类型（如数组/对象）且同时缺 `chatId` 或不在群内时错误顺序不同。
 * - `revokeChatInviteLink`（POST）：无 `isOwnerOrAdmin` 与 `CHANNEL` 路由层预检；
 *   `revokeToken(..., requireBotDeliverable = true)`；先 `logCommand(bot.id, chatId, null, "revokeChatInviteLink")` 再判结果；
 *   非 `UPDATED` → 403 `"revoke failed: $mutation"`；成功通知 `"INVITE_REVOKED"`；
 *   响应键序 `ok`, `chatId`, `revoked`。
 * - `getInviteLink`（GET）：`isOwnerOrAdmin` 403 `"bot is not a manager of this chat"`；
 *   `getById` 404 `"chat not found"`；`getGroupInviteTokenState`；成功后 `logCommand(bot.id, chatId, null, "getInviteLink")`；
 *   响应键序 `chatId`, `title`, `inviteToken`, `inviteLink`, `expiresAt`, `maxUses`, `usedCount`, `hasInvite`。
 * - `getChatInviteLink`（GET）：与 `getInviteLink` 同构（仅 `command` 不同；原实现用 `call.requireNonBlankParamOr400("chatId", "chatId required")`
 *   读 `call.parameters`，在无路径参数的静态路由上与 `call.request.queryParameters` 等价）。
 */
internal val BOT_INVITE_LINK_TABLE: List<BotInviteLinkSpec> = listOf(
    // 原 BotChatInviteLinkExportRoutes.kt
    BotInviteLinkSpec(
        method = HttpMethod.Post,
        path = "/api/bot/exportChatInviteLink",
        command = "exportChatInviteLink",
        missingChatIdError = "chatId required",
        execute = { ctx ->
            val groupInvitationService = requireNotNull(ctx.groupInvitationService) {
                "groupInvitationService required for exportChatInviteLink"
            }
            val obj = requireNotNull(ctx.body) {
                "JSON object body required for exportChatInviteLink"
            }
            val fields = when (val parsed = parseBotExportChatInviteLinkFields(obj)) {
                is BotExportChatInviteLinkFieldsResult.Ok -> parsed.fields
                BotExportChatInviteLinkFieldsResult.MissingRequired -> {
                    ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("chatId required"))
                    return@BotInviteLinkSpec
                }
            }
            // 广播频道不开放邀请加入，与 App 侧 invite-token 路由一致拦截（此前 Bot 可给频道生成邀请）
            if (ctx.conversationParticipantRepo.chatType(ctx.chatId) == ChatType.CHANNEL) {
                ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("频道不支持邀请加入"))
                return@BotInviteLinkSpec
            }
            val expiresAt = System.currentTimeMillis() + fields.expiresInSeconds * 1000L
            val mutation = groupInvitationService.configureToken(
                chatId = ctx.chatId,
                actorId = ctx.bot.id,
                rotate = fields.rotate,
                expiresAt = expiresAt,
                maxUses = fields.maxUses,
                requireBotDeliverable = true,
            )
            BotRepository.logCommand(ctx.bot.id, ctx.chatId, null, "exportChatInviteLink")
            if (mutation.result != GroupMemberMutationResult.UPDATED) {
                ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("invite failed: ${mutation.result}"))
                return@BotInviteLinkSpec
            }
            val inv = mutation.invite
            if (inv == null) {
                ctx.call.respond(HttpStatusCode.BadRequest, ErrorResponse("invite missing"))
                return@BotInviteLinkSpec
            }
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("chatId", ctx.chatId)
                    put("inviteLink", "maodouchat:chat-invite:v1:${inv.token}")
                    put("token", inv.token)
                    put("expiresAt", inv.expiresAt)
                    put("maxUses", inv.maxUses)
                    put("usedCount", inv.usedCount)
                },
            )
        },
    ),
    // 原 BotChatInviteLinkRevokeRoutes.kt
    BotInviteLinkSpec(
        method = HttpMethod.Post,
        path = "/api/bot/revokeChatInviteLink",
        command = "revokeChatInviteLink",
        missingChatIdError = "chatId required",
        execute = { ctx ->
            val groupInvitationService = requireNotNull(ctx.groupInvitationService) {
                "groupInvitationService required for revokeChatInviteLink"
            }
            val queryRepo = requireNotNull(ctx.conversationQueryRepo) {
                "conversationQueryRepo required for revokeChatInviteLink"
            }
            val json = requireNotNull(ctx.json) {
                "json required for revokeChatInviteLink"
            }
            val mutation = groupInvitationService.revokeToken(
                chatId = ctx.chatId,
                actorId = ctx.bot.id,
                requireBotDeliverable = true,
            )
            BotRepository.logCommand(ctx.bot.id, ctx.chatId, null, "revokeChatInviteLink")
            if (mutation != GroupMemberMutationResult.UPDATED) {
                ctx.call.respond(HttpStatusCode.Forbidden, ErrorResponse("revoke failed: $mutation"))
                return@BotInviteLinkSpec
            }
            notifyGroupRevisionChanged(
                queryRepo,
                ctx.conversationParticipantRepo,
                json,
                ctx.chatId,
                "INVITE_REVOKED",
                ctx.bot.id,
            )
            ctx.call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("chatId", ctx.chatId)
                    put("revoked", true)
                },
            )
        },
    ),
    // 原 BotMediaGroupInviteRoutes.kt
    BotInviteLinkSpec(
        method = HttpMethod.Get,
        path = "/api/bot/getInviteLink",
        command = "getInviteLink",
        missingChatIdError = "chatId required",
        execute = { ctx -> executeGetInviteLink(ctx, "getInviteLink") },
    ),
    // 原 BotMessagingMemberRoutes.kt
    BotInviteLinkSpec(
        method = HttpMethod.Get,
        path = "/api/bot/getChatInviteLink",
        command = "getChatInviteLink",
        missingChatIdError = "chatId required",
        execute = { ctx -> executeGetInviteLink(ctx, "getChatInviteLink") },
    ),
)

/** 统一注册 [specs] 声明的 Bot 群邀请链接 GET/POST 路由（共享前缀逐字保留原行为）。 */
internal fun Route.configureBotInviteLinkTableRoutes(
    specs: List<BotInviteLinkSpec>,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    groupInvitationService: GroupInvitationService? = null,
    conversationQueryRepo: ConversationQueryRepository? = null,
    json: Json? = null,
) {
    specs.forEach { spec ->
        when (spec.command) {
            "exportChatInviteLink" -> {
                requireNotNull(groupInvitationService) { "groupInvitationService required for ${spec.path}" }
            }
            "revokeChatInviteLink" -> {
                requireNotNull(groupInvitationService) { "groupInvitationService required for ${spec.path}" }
                requireNotNull(conversationQueryRepo) { "conversationQueryRepo required for ${spec.path}" }
                requireNotNull(json) { "json required for ${spec.path}" }
            }
            "getInviteLink", "getChatInviteLink" -> {
                requireNotNull(conversationQueryRepo) { "conversationQueryRepo required for ${spec.path}" }
            }
        }
        when (spec.method) {
            HttpMethod.Get -> get(spec.path) {
                val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@get
                if (!RuntimeConfigService.isGroupInvitesEnabled()) {
                    return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("group_invites_disabled"))
                }
                val chatId = parseBotGetInviteLinkChatId(call.request.queryParameters)
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingChatIdError))
                if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                    return@get call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
                }
                spec.execute(
                    BotInviteLinkContext(
                        call = call,
                        bot = bot,
                        chatId = chatId,
                        groupInvitationService = groupInvitationService,
                        conversationParticipantRepo = conversationParticipantRepo,
                        conversationQueryRepo = conversationQueryRepo,
                        json = json,
                    ),
                )
            }
            HttpMethod.Post -> post(spec.path) {
                val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
                if (!RuntimeConfigService.isGroupInvitesEnabled()) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("group_invites_disabled"))
                }
                val body = call.receiveBoundedTextOrEmpty()
                val obj = call.requireJsonObjectOr400(body) ?: return@post
                val chatId = when (val parsed = parseBotRevokeChatInviteLinkFields(obj)) {
                    is BotRevokeChatInviteLinkFieldsResult.Ok -> parsed.fields.chatId
                    BotRevokeChatInviteLinkFieldsResult.MissingRequired ->
                        return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingChatIdError))
                }
                if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
                }
                spec.execute(
                    BotInviteLinkContext(
                        call = call,
                        bot = bot,
                        chatId = chatId,
                        body = obj,
                        groupInvitationService = groupInvitationService,
                        conversationParticipantRepo = conversationParticipantRepo,
                        conversationQueryRepo = conversationQueryRepo,
                        json = json,
                    ),
                )
            }
            else -> error("Unsupported method for bot invite link route: ${spec.method} ${spec.path}")
        }
    }
}
