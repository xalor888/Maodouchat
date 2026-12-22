package com.maodouchat.server.plugins

import com.maodouchat.server.repository.BotCommandDef
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.countPendingUpdates
import com.maodouchat.server.repository.getMyCommands
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isBlockReportEnabled
import com.maodouchat.server.service.isCallsEnabled
import com.maodouchat.server.service.isChatExportEnabled
import com.maodouchat.server.service.isChatFoldersEnabled
import com.maodouchat.server.service.isFriendRequestsEnabled
import com.maodouchat.server.service.isGlobalSearchEnabled
import com.maodouchat.server.service.isGroupPlayEnabled
import com.maodouchat.server.service.isLiveLocationEnabled
import com.maodouchat.server.service.isMarkdownEnabled
import com.maodouchat.server.service.isMediaUploadEnabled
import com.maodouchat.server.service.isMessageForwardingEnabled
import com.maodouchat.server.service.isMessageStarringEnabled
import com.maodouchat.server.service.isPostsEnabled
import com.maodouchat.server.service.isPresenceEnabled
import com.maodouchat.server.service.isReactionsEnabled
import com.maodouchat.server.service.isReadReceiptsEnabled
import com.maodouchat.server.service.isScheduledMessagesEnabled
import com.maodouchat.server.service.isSilentSendEnabled
import com.maodouchat.server.service.isStickersEnabled
import com.maodouchat.server.service.isTypingIndicatorsEnabled
import com.maodouchat.server.service.isViewOnceEnabled
import com.maodouchat.server.service.isVoiceMessagesEnabled
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer

private const val BOT_SELF_INFO_PREFIX = "/api/bot/"

/** Bot 自述信息单次请求的求值上下文。 */
internal data class BotSelfInfoContext(
    val bot: BotDto,
    val serverTime: Long = System.currentTimeMillis(),
    val commands: List<BotCommandDef> = emptyList(),
    val pendingUpdateCount: Long = 0L,
)

/** 单条自述信息响应字段：[name] 为 JSON 键名，[value] 依当前上下文动态求值。 */
internal data class BotSelfInfoField(
    val name: String,
    val value: (ctx: BotSelfInfoContext) -> Any?,
)

/**
 * 同构 Bot 自述信息 GET 路由的声明式规格，逐字保留响应键名、顺序、异步预取及命令日志行为。
 *
 * [command] 为 `null` 时不调用 `BotRepository.logCommand`（对应原 `/api/bot/me` 行为）。
 */
internal data class BotSelfInfoSpec(
    val path: String,
    val command: String?,
    val needsCommands: Boolean = false,
    val needsPendingUpdates: Boolean = false,
    val fields: List<BotSelfInfoField>,
) {
    init {
        require(path.startsWith(BOT_SELF_INFO_PREFIX)) {
            "Bot self info path must start with $BOT_SELF_INFO_PREFIX: $path"
        }
        require(command == null || command.isNotBlank()) {
            "Bot self info command must be null or non-blank: $path"
        }
        require(fields.isNotEmpty()) {
            "Bot self info fields must not be empty: $path"
        }
    }
}

private fun selfFlagField(name: String, read: () -> Boolean) =
    BotSelfInfoField(name) { read() }

private fun coreFlagField(name: String) =
    BotSelfInfoField(name) { readBotRuntimeFlag(name) }

private fun profileIdentityFields(): List<BotSelfInfoField> = listOf(
    BotSelfInfoField("id") { it.bot.id },
    BotSelfInfoField("name") { it.bot.name },
    BotSelfInfoField("username") { it.bot.username },
    BotSelfInfoField("description") { it.bot.description ?: "" },
    BotSelfInfoField("enabled") { it.bot.enabled },
    BotSelfInfoField("webhookUrl") { it.bot.webhookUrl ?: "" },
)

/**
 * Bot 自述信息 GET 路由总表（3 条：`/api/bot/me`、`/api/bot/getMe`、`/api/bot/health`）。
 *
 * 迁移来源（Batch 34 已删除）：
 * - `GET /api/bot/me`：原 `BotInfoProfileRoutes.kt`（90 字段，无 `ok`，不记 `logCommand`，`commands` 逐项构造成 `JsonArray`）
 * - `GET /api/bot/getMe`：原 `BotPollEditInfoRoutes.kt`（11 字段，含 `ok=true`，记 `logCommand("getMe")`，`commands` 按原 `putJsonElement` 编码）
 * - `GET /api/bot/health`：原 `BotPollEditInfoRoutes.kt`（6 字段，含 `ok=bot.enabled`，预取 `pendingUpdateCount`，记 `logCommand("health")`）
 */
