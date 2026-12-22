package com.maodouchat.server.plugins

import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isAiEnabled
import com.maodouchat.server.service.isAppLockEnabled
import com.maodouchat.server.service.isAutoDownloadEnabled
import com.maodouchat.server.service.isBlindWatermarkEnabled
import com.maodouchat.server.service.isBlockReportEnabled
import com.maodouchat.server.service.isCallsEnabled
import com.maodouchat.server.service.isCaptureAlertEnabled
import com.maodouchat.server.service.isChatAnimationsEnabled
import com.maodouchat.server.service.isChatArchiveEnabled
import com.maodouchat.server.service.isChatDraftsEnabled
import com.maodouchat.server.service.isChatFoldersEnabled
import com.maodouchat.server.service.isChatFontScaleEnabled
import com.maodouchat.server.service.isChatLockEnabled
import com.maodouchat.server.service.isChatMuteEnabled
import com.maodouchat.server.service.isChatPinEnabled
import com.maodouchat.server.service.isChatWallpaperEnabled
import com.maodouchat.server.service.isContactCardEnabled
import com.maodouchat.server.service.isDisappearingMessagesEnabled
import com.maodouchat.server.service.isDndEnabled
import com.maodouchat.server.service.isFileShareEnabled
import com.maodouchat.server.service.isFriendRequestsEnabled
import com.maodouchat.server.service.isGifSendEnabled
import com.maodouchat.server.service.isGroupInvitesEnabled
import com.maodouchat.server.service.isGroupPlayEnabled
import com.maodouchat.server.service.isHapticsEnabled
import com.maodouchat.server.service.isImageSendEnabled
import com.maodouchat.server.service.isInAppSoundsEnabled
import com.maodouchat.server.service.isLinkPreviewEnabled
import com.maodouchat.server.service.isLiveLocationEnabled
import com.maodouchat.server.service.isMarkdownEnabled
import com.maodouchat.server.service.isMarkedUnreadEnabled
import com.maodouchat.server.service.isMediaUploadEnabled
import com.maodouchat.server.service.isMentionsEnabled
import com.maodouchat.server.service.isMessageEditEnabled
import com.maodouchat.server.service.isMessageForwardingEnabled
import com.maodouchat.server.service.isMessagePinEnabled
import com.maodouchat.server.service.isMessageRevokeEnabled
import com.maodouchat.server.service.isMessageStarringEnabled
import com.maodouchat.server.service.isNavTransitionsEnabled
import com.maodouchat.server.service.isNearbyEnabled
import com.maodouchat.server.service.isNotificationPreviewEnabled
import com.maodouchat.server.service.isNotificationSoundEnabled
import com.maodouchat.server.service.isNudgeEnabled
import com.maodouchat.server.service.isPollsEnabled
import com.maodouchat.server.service.isPostsEnabled
import com.maodouchat.server.service.isPqxdhPreviewEnabled
import com.maodouchat.server.service.isPresenceEnabled
import com.maodouchat.server.service.isPushNotificationsEnabled
import com.maodouchat.server.service.isQrCodeEnabled
import com.maodouchat.server.service.isReactionsEnabled
import com.maodouchat.server.service.isReadReceiptsEnabled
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
import com.maodouchat.server.service.isSpoilerMediaEnabled
import com.maodouchat.server.service.isStaticLocationEnabled
import com.maodouchat.server.service.isStickersEnabled
import com.maodouchat.server.service.isTaskRemindersEnabled
import com.maodouchat.server.service.isTypingIndicatorsEnabled
import com.maodouchat.server.service.isUnreadPriorityEnabled
import com.maodouchat.server.service.isVideoCallEnabled
import com.maodouchat.server.service.isVideoSendEnabled
import com.maodouchat.server.service.isViewOnceEnabled
import com.maodouchat.server.service.isVoiceCallEnabled
import io.ktor.server.routing.Route

/** Runtime-flag projections backed by the unified declarative bot route table. */
internal fun Route.configureBotRuntimeFlagProjectionRoutes(botRateLimiter: BoundedRateLimiter) {
    configureBotRouteTable(BOT_RUNTIME_FLAG_PROJECTION_ROUTES, botRateLimiter)
}

