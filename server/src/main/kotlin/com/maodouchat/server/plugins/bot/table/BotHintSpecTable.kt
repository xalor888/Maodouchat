package com.maodouchat.server.plugins
import com.maodouchat.server.plugins.bot.parse.BotHintChatIdResult
import com.maodouchat.server.plugins.bot.parse.parseBotHintChatId
import com.maodouchat.server.plugins.bot.parse.resolveBotHint

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.logCommand
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isChatAnimationsEnabled
import com.maodouchat.server.service.isChatFontScaleEnabled
import com.maodouchat.server.service.isChatWallpaperEnabled
import com.maodouchat.server.service.isDndEnabled
import com.maodouchat.server.service.isHapticsEnabled
import com.maodouchat.server.service.isInAppSoundsEnabled
import com.maodouchat.server.service.isNavTransitionsEnabled
import com.maodouchat.server.service.isNotificationPreviewEnabled
import com.maodouchat.server.service.isNotificationSoundEnabled
import com.maodouchat.server.service.isPqxdhPreviewEnabled
import com.maodouchat.server.service.isPushNotificationsEnabled
import com.maodouchat.server.service.isRecentsExclusionEnabled
import com.maodouchat.server.service.isRingtoneEnabled
import com.maodouchat.server.service.isScreenshotDetectEnabled
import com.maodouchat.server.service.isSealedSenderEnabled
import com.maodouchat.server.service.isSecretAutoDisappearEnabled
import com.maodouchat.server.service.isSecretChatExportBlockEnabled
import com.maodouchat.server.service.isSecretCopyBlockEnabled
import com.maodouchat.server.service.isSecretExternalLinkBlockEnabled
import com.maodouchat.server.service.isSecretForwardBlockEnabled
import com.maodouchat.server.service.isSecretLastSeenBlockEnabled
import com.maodouchat.server.service.isSecretLinkPreviewBlockEnabled
import com.maodouchat.server.service.isSecretListPreviewBlockEnabled
import com.maodouchat.server.service.isSecretMediaExportBlockEnabled
import com.maodouchat.server.service.isSecretNotifPreviewBlockEnabled
import com.maodouchat.server.service.isSecretPresenceBlockEnabled
import com.maodouchat.server.service.isSecretReactionBlockEnabled
import com.maodouchat.server.service.isSecretReadReceiptBlockEnabled
import com.maodouchat.server.service.isSecretStarBlockEnabled
import com.maodouchat.server.service.isSecretTypingBlockEnabled
import com.maodouchat.server.service.isTaskRemindersEnabled
import com.maodouchat.server.service.isUnreadPriorityEnabled
import com.maodouchat.server.service.isVideoCallEnabled
import com.maodouchat.server.service.isVoiceCallEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Bot hint 规范总表与统一表驱动注册。 */
internal data class BotHintSpec(
    val path: String,
    val enabled: () -> Boolean,
    val disabledError: String,
    val defaultHint: String,
    val contentPrefix: String,
    val sanitize: Boolean = false,
)

