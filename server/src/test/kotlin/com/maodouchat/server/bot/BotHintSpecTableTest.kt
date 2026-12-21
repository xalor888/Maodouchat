package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_HINT_SPEC_TABLE
import com.maodouchat.server.plugins.BotHintSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class BotHintSpecTableTest {

    private data class ExpectedSpec(
        val path: String,
        val disabledError: String,
        val defaultHint: String,
        val contentPrefix: String,
        val sanitize: Boolean = false,
    )

    private val expectedCallTheme = listOf(
        ExpectedSpec("sendVoiceCallHint", "voice_call_disabled", "Voice call can be toggled separately from master calls", "CALL:VOICE "),
        ExpectedSpec("sendVideoCallHint", "video_call_disabled", "Video call can be toggled separately from master calls", "CALL:VIDEO "),
        ExpectedSpec("sendWallpaperHint", "chat_wallpaper_disabled", "Chat wallpaper can be toggled by admins", "THEME:WALL "),
        ExpectedSpec("sendFontScaleHint", "chat_font_scale_disabled", "Chat font scale can be toggled by admins", "THEME:FONT "),
    )

    private val expectedFeelMotion = listOf(
        ExpectedSpec("sendSoundscapeHint", "in_app_sounds_disabled", "In-app sounds can be toggled by admins", "FEEL:SOUND "),
        ExpectedSpec("sendHapticsHint", "haptics_disabled", "Haptics can be toggled by admins", "FEEL:HAPTIC "),
        ExpectedSpec("sendMotionHint", "chat_animations_disabled", "Chat animations can be toggled by admins", "MOTION:CHAT "),
        ExpectedSpec("sendNavHint", "nav_transitions_disabled", "Navigation transitions can be toggled by admins", "MOTION:NAV "),
        ExpectedSpec("sendCaptureDetectHint", "screenshot_detect_disabled", "Screenshot detection can be toggled by admins", "SHIELD:DETECT "),
        ExpectedSpec("sendRecentsHint", "recents_exclusion_disabled", "Recents exclusion can be toggled by admins", "SHIELD:RECENTS "),
    )

    private val expectedNotify = listOf(
        ExpectedSpec("sendUnreadHint", "unread_priority_disabled", "Unread priority can be toggled by admins", "NOTIFY:UNREAD "),
        ExpectedSpec("sendRingtoneHint", "ringtone_disabled", "Ringtone can be toggled by admins", "NOTIFY:RING "),
        ExpectedSpec("sendSoundHint", "notification_sound_disabled", "Notification sound can be toggled by admins", "ALERT:SOUND "),
        ExpectedSpec("sendPreviewHint", "notification_preview_disabled", "Notification preview can be toggled by admins", "ALERT:PREVIEW "),
        ExpectedSpec("sendPushHint", "push_notifications_disabled", "Push notifications can be toggled by admins", "PUSH:MASTER "),
        ExpectedSpec("sendTaskReminderHint", "task_reminders_disabled", "Task reminders can be toggled by admins", "PUSH:TASK "),
        ExpectedSpec("sendDndHint", "dnd_disabled", "Do-not-disturb windows can be toggled by admins", "QUIET:DND "),
    )

    private val expectedSecretLeak = listOf(
        ExpectedSpec("sendSecretCopyHint", "secret_copy_block_disabled", "Secret chat copy block can be toggled by admins", "LEAK:COPY "),
        ExpectedSpec("sendSecretExportHint", "secret_media_export_block_disabled", "Secret media export block can be toggled by admins", "LEAK:EXPORT "),
        ExpectedSpec("sendSecretForwardHint", "secret_forward_block_disabled", "Secret chat forward block can be toggled by admins", "VAULT:FORWARD "),
        ExpectedSpec("sendSecretChatExportHint", "secret_chat_export_block_disabled", "Secret chat export block can be toggled by admins", "VAULT:EXPORT "),
        ExpectedSpec("sendSealedSenderHint", "sealed_sender_disabled", "Sealed sender certs hide sender metadata on delivery hops", "SEAL:CERT "),
        ExpectedSpec("sendPqxdhHint", "pqxdh_preview_disabled", "PQXDH preview can be toggled by admins", "SEAL:PQXDH "),
    )

    private val expectedSecretPrivacy = listOf(
        ExpectedSpec("sendSecretAutoDisappearHint", "secret_auto_disappear_disabled", "Secret chats auto-enable 24h disappearing when timer is off", "MARK:AUTO24H "),
        ExpectedSpec("sendSecretLinkPreviewHint", "secret_link_preview_block_disabled", "Secret chats block link previews to avoid external fetches", "LINK:PREVIEW "),
        ExpectedSpec("sendSecretExternalLinkHint", "secret_external_link_block_disabled", "Secret chats can block opening external links", "LINK:EXTERNAL "),
        ExpectedSpec("sendSecretNotifPreviewHint", "secret_notif_preview_block_disabled", "Secret chat notifications hide sender and body previews", "NOTIFY:SECRET "),
        ExpectedSpec("sendSecretListPreviewHint", "secret_list_preview_block_disabled", "Secret chats hide message previews in the chat list", "NOTIFY:LIST "),
        ExpectedSpec("sendSecretReactionHint", "secret_reaction_block_disabled", "Secret chats block reactions to reduce metadata leaks", "META:REACT ", sanitize = true),
        ExpectedSpec("sendSecretStarHint", "secret_star_block_disabled", "Secret chats block starring to avoid cloud-side favorites metadata", "META:STAR ", sanitize = true),
        ExpectedSpec("sendSecretTypingHint", "secret_typing_block_disabled", "Secret chats block typing indicators to avoid presence side-channel", "META:TYPING ", sanitize = true),
        ExpectedSpec("sendSecretReadReceiptHint", "secret_read_receipt_block_disabled", "Secret chats block read receipts to avoid observation side-channel", "META:READ ", sanitize = true),
        ExpectedSpec("sendSecretPresenceHint", "secret_presence_block_disabled", "Secret chats block presence/online to avoid online side-channel", "META:PRESENCE ", sanitize = true),
        ExpectedSpec("sendSecretLastSeenHint", "secret_last_seen_block_disabled", "Secret chats block last seen to avoid observation side-channel", "META:LASTSEEN ", sanitize = true),
    )

    private val allExpected = expectedCallTheme +
        expectedFeelMotion +
        expectedNotify +
        expectedSecretLeak +
        expectedSecretPrivacy

    @Test
    fun `table size equals sum of five original groups and paths are unique`() {
        assertEquals(4, expectedCallTheme.size)
        assertEquals(6, expectedFeelMotion.size)
        assertEquals(7, expectedNotify.size)
        assertEquals(6, expectedSecretLeak.size)
        assertEquals(11, expectedSecretPrivacy.size)
        assertEquals(34, allExpected.size)
        assertEquals(34, BOT_HINT_SPEC_TABLE.size)

        val paths = BOT_HINT_SPEC_TABLE.map(BotHintSpec::path)
        assertEquals(paths.size, paths.toSet().size, "BOT_HINT_SPEC_TABLE contains duplicate paths")
    }

    @Test
    fun `every spec matches original contract fields and has non-null enabled predicate`() {
        assertEquals(allExpected.size, BOT_HINT_SPEC_TABLE.size)
        allExpected.zip(BOT_HINT_SPEC_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.disabledError, actual.disabledError, "disabledError mismatch for ${expected.path}")
            assertEquals(expected.defaultHint, actual.defaultHint, "defaultHint mismatch for ${expected.path}")
            assertEquals(expected.contentPrefix, actual.contentPrefix, "contentPrefix mismatch for ${expected.path}")
            assertEquals(expected.sanitize, actual.sanitize, "sanitize mismatch for ${expected.path}")
            assertNotNull(actual.enabled as (() -> Boolean)?, "enabled predicate must not be null for ${expected.path}")
        }
    }

    @Test
    fun `five groups appear in exact original relative order`() {
        val paths = BOT_HINT_SPEC_TABLE.map(BotHintSpec::path)
        assertEquals(expectedCallTheme.map(ExpectedSpec::path), paths.subList(0, 4))
        assertEquals(expectedFeelMotion.map(ExpectedSpec::path), paths.subList(4, 10))
        assertEquals(expectedNotify.map(ExpectedSpec::path), paths.subList(10, 17))
        assertEquals(expectedSecretLeak.map(ExpectedSpec::path), paths.subList(17, 23))
        assertEquals(expectedSecretPrivacy.map(ExpectedSpec::path), paths.subList(23, 34))
    }
}
