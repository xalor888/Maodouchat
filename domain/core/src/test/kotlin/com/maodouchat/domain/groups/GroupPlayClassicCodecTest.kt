package com.maodouchat.domain.groups

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GroupPlayClassicCodecTest {

    @Test
    fun `sprint tagged mode codecs round-trip escaping trimming and caps`() {
        val cases: List<Triple<Int, (String, String) -> String, (String) -> String?>> = listOf(
            Triple(40, GroupPlayClassicSprint::formatRapidFire, GroupPlayClassicSprint::parseRapidFire),
            Triple(60, GroupPlayClassicSprint::formatLightning, GroupPlayClassicSprint::parseLightning),
            Triple(4, GroupPlayClassicSprint::formatSyncClap, GroupPlayClassicSprint::parseSyncClap),
            Triple(12, GroupPlayClassicSprint::formatTempoTap, GroupPlayClassicSprint::parseTempoTap),
            Triple(30, GroupPlayClassicSprint::formatInviteRace, GroupPlayClassicSprint::parseInviteRace),
            Triple(30, GroupPlayClassicSprint::formatMentionMayhem, GroupPlayClassicSprint::parseMentionMayhem),
            Triple(30, GroupPlayClassicSprint::formatLinkHunt, GroupPlayClassicSprint::parseLinkHunt),
            Triple(40, GroupPlayClassicSprint::formatNudgeDash, GroupPlayClassicSprint::parseNudgeDash),
            Triple(40, GroupPlayClassicSprint::formatCodeCheck, GroupPlayClassicSprint::parseCodeCheck),
            Triple(40, GroupPlayClassicSprint::formatTrustSprint, GroupPlayClassicSprint::parseTrustSprint),
            Triple(10, GroupPlayClassicSprint::formatFocusSprint, GroupPlayClassicSprint::parseFocusSprint),
            Triple(40, GroupPlayClassicSprint::formatQrQuest, GroupPlayClassicSprint::parseQrQuest),
            Triple(40, GroupPlayClassicSprint::formatContactSwap, GroupPlayClassicSprint::parseContactSwap),
            Triple(40, GroupPlayClassicSprint::formatScanSprint, GroupPlayClassicSprint::parseScanSprint),
            Triple(40, GroupPlayClassicSprint::formatSpoilerRace, GroupPlayClassicSprint::parseSpoilerRace),
            Triple(40, GroupPlayClassicSprint::formatBlurBattle, GroupPlayClassicSprint::parseBlurBattle),
            Triple(40, GroupPlayClassicSprint::formatDownloadDash, GroupPlayClassicSprint::parseDownloadDash),
            Triple(40, GroupPlayClassicSprint::formatPinDrop, GroupPlayClassicSprint::parsePinDrop),
            Triple(40, GroupPlayClassicSprint::formatFileRelay, GroupPlayClassicSprint::parseFileRelay),
            Triple(40, GroupPlayClassicSprint::formatMapDash, GroupPlayClassicSprint::parseMapDash),
            Triple(40, GroupPlayClassicSprint::formatVaultLock, GroupPlayClassicSprint::parseVaultLock),
            Triple(40, GroupPlayClassicSprint::formatWatermarkHunt, GroupPlayClassicSprint::parseWatermarkHunt),
            Triple(40, GroupPlayClassicSprint::formatSecureSprint, GroupPlayClassicSprint::parseSecureSprint),
        )
        for ((maxLen, format, parse) in cases) {
            val raw = "a|b^c"
            val expected = raw.take(maxLen)
            val encoded = format("  $raw  ", "Alice")
            assertEquals(expected, parse(encoded))
            assertEquals("x".repeat(maxLen), parse(format("x".repeat(maxLen + 10), "Alice")))
            assertNull(parse(format("   ", "Alice")))
            assertNull(parse("WRONG:value|Alice demo"))
        }
        assertEquals(
            "${GroupPlayPolicy.SYNC_CLAP_PREFIX}3\u00014|Alice sync clap x3|4",
            GroupPlayClassicSprint.formatSyncClap(" 3|4 ", "Alice"),
        )
    }

    @Test
    fun `word game tagged mode codecs preserve suffixes escaping and caps`() {
        assertEquals(
            "${GroupPlayPolicy.ACROSTIC_PREFIX}A\u0001B|Alice acrostic — start each line with letters of 'A|B'",
            GroupPlayClassicWordGames.formatAcrostic("  A|B  ", "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.RHYME_PREFIX}a\u0002b|Alice rhyme chain — rhyme with 'a^b'",
            GroupPlayClassicWordGames.formatRhyme(" a^b ", "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.TABOO_PREFIX}word\u0001ban|Alice taboo — describe 'word' without banned words",
            GroupPlayClassicWordGames.formatTaboo(" word|ban ", "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.TWO_WORDS_PREFIX}hi\u0002yo|Alice two-word story — start with 'hi^yo'",
            GroupPlayClassicWordGames.formatTwoWords(" hi^yo ", "Alice"),
        )
        val cases: List<Triple<Int, (String, String) -> String, (String) -> String?>> = listOf(
            Triple(20, GroupPlayClassicWordGames::formatAcrostic, GroupPlayClassicWordGames::parseAcrostic),
            Triple(20, GroupPlayClassicWordGames::formatRhyme, GroupPlayClassicWordGames::parseRhyme),
            Triple(40, GroupPlayClassicWordGames::formatPasswordGame, GroupPlayClassicWordGames::parsePasswordGame),
            Triple(60, GroupPlayClassicWordGames::formatTaboo, GroupPlayClassicWordGames::parseTaboo),
            Triple(20, GroupPlayClassicWordGames::formatTwoWords, GroupPlayClassicWordGames::parseTwoWords),
            Triple(20, GroupPlayClassicWordGames::formatOneWord, GroupPlayClassicWordGames::parseOneWord),
            Triple(40, GroupPlayClassicWordGames::formatWordScramble, GroupPlayClassicWordGames::parseWordScramble),
        )
        for ((maxLen, format, parse) in cases) {
            assertEquals("a|b^c", parse(format("  a|b^c  ", "Alice")))
            assertEquals("y".repeat(maxLen), parse(format("y".repeat(maxLen + 5), "Alice")))
            assertNull(parse(format("   ", "Alice")))
            assertNull(parse("WRONG:abc|Alice demo"))
        }
    }

    @Test
    fun `duel tagged mode codecs round-trip and preserve non-trimmed formats`() {
        assertEquals("  x  ", GroupPlayClassicDuel.parseSpin(GroupPlayClassicDuel.formatSpin("  x  ", "Alice")))
        assertEquals(" a ", GroupPlayClassicDuel.parseSimon(GroupPlayClassicDuel.formatSimon(" a ", "Alice")))
        assertEquals("3", GroupPlayClassicDuel.parseCountdownRace(GroupPlayClassicDuel.formatCountdownRace(3, "Alice")))
        assertEquals("a|b", GroupPlayClassicDuel.parseEmojiDuel(GroupPlayClassicDuel.formatEmojiDuel(" a|b ", "Alice")))
        assertEquals("x".repeat(16), GroupPlayClassicDuel.parseEmojiDuel(GroupPlayClassicDuel.formatEmojiDuel("x".repeat(25), "Alice")))
        assertEquals("p^q", GroupPlayClassicDuel.parseReactionDuel(GroupPlayClassicDuel.formatReactionDuel(" p^q ", "Alice")))
        assertEquals("z".repeat(20), GroupPlayClassicDuel.parseReactionDuel(GroupPlayClassicDuel.formatReactionDuel("z".repeat(30), "Alice")))
        assertNull(GroupPlayClassicDuel.parseReactionDuel("WRONG:p|Alice demo"))
        assertNull(GroupPlayClassicDuel.parseEmojiDuel("WRONG:p|Alice demo"))
    }
}
