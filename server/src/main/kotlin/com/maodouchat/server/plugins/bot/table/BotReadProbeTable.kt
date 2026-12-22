package com.maodouchat.server.plugins

import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.countPendingUpdates
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isAutoDownloadEnabled
import com.maodouchat.server.service.isBlindWatermarkEnabled
import com.maodouchat.server.service.isCaptureAlertEnabled
import com.maodouchat.server.service.isChatAnimationsEnabled
import com.maodouchat.server.service.isChatFontScaleEnabled
import com.maodouchat.server.service.isChatWallpaperEnabled
import com.maodouchat.server.service.isContactCardEnabled
import com.maodouchat.server.service.isDndEnabled
import com.maodouchat.server.service.isFileShareEnabled
import com.maodouchat.server.service.isGifSendEnabled
import com.maodouchat.server.service.isHapticsEnabled
import com.maodouchat.server.service.isImageSendEnabled
import com.maodouchat.server.service.isInAppSoundsEnabled
import com.maodouchat.server.service.isNavTransitionsEnabled
import com.maodouchat.server.service.isNotificationPreviewEnabled
import com.maodouchat.server.service.isNotificationSoundEnabled
import com.maodouchat.server.service.isNudgeEnabled
import com.maodouchat.server.service.isPushNotificationsEnabled
import com.maodouchat.server.service.isQrCodeEnabled
import com.maodouchat.server.service.isRecentsExclusionEnabled
import com.maodouchat.server.service.isRingtoneEnabled
import com.maodouchat.server.service.isSafetyCodeEnabled
import com.maodouchat.server.service.isScreenSecureRuntimeEnabled
import com.maodouchat.server.service.isScreenshotDetectEnabled
import com.maodouchat.server.service.isSealedSenderEnabled
import com.maodouchat.server.service.isSecretAutoDisappearEnabled
import com.maodouchat.server.service.isSecretChatEnabled
import com.maodouchat.server.service.isSecretChatExportBlockEnabled
import com.maodouchat.server.service.isSecretCopyBlockEnabled
import com.maodouchat.server.service.isSecretExternalLinkBlockEnabled
import com.maodouchat.server.service.isSecretForwardBlockEnabled
import com.maodouchat.server.service.isSecretLinkPreviewBlockEnabled
import com.maodouchat.server.service.isSecretListPreviewBlockEnabled
import com.maodouchat.server.service.isSecretMediaExportBlockEnabled
import com.maodouchat.server.service.isSecretNotifPreviewBlockEnabled
import com.maodouchat.server.service.isSecretReactionBlockEnabled
import com.maodouchat.server.service.isSecretStarBlockEnabled
import com.maodouchat.server.service.isSpoilerMediaEnabled
import com.maodouchat.server.service.isStaticLocationEnabled
import com.maodouchat.server.service.isTaskRemindersEnabled
import com.maodouchat.server.service.isUnreadPriorityEnabled
import com.maodouchat.server.service.isVideoCallEnabled
import com.maodouchat.server.service.isVideoSendEnabled
import com.maodouchat.server.service.isVoiceCallEnabled
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_READ_PROBE_PREFIX = "/api/bot/"

/** 单条只读 GET 探针响应字段：[name] 为 JSON 键名，[value] 依当前 bot 与时间戳动态求值。 */
internal data class BotReadProbeField(
    val name: String,
    val usesPendingUpdates: Boolean = false,
    val value: (bot: BotDto, serverTime: Long) -> Any?,
)

/** 同构 Bot 只读 GET 探针的声明式规格，逐字保留响应键名、顺序与命令日志名。 */
internal data class BotReadProbeSpec(
    val path: String,
    val command: String,
    val fields: List<BotReadProbeField>,
) {
    init {
        require(path.startsWith(BOT_READ_PROBE_PREFIX)) {
            "Bot read probe path must start with $BOT_READ_PROBE_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot read probe command must not be blank: $path"
        }
        require(fields.isNotEmpty()) {
            "Bot read probe fields must not be empty: $path"
        }
    }
}

private fun okField() = BotReadProbeField("ok") { _, _ -> true }
private fun botIdField() = BotReadProbeField("botId") { bot, _ -> bot.id }
private fun serverTimeField(name: String = "serverTime") = BotReadProbeField(name) { _, now -> now }
private fun constField(name: String, constant: Any) = BotReadProbeField(name) { _, _ -> constant }
private fun flagField(name: String, reader: () -> Any?) = BotReadProbeField(name) { _, _ -> reader() }
private fun pendingUpdateCountField() = BotReadProbeField("pendingUpdateCount", usesPendingUpdates = true) { _, _ -> 0L }

