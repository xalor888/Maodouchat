package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotCodeFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotQuoteFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendChecklistFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendContactFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendLocationFieldsResult
import com.maodouchat.server.plugins.bot.parse.BotSendVenueFieldsResult
import com.maodouchat.server.plugins.bot.parse.buildBotChecklistContent
import com.maodouchat.server.plugins.bot.parse.buildBotCodeContent
import com.maodouchat.server.plugins.bot.parse.buildBotContactContent
import com.maodouchat.server.plugins.bot.parse.buildBotLocationContent
import com.maodouchat.server.plugins.bot.parse.buildBotQuoteContent
import com.maodouchat.server.plugins.bot.parse.buildBotVenueContent
import com.maodouchat.server.plugins.bot.parse.parseBotCodeFields
import com.maodouchat.server.plugins.bot.parse.parseBotQuoteFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendChecklistFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendContactFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendLocationFields
import com.maodouchat.server.plugins.bot.parse.parseBotSendVenueFields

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
import com.maodouchat.server.service.isContactCardEnabled
import com.maodouchat.server.service.isMarkdownEnabled
import com.maodouchat.server.service.isStaticLocationEnabled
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

private const val BOT_MISC_SEND_PREFIX = "/api/bot/"

private const val BOT_MISC_MARKDOWN_DISABLED = "markdown disabled by admin"
private const val BOT_MISC_STATIC_LOCATION_DISABLED = "static_location_disabled"
private const val BOT_MISC_CONTACT_CARD_DISABLED = "contact_card_disabled"
private const val BOT_MISC_INVALID_COORDINATES = "invalid coordinates"

private val ALLOWED_BOT_MISC_RESPONSE_KEYS = setOf(
    "ok",
    "messageId",
    "type",
    "items",
    "latitude",
    "longitude",
    "title",
)

/** Bot 其余 service 消息发送路由种类（6 条）。 */
internal enum class BotMiscSendKind {
    CODE,
    QUOTE,
    CHECKLIST,
    LOCATION,
    VENUE,
    CONTACT,
}

/** 属于 `BotReactionRouting` 格式化簇的种类（原 `BotMessageFormatRoutes.kt`）。 */
internal val BOT_MISC_FORMAT_SEND_KINDS: Set<BotMiscSendKind> = setOf(
    BotMiscSendKind.CODE,
    BotMiscSendKind.QUOTE,
)

/** 属于 `BotChatMiscRouting` 清单发送的种类（原 `BotChatMiscWriteRoutes.kt`）。 */
internal val BOT_MISC_CHECKLIST_SEND_KINDS: Set<BotMiscSendKind> = setOf(
    BotMiscSendKind.CHECKLIST,
)

/** 属于 `BotGeoRouting` 地理簇的种类（原 `BotGeoLocationRoutes.kt`）。 */
internal val BOT_MISC_GEO_SEND_KINDS: Set<BotMiscSendKind> = setOf(
    BotMiscSendKind.LOCATION,
    BotMiscSendKind.VENUE,
)

/** 属于 `BotGeoMiscRoutes` 联系人簇的种类（原 `BotGeoMiscContactRoutes.kt`）。 */
internal val BOT_MISC_CONTACT_SEND_KINDS: Set<BotMiscSendKind> = setOf(
    BotMiscSendKind.CONTACT,
)

/** 单条运行时开关守卫：[predicate] 返回 false 时返回 403 `[error]`。 */
internal data class BotMiscSendGuard(
    val predicate: () -> Boolean,
    val error: String,
)

/**
 * 归一化后的其余 service 消息发送载荷（最小公共承载，纯数据便于单测断言）。
 *
 * 各端点字段映射（仅承载实际被原处理器用到的字段）：
 * - [BotMiscSendKind.CODE]：`text` = code，`secondary` = lang。
 * - [BotMiscSendKind.QUOTE]：`text` = quote，`secondary` = note。
 * - [BotMiscSendKind.CHECKLIST]：`title` = title，`items` = items。
 * - [BotMiscSendKind.LOCATION]：`latitude` = latitude，`longitude` = longitude，`title` = title。
 * - [BotMiscSendKind.VENUE]：`latitude` = latitude，`longitude` = longitude，`title` = title，`secondary` = address。
 * - [BotMiscSendKind.CONTACT]：`text` = contactName，`secondary` = phone，`userId` = userId。
 */