internal val BOT_HINT_SPEC_TABLE: List<BotHintSpec> = listOf(
    // CALL_THEME (4)
    BotHintSpec("sendVoiceCallHint", { RuntimeConfigService.isVoiceCallEnabled() }, "voice_call_disabled", "Voice call can be toggled separately from master calls", "CALL:VOICE "),
    BotHintSpec("sendVideoCallHint", { RuntimeConfigService.isVideoCallEnabled() }, "video_call_disabled", "Video call can be toggled separately from master calls", "CALL:VIDEO "),
    BotHintSpec("sendWallpaperHint", { RuntimeConfigService.isChatWallpaperEnabled() }, "chat_wallpaper_disabled", "Chat wallpaper can be toggled by admins", "THEME:WALL "),
    BotHintSpec("sendFontScaleHint", { RuntimeConfigService.isChatFontScaleEnabled() }, "chat_font_scale_disabled", "Chat font scale can be toggled by admins", "THEME:FONT "),
    // FEEL_MOTION (6)
    BotHintSpec("sendSoundscapeHint", { RuntimeConfigService.isInAppSoundsEnabled() }, "in_app_sounds_disabled", "In-app sounds can be toggled by admins", "FEEL:SOUND "),
    BotHintSpec("sendHapticsHint", { RuntimeConfigService.isHapticsEnabled() }, "haptics_disabled", "Haptics can be toggled by admins", "FEEL:HAPTIC "),
    BotHintSpec("sendMotionHint", { RuntimeConfigService.isChatAnimationsEnabled() }, "chat_animations_disabled", "Chat animations can be toggled by admins", "MOTION:CHAT "),
    BotHintSpec("sendNavHint", { RuntimeConfigService.isNavTransitionsEnabled() }, "nav_transitions_disabled", "Navigation transitions can be toggled by admins", "MOTION:NAV "),
    BotHintSpec("sendCaptureDetectHint", { RuntimeConfigService.isScreenshotDetectEnabled() }, "screenshot_detect_disabled", "Screenshot detection can be toggled by admins", "SHIELD:DETECT "),
    BotHintSpec("sendRecentsHint", { RuntimeConfigService.isRecentsExclusionEnabled() }, "recents_exclusion_disabled", "Recents exclusion can be toggled by admins", "SHIELD:RECENTS "),
    // NOTIFY (7)
    BotHintSpec("sendUnreadHint", { RuntimeConfigService.isUnreadPriorityEnabled() }, "unread_priority_disabled", "Unread priority can be toggled by admins", "NOTIFY:UNREAD "),
    BotHintSpec("sendRingtoneHint", { RuntimeConfigService.isRingtoneEnabled() }, "ringtone_disabled", "Ringtone can be toggled by admins", "NOTIFY:RING "),
    BotHintSpec("sendSoundHint", { RuntimeConfigService.isNotificationSoundEnabled() }, "notification_sound_disabled", "Notification sound can be toggled by admins", "ALERT:SOUND "),
    BotHintSpec("sendPreviewHint", { RuntimeConfigService.isNotificationPreviewEnabled() }, "notification_preview_disabled", "Notification preview can be toggled by admins", "ALERT:PREVIEW "),
    BotHintSpec("sendPushHint", { RuntimeConfigService.isPushNotificationsEnabled() }, "push_notifications_disabled", "Push notifications can be toggled by admins", "PUSH:MASTER "),
    BotHintSpec("sendTaskReminderHint", { RuntimeConfigService.isTaskRemindersEnabled() }, "task_reminders_disabled", "Task reminders can be toggled by admins", "PUSH:TASK "),
    BotHintSpec("sendDndHint", { RuntimeConfigService.isDndEnabled() }, "dnd_disabled", "Do-not-disturb windows can be toggled by admins", "QUIET:DND "),
    // SECRET_LEAK (6)
    BotHintSpec("sendSecretCopyHint", { RuntimeConfigService.isSecretCopyBlockEnabled() }, "secret_copy_block_disabled", "Secret chat copy block can be toggled by admins", "LEAK:COPY "),
    BotHintSpec("sendSecretExportHint", { RuntimeConfigService.isSecretMediaExportBlockEnabled() }, "secret_media_export_block_disabled", "Secret media export block can be toggled by admins", "LEAK:EXPORT "),
    BotHintSpec("sendSecretForwardHint", { RuntimeConfigService.isSecretForwardBlockEnabled() }, "secret_forward_block_disabled", "Secret chat forward block can be toggled by admins", "VAULT:FORWARD "),
    BotHintSpec("sendSecretChatExportHint", { RuntimeConfigService.isSecretChatExportBlockEnabled() }, "secret_chat_export_block_disabled", "Secret chat export block can be toggled by admins", "VAULT:EXPORT "),
    BotHintSpec("sendSealedSenderHint", { RuntimeConfigService.isSealedSenderEnabled() }, "sealed_sender_disabled", "Sealed sender certs hide sender metadata on delivery hops", "SEAL:CERT "),
    BotHintSpec("sendPqxdhHint", { RuntimeConfigService.isPqxdhPreviewEnabled() }, "pqxdh_preview_disabled", "PQXDH preview can be toggled by admins", "SEAL:PQXDH "),
    // SECRET_PRIVACY (11)
    BotHintSpec("sendSecretAutoDisappearHint", { RuntimeConfigService.isSecretAutoDisappearEnabled() }, "secret_auto_disappear_disabled", "Secret chats auto-enable 24h disappearing when timer is off", "MARK:AUTO24H "),
    BotHintSpec("sendSecretLinkPreviewHint", { RuntimeConfigService.isSecretLinkPreviewBlockEnabled() }, "secret_link_preview_block_disabled", "Secret chats block link previews to avoid external fetches", "LINK:PREVIEW "),
    BotHintSpec("sendSecretExternalLinkHint", { RuntimeConfigService.isSecretExternalLinkBlockEnabled() }, "secret_external_link_block_disabled", "Secret chats can block opening external links", "LINK:EXTERNAL "),
    BotHintSpec("sendSecretNotifPreviewHint", { RuntimeConfigService.isSecretNotifPreviewBlockEnabled() }, "secret_notif_preview_block_disabled", "Secret chat notifications hide sender and body previews", "NOTIFY:SECRET "),
    BotHintSpec("sendSecretListPreviewHint", { RuntimeConfigService.isSecretListPreviewBlockEnabled() }, "secret_list_preview_block_disabled", "Secret chats hide message previews in the chat list", "NOTIFY:LIST "),
    BotHintSpec("sendSecretReactionHint", { RuntimeConfigService.isSecretReactionBlockEnabled() }, "secret_reaction_block_disabled", "Secret chats block reactions to reduce metadata leaks", "META:REACT ", sanitize = true),
    BotHintSpec("sendSecretStarHint", { RuntimeConfigService.isSecretStarBlockEnabled() }, "secret_star_block_disabled", "Secret chats block starring to avoid cloud-side favorites metadata", "META:STAR ", sanitize = true),
    BotHintSpec("sendSecretTypingHint", { RuntimeConfigService.isSecretTypingBlockEnabled() }, "secret_typing_block_disabled", "Secret chats block typing indicators to avoid presence side-channel", "META:TYPING ", sanitize = true),
    BotHintSpec("sendSecretReadReceiptHint", { RuntimeConfigService.isSecretReadReceiptBlockEnabled() }, "secret_read_receipt_block_disabled", "Secret chats block read receipts to avoid observation side-channel", "META:READ ", sanitize = true),
    BotHintSpec("sendSecretPresenceHint", { RuntimeConfigService.isSecretPresenceBlockEnabled() }, "secret_presence_block_disabled", "Secret chats block presence/online to avoid online side-channel", "META:PRESENCE ", sanitize = true),
    BotHintSpec("sendSecretLastSeenHint", { RuntimeConfigService.isSecretLastSeenBlockEnabled() }, "secret_last_seen_block_disabled", "Secret chats block last seen to avoid observation side-channel", "META:LASTSEEN ", sanitize = true),
)