/** Bot 展示·健康探针（原 BotPresentationProbesHealthRoutes.kt，使用 botRateLimiter）。 */
internal val BOT_HEALTH_READ_PROBE_ROUTES: List<BotReadProbeSpec> = listOf(
    BotReadProbeSpec(
        path = "/api/bot/getVersion",
        command = "getVersion",
        fields = listOf(
            okField(),
            botIdField(),
            constField("api", "maodouchat-bot"),
            constField("surface", 34),
            serverTimeField(),
        ),
    ),
    BotReadProbeSpec(
        path = "/api/bot/healthz",
        command = "healthz",
        fields = listOf(
            okField(),
            botIdField(),
            constField("status", "up"),
            serverTimeField(),
        ),
    ),
    BotReadProbeSpec(
        path = "/api/bot/uptime",
        command = "uptime",
        fields = listOf(
            okField(),
            botIdField(),
            serverTimeField(),
            constField("surface", 39),
        ),
    ),
    BotReadProbeSpec(
        path = "/api/bot/echoTime",
        command = "echoTime",
        fields = listOf(
            okField(),
            botIdField(),
            serverTimeField(),
            constField("surface", 39),
        ),
    ),
    BotReadProbeSpec(
        path = "/api/bot/versionz",
        command = "versionz",
        fields = listOf(
            okField(),
            botIdField(),
            constField("surface", 60),
            serverTimeField(),
        ),
    ),
    BotReadProbeSpec(
        path = "/api/bot/statusz",
        command = "statusz",
        fields = listOf(
            okField(),
            constField("status", "up"),
            botIdField(),
            constField("surface", 60),
            serverTimeField(),
        ),
    ),
)

/** Bot 展示·能力开关探针（原 BotPresentationProbesFlagsRoutes.kt，使用 botRateLimiter，47 个键逐字照抄）。 */
internal val BOT_TRUST_FLAGS_READ_PROBE_ROUTES: List<BotReadProbeSpec> = listOf(
    BotReadProbeSpec(
        path = "/api/bot/getTrustFlags",
        command = "getTrustFlags",
        fields = listOf(
            okField(),
            flagField("nudgeEnabled") { RuntimeConfigService.isNudgeEnabled() },
            flagField("safetyCodeEnabled") { RuntimeConfigService.isSafetyCodeEnabled() },
            flagField("qrCodeEnabled") { RuntimeConfigService.isQrCodeEnabled() },
            flagField("contactCardEnabled") { RuntimeConfigService.isContactCardEnabled() },
            flagField("spoilerMediaEnabled") { RuntimeConfigService.isSpoilerMediaEnabled() },
            flagField("autoDownloadEnabled") { RuntimeConfigService.isAutoDownloadEnabled() },
            flagField("staticLocationEnabled") { RuntimeConfigService.isStaticLocationEnabled() },
            flagField("fileShareEnabled") { RuntimeConfigService.isFileShareEnabled() },
            flagField("secretChatEnabled") { RuntimeConfigService.isSecretChatEnabled() },
            flagField("screenSecureRuntimeEnabled") { RuntimeConfigService.isScreenSecureRuntimeEnabled() },
            flagField("imageSendEnabled") { RuntimeConfigService.isImageSendEnabled() },
            flagField("videoSendEnabled") { RuntimeConfigService.isVideoSendEnabled() },
            flagField("gifSendEnabled") { RuntimeConfigService.isGifSendEnabled() },
            flagField("blindWatermarkEnabled") { RuntimeConfigService.isBlindWatermarkEnabled() },
            flagField("voiceCallEnabled") { RuntimeConfigService.isVoiceCallEnabled() },
            flagField("videoCallEnabled") { RuntimeConfigService.isVideoCallEnabled() },
            flagField("chatWallpaperEnabled") { RuntimeConfigService.isChatWallpaperEnabled() },
            flagField("chatFontScaleEnabled") { RuntimeConfigService.isChatFontScaleEnabled() },
            flagField("unreadPriorityEnabled") { RuntimeConfigService.isUnreadPriorityEnabled() },
            flagField("ringtoneEnabled") { RuntimeConfigService.isRingtoneEnabled() },
            flagField("notificationSoundEnabled") { RuntimeConfigService.isNotificationSoundEnabled() },
            flagField("notificationPreviewEnabled") { RuntimeConfigService.isNotificationPreviewEnabled() },
            flagField("pushNotificationsEnabled") { RuntimeConfigService.isPushNotificationsEnabled() },
            flagField("taskRemindersEnabled") { RuntimeConfigService.isTaskRemindersEnabled() },
            flagField("dndEnabled") { RuntimeConfigService.isDndEnabled() },
            flagField("inAppSoundsEnabled") { RuntimeConfigService.isInAppSoundsEnabled() },
            flagField("hapticsEnabled") { RuntimeConfigService.isHapticsEnabled() },
            flagField("chatAnimationsEnabled") { RuntimeConfigService.isChatAnimationsEnabled() },
            flagField("navTransitionsEnabled") { RuntimeConfigService.isNavTransitionsEnabled() },
            flagField("screenshotDetectEnabled") { RuntimeConfigService.isScreenshotDetectEnabled() },
            flagField("recentsExclusionEnabled") { RuntimeConfigService.isRecentsExclusionEnabled() },
            flagField("secretCopyBlockEnabled") { RuntimeConfigService.isSecretCopyBlockEnabled() },
            flagField("secretMediaExportBlockEnabled") { RuntimeConfigService.isSecretMediaExportBlockEnabled() },
            flagField("secretForwardBlockEnabled") { RuntimeConfigService.isSecretForwardBlockEnabled() },
            flagField("secretChatExportBlockEnabled") { RuntimeConfigService.isSecretChatExportBlockEnabled() },
            flagField("secretAutoDisappearEnabled") { RuntimeConfigService.isSecretAutoDisappearEnabled() },
            flagField("secretLinkPreviewBlockEnabled") { RuntimeConfigService.isSecretLinkPreviewBlockEnabled() },
            flagField("secretExternalLinkBlockEnabled") { RuntimeConfigService.isSecretExternalLinkBlockEnabled() },
            flagField("secretNotifPreviewBlockEnabled") { RuntimeConfigService.isSecretNotifPreviewBlockEnabled() },
            flagField("secretListPreviewBlockEnabled") { RuntimeConfigService.isSecretListPreviewBlockEnabled() },
            flagField("secretReactionBlockEnabled") { RuntimeConfigService.isSecretReactionBlockEnabled() },
            flagField("secretStarBlockEnabled") { RuntimeConfigService.isSecretStarBlockEnabled() },
            flagField("captureAlertEnabled") { RuntimeConfigService.isCaptureAlertEnabled() },
            flagField("sealedSenderEnabled") { RuntimeConfigService.isSealedSenderEnabled() },
            flagField("forceE2eeBanner") { RuntimeConfigService.get(RuntimeConfigService.KEY_FORCE_E2EE_BANNER) },
            serverTimeField(),
        ),
    ),
)