internal data class BotMiscSendFields(
    val chatId: String,
    val text: String? = null,
    val secondary: String? = null,
    val title: String? = null,
    val items: List<String> = emptyList(),
    val latitude: Double? = null,
    val longitude: Double? = null,
    val userId: String? = null,
)

/** 其余 service 消息发送请求解析结果（如实保留三分支语义）。 */
internal sealed interface BotMiscSendParseResult {
    data class Ok(val fields: BotMiscSendFields) : BotMiscSendParseResult
    data class Missing(val error: String) : BotMiscSendParseResult
    data class InvalidCoordinates(val error: String) : BotMiscSendParseResult
}

/** 同构 Bot 其余 service 消息发送（POST）路由的声明式规格。 */
internal data class BotMiscSendSpec(
    val path: String,
    val command: String,
    val kind: BotMiscSendKind,
    val guards: List<BotMiscSendGuard>,
    val messageType: String,
    val parse: (JsonObject) -> BotMiscSendParseResult,
    val buildContent: (BotMiscSendFields) -> String,
    val responseKeys: List<String>,
) {
    init {
        require(path.startsWith(BOT_MISC_SEND_PREFIX)) {
            "Bot misc send path must start with $BOT_MISC_SEND_PREFIX: $path"
        }
        require(command.isNotBlank()) {
            "Bot misc send command must not be blank: $path"
        }
        require(guards.all { it.error.isNotBlank() }) {
            "Bot misc send guard error must not be blank: $path"
        }
        require(messageType.isNotBlank()) {
            "Bot misc send messageType must not be blank: $path"
        }
        require(responseKeys.isNotEmpty()) {
            "Bot misc send responseKeys must not be empty: $path"
        }
        require(responseKeys.size == responseKeys.toSet().size) {
            "Bot misc send responseKeys must be unique: $path"
        }
        require(responseKeys.all { it in ALLOWED_BOT_MISC_RESPONSE_KEYS }) {
            "Bot misc send responseKeys contains unknown key: $path ($responseKeys)"
        }
    }
}

/**
 * 同构 Bot 其余 service 消息发送路由总表（6 条：sendCode / sendQuote / sendChecklist /
 * sendLocation / sendVenue / sendContact）。
 *
 * 差异摘要（必须逐字保留）：
 * - `sendCode`：守卫 `markdown disabled by admin`，缺参 `chatId/code required`，
 *   `type = "MARKDOWN"`，响应键序 `ok, messageId, type`。
 * - `sendQuote`：守卫 `markdown disabled by admin`，缺参 `chatId/quote required`，
 *   `type = "MARKDOWN"`，响应键序 `ok, messageId, type`。
 * - `sendChecklist`：守卫 `markdown disabled by admin`，缺参 `chatId/items required`，
 *   `type = "MARKDOWN"`，响应键序 `ok, messageId, type, items`。
 * - `sendLocation`：守卫 `static_location_disabled`，缺参 `chatId/latitude/longitude required`，
 *   非法坐标 `invalid coordinates`，`type = "LOCATION"`，响应键序 `ok, messageId, latitude, longitude`（无 `type`）。
 * - `sendVenue`：守卫 `static_location_disabled`，缺参 `chatId/latitude/longitude/title required`，
 *   非法坐标 `invalid coordinates`，`type = "LOCATION"`，响应键序 `ok, messageId, latitude, longitude, title`（无 `type`）。
 * - `sendContact`：守卫 `contact_card_disabled`，缺参 `chatId and contact fields required`，
 *   `type = "TEXT"`，响应键序 `ok, messageId`（只有两个键）。
 */
