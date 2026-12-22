package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_RUNTIME_FLAG_PROJECTION_ROUTES
import com.maodouchat.server.plugins.BotRouteKind
import com.maodouchat.server.plugins.SUPPORTED_BOT_RUNTIME_FLAGS
import com.maodouchat.server.plugins.buildBotRoutePayload
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BotStatusProjectionTableTest {

    // Exact flag sequence copied verbatim from BotPresentationStatusQueryFeaturesRoutes.kt (61 flags).
    private val expectedFeatureMatrixFlags = listOf(
        "chatPinEnabled",
        "markedUnreadEnabled",
        "chatMuteEnabled",
        "disappearingMessagesEnabled",
        "chatLockEnabled",
        "messageEditEnabled",
        "messagePinEnabled",
        "messageRevokeEnabled",
        "pollsEnabled",
        "appLockEnabled",
        "chatDraftsEnabled",
        "groupInvitesEnabled",
        "mentionsEnabled",
        "nudgeEnabled",
        "safetyCodeEnabled",
        "qrCodeEnabled",
        "contactCardEnabled",
        "spoilerMediaEnabled",
        "autoDownloadEnabled",
        "staticLocationEnabled",
        "fileShareEnabled",
        "secretChatEnabled",
        "screenSecureRuntimeEnabled",
        "imageSendEnabled",
        "videoSendEnabled",
        "gifSendEnabled",
        "blindWatermarkEnabled",
        "voiceCallEnabled",
        "videoCallEnabled",
        "chatWallpaperEnabled",
        "chatFontScaleEnabled",
        "unreadPriorityEnabled",
        "ringtoneEnabled",
        "notificationSoundEnabled",
        "notificationPreviewEnabled",
        "pushNotificationsEnabled",
        "taskRemindersEnabled",
        "dndEnabled",
        "inAppSoundsEnabled",
        "hapticsEnabled",
        "chatAnimationsEnabled",
        "navTransitionsEnabled",
        "screenshotDetectEnabled",
        "recentsExclusionEnabled",
        "secretCopyBlockEnabled",
        "secretMediaExportBlockEnabled",
        "secretForwardBlockEnabled",
        "secretChatExportBlockEnabled",
        "secretAutoDisappearEnabled",
        "secretLinkPreviewBlockEnabled",
        "secretExternalLinkBlockEnabled",
        "secretNotifPreviewBlockEnabled",
        "secretListPreviewBlockEnabled",
        "secretReactionBlockEnabled",
        "secretStarBlockEnabled",
        "chatArchiveEnabled",
        "nearbyEnabled",
        "postsEnabled",
        "blockReportEnabled",
        "markdownEnabled",
        "groupPlayEnabled",
    )

    // Exact flag sequence copied verbatim from BotPresentationStatusQueryStatusRoutes.kt (62 flags).
    private val expectedPublicStatusFlags = listOf(
        "postsEnabled",
        "blockReportEnabled",
        "chatArchiveEnabled",
        "nearbyEnabled",
        "chatPinEnabled",
        "markedUnreadEnabled",
        "chatMuteEnabled",
        "disappearingMessagesEnabled",
        "chatLockEnabled",
        "messageEditEnabled",
        "messagePinEnabled",
        "messageRevokeEnabled",
        "pollsEnabled",
        "appLockEnabled",
        "chatDraftsEnabled",
        "groupInvitesEnabled",
        "mentionsEnabled",
        "nudgeEnabled",
        "safetyCodeEnabled",
        "qrCodeEnabled",
        "contactCardEnabled",
        "spoilerMediaEnabled",
        "autoDownloadEnabled",
        "staticLocationEnabled",
        "fileShareEnabled",
        "secretChatEnabled",
        "screenSecureRuntimeEnabled",
        "imageSendEnabled",
        "videoSendEnabled",
        "gifSendEnabled",
        "blindWatermarkEnabled",
        "voiceCallEnabled",
        "videoCallEnabled",
        "chatWallpaperEnabled",
        "chatFontScaleEnabled",
        "unreadPriorityEnabled",
        "ringtoneEnabled",
        "notificationSoundEnabled",
        "notificationPreviewEnabled",
        "pushNotificationsEnabled",
        "taskRemindersEnabled",
        "dndEnabled",
        "inAppSoundsEnabled",
        "hapticsEnabled",
        "chatAnimationsEnabled",
        "navTransitionsEnabled",
        "screenshotDetectEnabled",
        "recentsExclusionEnabled",
        "secretCopyBlockEnabled",
        "secretMediaExportBlockEnabled",
        "secretForwardBlockEnabled",
        "secretChatExportBlockEnabled",
        "secretAutoDisappearEnabled",
        "secretLinkPreviewBlockEnabled",
        "secretExternalLinkBlockEnabled",
        "secretNotifPreviewBlockEnabled",
        "secretListPreviewBlockEnabled",
        "secretReactionBlockEnabled",
        "secretStarBlockEnabled",
        "markdownEnabled",
        "friendRequestsEnabled",
        "chatFoldersEnabled",
    )

    @Test
    fun `getFeatureMatrix and getPublicStatus preserve exact legacy flag lists and order`() {
        val byCommand = BOT_RUNTIME_FLAG_PROJECTION_ROUTES.associateBy { it.command }
        val featureMatrix = assertNotNull(byCommand["getFeatureMatrix"], "Missing getFeatureMatrix spec")
        val publicStatus = assertNotNull(byCommand["getPublicStatus"], "Missing getPublicStatus spec")

        assertEquals(61, expectedFeatureMatrixFlags.size)
        assertEquals(62, expectedPublicStatusFlags.size)

        assertEquals(HttpMethod.Get, featureMatrix.method)
        assertEquals("/api/bot/getFeatureMatrix", featureMatrix.path)
        assertEquals(BotRouteKind.FLAG_PROJECTION, featureMatrix.kind)
        assertEquals(expectedFeatureMatrixFlags, featureMatrix.flagNames)

        assertEquals(HttpMethod.Get, publicStatus.method)
        assertEquals("/api/bot/getPublicStatus", publicStatus.path)
        assertEquals(BotRouteKind.FLAG_PROJECTION, publicStatus.kind)
        assertEquals(expectedPublicStatusFlags, publicStatus.flagNames)

        assertTrue("chatFoldersEnabled" in publicStatus.flagNames)
        assertFalse("chatFoldersEnabled" in featureMatrix.flagNames)
    }

    @Test
    fun `every flag in getFeatureMatrix and getPublicStatus is supported by readBotRuntimeFlag`() {
        val byCommand = BOT_RUNTIME_FLAG_PROJECTION_ROUTES.associateBy { it.command }
        listOf("getFeatureMatrix", "getPublicStatus").forEach { command ->
            val spec = assertNotNull(byCommand[command], "Missing $command spec")
            val missing = spec.flagNames.filterNot { it in SUPPORTED_BOT_RUNTIME_FLAGS }
            assertEquals(emptyList(), missing, "Unsupported flags in $command: $missing")
        }
    }

    @Test
    fun `buildBotRoutePayload preserves ok first flagNames middle and serverTime last`() {
        val byCommand = BOT_RUNTIME_FLAG_PROJECTION_ROUTES.associateBy { it.command }
        val now = 123L
        listOf("getFeatureMatrix" to expectedFeatureMatrixFlags, "getPublicStatus" to expectedPublicStatusFlags)
            .forEach { (command, expectedFlags) ->
                val spec = assertNotNull(byCommand[command], "Missing $command spec")
                val payloadTrue = buildBotRoutePayload(spec, "bot_x", serverTime = now, flagReader = { true })
                val expectedKeys = listOf("ok") + expectedFlags + listOf("serverTime")
                assertEquals(expectedKeys, payloadTrue.keys.toList(), "Key order mismatch for $command")
                assertEquals(true, (payloadTrue["ok"] as JsonPrimitive).booleanOrNull, command)
                assertEquals(now, (payloadTrue["serverTime"] as JsonPrimitive).longOrNull, command)
                expectedFlags.forEach { flag ->
                    assertEquals(true, (payloadTrue[flag] as JsonPrimitive).booleanOrNull, "$command:$flag")
                }

                val stubReader: (String) -> Boolean = { name -> name.length % 2 == 0 }
                val payloadMixed = buildBotRoutePayload(spec, "bot_x", serverTime = now, flagReader = stubReader)
                assertEquals(expectedKeys, payloadMixed.keys.toList(), "Mixed key order mismatch for $command")
                expectedFlags.forEach { flag ->
                    assertEquals(stubReader(flag), (payloadMixed[flag] as JsonPrimitive).booleanOrNull, "$command:$flag")
                }
            }
    }
}
