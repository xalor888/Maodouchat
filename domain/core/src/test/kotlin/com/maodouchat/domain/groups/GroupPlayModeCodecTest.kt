package com.maodouchat.domain.groups

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GroupPlayModeCodecTest {

    @Test
    fun `media mode codecs round-trip escaping trimming caps and reject blank or wrong prefix`() {
        val cases: List<Pair<(String, String) -> String, (String) -> String?>> = listOf(
            GroupPlayModeMedia::formatPhotoRace to GroupPlayModeMedia::parsePhotoRace,
            GroupPlayModeMedia::formatClipDash to GroupPlayModeMedia::parseClipDash,
            GroupPlayModeMedia::formatFrameHunt to GroupPlayModeMedia::parseFrameHunt,
            GroupPlayModeMedia::formatVoiceRace to GroupPlayModeMedia::parseVoiceRace,
            GroupPlayModeMedia::formatPixelQuest to GroupPlayModeMedia::parsePixelQuest,
            GroupPlayModeMedia::formatGifRelay to GroupPlayModeMedia::parseGifRelay,
            GroupPlayModeMedia::formatVoiceRing to GroupPlayModeMedia::parseVoiceRing,
            GroupPlayModeMedia::formatVideoStage to GroupPlayModeMedia::parseVideoStage,
            GroupPlayModeMedia::formatRingDash to GroupPlayModeMedia::parseRingDash,
            GroupPlayModeMedia::formatRingChoir to GroupPlayModeMedia::parseRingChoir,
            GroupPlayModeMedia::formatSoundWave to GroupPlayModeMedia::parseSoundWave,
            GroupPlayModeMedia::formatSnapGuard to GroupPlayModeMedia::parseSnapGuard,
        )
        assertTaggedModePairs(cases)
    }

    @Test
    fun `system mode codecs round-trip escaping trimming caps and reject blank or wrong prefix`() {
        val cases: List<Pair<(String, String) -> String, (String) -> String?>> = listOf(
            GroupPlayModeSystem::formatSummaryCircle to GroupPlayModeSystem::parseSummaryCircle,
            GroupPlayModeSystem::formatRewriteRelay to GroupPlayModeSystem::parseRewriteRelay,
            GroupPlayModeSystem::formatPromptSprint to GroupPlayModeSystem::parsePromptSprint,
            GroupPlayModeSystem::formatSuggestCircle to GroupPlayModeSystem::parseSuggestCircle,
            GroupPlayModeSystem::formatReplySprint to GroupPlayModeSystem::parseReplySprint,
            GroupPlayModeSystem::formatDocHunt to GroupPlayModeSystem::parseDocHunt,
            GroupPlayModeSystem::formatMarkHunt to GroupPlayModeSystem::parseMarkHunt,
            GroupPlayModeSystem::formatWallPick to GroupPlayModeSystem::parseWallPick,
            GroupPlayModeSystem::formatFontRace to GroupPlayModeSystem::parseFontRace,
            GroupPlayModeSystem::formatThemeSprint to GroupPlayModeSystem::parseThemeSprint,
            GroupPlayModeSystem::formatUnreadRush to GroupPlayModeSystem::parseUnreadRush,
            GroupPlayModeSystem::formatAlertSprint to GroupPlayModeSystem::parseAlertSprint,
            GroupPlayModeSystem::formatBeepDash to GroupPlayModeSystem::parseBeepDash,
            GroupPlayModeSystem::formatPushRace to GroupPlayModeSystem::parsePushRace,
            GroupPlayModeSystem::formatRemindCircle to GroupPlayModeSystem::parseRemindCircle,
            GroupPlayModeSystem::formatWakeSprint to GroupPlayModeSystem::parseWakeSprint,
            GroupPlayModeSystem::formatFallbackDash to GroupPlayModeSystem::parseFallbackDash,
            GroupPlayModeSystem::formatClickBeat to GroupPlayModeSystem::parseClickBeat,
            GroupPlayModeSystem::formatBuzzRelay to GroupPlayModeSystem::parseBuzzRelay,
            GroupPlayModeSystem::formatFeelSprint to GroupPlayModeSystem::parseFeelSprint,
            GroupPlayModeSystem::formatSlideRace to GroupPlayModeSystem::parseSlideRace,
            GroupPlayModeSystem::formatSpringDash to GroupPlayModeSystem::parseSpringDash,
            GroupPlayModeSystem::formatShieldSprint to GroupPlayModeSystem::parseShieldSprint,
            GroupPlayModeSystem::formatPqxdhDash to GroupPlayModeSystem::parsePqxdhDash,
            GroupPlayModeSystem::formatMarkSprint to GroupPlayModeSystem::parseMarkSprint,
            GroupPlayModeSystem::formatStampRelay to GroupPlayModeSystem::parseStampRelay,
        )
        assertTaggedModePairs(cases)
    }

    @Test
    fun `privacy mode codecs round-trip escaping trimming caps and reject blank or wrong prefix`() {
        val cases: List<Pair<(String, String) -> String, (String) -> String?>> = listOf(
            GroupPlayModePrivacy::formatLeakSprint to GroupPlayModePrivacy::parseLeakSprint,
            GroupPlayModePrivacy::formatPreviewMask to GroupPlayModePrivacy::parsePreviewMask,
            GroupPlayModePrivacy::formatQuietHour to GroupPlayModePrivacy::parseQuietHour,
            GroupPlayModePrivacy::formatOfflineHint to GroupPlayModePrivacy::parseOfflineHint,
            GroupPlayModePrivacy::formatFadeCircle to GroupPlayModePrivacy::parseFadeCircle,
            GroupPlayModePrivacy::formatRecentsHide to GroupPlayModePrivacy::parseRecentsHide,
            GroupPlayModePrivacy::formatCopyLock to GroupPlayModePrivacy::parseCopyLock,
            GroupPlayModePrivacy::formatExportSeal to GroupPlayModePrivacy::parseExportSeal,
            GroupPlayModePrivacy::formatLeakWall to GroupPlayModePrivacy::parseLeakWall,
            GroupPlayModePrivacy::formatForwardSeal to GroupPlayModePrivacy::parseForwardSeal,
            GroupPlayModePrivacy::formatChatExportLock to GroupPlayModePrivacy::parseChatExportLock,
            GroupPlayModePrivacy::formatVaultFence to GroupPlayModePrivacy::parseVaultFence,
            GroupPlayModePrivacy::formatSealSprint to GroupPlayModePrivacy::parseSealSprint,
            GroupPlayModePrivacy::formatCertRelay to GroupPlayModePrivacy::parseCertRelay,
            GroupPlayModePrivacy::formatFadeTimer to GroupPlayModePrivacy::parseFadeTimer,
        )
        assertTaggedModePairs(cases)
    }

    @Test
    fun `parse-only system modes decode escaped payloads and delegate through GroupPlayPolicy`() {
        val cases = listOf(
            GroupPlayPolicy.ASSIST_CIRCLE_PREFIX to GroupPlayPolicy::parseAssistCircle,
            GroupPlayPolicy.DECISION_DASH_PREFIX to GroupPlayPolicy::parseDecisionDash,
            GroupPlayPolicy.MEANING_RACE_PREFIX to GroupPlayPolicy::parseMeaningRace,
            GroupPlayPolicy.INSIGHT_SPRINT_PREFIX to GroupPlayPolicy::parseInsightSprint,
        )
        for ((prefix, parse) in cases) {
            assertEquals("a|b^c", parse("${prefix}a\u0001b\u0002c|Host summary"))
            assertNull(parse("$prefix|Host summary"))
            assertNull(parse("WRONG:value|Host summary"))
        }
    }

    @Test
    fun `seal delegates on GroupPlayPolicy match GroupPlaySealPolicy directly`() {
        val formattedLink = GroupPlayPolicy.formatLinkLock("  on|strict  ", "Alice")
        assertEquals(GroupPlaySealPolicy.formatLinkLock("  on|strict  ", "Alice"), formattedLink)
        assertEquals("on|strict", GroupPlayPolicy.parseLinkLock(formattedLink))

        val formattedPresence = GroupPlayPolicy.formatPresenceSeal("  hidden^1  ", "Alice")
        assertEquals(GroupPlaySealPolicy.formatPresenceSeal("  hidden^1  ", "Alice"), formattedPresence)
        assertEquals("hidden^1", GroupPlayPolicy.parsePresenceSeal(formattedPresence))
    }

    private fun assertTaggedModePairs(
        cases: List<Pair<(String, String) -> String, (String) -> String?>>,
    ) {
        for ((format, parse) in cases) {
            assertEquals("a|b^c", parse(format("  a|b^c  ", "Alice")))
            assertEquals("m".repeat(40), parse(format("m".repeat(52), "Alice")))
            assertNull(parse(format("   ", "Alice")))
            assertNull(parse("WRONG:value|Alice demo"))
        }
    }
}