internal val BOT_MISC_SEND_TABLE: List<BotMiscSendSpec> = listOf(
    // 原 BotMessageFormatRoutes.kt
    BotMiscSendSpec(
        path = "/api/bot/sendCode",
        command = "sendCode",
        kind = BotMiscSendKind.CODE,
        guards = listOf(
            BotMiscSendGuard(
                predicate = { RuntimeConfigService.isMarkdownEnabled() },
                error = BOT_MISC_MARKDOWN_DISABLED,
            ),
        ),
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotCodeFields(obj)) {
                is BotCodeFieldsResult.Ok -> BotMiscSendParseResult.Ok(
                    BotMiscSendFields(
                        chatId = parsed.fields.chatId,
                        text = parsed.fields.code,
                        secondary = parsed.fields.lang,
                    ),
                )
                BotCodeFieldsResult.MissingRequired ->
                    BotMiscSendParseResult.Missing("chatId/code required")
            }
        },
        buildContent = { fields ->
            buildBotCodeContent(fields.text.orEmpty(), fields.secondary.orEmpty())
        },
        responseKeys = listOf("ok", "messageId", "type"),
    ),
    BotMiscSendSpec(
        path = "/api/bot/sendQuote",
        command = "sendQuote",
        kind = BotMiscSendKind.QUOTE,
        guards = listOf(
            BotMiscSendGuard(
                predicate = { RuntimeConfigService.isMarkdownEnabled() },
                error = BOT_MISC_MARKDOWN_DISABLED,
            ),
        ),
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotQuoteFields(obj)) {
                is BotQuoteFieldsResult.Ok -> BotMiscSendParseResult.Ok(
                    BotMiscSendFields(
                        chatId = parsed.fields.chatId,
                        text = parsed.fields.quote,
                        secondary = parsed.fields.note,
                    ),
                )
                BotQuoteFieldsResult.MissingRequired ->
                    BotMiscSendParseResult.Missing("chatId/quote required")
            }
        },
        buildContent = { fields ->
            buildBotQuoteContent(fields.text.orEmpty(), fields.secondary.orEmpty())
        },
        responseKeys = listOf("ok", "messageId", "type"),
    ),
    // 原 BotChatMiscWriteRoutes.kt
    BotMiscSendSpec(
        path = "/api/bot/sendChecklist",
        command = "sendChecklist",
        kind = BotMiscSendKind.CHECKLIST,
        guards = listOf(
            BotMiscSendGuard(
                predicate = { RuntimeConfigService.isMarkdownEnabled() },
                error = BOT_MISC_MARKDOWN_DISABLED,
            ),
        ),
        messageType = "MARKDOWN",
        parse = { obj ->
            when (val parsed = parseBotSendChecklistFields(obj)) {
                is BotSendChecklistFieldsResult.Ok -> BotMiscSendParseResult.Ok(
                    BotMiscSendFields(
                        chatId = parsed.fields.chatId,
                        title = parsed.fields.title,
                        items = parsed.fields.items,
                    ),
                )
                BotSendChecklistFieldsResult.MissingRequired ->
                    BotMiscSendParseResult.Missing("chatId/items required")
            }
        },
        buildContent = { fields ->
            buildBotChecklistContent(fields.title.orEmpty(), fields.items)
        },
        responseKeys = listOf("ok", "messageId", "type", "items"),
    ),
    // 原 BotGeoLocationRoutes.kt
    BotMiscSendSpec(
        path = "/api/bot/sendLocation",
        command = "sendLocation",
        kind = BotMiscSendKind.LOCATION,
        guards = listOf(
            BotMiscSendGuard(
                predicate = { RuntimeConfigService.isStaticLocationEnabled() },
                error = BOT_MISC_STATIC_LOCATION_DISABLED,
            ),
        ),
        messageType = "LOCATION",
        parse = { obj ->
            when (val parsed = parseBotSendLocationFields(obj)) {
                is BotSendLocationFieldsResult.Ok -> BotMiscSendParseResult.Ok(
                    BotMiscSendFields(
                        chatId = parsed.fields.chatId,
                        latitude = parsed.fields.latitude,
                        longitude = parsed.fields.longitude,
                        title = parsed.fields.title,
                    ),
                )
                BotSendLocationFieldsResult.MissingRequired ->
                    BotMiscSendParseResult.Missing("chatId/latitude/longitude required")
                BotSendLocationFieldsResult.InvalidCoordinates ->
                    BotMiscSendParseResult.InvalidCoordinates(BOT_MISC_INVALID_COORDINATES)
            }
        },
        buildContent = { fields ->
            buildBotLocationContent(
                latitude = requireNotNull(fields.latitude) { "latitude required for sendLocation" },
                longitude = requireNotNull(fields.longitude) { "longitude required for sendLocation" },
                title = fields.title.orEmpty(),
            )
        },
        responseKeys = listOf("ok", "messageId", "latitude", "longitude"),
    ),
    BotMiscSendSpec(
        path = "/api/bot/sendVenue",
        command = "sendVenue",
        kind = BotMiscSendKind.VENUE,
        guards = listOf(
            BotMiscSendGuard(
                predicate = { RuntimeConfigService.isStaticLocationEnabled() },
                error = BOT_MISC_STATIC_LOCATION_DISABLED,
            ),
        ),
        messageType = "LOCATION",
        parse = { obj ->
            when (val parsed = parseBotSendVenueFields(obj)) {
                is BotSendVenueFieldsResult.Ok -> BotMiscSendParseResult.Ok(
                    BotMiscSendFields(
                        chatId = parsed.fields.chatId,
                        latitude = parsed.fields.latitude,
                        longitude = parsed.fields.longitude,
                        title = parsed.fields.title,
                        secondary = parsed.fields.address,
                    ),
                )
                BotSendVenueFieldsResult.MissingRequired ->
                    BotMiscSendParseResult.Missing("chatId/latitude/longitude/title required")
                BotSendVenueFieldsResult.InvalidCoordinates ->
                    BotMiscSendParseResult.InvalidCoordinates(BOT_MISC_INVALID_COORDINATES)
            }
        },
        buildContent = { fields ->
            buildBotVenueContent(
                latitude = requireNotNull(fields.latitude) { "latitude required for sendVenue" },
                longitude = requireNotNull(fields.longitude) { "longitude required for sendVenue" },
                title = fields.title.orEmpty(),
                address = fields.secondary.orEmpty(),
            )
        },
        responseKeys = listOf("ok", "messageId", "latitude", "longitude", "title"),
    ),
    // 原 BotGeoMiscContactRoutes.kt
    BotMiscSendSpec(
        path = "/api/bot/sendContact",
        command = "sendContact",
        kind = BotMiscSendKind.CONTACT,
        guards = listOf(
            BotMiscSendGuard(
                predicate = { RuntimeConfigService.isContactCardEnabled() },
                error = BOT_MISC_CONTACT_CARD_DISABLED,
            ),
        ),
        messageType = "TEXT",
        parse = { obj ->
            when (val parsed = parseBotSendContactFields(obj)) {
                is BotSendContactFieldsResult.Ok -> BotMiscSendParseResult.Ok(
                    BotMiscSendFields(
                        chatId = parsed.fields.chatId,
                        text = parsed.fields.contactName,
                        secondary = parsed.fields.phone,
                        userId = parsed.fields.userId,
                    ),
                )
                BotSendContactFieldsResult.MissingRequired ->
                    BotMiscSendParseResult.Missing("chatId and contact fields required")
            }
        },
        buildContent = { fields ->
            buildBotContactContent(
                contactName = fields.text.orEmpty(),
                phone = fields.secondary.orEmpty(),
                userId = fields.userId.orEmpty(),
            )
        },
        responseKeys = listOf("ok", "messageId"),
    ),
)

