package com.maodouchat.domain.groups


// 隐私安全类（导出锁/封印/遮罩等）：编解码实现（从 GroupPlayModePolicy 逐字搬出，零行为改动）。
internal object GroupPlayModePrivacy {

    fun formatLeakSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.LEAK_SPRINT_PREFIX, mode, hostLabel, "leak sprint")

    fun parseLeakSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.LEAK_SPRINT_PREFIX, content)

    fun formatPreviewMask(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.PREVIEW_MASK_PREFIX, mode, hostLabel, "preview mask")

    fun parsePreviewMask(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.PREVIEW_MASK_PREFIX, content)

    fun formatQuietHour(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.QUIET_HOUR_PREFIX, mode, hostLabel, "quiet hour")

    fun parseQuietHour(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.QUIET_HOUR_PREFIX, content)

    fun formatOfflineHint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.OFFLINE_HINT_PREFIX, mode, hostLabel, "offline hint")

    fun parseOfflineHint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.OFFLINE_HINT_PREFIX, content)

    fun formatFadeCircle(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FADE_CIRCLE_PREFIX, mode, hostLabel, "fade circle")

    fun parseFadeCircle(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FADE_CIRCLE_PREFIX, content)

    fun formatRecentsHide(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.RECENTS_HIDE_PREFIX, mode, hostLabel, "recents hide")

    fun parseRecentsHide(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.RECENTS_HIDE_PREFIX, content)

    fun formatCopyLock(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.COPY_LOCK_PREFIX, mode, hostLabel, "copy lock")

    fun parseCopyLock(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.COPY_LOCK_PREFIX, content)

    fun formatExportSeal(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.EXPORT_SEAL_PREFIX, mode, hostLabel, "export seal")

    fun parseExportSeal(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.EXPORT_SEAL_PREFIX, content)

    fun formatLeakWall(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.LEAK_WALL_PREFIX, mode, hostLabel, "leak wall")

    fun parseLeakWall(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.LEAK_WALL_PREFIX, content)

    fun formatForwardSeal(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FORWARD_SEAL_PREFIX, mode, hostLabel, "forward seal")

    fun parseForwardSeal(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FORWARD_SEAL_PREFIX, content)

    fun formatChatExportLock(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.CHAT_EXPORT_LOCK_PREFIX, mode, hostLabel, "chat export lock")

    fun parseChatExportLock(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CHAT_EXPORT_LOCK_PREFIX, content)

    fun formatVaultFence(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.VAULT_FENCE_PREFIX, mode, hostLabel, "vault fence")

    fun parseVaultFence(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.VAULT_FENCE_PREFIX, content)

    fun formatSealSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SEAL_SPRINT_PREFIX, mode, hostLabel, "seal sprint")

    fun parseSealSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SEAL_SPRINT_PREFIX, content)

    fun formatCertRelay(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.CERT_RELAY_PREFIX, mode, hostLabel, "cert relay")

    fun parseCertRelay(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CERT_RELAY_PREFIX, content)

    fun formatFadeTimer(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FADE_TIMER_PREFIX, mode, hostLabel, "fade timer")

    fun parseFadeTimer(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FADE_TIMER_PREFIX, content)

    fun formatLinkLock(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatLinkLock(mode, hostLabel)

    fun parseLinkLock(content: String): String? = GroupPlaySealPolicy.parseLinkLock(content)

    fun formatPreviewMute(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatPreviewMute(mode, hostLabel)

    fun parsePreviewMute(content: String): String? = GroupPlaySealPolicy.parsePreviewMute(content)

    fun formatUrlFence(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatUrlFence(mode, hostLabel)

    fun parseUrlFence(content: String): String? = GroupPlaySealPolicy.parseUrlFence(content)

    fun formatNotifMask(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatNotifMask(mode, hostLabel)

    fun parseNotifMask(content: String): String? = GroupPlaySealPolicy.parseNotifMask(content)

    fun formatListBlur(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatListBlur(mode, hostLabel)

    fun parseListBlur(content: String): String? = GroupPlaySealPolicy.parseListBlur(content)

    fun formatTraySeal(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatTraySeal(mode, hostLabel)

    fun parseTraySeal(content: String): String? = GroupPlaySealPolicy.parseTraySeal(content)

    fun formatReactLock(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatReactLock(mode, hostLabel)

    fun parseReactLock(content: String): String? = GroupPlaySealPolicy.parseReactLock(content)

    fun formatStarSeal(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatStarSeal(mode, hostLabel)

    fun parseStarSeal(content: String): String? = GroupPlaySealPolicy.parseStarSeal(content)

    fun formatMetaFence(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatMetaFence(mode, hostLabel)

    fun parseMetaFence(content: String): String? = GroupPlaySealPolicy.parseMetaFence(content)

    fun formatTypingSeal(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatTypingSeal(mode, hostLabel)

    fun parseTypingSeal(content: String): String? = GroupPlaySealPolicy.parseTypingSeal(content)

    fun formatReadSeal(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatReadSeal(mode, hostLabel)

    fun parseReadSeal(content: String): String? = GroupPlaySealPolicy.parseReadSeal(content)

    fun formatPresenceSeal(mode: String, hostLabel: String): String = GroupPlaySealPolicy.formatPresenceSeal(mode, hostLabel)
}
