package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BOT_DOCUMENT_MAX_BYTES
import com.maodouchat.server.plugins.bot.parse.BOT_AUDIO_MAX_BYTES
import com.maodouchat.server.plugins.bot.parse.BOT_PHOTO_MAX_BYTES
import com.maodouchat.server.plugins.bot.parse.BOT_VIDEO_MAX_BYTES
import com.maodouchat.server.plugins.bot.parse.BOT_ANIMATION_MAX_BYTES
import com.maodouchat.server.plugins.bot.parse.BOT_VOICE_MAX_BYTES
import com.maodouchat.server.plugins.bot.parse.BotDocumentBytesResult
import com.maodouchat.server.plugins.bot.parse.BotSendAnimationFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendAudioFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendDocumentFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendPhotoFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendStickerFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendVideoFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendVoiceFieldsResult
import com.maodouchat.server.plugins.bot.parse.buildBotAnimationContent
import com.maodouchat.server.plugins.bot.parse.buildBotAudioContent
import com.maodouchat.server.plugins.bot.parse.buildBotDocumentContent
import com.maodouchat.server.plugins.bot.parse.buildBotPhotoContent
import com.maodouchat.server.plugins.bot.parse.buildBotStickerContent
import com.maodouchat.server.plugins.bot.parse.buildBotVideoContent
import com.maodouchat.server.plugins.bot.parse.buildBotVoiceContent
import com.maodouchat.server.plugins.bot.parse.decodeBotAnimationSize
import com.maodouchat.server.plugins.bot.parse.decodeBotAudioSize
import com.maodouchat.server.plugins.bot.parse.decodeBotDocumentBytes
import com.maodouchat.server.plugins.bot.parse.decodeBotPhotoBytes
import com.maodouchat.server.plugins.bot.parse.measureBotVideoSize
import com.maodouchat.server.plugins.bot.parse.measureBotVoiceSize
import com.maodouchat.server.plugins.bot.parse.parseBotSendAnimationFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendAudioFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendDocumentFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendPhotoFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendStickerFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendVideoFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendVoiceFields

import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.MessageResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.insert
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isFileShareEnabled
import com.maodouchat.server.service.isGifSendEnabled
import com.maodouchat.server.service.isImageSendEnabled
import com.maodouchat.server.service.isMediaUploadEnabled
import com.maodouchat.server.service.isStickersEnabled
import com.maodouchat.server.service.isVideoSendEnabled
import com.maodouchat.server.service.isVoiceMessagesEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val BOT_MEDIA_SEND_PREFIX = "/api/bot/"

private val ALLOWED_BOT_MEDIA_RESPONSE_KEYS = setOf(
    "ok",
    "messageId",
    "type",
    "emoji",
    "fileName",
    "size",
    "duration",
)

/** Bot 媒体发送路由种类。 */
internal enum class BotMediaSendKind {
    STICKER,
    PHOTO,
    VIDEO,
    ANIMATION,
    DOCUMENT,
    VOICE,
    AUDIO,
}

/** 单条运行时开关守卫：[predicate] 返回 false 时返回 403 `[disabledError]`。 */
internal data class BotMediaSendGuard(
    val predicate: () -> Boolean,
    val disabledError: String,
)

/**
 * 归一化后的媒体发送解析结果（纯数据，便于单测直接断言）。
 *
 * 各端点字段映射（仅承载实际被原处理器用到的字段）：
 * - [BotMediaSendKind.STICKER]：`extra` = emoji，`secondary` = pack。
 * - [BotMediaSendKind.PHOTO]：`caption` = caption，`base64` = fileBase64。
 * - [BotMediaSendKind.VIDEO]：`caption` = caption，`base64` = fileBase64，`duration` = durationSec。
 * - [BotMediaSendKind.ANIMATION]：`caption` = caption，`base64` = fileBase64。
 * - [BotMediaSendKind.DOCUMENT]：`caption` = caption，`extra` = fileName，`base64` = fileBase64。
 * - [BotMediaSendKind.VOICE]：`caption` = caption，`base64` = fileBase64，`duration` = durationSec。
 * - [BotMediaSendKind.AUDIO]：`caption` = caption，`extra` = title，`base64` = fileBase64，`duration` = duration。
 */
internal data class BotMediaSendFields(
    val chatId: String,
    val caption: String = "",
    val extra: String? = null,
    val base64: String? = null,
    val secondary: String? = null,
    val duration: Int = 0,
)