/** 按 [spec.responseKeys] 声明的顺序构造响应体，逐字保留各路由的字段与键序差异。 */
internal fun buildBotMiscSendResponse(
    spec: BotMiscSendSpec,
    messageId: String,
    fields: BotMiscSendFields,
): JsonObject = buildJsonObject {
    spec.responseKeys.forEach { key ->
        when (key) {
            "ok" -> put("ok", true)
            "messageId" -> put("messageId", messageId)
            "type" -> put("type", spec.messageType)
            "items" -> put("items", fields.items.size)
            "latitude" -> put("latitude", requireNotNull(fields.latitude) { "latitude required for ${spec.path}" })
            "longitude" -> put("longitude", requireNotNull(fields.longitude) { "longitude required for ${spec.path}" })
            "title" -> put("title", fields.title.orEmpty())
            else -> error("Unknown BotMiscSendSpec response key: $key (${spec.path})")
        }
    }
}

/** 统一注册 [specs] 声明的 Bot 其余 service 消息发送路由（处理体以 BotMessageFormatRoutes 的 sendCode 为模板，逐字保留差异）。 */
internal fun Route.configureBotMiscSendTableRoutes(
    specs: List<BotMiscSendSpec>,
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
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse(guard.error))
                }
            }
            val body = call.receiveBoundedTextOrEmpty()
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            val fields = when (val parsed = spec.parse(obj)) {
                is BotMiscSendParseResult.Ok -> parsed.fields
                is BotMiscSendParseResult.Missing ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
                is BotMiscSendParseResult.InvalidCoordinates ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.error))
            }
            val chatId = fields.chatId
            if (!conversationParticipantRepo.isParticipant(chatId, bot.id)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
            }
            val content = spec.buildContent(fields)
            val msgId = "bot_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val now = System.currentTimeMillis()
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
            call.respond(buildBotMiscSendResponse(spec, msgId, fields))
        }
    }
}
