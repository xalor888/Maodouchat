package com.maodouchat.server.bot

import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.plugins.BOT_SELF_INFO_TABLE
import com.maodouchat.server.plugins.BotSelfInfoContext
import com.maodouchat.server.plugins.BotSelfInfoSpec
import com.maodouchat.server.plugins.buildBotSelfInfoPayload
import com.maodouchat.server.repository.BotCommandDef
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * **字段顺序等价性契约**：三条 Bot 自述路由改为表驱动后，响应 JSON 的键顺序必须与手写时代**逐项一致**。
 *
 * 期望列表逐字抄自改造前的 `HEAD` 源码：
 * - `/api/bot/me` ← 原 `BotInfoProfileRoutes.kt`（92 个键）
 * - `/api/bot/getMe` / `/api/bot/health` ← 原 `BotPollEditInfoRoutes.kt`（11 / 6 个键）
 *
 * 手写 put 顺序 = JSON 键序，客户端/快照比对可能依赖它，因此这里用硬编码顺序锁死。
 */
class BotSelfInfoFieldOrderContractTest {

    private val bot = BotDto(
        id = "bot_order",
        ownerUserId = "u1",
        name = "Order Bot",
        username = "order_bot",
        description = null,
        tokenPrefix = "mdc_test",
        webhookUrl = null,
        commandsJson = null,
        enabled = true,
        createdAt = 1L,
        updatedAt = 2L,
    )

    private fun ctx(commands: List<BotCommandDef> = emptyList()) = BotSelfInfoContext(
        bot = bot,
        serverTime = 123456789L,
        commands = commands,
        pendingUpdateCount = 7L,
    )

    private fun spec(path: String): BotSelfInfoSpec =
        BOT_SELF_INFO_TABLE.single { it.path == path }

    @Test
    fun `me keeps the exact legacy key order`() {
        val keys = buildBotSelfInfoPayload(spec("/api/bot/me"), ctx()).keys.toList()
        assertEquals(ME_KEYS, keys)
    }

    @Test
    fun `getMe keeps the exact legacy key order`() {
        val keys = buildBotSelfInfoPayload(spec("/api/bot/getMe"), ctx()).keys.toList()
        assertEquals(GET_ME_KEYS, keys)
    }

    @Test
    fun `health keeps the exact legacy key order`() {
        val keys = buildBotSelfInfoPayload(spec("/api/bot/health"), ctx()).keys.toList()
        assertEquals(HEALTH_KEYS, keys)
    }

    private companion object {
        val ME_KEYS: List<String> = listOf(
            "id",
            "name",
            "username",
            "description",
            "enabled",
            "webhookUrl",
            "commands",
            "canJoinGroups",
            "supportsInline",
            "canSendDocuments",
            "canSendVoice",
            "canReadGroupHistory",
            "mediaUploadEnabled",
            "groupPlayEnabled",
            "callsEnabled",
            "scheduledMessagesEnabled",
            "viewOnceEnabled",
            "liveLocationEnabled",
            "markdownEnabled",
            "typingIndicatorsEnabled",
            "readReceiptsEnabled",
            "presenceEnabled",
            "messageStarringEnabled",
            "chatExportEnabled",
            "messageForwardingEnabled",
            "globalSearchEnabled",
            "friendRequestsEnabled",
            "chatFoldersEnabled",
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
            "reactionsEnabled",
            "stickersEnabled",
            "silentSendEnabled",
        )

        val GET_ME_KEYS: List<String> = listOf(
            "ok",
            "id",
            "name",
            "username",
            "description",
            "enabled",
            "webhookUrl",
            "commands",
            "markdownEnabled",
            "typingIndicatorsEnabled",
            "mediaUploadEnabled",
        )

        val HEALTH_KEYS: List<String> = listOf(
            "ok",
            "botId",
            "enabled",
            "pendingUpdateCount",
            "webhookConfigured",
            "serverTime",
        )
    }
}