/** 同构 Bot 媒体发送（POST）路由的声明式规格。 */
internal data class BotMediaSendSpec(
    val path: String,
    val command: String,
    val kind: BotMediaSendKind,
    val guards: List<BotMediaSendGuard>,
    val missingRequiredError: String,
    val messageType: String,
    val parse: (JsonObject) -> BotMediaSendFields?,
    val measureSize: (BotMediaSendFields) -> Int?,
    val sizeLimit: Int?,
    val sizeTooLargeError: String?,
    val invalidBase64Error: String?,
    val buildContent: (BotMediaSendFields, Int?) -> String,
    val responseKeys: List<String>,
) {
    init {
        require(path.startsWith(BOT_MEDIA_SEND_PREFIX)) {
            "Bot media send path must start with $BOT_MEDIA_SEND_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot media send command must not be blank: $path"
        }
        require(guards.all { it.disabledError.isNotBlank() }) {
            "Bot media send guard disabledError must not be blank: $path"
        }
        require(missingRequiredError.isNotBlank()) {
            "Bot media send missingRequiredError must not be blank: $path"
        }
        require(messageType.isNotBlank()) {
            "Bot media send messageType must not be blank: $path"
        }
        if (sizeLimit != null) {
            require(sizeLimit > 0) {
                "Bot media send sizeLimit must be positive: $path ($sizeLimit)"
            }
            require(!sizeTooLargeError.isNullOrBlank()) {
                "Bot media send sizeTooLargeError must not be blank when sizeLimit is set: $path"
            }
        } else {
            require(sizeTooLargeError == null) {
                "Bot media send sizeTooLargeError must be null when sizeLimit is null: $path"
            }
        }
        if (invalidBase64Error != null) {
            require(invalidBase64Error.isNotBlank()) {
                "Bot media send invalidBase64Error must not be blank: $path"
            }
        }
        require(responseKeys.isNotEmpty()) {
            "Bot media send responseKeys must not be empty: $path"
        }
        require(responseKeys.size == responseKeys.toSet().size) {
            "Bot media send responseKeys must be unique: $path"
        }
        require(responseKeys.all { it in ALLOWED_BOT_MEDIA_RESPONSE_KEYS }) {
            "Bot media send responseKeys contains unknown key: $path ($responseKeys)"
        }
    }
}

/**
 * 同构 Bot 媒体发送路由总表（7 条：sendSticker / sendPhoto / sendVideo / sendAnimation /
 * sendVoice / sendAudio / sendDocument，保持原注册顺序）。
 *
 * 差异摘要（必须逐字保留）：
 * - `sendSticker`：单守卫 `stickers_disabled`，无体积校验，`type = "STICKER"`，
 *   响应键序 `ok, messageId, emoji, type`。
 * - `sendPhoto`：双守卫 `media_upload_disabled -> image_send_disabled`，
 *   坏/空 base64 报 400 `invalid base64`，上限 5MB（`photo too large (max 5MB)`），
 *   `type = "IMAGE"`，响应键序 `ok, messageId, size, type`。
 * - `sendVideo`：双守卫 `media_upload_disabled -> video_send_disabled`，
 *   坏 base64 计 0 不报 400，上限 12MB（`video too large (max 12MB)`），
 *   `type = "VIDEO"`，响应键序 `ok, messageId, size, duration, type`。
 * - `sendAnimation`：双守卫 `media_upload_disabled -> gif_send_disabled`，
 *   坏 base64 计 0 不报 400，上限 8MB（`animation too large (max 8MB)`），
 *   `type = "GIF"`，响应键序 `ok, messageId, size, type`。
 * - `sendVoice`：双守卫 **`voice_messages_disabled -> media_upload_disabled`**（语音开关在前），
 *   坏 base64 计 0 不报 400，上限 4MB（`voice too large (max 4MB)`），
 *   `type = "VOICE"`，响应键序 `ok, messageId, duration, size, type`（`duration` 在 `size` 前）。
 * - `sendAudio`：单守卫 `media_upload_disabled`，
 *   坏 base64 计 0 不报 400，上限 10MB（`audio too large (max 10MB)`），
 *   `type = "FILE"`，响应键序 `ok, messageId, size, duration, type`。
 * - `sendDocument`：双守卫 **`file_share_disabled -> media_upload_disabled`**（文件共享开关在前），
 *   坏/空 base64 报 400 `invalid base64`，上限 8MB（`file too large (max 8MB)`），
 *   `type = "FILE"`，响应键序 `ok, messageId, fileName, size`（无 `type` 键）。
 *
 * 未入表说明：
 * - `GET /api/bot/getFile`（BotMediaDocumentReadRoutes.kt）：只读 GET 查询，
 *   含 E2EE 明文媒体信封校验与消息元数据返回，保留原文件实现。
 */