/** Bot 状态查询·元信息探针（原 BotPresentationStatusQueryMetaRoutes.kt，使用 botRateLimiter）。 */
internal val BOT_STATUS_META_READ_PROBE_ROUTES: List<BotReadProbeSpec> = listOf(
    BotReadProbeSpec(
        path = "/api/bot/getServerTime",
        command = "getServerTime",
        fields = listOf(
            okField(),
            serverTimeField(),
        ),
    ),
    BotReadProbeSpec(
        path = "/api/bot/whoami",
        command = "whoami",
        fields = listOf(
            okField(),
            botIdField(),
            BotReadProbeField("name") { bot, _ -> bot.name },
            BotReadProbeField("username") { bot, _ -> bot.username },
            BotReadProbeField("enabled") { bot, _ -> bot.enabled },
        ),
    ),
)

/** Bot 展示·探测 ping（原 BotPresentationWidgetsProbeRoutes.kt；getMyStats 依赖仓储统计保留原文件）。 */
internal val BOT_WIDGET_PING_READ_PROBE_ROUTES: List<BotReadProbeSpec> = listOf(
    BotReadProbeSpec(
        path = "/api/bot/ping",
        command = "ping",
        fields = listOf(
            okField(),
            botIdField(),
            serverTimeField("ts"),
        ),
    ),
)

/** Bot 自身资料只读查询（原 BotMediaProfileReadRoutes.kt，使用 botSendRateLimiter，响应无 ok 字段）。 */
internal val BOT_MEDIA_PROFILE_READ_PROBE_ROUTES: List<BotReadProbeSpec> = listOf(
    BotReadProbeSpec(
        path = "/api/bot/getMyDescription",
        command = "getMyDescription",
        fields = listOf(
            botIdField(),
            BotReadProbeField("description") { bot, _ -> bot.description ?: "" },
            BotReadProbeField("name") { bot, _ -> bot.name },
            BotReadProbeField("username") { bot, _ -> bot.username },
        ),
    ),
    BotReadProbeSpec(
        path = "/api/bot/getMyName",
        command = "getMyName",
        fields = listOf(
            botIdField(),
            BotReadProbeField("name") { bot, _ -> bot.name },
            BotReadProbeField("username") { bot, _ -> bot.username },
        ),
    ),
)

