package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotHintChatIdResult
import com.maodouchat.server.plugins.bot.parse.BotSendHintFieldsResult
import com.maodouchat.server.plugins.bot.parse.buildBotSendHintContent
import com.maodouchat.server.plugins.bot.parse.parseBotHintChatId
import com.maodouchat.server.plugins.bot.parse.parseBotSendHintFields
import com.maodouchat.server.plugins.bot.parse.resolveBotHint

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isAutoDownloadEnabled
import com.maodouchat.server.service.isBlindWatermarkEnabled
import com.maodouchat.server.service.isFileShareEnabled
import com.maodouchat.server.service.isGifSendEnabled
import com.maodouchat.server.service.isGroupInvitesEnabled
import com.maodouchat.server.service.isImageSendEnabled
import com.maodouchat.server.service.isQrCodeEnabled
import com.maodouchat.server.service.isSafetyCodeEnabled
import com.maodouchat.server.service.isScreenSecureRuntimeEnabled
import com.maodouchat.server.service.isSpoilerMediaEnabled
import com.maodouchat.server.service.isStaticLocationEnabled
import com.maodouchat.server.service.isVideoSendEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 单条运行时开关守卫：[predicate] 返回 false 时返回 403 `[disabledError]`。 */
internal data class BotHintGuard(
    val predicate: () -> Boolean,
    val disabledError: String,
)

/** 展示提示路由的请求体解析形态。 */
internal enum class BotHintParseMode {
    /** (a) 使用 [parseBotSendHintFields]，在成员校验前同时解析 chatId 与 hint（缺 chatId → 400 `"chatId required"`）。 */
    SEND_HINT_FIELDS,

    /** (b) 使用 [parseBotHintChatId]，在成员校验前仅解析 chatId，成员校验后再调用 [resolveBotHint]。 */
    HINT_CHAT_ID,
}

/** 展示提示（`/api/bot/send*Hint`）路由的声明式规格。 */
internal data class BotPresentationHintSpec(
    val path: String,
    val command: String,
    val guards: List<BotHintGuard>,
    val defaultHint: String?,
    val contentPrefix: String,
    val parseMode: BotHintParseMode,
) {
    init {
        require(path.startsWith("/api/bot/")) { "Bot presentation hint path must start with /api/bot/: $path" }
        require(command.isNotBlank()) { "Bot presentation hint command must not be blank: $path" }
    }
}

/**
 * 同构 Bot 展示提示路由总表（按原文件分组顺序排列）。
 *
 * 注：`POST /api/bot/sendSecretHint` 为已下线 410 Gone 墓碑，保留在 `BotPresentationHintSafetySecretRoutes.kt`。
 */
