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

    @Test
    fun `party tagged mode codecs round-trip escaping trimming caps defaults and suffixes`() {
        assertEquals(
            "${GroupPlayPolicy.HOTSEAT_PREFIX}a\u0001b|Alice put a|b on the hot seat — ask a question!",
            GroupPlayClassicParty.formatHotSeat("  a|b  ", "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.HOTORNOT_PREFIX}tea\u0002x|Alice hot or not: tea^x",
            GroupPlayClassicParty.formatHotOrNot(" tea^x ", "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.STORY_PREFIX}Once upon a time in a chat group...|Alice started a story",
            GroupPlayClassicParty.formatStory("   ", "Alice"),
        )
        assertEquals("", GroupPlayClassicParty.parseStory("${GroupPlayPolicy.STORY_PREFIX}|Alice started a story"))
        assertEquals(
            "${GroupPlayPolicy.REDPACKET_PREFIX}lucky|Alice sent a fun red packet (lucky) — claim in chat!",
            GroupPlayClassicParty.formatRedPacketJoke("   ", "Alice"),
        )
        assertEquals("", GroupPlayClassicParty.parseRedPacketJoke("${GroupPlayPolicy.REDPACKET_PREFIX}|Alice sent"))
        assertEquals("someone", GroupPlayClassicParty.parseHotSeat(GroupPlayClassicParty.formatHotSeat("   ", "Alice")))
        assertEquals("apple", GroupPlayClassicParty.parseImpostor(GroupPlayClassicParty.formatImpostor("   ", "Alice")))
        assertEquals("✨", GroupPlayClassicParty.parseEmojiStory(GroupPlayClassicParty.formatEmojiStory("   ", "Alice")))
        assertEquals("this idea", GroupPlayClassicParty.parseHotOrNot(GroupPlayClassicParty.formatHotOrNot("   ", "Alice")))
        assertEquals(true, GroupPlayClassicParty.parseMemoryMatch(GroupPlayClassicParty.formatMemoryMatch("   ", "Alice"))?.isNotBlank())
        assertEquals(true, GroupPlayClassicParty.parseChainReact(GroupPlayClassicParty.formatChainReact("   ", "Alice"))?.isNotBlank())
        assertEquals(true, GroupPlayClassicParty.parseHideSeek(GroupPlayClassicParty.formatHideSeek("   ", "Alice"))?.isNotBlank())

        val blankRejectingCases: List<Triple<Int, (String, String) -> String, (String) -> String?>> = listOf(
            Triple(100, GroupPlayClassicParty::formatNeverHaveIEver, GroupPlayClassicParty::parseNeverHaveIEver),
            Triple(60, GroupPlayClassicParty::formatDrawPrompt, GroupPlayClassicParty::parseDrawPrompt),
            Triple(100, GroupPlayClassicParty::formatIcebreaker, GroupPlayClassicParty::parseIcebreaker),
            Triple(80, GroupPlayClassicParty::formatMinuteTalk, GroupPlayClassicParty::parseMinuteTalk),
            Triple(40, GroupPlayClassicParty::formatCaptionThis, GroupPlayClassicParty::parseCaptionThis),
            Triple(80, GroupPlayClassicParty::formatStorySwap, GroupPlayClassicParty::parseStorySwap),
            Triple(80, GroupPlayClassicParty::formatFortune, GroupPlayClassicParty::parseFortune),
            Triple(40, GroupPlayClassicParty::formatSpyfall, GroupPlayClassicParty::parseSpyfall),
            Triple(80, GroupPlayClassicParty::formatTimeCapsule, GroupPlayClassicParty::parseTimeCapsule),
            Triple(60, GroupPlayClassicParty::formatWhisper, GroupPlayClassicParty::parseWhisper),
            Triple(24, GroupPlayClassicParty::formatEmojiMemory, GroupPlayClassicParty::parseEmojiMemory),
            Triple(50, GroupPlayClassicParty::formatStorySeed, GroupPlayClassicParty::parseStorySeed),
            Triple(50, GroupPlayClassicParty::formatEmojiOnly, GroupPlayClassicParty::parseEmojiOnly),
            Triple(8, GroupPlayClassicParty::formatBlindDraw, GroupPlayClassicParty::parseBlindDraw),
            Triple(40, GroupPlayClassicParty::formatSilentMovie, GroupPlayClassicParty::parseSilentMovie),
            Triple(30, GroupPlayClassicParty::formatColorWord, GroupPlayClassicParty::parseColorWord),
            Triple(8, GroupPlayClassicParty::formatImpulseDraw, GroupPlayClassicParty::parseImpulseDraw),
            Triple(50, GroupPlayClassicParty::formatSillyLaw, GroupPlayClassicParty::parseSillyLaw),
            Triple(20, GroupPlayClassicParty::formatPinTheMood, GroupPlayClassicParty::parsePinTheMood),
            Triple(10, GroupPlayClassicParty::formatRevokeRush, GroupPlayClassicParty::parseRevokeRush),
            Triple(30, GroupPlayClassicParty::formatSecretSignal, GroupPlayClassicParty::parseSecretSignal),
            Triple(40, GroupPlayClassicParty::formatIdeaRelay, GroupPlayClassicParty::parseIdeaRelay),
            Triple(30, GroupPlayClassicParty::formatMoodMeter, GroupPlayClassicParty::parseMoodMeter),
            Triple(40, GroupPlayClassicParty::formatGratitudeRound, GroupPlayClassicParty::parseGratitudeRound),
        )
        for ((maxLen, format, parse) in blankRejectingCases) {
            val raw = "a|b^c"
            assertEquals(raw.take(maxLen), parse(format("  $raw  ", "Alice")))
            assertEquals("m".repeat(maxLen), parse(format("m".repeat(maxLen + 8), "Alice")))
            assertNull(parse(format("   ", "Alice")))
            assertNull(parse("WRONG:value|Alice demo"))
        }
    }

    @Test
    fun `quiz tagged mode codecs round-trip escaping trimming caps defaults and suffixes`() {
        assertEquals("mystery", GroupPlayClassicQuiz.parseCharades(GroupPlayClassicQuiz.formatCharades("   ", "Alice")))
        assertEquals(
            "${GroupPlayPolicy.CATEGORIES_PREFIX}a\u0001b|Alice categories — name things in 'a|b'",
            GroupPlayClassicQuiz.formatCategories("  a|b  ", "Alice"),
        )
        val cases: List<Triple<Int, (String, String) -> String, (String) -> String?>> = listOf(
            Triple(80, GroupPlayClassicQuiz::formatKaraoke, GroupPlayClassicQuiz::parseKaraoke),
            Triple(80, GroupPlayClassicQuiz::formatBlindQ, GroupPlayClassicQuiz::parseBlindQ),
            Triple(80, GroupPlayClassicQuiz::formatDebate, GroupPlayClassicQuiz::parseDebate),
            Triple(100, GroupPlayClassicQuiz::formatMirror, GroupPlayClassicQuiz::parseMirror),
            Triple(80, GroupPlayClassicQuiz::formatToast, GroupPlayClassicQuiz::parseToast),
            Triple(40, GroupPlayClassicQuiz::formatTwentyQuestions, GroupPlayClassicQuiz::parseTwentyQuestions),
            Triple(30, GroupPlayClassicQuiz::formatCategories, GroupPlayClassicQuiz::parseCategories),
            Triple(50, GroupPlayClassicQuiz::formatGeoGuess, GroupPlayClassicQuiz::parseGeoGuess),
            Triple(20, GroupPlayClassicQuiz::formatSpeedMath, GroupPlayClassicQuiz::parseSpeedMath),
            Triple(4, GroupPlayClassicQuiz::formatAlphabetRace, GroupPlayClassicQuiz::parseAlphabetRace),
            Triple(50, GroupPlayClassicQuiz::formatDebateFlash, GroupPlayClassicQuiz::parseDebateFlash),
            Triple(60, GroupPlayClassicQuiz::formatQuickPoll, GroupPlayClassicQuiz::parseQuickPoll),
            Triple(50, GroupPlayClassicQuiz::formatMirrorEcho, GroupPlayClassicQuiz::parseMirrorEcho),
            Triple(60, GroupPlayClassicQuiz::formatFactOrFiction, GroupPlayClassicQuiz::parseFactOrFiction),
            Triple(8, GroupPlayClassicQuiz::formatCodeBreaker, GroupPlayClassicQuiz::parseCodeBreaker),
            Triple(20, GroupPlayClassicQuiz::formatEmojiMath, GroupPlayClassicQuiz::parseEmojiMath),
            Triple(20, GroupPlayClassicQuiz::formatTranslateRelay, GroupPlayClassicQuiz::parseTranslateRelay),
        )
        for ((maxLen, format, parse) in cases) {
            val raw = "a|b^c"
            assertEquals(raw.take(maxLen), parse(format("  $raw  ", "Alice")))
            assertEquals("q".repeat(maxLen), parse(format("q".repeat(maxLen + 8), "Alice")))
            assertNull(parse(format("   ", "Alice")))
            assertNull(parse("WRONG:value|Alice demo"))
        }
    }

    @Test
    fun `escaped pair codecs preserve delimiter rules blank rules and escaping`() {
        assertEquals(
            "q|1" to "a^2",
            GroupPlayClassicQuiz.parseRiddle(GroupPlayClassicQuiz.formatRiddle("  q|1  ", "  a^2  ", "Alice")),
        )
        assertNull(GroupPlayClassicQuiz.parseRiddle("${GroupPlayPolicy.RIDDLE_PREFIX}onlyQuestion"))
        assertNull(GroupPlayClassicQuiz.parseRiddle("${GroupPlayPolicy.RIDDLE_PREFIX}   |answer"))
        assertEquals("q" to "", GroupPlayClassicQuiz.parseRiddle("${GroupPlayPolicy.RIDDLE_PREFIX}q|"))

        assertEquals(
            "q|x" to "a^y",
            GroupPlayClassicQuiz.parseTrivia(GroupPlayClassicQuiz.formatTrivia("q|x", "a^y", "Alice")),
        )
        assertNull(GroupPlayClassicQuiz.parseTrivia("${GroupPlayPolicy.TRIVIA_PREFIX}noDelimiter"))

        assertEquals(
            "😀|?" to "smile",
            GroupPlayClassicQuiz.parseEmojiQuiz(GroupPlayClassicQuiz.formatEmojiQuiz("😀|?", "smile", "Alice")),
        )
        assertNull(GroupPlayClassicQuiz.parseEmojiQuiz("${GroupPlayPolicy.EMOJI_QUIZ_PREFIX}noDelimiter"))

        assertEquals(
            "🌍" to "earth",
            GroupPlayClassicQuiz.parseEmojiTranslate(GroupPlayClassicQuiz.formatEmojiTranslate("🌍", "earth", "Alice")),
        )
        assertEquals(
            "a" to "a",
            GroupPlayClassicQuiz.parseEmojiTranslate("${GroupPlayPolicy.EMOJI_TR_PREFIX}a"),
        )
        assertEquals(
            "x,y" to "y",
            GroupPlayClassicQuiz.parseOddOneOut(GroupPlayClassicQuiz.formatOddOneOut("x,y", "y", "Alice")),
        )
        assertNull(GroupPlayClassicQuiz.parseOddOneOut("${GroupPlayPolicy.ODDONE_PREFIX}|y"))
        assertEquals(
            "AB" to "fruit",
            GroupPlayClassicQuiz.parseScatter(GroupPlayClassicQuiz.formatScatter("ab", "fruit", "Alice")),
        )
        assertNull(GroupPlayClassicQuiz.parseScatter("${GroupPlayPolicy.SCATTER_PREFIX}A|   "))

        assertEquals(
            "hint|1" to "ans^2",
            GroupPlayClassicWordGames.parseWordHint(GroupPlayClassicWordGames.formatWordHint("hint|1", "ans^2", "Alice")),
        )
        assertNull(GroupPlayClassicWordGames.parseWordHint("${GroupPlayPolicy.WORDHINT_PREFIX}   |ans"))

        assertEquals(
            "dare" to "sing|loud",
            GroupPlayClassicParty.parseTruthOrDare(GroupPlayClassicParty.formatTruthOrDare("DARE", "sing|loud", "Alice")),
        )
        assertEquals(
            "truth" to "secret",
            GroupPlayClassicParty.parseTruthOrDare(GroupPlayClassicParty.formatTruthOrDare("other", "secret", "Alice")),
        )
        assertNull(GroupPlayClassicParty.parseTruthOrDare("${GroupPlayPolicy.TRUTH_OR_DARE_PREFIX}truth"))
        assertNull(GroupPlayClassicParty.parseTruthOrDare("${GroupPlayPolicy.TRUTH_OR_DARE_PREFIX}truth|   "))
        assertEquals("" to "prompt", GroupPlayClassicParty.parseTruthOrDare("${GroupPlayPolicy.TRUTH_OR_DARE_PREFIX}|prompt"))

        assertEquals(
            "cat|1" to "dog^2",
            GroupPlayClassicParty.parseWould2(GroupPlayClassicParty.formatWould2("cat|1", "dog^2", "Alice")),
        )
        assertNull(GroupPlayClassicParty.parseWould2("${GroupPlayPolicy.WOULD_YOU_PREFIX2}cat|"))
        assertNull(GroupPlayClassicParty.parseWould2("${GroupPlayPolicy.WOULD_YOU_PREFIX2}|dog"))
    }

    @Test
    fun `delegates route directly to each classic game family`() {
        assertEquals("3", GroupPlayClassicDelegates.parseCountdownRace(GroupPlayClassicDelegates.formatCountdownRace(3, "Alice")))
        assertEquals("tea", GroupPlayClassicDelegates.parseHotOrNot(GroupPlayClassicDelegates.formatHotOrNot("tea", "Alice")))
        assertEquals("q" to "a", GroupPlayClassicDelegates.parseRiddle(GroupPlayClassicDelegates.formatRiddle("q", "a", "Alice")))
        assertEquals("topic", GroupPlayClassicDelegates.parseRapidFire(GroupPlayClassicDelegates.formatRapidFire("topic", "Alice")))
        assertEquals("hint", GroupPlayClassicDelegates.parsePasswordGame(GroupPlayClassicDelegates.formatPasswordGame("hint", "Alice")))
    }

    @Test
    fun `bingo lottery quiz and integer sprint codecs round-trip escaping and edge cases`() {
        val bingo = GroupPlayClassicDuel.formatBingo(listOf("a|b", "c^d", "toolong"), "Alice")
        assertEquals(listOf("a|b", "c^d", "tool"), GroupPlayClassicDuel.parseBingo(bingo))
        assertNull(GroupPlayClassicDuel.parseBingo("${GroupPlayPolicy.BINGO_PREFIX}|Alice"))
        assertNull(GroupPlayClassicDuel.parseBingo("WRONG:a^b|Alice"))

        val lottery = GroupPlayClassicDuel.formatLottery(listOf("u|1", "u^2"), "win|ner", "Alice")
        assertEquals("win|ner" to listOf("u|1", "u^2"), GroupPlayClassicDuel.parseLottery(lottery))
        assertNull(GroupPlayClassicDuel.parseLottery("${GroupPlayPolicy.LOTTERY_PREFIX}   |u1|Alice"))
        assertNull(GroupPlayClassicDuel.parseLottery("WRONG:win|u1|Alice"))

        val quiz = GroupPlayClassicQuiz.formatQuiz("q|1", "a^2", listOf("o|1", "o^2"), "Alice")
        assertEquals(Triple("q|1", "a^2", listOf("o|1", "o^2")), GroupPlayClassicQuiz.parseQuiz(quiz))
        assertNull(GroupPlayClassicQuiz.parseQuiz("${GroupPlayPolicy.QUIZ_PREFIX}only|two"))

        assertEquals(5, GroupPlayClassicDuel.parseHotPotato(GroupPlayClassicDuel.formatHotPotato(1, "Alice")))
        assertEquals(30, GroupPlayClassicDuel.parseHotPotato(GroupPlayClassicDuel.formatHotPotato(99, "Alice")))
        assertNull(GroupPlayClassicDuel.parseHotPotato("${GroupPlayPolicy.HOTPOTATO_PREFIX}oops|Alice"))

        assertEquals(5, GroupPlayClassicSprint.parseCountdown(GroupPlayClassicSprint.formatCountdown(1, "Alice")))
        assertEquals(600, GroupPlayClassicSprint.parseCountdown(GroupPlayClassicSprint.formatCountdown(999, "Alice")))
        assertNull(GroupPlayClassicSprint.parseCountdown("WRONG:10|Alice"))

        assertEquals(5, GroupPlayClassicSprint.parseSpeedChallenge(GroupPlayClassicSprint.formatSpeedChallenge(1, "Alice")))
        assertEquals(60, GroupPlayClassicSprint.parseSpeedChallenge(GroupPlayClassicSprint.formatSpeedChallenge(99, "Alice")))
        assertNull(GroupPlayClassicSprint.parseSpeedChallenge("${GroupPlayPolicy.SPEED_PREFIX}nope|Alice"))

        assertEquals("", GroupPlayClassicDuel.parseCoinFlip("${GroupPlayPolicy.COINFLIP_PREFIX}|Alice flipped"))
        assertNull(GroupPlayClassicDuel.parseCoinFlip("WRONG:HEADS|Alice flipped"))
        assertEquals("A", GroupPlayClassicQuiz.parseAlphabet("${GroupPlayPolicy.ALPHABET_PREFIX}A|Alice alphabet race"))
        assertNull(GroupPlayClassicQuiz.parseAlphabet("${GroupPlayPolicy.ALPHABET_PREFIX}   |Alice alphabet race"))
        assertNull(GroupPlayClassicQuiz.parseAlphabet("WRONG:A|Alice alphabet race"))
        assertEquals("|", GroupPlayClassicQuiz.parseAlphabet(GroupPlayClassicQuiz.formatAlphabet("|", "Alice")))
        assertEquals(
            "${GroupPlayPolicy.COUNTDOWN_PREFIX}5|Alice started 5s countdown",
            GroupPlayClassicSprint.formatCountdown(1, "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.SPEED_PREFIX}60|Alice speed challenge — reply in 60s!",
            GroupPlayClassicSprint.formatSpeedChallenge(99, "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.HOTPOTATO_PREFIX}5|Alice hot potato — pass in 5s!",
            GroupPlayClassicDuel.formatHotPotato(1, "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.COUNTDOWN_RACE_PREFIX}2|Alice countdown race - first reply wins!",
            GroupPlayClassicDuel.formatCountdownRace(2, "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.COINFLIP_PREFIX}HEADS|Alice flipped HEADS",
            GroupPlayClassicDuel.formatCoinFlip("heads", "Alice"),
        )
        assertEquals(
            "${GroupPlayPolicy.WOULD_PREFIX}a\u00011|b\u00022|Alice would you rather",
            GroupPlayClassicParty.formatWouldYouRather(" a|1 ", " b^2 ", "Alice"),
        )
        assertEquals(
            42 to 100,
            GroupPlayClassicQuiz.parseNumberGuess(GroupPlayClassicQuiz.formatNumberGuess(42, 100, "Alice")),
        )
        assertNull(GroupPlayClassicQuiz.parseNumberGuess("${GroupPlayPolicy.NUMBERGUESS_PREFIX}42"))
        assertNull(GroupPlayClassicQuiz.parseNumberGuess("${GroupPlayPolicy.NUMBERGUESS_PREFIX}42|"))
        assertNull(GroupPlayClassicQuiz.parseNumberGuess("${GroupPlayPolicy.NUMBERGUESS_PREFIX}x|100|Alice"))
        assertEquals(
            "${GroupPlayPolicy.EMOJI_RAIN_PREFIX}🎉|Alice started emoji rain 🎉",
            GroupPlayClassicParty.formatEmojiRain("Alice", "🎉"),
        )
        assertEquals(
            Triple("a|1", "b^2", "Alice would you rather"),
            GroupPlayClassicParty.parseWouldYouRather(GroupPlayClassicParty.formatWouldYouRather(" a|1 ", " b^2 ", "Alice")),
        )
        assertNull(GroupPlayClassicParty.parseWouldYouRather("${GroupPlayPolicy.WOULD_PREFIX}only"))
        assertNull(GroupPlayClassicParty.parseWouldYouRather("${GroupPlayPolicy.WOULD_PREFIX}a|   |Alice"))
    }
}