/**
 * Bot Webhook 信息只读探针（使用 botSendRateLimiter；`pendingUpdateCount` 由 [configureBotReadProbeTableRoutes]
 * 经挂起函数 [BotRepository.countPendingUpdates] 在 `logCommand` 前异步加载）。
 *
 * 来源文件（Batch 31 已删除）：
 * - `GET /api/bot/getWebhookInfo`：原 `BotPollQuizInfoRoutes.kt`
 * - `GET /api/bot/webhookInfo`：原 `BotInfoWebhookRoutes.kt`（无 `ok` 与 `botId` 字段）
 */
internal val BOT_WEBHOOK_INFO_READ_PROBE_ROUTES: List<BotReadProbeSpec> = listOf(
    BotReadProbeSpec(
        path = "/api/bot/getWebhookInfo",
        command = "getWebhookInfo",
        fields = listOf(
            okField(),
            botIdField(),
            BotReadProbeField("url") { bot, _ -> bot.webhookUrl ?: "" },
            constField("hasCustomCertificate", false),
            pendingUpdateCountField(),
            constField("maxConnections", 40),
            BotReadProbeField("enabled") { bot, _ -> bot.enabled },
        ),
    ),
    BotReadProbeSpec(
        path = "/api/bot/webhookInfo",
        command = "webhookInfo",
        fields = listOf(
            BotReadProbeField("url") { bot, _ -> bot.webhookUrl ?: "" },
            constField("hasCustomCertificate", false),
            pendingUpdateCountField(),
            constField("signed", true),
            constField("signatureHeader", "X-Maodouchat-Signature"),
            constField("maxConnections", 40),
        ),
    ),
)

/**
 * 同构 Bot 只读 GET 探针总表（12 条）。
 *
 * 未入表原因：
 * - `GET /api/bot/getMyStats`（BotPresentationWidgetsProbeRoutes.kt）：依赖 `participantRepository` 与 `BotRepository` 统计。
 * - `GET /api/bot/listChatPolls`、`GET /api/bot/getChatHistory`：已于 Batch 35 迁入 `BOT_CHAT_QUERY_TABLE`（`BotChatQueryTable.kt`），需 `chatId` 参数、成员校验、仓储查询及带 `chatId` 的命令日志。
 * - `GET /api/bot/health`、`GET /api/bot/getMe`：已于 Batch 34 迁入 `BOT_SELF_INFO_TABLE`（`BotSelfInfoTable.kt`），分别依赖 `countPendingUpdates`（且 `ok=bot.enabled`）与 `getMyCommands`（含嵌套 `commands` JSON）。
 * - `GET /api/bot/getWebhookInfo`、`GET /api/bot/webhookInfo`：单独列于 [BOT_WEBHOOK_INFO_READ_PROBE_ROUTES]，因依赖数据库 `countPendingUpdates`，不混入无 DB 的 12 条纯内存探针总表。
 */
internal val BOT_READ_PROBE_TABLE: List<BotReadProbeSpec> =
    BOT_HEALTH_READ_PROBE_ROUTES +
        BOT_TRUST_FLAGS_READ_PROBE_ROUTES +
        BOT_STATUS_META_READ_PROBE_ROUTES +
        BOT_WIDGET_PING_READ_PROBE_ROUTES +
        BOT_MEDIA_PROFILE_READ_PROBE_ROUTES

internal fun buildBotReadProbePayload(
    spec: BotReadProbeSpec,
    bot: BotDto,
    serverTime: Long = System.currentTimeMillis(),
    pendingUpdateCount: Long = 0L,
): JsonObject = buildJsonObject {
    spec.fields.forEach { field ->
        when (val v = if (field.usesPendingUpdates) pendingUpdateCount else field.value(bot, serverTime)) {
            null -> put(field.name, JsonNull)
            is Boolean -> put(field.name, v)
            is Int -> put(field.name, v)
            is Long -> put(field.name, v)
            is Number -> put(field.name, v)
            is String -> put(field.name, v)
            is JsonElement -> put(field.name, v)
            else -> error("Unsupported BotReadProbeField value type for ${spec.path}.${field.name}: ${v::class.qualifiedName}")
        }
    }
}

/** 统一注册 [specs] 声明的 Bot 只读 GET 探针路由，限流桶由调用方按原归属传入。 */
internal fun Route.configureBotReadProbeTableRoutes(
    specs: List<BotReadProbeSpec>,
    botRateLimiter: BoundedRateLimiter,
) {
    specs.forEach { spec ->
        get(spec.path) {
            val bot = call.requireRateLimitedBot(botRateLimiter) ?: return@get
            val pending = if (spec.fields.any { it.usesPendingUpdates }) {
                BotRepository.countPendingUpdates(bot.id)
            } else {
                0L
            }
            BotRepository.logCommand(bot.id, null, null, spec.command)
            call.respond(buildBotReadProbePayload(spec, bot, pendingUpdateCount = pending))
        }
    }
}