internal val BOT_CORE_FLAGS = listOf(
    "chatArchiveEnabled", "nearbyEnabled", "chatPinEnabled", "markedUnreadEnabled",
    "chatMuteEnabled", "disappearingMessagesEnabled", "chatLockEnabled", "messageEditEnabled",
    "messagePinEnabled", "messageRevokeEnabled", "pollsEnabled", "appLockEnabled",
    "chatDraftsEnabled", "groupInvitesEnabled", "mentionsEnabled", "nudgeEnabled",
    "safetyCodeEnabled", "qrCodeEnabled", "contactCardEnabled", "spoilerMediaEnabled",
    "autoDownloadEnabled", "staticLocationEnabled", "fileShareEnabled", "secretChatEnabled",
    "screenSecureRuntimeEnabled", "imageSendEnabled", "videoSendEnabled", "gifSendEnabled",
    "blindWatermarkEnabled", "voiceCallEnabled", "videoCallEnabled", "chatWallpaperEnabled",
    "chatFontScaleEnabled", "unreadPriorityEnabled", "ringtoneEnabled", "notificationSoundEnabled",
    "notificationPreviewEnabled", "pushNotificationsEnabled", "taskRemindersEnabled", "dndEnabled",
    "inAppSoundsEnabled", "hapticsEnabled", "chatAnimationsEnabled", "navTransitionsEnabled",
    "screenshotDetectEnabled", "recentsExclusionEnabled", "secretCopyBlockEnabled",
    "secretMediaExportBlockEnabled", "secretForwardBlockEnabled", "secretChatExportBlockEnabled",
    "secretAutoDisappearEnabled", "secretLinkPreviewBlockEnabled", "secretExternalLinkBlockEnabled",
    "secretNotifPreviewBlockEnabled", "secretListPreviewBlockEnabled", "secretReactionBlockEnabled",
    "secretStarBlockEnabled",
)