internal val BOT_MEDIA_SEND_TABLE: List<BotMediaSendSpec> = listOf(
    // 原 BotMediaStickerPhotoRoutes.kt
    BotMediaSendSpec(
        path = "/api/bot/sendSticker",
        command = "sendSticker",
        kind = BotMediaSendKind.STICKER,
        guards = listOf(
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isStickersEnabled() },
                disabledError = "stickers_disabled",
            ),
        ),
        missingRequiredError = "chatId/emoji required",
        messageType = "STICKER",
        parse = { obj ->
            when (val r = parseBotSendStickerFields(obj)) {
                is BotSendStickerFieldsResult.Ok -> BotMediaSendFields(
                    chatId = r.fields.chatId,
                    extra = r.fields.emoji,
                    secondary = r.fields.pack,
                )
                BotSendStickerFieldsResult.MissingRequired -> null
            }
        },
        measureSize = { null },
        sizeLimit = null,
        sizeTooLargeError = null,
        invalidBase64Error = null,
        buildContent = { fields, _ ->
            buildBotStickerContent(fields.extra.orEmpty(), fields.secondary.orEmpty())
        },
        responseKeys = listOf("ok", "messageId", "emoji", "type"),
    ),
    // 原 BotMediaStickerPhotoRoutes.kt
    BotMediaSendSpec(
        path = "/api/bot/sendPhoto",
        command = "sendPhoto",
        kind = BotMediaSendKind.PHOTO,
        guards = listOf(
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isMediaUploadEnabled() },
                disabledError = "media_upload_disabled",
            ),
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isImageSendEnabled() },
                disabledError = "image_send_disabled",
            ),
        ),
        missingRequiredError = "chatId/photoBase64 required",
        messageType = "IMAGE",
        parse = { obj ->
            when (val r = parseBotSendPhotoFields(obj)) {
                is BotSendPhotoFieldsResult.Ok -> BotMediaSendFields(
                    chatId = r.fields.chatId,
                    caption = r.fields.caption,
                    base64 = r.fields.fileBase64,
                )
                BotSendPhotoFieldsResult.MissingRequired -> null
            }
        },
        measureSize = { fields -> decodeBotPhotoBytes(fields.base64.orEmpty())?.size },
        sizeLimit = BOT_PHOTO_MAX_BYTES,
        sizeTooLargeError = "photo too large (max 5MB)",
        invalidBase64Error = "invalid base64",
        buildContent = { fields, size ->
            buildBotPhotoContent(fields.caption, size ?: 0)
        },
        responseKeys = listOf("ok", "messageId", "size", "type"),
    ),
    // 原 BotMediaVideoAnimationRoutes.kt
    BotMediaSendSpec(
        path = "/api/bot/sendVideo",
        command = "sendVideo",
        kind = BotMediaSendKind.VIDEO,
        guards = listOf(
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isMediaUploadEnabled() },
                disabledError = "media_upload_disabled",
            ),
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isVideoSendEnabled() },
                disabledError = "video_send_disabled",
            ),
        ),
        missingRequiredError = "chatId/videoBase64 required",
        messageType = "VIDEO",
        parse = { obj ->
            when (val r = parseBotSendVideoFields(obj)) {
                is BotSendVideoFieldsResult.Ok -> BotMediaSendFields(
                    chatId = r.fields.chatId,
                    caption = r.fields.caption,
                    base64 = r.fields.fileBase64,
                    duration = r.fields.durationSec,
                )
                BotSendVideoFieldsResult.MissingRequired -> null
            }
        },
        measureSize = { fields -> measureBotVideoSize(fields.base64.orEmpty()) },
        sizeLimit = BOT_VIDEO_MAX_BYTES,
        sizeTooLargeError = "video too large (max 12MB)",
        invalidBase64Error = null,
        buildContent = { fields, size ->
            buildBotVideoContent(fields.duration, fields.caption, size ?: 0)
        },
        responseKeys = listOf("ok", "messageId", "size", "duration", "type"),
    ),
    // 原 BotMediaVideoAnimationRoutes.kt
    BotMediaSendSpec(
        path = "/api/bot/sendAnimation",
        command = "sendAnimation",
        kind = BotMediaSendKind.ANIMATION,
        guards = listOf(
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isMediaUploadEnabled() },
                disabledError = "media_upload_disabled",
            ),
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isGifSendEnabled() },
                disabledError = "gif_send_disabled",
            ),
        ),
        missingRequiredError = "chatId/animationBase64 required",
        messageType = "GIF",
        parse = { obj ->
            when (val parsed = parseBotSendAnimationFields(obj)) {
                is BotSendAnimationFieldsResult.Ok -> BotMediaSendFields(
                    chatId = parsed.fields.chatId,
                    caption = parsed.fields.caption,
                    base64 = parsed.fields.fileBase64,
                )
                BotSendAnimationFieldsResult.MissingRequired -> null
            }
        },
        measureSize = { fields -> decodeBotAnimationSize(fields.base64.orEmpty()) },
        sizeLimit = BOT_ANIMATION_MAX_BYTES,
        sizeTooLargeError = "animation too large (max 8MB)",
        invalidBase64Error = null,
        buildContent = { fields, size ->
            buildBotAnimationContent(fields.caption, size ?: 0)
        },
        responseKeys = listOf("ok", "messageId", "size", "type"),
    ),
    // 原 BotMediaVoiceAudioRoutes.kt
    BotMediaSendSpec(
        path = "/api/bot/sendVoice",
        command = "sendVoice",
        kind = BotMediaSendKind.VOICE,
        guards = listOf(
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isVoiceMessagesEnabled() },
                disabledError = "voice_messages_disabled",
            ),
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isMediaUploadEnabled() },
                disabledError = "media_upload_disabled",
            ),
        ),
        missingRequiredError = "chatId/voice required",
        messageType = "VOICE",
        parse = { obj ->
            when (val r = parseBotSendVoiceFields(obj)) {
                is BotSendVoiceFieldsResult.Ok -> BotMediaSendFields(
                    chatId = r.fields.chatId,
                    caption = r.fields.caption,
                    base64 = r.fields.fileBase64,
                    duration = r.fields.durationSec,
                )
                BotSendVoiceFieldsResult.MissingRequired -> null
            }
        },
        measureSize = { fields -> measureBotVoiceSize(fields.base64.orEmpty()) },
        sizeLimit = BOT_VOICE_MAX_BYTES,
        sizeTooLargeError = "voice too large (max 4MB)",
        invalidBase64Error = null,
        buildContent = { fields, size ->
            buildBotVoiceContent(fields.duration, fields.caption, size ?: 0)
        },
        responseKeys = listOf("ok", "messageId", "duration", "size", "type"),
    ),
    // 原 BotMediaVoiceAudioRoutes.kt
    BotMediaSendSpec(
        path = "/api/bot/sendAudio",
        command = "sendAudio",
        kind = BotMediaSendKind.AUDIO,
        guards = listOf(
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isMediaUploadEnabled() },
                disabledError = "media_upload_disabled",
            ),
        ),
        missingRequiredError = "chatId/audioBase64 required",
        messageType = "FILE",
        parse = { obj ->
            when (val parsed = parseBotSendAudioFields(obj)) {
                is BotSendAudioFieldsResult.Ok -> BotMediaSendFields(
                    chatId = parsed.fields.chatId,
                    caption = parsed.fields.caption,
                    extra = parsed.fields.title,
                    base64 = parsed.fields.fileBase64,
                    duration = parsed.fields.duration,
                )
                BotSendAudioFieldsResult.MissingRequired -> null
            }
        },
        measureSize = { fields -> decodeBotAudioSize(fields.base64.orEmpty()) },
        sizeLimit = BOT_AUDIO_MAX_BYTES,
        sizeTooLargeError = "audio too large (max 10MB)",
        invalidBase64Error = null,
        buildContent = { fields, size ->
            buildBotAudioContent(fields.extra.orEmpty(), fields.duration, fields.caption, size ?: 0)
        },
        responseKeys = listOf("ok", "messageId", "size", "duration", "type"),
    ),
    // 原 BotMediaDocumentReadRoutes.kt
    BotMediaSendSpec(
        path = "/api/bot/sendDocument",
        command = "sendDocument",
        kind = BotMediaSendKind.DOCUMENT,
        guards = listOf(
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isFileShareEnabled() },
                disabledError = "file_share_disabled",
            ),
            BotMediaSendGuard(
                predicate = { RuntimeConfigService.isMediaUploadEnabled() },
                disabledError = "media_upload_disabled",
            ),
        ),
        missingRequiredError = "chatId/fileBase64 required",
        messageType = "FILE",
        parse = { obj ->
            when (val r = parseBotSendDocumentFields(obj)) {
                is BotSendDocumentFieldsResult.Ok -> BotMediaSendFields(
                    chatId = r.fields.chatId,
                    caption = r.fields.caption,
                    extra = r.fields.fileName,
                    base64 = r.fields.fileBase64,
                )
                BotSendDocumentFieldsResult.MissingRequired -> null
            }
        },
        measureSize = { fields ->
            when (val r = decodeBotDocumentBytes(fields.base64.orEmpty())) {
                is BotDocumentBytesResult.Ok -> r.bytes.size
                BotDocumentBytesResult.InvalidBase64 -> null
                BotDocumentBytesResult.TooLarge -> BOT_DOCUMENT_MAX_BYTES + 1
            }
        },
        sizeLimit = BOT_DOCUMENT_MAX_BYTES,
        sizeTooLargeError = "file too large (max 8MB)",
        invalidBase64Error = "invalid base64",
        buildContent = { fields, size ->
            buildBotDocumentContent(fields.extra.orEmpty(), fields.caption, size ?: 0)
        },
        responseKeys = listOf("ok", "messageId", "fileName", "size"),
    ),
)

