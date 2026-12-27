package com.maodouchat.domain.groups


// 竞速反应类（倒计时/冲刺/打卡竞速等）：编解码实现（从 GroupPlayClassicPolicy 逐字搬出，零行为改动）。
internal object GroupPlayClassicSprint {

    fun formatCountdown(seconds: Int, hostLabel: String): String {
        val s = seconds.coerceIn(5, 600)
        return "${GroupPlayPolicy.COUNTDOWN_PREFIX}$s|${hostLabel} started ${s}s countdown"
    }

    fun parseCountdown(content: String): Int? {
        if (!content.startsWith(GroupPlayPolicy.COUNTDOWN_PREFIX)) return null
        return GroupPlayFieldEscape.unesc(content.removePrefix(GroupPlayPolicy.COUNTDOWN_PREFIX).substringBefore('|')).toIntOrNull()
    }

    fun formatSpeedChallenge(sec: Int, hostLabel: String): String {
        val s = sec.coerceIn(5, 60)
        return "${GroupPlayPolicy.SPEED_PREFIX}$s|${hostLabel} speed challenge — reply in ${s}s!"
    }

    fun parseSpeedChallenge(content: String): Int? {
        if (!content.startsWith(GroupPlayPolicy.SPEED_PREFIX)) return null
        return GroupPlayFieldEscape.unesc(content.removePrefix(GroupPlayPolicy.SPEED_PREFIX).substringBefore('|')).toIntOrNull()
    }

    fun formatRapidFire(topic: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.RAPID_FIRE_PREFIX, topic, hostLabel, "rapid-fire — name 5 in 20s!")

    fun parseRapidFire(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.RAPID_FIRE_PREFIX, content)

    fun formatLightning(prompt: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.LIGHTNING_PREFIX, prompt, hostLabel, "lightning round", maxLength = 60)

    fun parseLightning(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.LIGHTNING_PREFIX, content)

    fun formatSyncClap(count: String, hostLabel: String): String {
        val c = count.trim().take(4)
        return GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SYNC_CLAP_PREFIX, c, hostLabel, "sync clap x$c", maxLength = 4)
    }

    fun parseSyncClap(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SYNC_CLAP_PREFIX, content)

    fun formatTempoTap(beat: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.TEMPO_TAP_PREFIX, beat, hostLabel, "tempo tap", maxLength = 12)

    fun parseTempoTap(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.TEMPO_TAP_PREFIX, content)

    fun formatInviteRace(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.INVITE_RACE_PREFIX, mode, hostLabel, "invite race", maxLength = 30)

    fun parseInviteRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.INVITE_RACE_PREFIX, content)

    fun formatMentionMayhem(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.MENTION_MAYHEM_PREFIX, mode, hostLabel, "mention mayhem", maxLength = 30)

    fun parseMentionMayhem(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MENTION_MAYHEM_PREFIX, content)

    fun formatLinkHunt(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.LINK_HUNT_PREFIX, mode, hostLabel, "link hunt", maxLength = 30)

    fun parseLinkHunt(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.LINK_HUNT_PREFIX, content)

    fun formatNudgeDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.NUDGE_DASH_PREFIX, mode, hostLabel, "nudge dash")

    fun parseNudgeDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.NUDGE_DASH_PREFIX, content)

    fun formatCodeCheck(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.CODE_CHECK_PREFIX, mode, hostLabel, "code check")

    fun parseCodeCheck(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CODE_CHECK_PREFIX, content)

    fun formatTrustSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.TRUST_SPRINT_PREFIX, mode, hostLabel, "trust sprint")

    fun parseTrustSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.TRUST_SPRINT_PREFIX, content)

    fun formatFocusSprint(window: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FOCUS_SPRINT_PREFIX, window, hostLabel, "focus sprint", maxLength = 10)

    fun parseFocusSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FOCUS_SPRINT_PREFIX, content)

    fun formatQrQuest(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.QR_QUEST_PREFIX, mode, hostLabel, "qr quest")

    fun parseQrQuest(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.QR_QUEST_PREFIX, content)

    fun formatContactSwap(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.CONTACT_SWAP_PREFIX, mode, hostLabel, "contact swap")

    fun parseContactSwap(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CONTACT_SWAP_PREFIX, content)

    fun formatScanSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SCAN_SPRINT_PREFIX, mode, hostLabel, "scan sprint")

    fun parseScanSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SCAN_SPRINT_PREFIX, content)

    fun formatSpoilerRace(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SPOILER_RACE_PREFIX, mode, hostLabel, "spoiler race")

    fun parseSpoilerRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SPOILER_RACE_PREFIX, content)

    fun formatBlurBattle(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.BLUR_BATTLE_PREFIX, mode, hostLabel, "blur battle")

    fun parseBlurBattle(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.BLUR_BATTLE_PREFIX, content)

    fun formatDownloadDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.DOWNLOAD_DASH_PREFIX, mode, hostLabel, "download dash")

    fun parseDownloadDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.DOWNLOAD_DASH_PREFIX, content)

    fun formatPinDrop(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.PIN_DROP_PREFIX, mode, hostLabel, "pin drop")

    fun parsePinDrop(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.PIN_DROP_PREFIX, content)

    fun formatFileRelay(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FILE_RELAY_PREFIX, mode, hostLabel, "file relay")

    fun parseFileRelay(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FILE_RELAY_PREFIX, content)

    fun formatMapDash(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.MAP_DASH_PREFIX, mode, hostLabel, "map dash")

    fun parseMapDash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MAP_DASH_PREFIX, content)

    fun formatVaultLock(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.VAULT_LOCK_PREFIX, mode, hostLabel, "vault lock")

    fun parseVaultLock(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.VAULT_LOCK_PREFIX, content)

    fun formatWatermarkHunt(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.WATERMARK_HUNT_PREFIX, mode, hostLabel, "watermark hunt")

    fun parseWatermarkHunt(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.WATERMARK_HUNT_PREFIX, content)

    fun formatSecureSprint(mode: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SECURE_SPRINT_PREFIX, mode, hostLabel, "secure sprint")

    fun parseSecureSprint(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SECURE_SPRINT_PREFIX, content)
}
