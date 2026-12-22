package com.maodouchat.server.plugins

import com.maodouchat.server.model.*
import com.maodouchat.server.repository.*
import com.maodouchat.server.service.isMessageStarringEnabled
import io.ktor.http.*
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 杂项写操作（clearCommands / starMessage；sendChecklist 已收敛至 `BOT_MISC_SEND_TABLE`）。 */
internal fun Route.configureBotChatMiscWriteRoutes(
    serviceMessageRepo: ServiceMessageRepository,
    starMessageRepo: StarMessageRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    botSendRateLimiter: BoundedRateLimiter,
) {

    post("/api/bot/clearCommands") {
        val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
        val cleared = com.maodouchat.server.repository.BotRepository.setMyCommands(bot.id, emptyList())
            ?: return@post call.respondBotUnavailable()
        com.maodouchat.server.repository.BotRepository.logCommand(bot.id, null, null, "clearCommands")
        call.respond(
            buildJsonObject {
                put("ok", true)
                putJsonElement("commands", cleared)
                put("count", cleared.size)
            }
        )
    }

    post("/api/bot/starMessage") {
        val bot = call.requireRateLimitedBot(botSendRateLimiter) ?: return@post
        if (!com.maodouchat.server.service.RuntimeConfigService.isMessageStarringEnabled()) {
            return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("starring_disabled"))
        }
        val body = call.receiveBoundedTextOrEmpty()
        val obj = call.requireJsonObjectOr400(body) ?: return@post
        val fields = when (val parsed = parseBotStarMessageFields(obj)) {
            is BotStarMessageFieldsResult.Ok -> parsed.fields
            BotStarMessageFieldsResult.MissingRequired ->
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("messageId required"))
        }
        val messageId = fields.messageId
        val msg = serviceMessageRepo.metadata(messageId)
            ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("message not found"))
        if (!conversationParticipantRepo.isParticipant(msg.chatId, bot.id)) {
            return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
        }
        val starred = starMessageRepo.toggleStar(
            userId = bot.id,
            messageId = messageId,
            requireBotDeliverable = true
        )
            ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("cannot star"))
        com.maodouchat.server.repository.BotRepository.logCommand(bot.id, msg.chatId, messageId, "starMessage")
        call.respond(
        buildJsonObject {
put("ok", true)
put("messageId", messageId)
put("starred", starred)
        }
    )
    }
}