private val BOT_RUNTIME_FLAG_READERS: Map<String, () -> Boolean> = mapOf(
    "aiEnabled" to { RuntimeConfigService.isAiEnabled() },
    "appLockEnabled" to { RuntimeConfigService.isAppLockEnabled() },
    "autoDownloadEnabled" to { RuntimeConfigService.isAutoDownloadEnabled() },
    "blindWatermarkEnabled" to { RuntimeConfigService.isBlindWatermarkEnabled() },
    "blockReportEnabled" to { RuntimeConfigService.isBlockReportEnabled() },
    "callsEnabled" to { RuntimeConfigService.isCallsEnabled() },
    "captureAlertEnabled" to { RuntimeConfigService.isCaptureAlertEnabled() },
    "chatAnimationsEnabled" to { RuntimeConfigService.isChatAnimationsEnabled() },
    "chatArchiveEnabled" to { RuntimeConfigService.isChatArchiveEnabled() },
    "chatDraftsEnabled" to { RuntimeConfigService.isChatDraftsEnabled() },
    "chatFoldersEnabled" to { RuntimeConfigService.isChatFoldersEnabled() },
    "chatFontScaleEnabled" to { RuntimeConfigService.isChatFontScaleEnabled() },
    "chatLockEnabled" to { RuntimeConfigService.isChatLockEnabled() },
    "chatMuteEnabled" to { RuntimeConfigService.isChatMuteEnabled() },
    "chatPinEnabled" to { RuntimeConfigService.isChatPinEnabled() },
    "chatWallpaperEnabled" to { RuntimeConfigService.isChatWallpaperEnabled() },
    "contactCardEnabled" to { RuntimeConfigService.isContactCardEnabled() },
    "disappearingMessagesEnabled" to { RuntimeConfigService.isDisappearingMessagesEnabled() },
    "dndEnabled" to { RuntimeConfigService.isDndEnabled() },
    "fileShareEnabled" to { RuntimeConfigService.isFileShareEnabled() },
    "friendRequestsEnabled" to { RuntimeConfigService.isFriendRequestsEnabled() },
    "gifSendEnabled" to { RuntimeConfigService.isGifSendEnabled() },
    "groupInvitesEnabled" to { RuntimeConfigService.isGroupInvitesEnabled() },
    "groupPlayEnabled" to { RuntimeConfigService.isGroupPlayEnabled() },
    "hapticsEnabled" to { RuntimeConfigService.isHapticsEnabled() },
    "imageSendEnabled" to { RuntimeConfigService.isImageSendEnabled() },
    "inAppSoundsEnabled" to { RuntimeConfigService.isInAppSoundsEnabled() },
    "linkPreviewEnabled" to { RuntimeConfigService.isLinkPreviewEnabled() },
    "liveLocationEnabled" to { RuntimeConfigService.isLiveLocationEnabled() },
    "markdownEnabled" to { RuntimeConfigService.isMarkdownEnabled() },
    "markedUnreadEnabled" to { RuntimeConfigService.isMarkedUnreadEnabled() },
    "mediaUploadEnabled" to { RuntimeConfigService.isMediaUploadEnabled() },
    "mentionsEnabled" to { RuntimeConfigService.isMentionsEnabled() },
    "messageEditEnabled" to { RuntimeConfigService.isMessageEditEnabled() },
    "messageForwardingEnabled" to { RuntimeConfigService.isMessageForwardingEnabled() },
    "messagePinEnabled" to { RuntimeConfigService.isMessagePinEnabled() },
    "messageRevokeEnabled" to { RuntimeConfigService.isMessageRevokeEnabled() },
    "messageStarringEnabled" to { RuntimeConfigService.isMessageStarringEnabled() },
    "navTransitionsEnabled" to { RuntimeConfigService.isNavTransitionsEnabled() },
    "nearbyEnabled" to { RuntimeConfigService.isNearbyEnabled() },
    "notificationPreviewEnabled" to { RuntimeConfigService.isNotificationPreviewEnabled() },
    "notificationSoundEnabled" to { RuntimeConfigService.isNotificationSoundEnabled() },
    "nudgeEnabled" to { RuntimeConfigService.isNudgeEnabled() },
    "pollsEnabled" to { RuntimeConfigService.isPollsEnabled() },
    "postsEnabled" to { RuntimeConfigService.isPostsEnabled() },
    "pqxdhPreview" to { RuntimeConfigService.isPqxdhPreviewEnabled() },
    "presenceEnabled" to { RuntimeConfigService.isPresenceEnabled() },
    "pushNotificationsEnabled" to { RuntimeConfigService.isPushNotificationsEnabled() },
    "qrCodeEnabled" to { RuntimeConfigService.isQrCodeEnabled() },
    "reactionsEnabled" to { RuntimeConfigService.isReactionsEnabled() },
    "readReceiptsEnabled" to { RuntimeConfigService.isReadReceiptsEnabled() },
    "recentsExclusionEnabled" to { RuntimeConfigService.isRecentsExclusionEnabled() },
    "ringtoneEnabled" to { RuntimeConfigService.isRingtoneEnabled() },
    "safetyCodeEnabled" to { RuntimeConfigService.isSafetyCodeEnabled() },
    "screenSecureRuntimeEnabled" to { RuntimeConfigService.isScreenSecureRuntimeEnabled() },
    "screenshotDetectEnabled" to { RuntimeConfigService.isScreenshotDetectEnabled() },
    "sealedSenderEnabled" to { RuntimeConfigService.isSealedSenderEnabled() },
    "secretAutoDisappearEnabled" to { RuntimeConfigService.isSecretAutoDisappearEnabled() },
    "secretChatEnabled" to { RuntimeConfigService.isSecretChatEnabled() },
    "secretChatExportBlockEnabled" to { RuntimeConfigService.isSecretChatExportBlockEnabled() },
    "secretCopyBlockEnabled" to { RuntimeConfigService.isSecretCopyBlockEnabled() },
    "secretExternalLinkBlockEnabled" to { RuntimeConfigService.isSecretExternalLinkBlockEnabled() },
    "secretForwardBlockEnabled" to { RuntimeConfigService.isSecretForwardBlockEnabled() },
    "secretLastSeenBlockEnabled" to { RuntimeConfigService.isSecretLastSeenBlockEnabled() },
    "secretLinkPreviewBlockEnabled" to { RuntimeConfigService.isSecretLinkPreviewBlockEnabled() },
    "secretListPreviewBlockEnabled" to { RuntimeConfigService.isSecretListPreviewBlockEnabled() },
    "secretMediaExportBlockEnabled" to { RuntimeConfigService.isSecretMediaExportBlockEnabled() },
    "secretNotifPreviewBlockEnabled" to { RuntimeConfigService.isSecretNotifPreviewBlockEnabled() },
    "secretPresenceBlockEnabled" to { RuntimeConfigService.isSecretPresenceBlockEnabled() },
    "secretReactionBlockEnabled" to { RuntimeConfigService.isSecretReactionBlockEnabled() },
    "secretReadReceiptBlockEnabled" to { RuntimeConfigService.isSecretReadReceiptBlockEnabled() },
    "secretStarBlockEnabled" to { RuntimeConfigService.isSecretStarBlockEnabled() },
    "secretTypingBlockEnabled" to { RuntimeConfigService.isSecretTypingBlockEnabled() },
    "spoilerMediaEnabled" to { RuntimeConfigService.isSpoilerMediaEnabled() },
    "staticLocationEnabled" to { RuntimeConfigService.isStaticLocationEnabled() },
    "stickersEnabled" to { RuntimeConfigService.isStickersEnabled() },
    "taskRemindersEnabled" to { RuntimeConfigService.isTaskRemindersEnabled() },
    "typingIndicatorsEnabled" to { RuntimeConfigService.isTypingIndicatorsEnabled() },
    "unreadPriorityEnabled" to { RuntimeConfigService.isUnreadPriorityEnabled() },
    "videoCallEnabled" to { RuntimeConfigService.isVideoCallEnabled() },
    "videoSendEnabled" to { RuntimeConfigService.isVideoSendEnabled() },
    "viewOnceEnabled" to { RuntimeConfigService.isViewOnceEnabled() },
    "voiceCallEnabled" to { RuntimeConfigService.isVoiceCallEnabled() },
)

internal val SUPPORTED_BOT_RUNTIME_FLAGS: Set<String> = BOT_RUNTIME_FLAG_READERS.keys

internal fun readBotRuntimeFlag(name: String): Boolean =
    BOT_RUNTIME_FLAG_READERS[name]?.invoke() ?: error("Unknown bot runtime flag: $name")