internal val BOT_PRESENTATION_HINT_TABLE: List<BotPresentationHintSpec> = listOf(
    // BotPresentationHintVisualGifRoutes.kt
    BotPresentationHintSpec(
        path = "/api/bot/sendGifHint",
        command = "sendGifHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isGifSendEnabled() }, "gif_send_disabled")),
        defaultHint = "GIF send can be toggled separately from images",
        contentPrefix = "🎞️ ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    // BotPresentationHintVisualPhotoRoutes.kt
    BotPresentationHintSpec(
        path = "/api/bot/sendPhotoHint",
        command = "sendPhotoHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isImageSendEnabled() }, "image_send_disabled")),
        defaultHint = "Photo send is available",
        contentPrefix = "🖼️ ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    // BotPresentationHintVisualVideoRoutes.kt
    BotPresentationHintSpec(
        path = "/api/bot/sendVideoHint",
        command = "sendVideoHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isVideoSendEnabled() }, "video_send_disabled")),
        defaultHint = "Video send is available",
        contentPrefix = "🎬 ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    // BotPresentationHintInfoFileRoutes.kt
    BotPresentationHintSpec(
        path = "/api/bot/sendDownloadHint",
        command = "sendDownloadHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isAutoDownloadEnabled() }, "auto_download_disabled")),
        defaultHint = "Auto-download is on for this network",
        contentPrefix = "⬇️ ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    BotPresentationHintSpec(
        path = "/api/bot/sendFileHint",
        command = "sendFileHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isFileShareEnabled() }, "file_share_disabled")),
        defaultHint = "File share is available",
        contentPrefix = "📎 ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    // BotPresentationHintInfoQrRoutes.kt
    BotPresentationHintSpec(
        path = "/api/bot/sendQrHint",
        command = "sendQrHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isQrCodeEnabled() }, "qr_code_disabled")),
        defaultHint = "Scan my QR to connect",
        contentPrefix = "📷 ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    // BotPresentationHintSafetyContentRoutes.kt
    BotPresentationHintSpec(
        path = "/api/bot/sendSafetyHint",
        command = "sendSafetyHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isSafetyCodeEnabled() }, "safety_code_disabled")),
        defaultHint = "Verify safety code out-of-band",
        contentPrefix = "🔐 ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    BotPresentationHintSpec(
        path = "/api/bot/sendSpoilerHint",
        command = "sendSpoilerHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isSpoilerMediaEnabled() }, "spoiler_media_disabled")),
        defaultHint = "Spoiler media: tap to reveal",
        contentPrefix = "🌫️ ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    // BotPresentationHintSafetyInviteRoutes.kt
    BotPresentationHintSpec(
        path = "/api/bot/sendInviteHint",
        command = "sendInviteHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isGroupInvitesEnabled() }, "group_invites_disabled")),
        defaultHint = "Invite link ready",
        contentPrefix = "INVITEHINT:",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    // BotPresentationHintSafetySecretRoutes.kt（sendSecretHint 为 410 墓碑，留原文件）
    BotPresentationHintSpec(
        path = "/api/bot/sendSecureHint",
        command = "sendSecureHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isScreenSecureRuntimeEnabled() }, "screen_secure_disabled")),
        defaultHint = "Screen capture protection is active",
        contentPrefix = "🛡️ ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    // BotPresentationHintVisualWatermarkRoutes.kt
    BotPresentationHintSpec(
        path = "/api/bot/sendWatermarkHint",
        command = "sendWatermarkHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isBlindWatermarkEnabled() }, "blind_watermark_disabled")),
        defaultHint = "Blind watermarks embed user id + time for leak forensics",
        contentPrefix = "🔏 ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
    // BotPresentationHintGeoRoutes.kt
    BotPresentationHintSpec(
        path = "/api/bot/sendLocationHint",
        command = "sendLocationHint",
        guards = listOf(BotHintGuard({ RuntimeConfigService.isStaticLocationEnabled() }, "static_location_disabled")),
        defaultHint = "Share a static pin",
        contentPrefix = "📍 ",
        parseMode = BotHintParseMode.SEND_HINT_FIELDS,
    ),
)

/** 统一注册 [specs] 声明的 Bot 展示提示路由（处理体以 BotPresentationHintVisualGifRoutes 为模板，逐字保留行为）。 */
internal fun Route.configureBotPresentationHintTableRoutes(
    specs: List<BotPresentationHintSpec>,
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botRateLimiter) ?: return@post
            for (guard in spec.guards) {
                if (!guard.predicate()) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(guard.disabledError))
                }
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val defaultHint = spec.defaultHint.orEmpty()
            val chatId: String
            val hint: String
            when (spec.parseMode) {
                BotHintParseMode.SEND_HINT_FIELDS -> {
                    val fields = when (val parsed = parseBotSendHintFields(obj, defaultHint)) {
                        is BotSendHintFieldsResult.Ok -> parsed.fields
                        BotSendHintFieldsResult.MissingRequired ->
                            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("chatId required"))
                    }
                    chatId = fields.chatId
                    hint = fields.hint
                    if (!participantRepository.isParticipant(chatId, bot.id)) {
                        return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
                    }
                }
                BotHintParseMode.HINT_CHAT_ID -> {
                    chatId = when (val parsed = parseBotHintChatId(obj)) {
                        is BotHintChatIdResult.Ok -> parsed.chatId
                        BotHintChatIdResult.Invalid ->
                            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("chatId required"))
                    }
                    if (!participantRepository.isParticipant(chatId, bot.id)) {
                        return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
                    }
                    hint = resolveBotHint(obj, sanitize = false, defaultHint = defaultHint)
                }
            }
            val content = buildBotSendHintContent(spec.contentPrefix, hint)
            val msgId = "bot_" + java.util.UUID.randomUUID().toString().replace("-", "").take(16)
            val now = System.currentTimeMillis()
            val botMessage = runCatchingBotPublish {
                publishBotServiceMessage(
                    userRepository = userRepository,
                    participantRepository = participantRepository,
                    serviceMessageRepository = serviceMessageRepository,
                    json = json,
                    botId = bot.id,
                    chatId = chatId,
                    messageId = msgId,
                    content = content,
                    timestamp = now,
                    type = "SYSTEM",
                )
            }.getOrNull() ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("send failed"))
            BotRepository.logCommand(bot.id, chatId, null, spec.command)
            call.respond(
                buildJsonObject {
                    put("ok", true)
                    put("messageId", msgId)
                    put("type", "SYSTEM")
                }
            )
        }
    }
}