/** 按 [spec.responseKeys] 声明的顺序构造响应体，逐字保留各路由的字段与键序差异。 */
internal fun buildBotMediaSendResponse(
    spec: BotMediaSendSpec,
    messageId: String,
    fields: BotMediaSendFields,
    size: Int?,
): JsonObject = buildJsonObject {
    spec.responseKeys.forEach { key ->
        when (key) {
            "ok" -> put("ok", true)
            "messageId" -> put("messageId", messageId)
            "type" -> put("type", spec.messageType)
            "emoji" -> put("emoji", fields.extra.orEmpty())
            "fileName" -> put("fileName", fields.extra.orEmpty())
            "size" -> put("size", size ?: 0)
            "duration" -> put("duration", fields.duration)
            else -> error("Unknown BotMediaSendSpec response key: $key (${spec.path})")
        }
    }
}

/** 统一注册 [specs] 声明的 Bot 媒体发送路由（处理体以 BotMediaStickerPhotoRoutes 的 sendPhoto 为模板，逐字保留差异）。 */
internal fun Route.configureBotMediaSendTableRoutes(
    specs: List<BotMediaSendSpec>,
    userRepo: UserRepository,
    serviceMessageRepo: ServiceMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
    json: Json,
    messagingV2Repository: MessagingV2Repository,
) {
    specs.forEach { spec ->
        post(spec.path) {
            val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
            spec.guards.forEach { guard ->
                if (!guard.predicate()) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(guard.disabledError))
                }
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = spec.parse(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.missingRequiredError))
            val chatId = fields.chatId
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val measuredSize = spec.measureSize(fields)
            if (spec.invalidBase64Error != null && measuredSize == null) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(spec.invalidBase64Error))
            }
            if (spec.sizeLimit != null && measuredSize != null && measuredSize > spec.sizeLimit) {
                return@post call.respond(
                    HttpStatusCode.PayloadTooLarge,
                    ErrorResponse(requireNotNull(spec.sizeTooLargeError)),
                )
            }
            val msgId = "bot_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val now = System.currentTimeMillis()
            val content = spec.buildContent(fields, measuredSize)
            val ok = runCatchingBotPublish {
                serviceMessageRepo.insert(msgId, chatId, bot.id, content, now, spec.messageType)
            }.getOrDefault(false)
            if (!ok) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("send failed"))
            BotRepository.logCommand(bot.id, chatId, null, spec.command)
            val botMessage = MessageResponse(
                id = msgId,
                chatId = chatId,
                senderId = bot.id,
                content = content,
                type = spec.messageType,
                timestamp = now,
                status = "SENT",
            )
            fanoutBotMessage(
                userRepo,
                conversationParticipantRepo,
                json,
                bot.id,
                chatId,
                botMessage,
                messagingV2Repository = messagingV2Repository,
            )
            call.respond(buildBotMediaSendResponse(spec, msgId, fields, measuredSize))
        }
    }
}