internal fun Route.configureBotHintSpecTableRoutes(
    specs: List<BotHintSpec>,
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    botRateLimiter: BoundedRateLimiter,
    json: Json,
) {
    specs.forEach { spec ->
        post("/api/bot/${spec.path}") {
            val bot = call.requireRateLimitedBot(botRateLimiter) ?: return@post
            if (!spec.enabled()) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse(spec.disabledError))
                return@post
            }
            val body = call.receiveBoundedTextOrEmpty()
            val request = call.requireJsonObjectOr400(body) ?: return@post
            val chatId = when (val parsed = parseBotHintChatId(request)) {
                is BotHintChatIdResult.Ok -> parsed.chatId
                BotHintChatIdResult.Invalid ->
                    return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("chatId required"))
            }
            if (!participantRepository.isParticipant(chatId, bot.id)) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("bot not in chat"))
                return@post
            }
            val hint = resolveBotHint(request, spec.sanitize, spec.defaultHint)
            val content = spec.contentPrefix + hint
            val messageId = "bot_" + UUID.randomUUID().toString().replace("-", "").take(16)
            val now = System.currentTimeMillis()
            val message = runCatchingBotPublish {
                publishBotServiceMessage(
                    userRepository = userRepository,
                    participantRepository = participantRepository,
                    serviceMessageRepository = serviceMessageRepository,
                    json = json,
                    botId = bot.id,
                    chatId = chatId,
                    messageId = messageId,
                    content = content,
                    timestamp = now,
                    type = "SYSTEM",
                )
            }.getOrNull()
            if (message == null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("send failed"))
                return@post
            }
            BotRepository.logCommand(bot.id, chatId, null, spec.path)
            call.respond(buildJsonObject {
                put("ok", true)
                put("messageId", messageId)
                put("type", "SYSTEM")
            })
        }
    }
}