internal val BOT_SELF_INFO_TABLE: List<BotSelfInfoSpec> = listOf(
    BotSelfInfoSpec(
        path = "/api/bot/me",
        command = null,
        needsCommands = true,
        needsPendingUpdates = false,
        fields = profileIdentityFields() + listOf(
            BotSelfInfoField("commands") { ctx ->
                buildJsonArray {
                    ctx.commands.forEach { c ->
                        add(
                            buildJsonObject {
                                put("command", c.command)
                                put("description", c.description)
                            },
                        )
                    }
                }
            },
            BotSelfInfoField("canJoinGroups") { true },
            BotSelfInfoField("supportsInline") { false },
            selfFlagField("canSendDocuments") { RuntimeConfigService.isMediaUploadEnabled() },
            selfFlagField("canSendVoice") {
                RuntimeConfigService.isMediaUploadEnabled() && RuntimeConfigService.isVoiceMessagesEnabled()
            },
            BotSelfInfoField("canReadGroupHistory") { true },
            selfFlagField("mediaUploadEnabled") { RuntimeConfigService.isMediaUploadEnabled() },
            selfFlagField("groupPlayEnabled") { RuntimeConfigService.isGroupPlayEnabled() },
            selfFlagField("callsEnabled") { RuntimeConfigService.isCallsEnabled() },
            selfFlagField("scheduledMessagesEnabled") { RuntimeConfigService.isScheduledMessagesEnabled() },
            selfFlagField("viewOnceEnabled") { RuntimeConfigService.isViewOnceEnabled() },
            selfFlagField("liveLocationEnabled") { RuntimeConfigService.isLiveLocationEnabled() },
            selfFlagField("markdownEnabled") { RuntimeConfigService.isMarkdownEnabled() },
            selfFlagField("typingIndicatorsEnabled") { RuntimeConfigService.isTypingIndicatorsEnabled() },
            selfFlagField("readReceiptsEnabled") { RuntimeConfigService.isReadReceiptsEnabled() },
            selfFlagField("presenceEnabled") { RuntimeConfigService.isPresenceEnabled() },
            selfFlagField("messageStarringEnabled") { RuntimeConfigService.isMessageStarringEnabled() },
            selfFlagField("chatExportEnabled") { RuntimeConfigService.isChatExportEnabled() },
            selfFlagField("messageForwardingEnabled") { RuntimeConfigService.isMessageForwardingEnabled() },
            selfFlagField("globalSearchEnabled") { RuntimeConfigService.isGlobalSearchEnabled() },
            selfFlagField("friendRequestsEnabled") { RuntimeConfigService.isFriendRequestsEnabled() },
            selfFlagField("chatFoldersEnabled") { RuntimeConfigService.isChatFoldersEnabled() },
            selfFlagField("postsEnabled") { RuntimeConfigService.isPostsEnabled() },
            selfFlagField("blockReportEnabled") { RuntimeConfigService.isBlockReportEnabled() },
        ) + BOT_CORE_FLAGS.map(::coreFlagField) + listOf(
            selfFlagField("reactionsEnabled") { RuntimeConfigService.isReactionsEnabled() },
            selfFlagField("stickersEnabled") { RuntimeConfigService.isStickersEnabled() },
            selfFlagField("silentSendEnabled") { RuntimeConfigService.isSilentSendEnabled() },
        ),
    ),
    BotSelfInfoSpec(
        path = "/api/bot/getMe",
        command = "getMe",
        needsCommands = true,
        needsPendingUpdates = false,
        fields = listOf(
            BotSelfInfoField("ok") { true },
        ) + profileIdentityFields() + listOf(
            BotSelfInfoField("commands") { ctx ->
                Json.encodeToJsonElement(serializer<List<BotCommandDef>>(), ctx.commands)
            },
            selfFlagField("markdownEnabled") { RuntimeConfigService.isMarkdownEnabled() },
            selfFlagField("typingIndicatorsEnabled") { RuntimeConfigService.isTypingIndicatorsEnabled() },
            selfFlagField("mediaUploadEnabled") { RuntimeConfigService.isMediaUploadEnabled() },
        ),
    ),
    BotSelfInfoSpec(
        path = "/api/bot/health",
        command = "health",
        needsCommands = false,
        needsPendingUpdates = true,
        fields = listOf(
            BotSelfInfoField("ok") { it.bot.enabled },
            BotSelfInfoField("botId") { it.bot.id },
            BotSelfInfoField("enabled") { it.bot.enabled },
            BotSelfInfoField("pendingUpdateCount") { it.pendingUpdateCount },
            BotSelfInfoField("webhookConfigured") { !it.bot.webhookUrl.isNullOrBlank() },
            BotSelfInfoField("serverTime") { it.serverTime },
        ),
    ),
)

internal fun buildBotSelfInfoPayload(
    spec: BotSelfInfoSpec,
    ctx: BotSelfInfoContext,
): JsonObject = buildJsonObject {
    spec.fields.forEach { field ->
        when (val v = field.value(ctx)) {
            null -> put(field.name, JsonNull)
            is Boolean -> put(field.name, v)
            is Int -> put(field.name, v)
            is Long -> put(field.name, v)
            is String -> put(field.name, v)
            is JsonElement -> put(field.name, v)
            else -> error("Unsupported BotSelfInfoField value type for ${spec.path}.${field.name}: ${v::class.qualifiedName}")
        }
    }
}

/** 统一注册 [specs] 声明的 Bot 自述信息 GET 路由，限流桶复用原文件归属的 `botSendRateLimiter`。 */
internal fun Route.configureBotSelfInfoTableRoutes(
    specs: List<BotSelfInfoSpec>,
    botSendRateLimiter: BoundedRateLimiter,
) {
    specs.forEach { spec ->
        get(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@get
            val commands = if (spec.needsCommands) {
                BotRepository.getMyCommands(bot.id)
            } else {
                emptyList()
            }
            val pending = if (spec.needsPendingUpdates) {
                BotRepository.countPendingUpdates(bot.id)
            } else {
                0L
            }
            if (spec.command != null) {
                BotRepository.logCommand(bot.id, null, null, spec.command)
            }
            call.respond(
                buildBotSelfInfoPayload(
                    spec = spec,
                    ctx = BotSelfInfoContext(
                        bot = bot,
                        serverTime = System.currentTimeMillis(),
                        commands = commands,
                        pendingUpdateCount = pending,
                    ),
                ),
            )
        }
    }
}
