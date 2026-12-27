package com.maodouchat.domain.groups

/**
 * 经典群玩法在 GroupPlayPolicy 上的同名委托：直接转调 Duel / Party / Quiz / Sprint / WordGames，
 * 前缀与函数签名原样搬到这里，调用方继续走 GroupPlayPolicy 零改动。
 */
internal object GroupPlayClassicDelegates {

    const val RPS_PREFIX = "RPS:"
    const val TRUTH_PREFIX = "TRUTH:"
    const val ANON_PREFIX = "ANON:"

    fun rollRps(): String = GroupPlayClassicDuel.rollRps()

    fun formatRps(choice: String, userLabel: String): String = GroupPlayClassicDuel.formatRps(choice, userLabel)

    fun parseRps(content: String): String? = GroupPlayClassicDuel.parseRps(content)

    const val BOMB_PREFIX = "BOMB:"
    const val WORD_PREFIX = "WORD:"

    fun rollNumberBomb(max: Int = 100): Pair<Int, Int> = GroupPlayClassicDuel.rollNumberBomb(max)

    fun formatNumberBomb(secret: Int, max: Int, hostLabel: String): String = GroupPlayClassicDuel.formatNumberBomb(secret, max, hostLabel)

    fun parseNumberBomb(content: String): Triple<Int, Int, String>? = GroupPlayClassicDuel.parseNumberBomb(content)

    fun randomWordSeed(): String = GroupPlayClassicParty.randomWordSeed()

    fun formatWordChain(seed: String, userLabel: String): String = GroupPlayClassicParty.formatWordChain(seed, userLabel)

    const val RACE_PREFIX = "RACE:"

    fun randomRaceToken(): String = GroupPlayClassicDuel.randomRaceToken()

    fun formatReactionRace(token: String, hostLabel: String): String = GroupPlayClassicDuel.formatReactionRace(token, hostLabel)

    fun parseReactionRace(content: String): Pair<String, String>? = GroupPlayClassicDuel.parseReactionRace(content)

    const val WOULD_PREFIX = "WOULD:"
    const val EMOJI_RAIN_PREFIX = "EMOJI_RAIN:"

    fun formatWouldYouRather(a: String, b: String, hostLabel: String): String = GroupPlayClassicParty.formatWouldYouRather(a, b, hostLabel)

    fun parseWouldYouRather(content: String): Triple<String, String, String>? = GroupPlayClassicParty.parseWouldYouRather(content)

    fun formatEmojiRain(hostLabel: String, emoji: String = rainEmojis.random()): String = GroupPlayClassicParty.formatEmojiRain(hostLabel, emoji)

    fun parseEmojiRain(content: String): Pair<String, String>? = GroupPlayClassicParty.parseEmojiRain(content)

    const val TRUTHS_PREFIX = "TRUTHS:"
    const val QUIZ_PREFIX = "QUIZ:"

    fun formatTwoTruthsOneLie(t1: String, t2: String, lie: String, hostLabel: String): String = GroupPlayClassicQuiz.formatTwoTruthsOneLie(t1, t2, lie, hostLabel)

    fun parseTwoTruthsOneLie(content: String): List<String>? = GroupPlayClassicQuiz.parseTwoTruthsOneLie(content)

    fun formatQuiz(question: String, answer: String, options: List<String>, hostLabel: String): String = GroupPlayClassicQuiz.formatQuiz(question, answer, options, hostLabel)

    fun parseQuiz(content: String): Triple<String, String, List<String>>? = GroupPlayClassicQuiz.parseQuiz(content)

    const val SPIN_PREFIX = "SPIN:"
    const val STORY_PREFIX = "STORY:"
    const val COUNTDOWN_PREFIX = "COUNTDOWN:"

    fun spinWheel(): String = GroupPlayClassicDuel.spinWheel()

    fun formatSpin(result: String, hostLabel: String): String = GroupPlayClassicDuel.formatSpin(result, hostLabel)

    fun parseSpin(content: String): String? = GroupPlayClassicDuel.parseSpin(content)

    fun formatStory(seed: String, hostLabel: String): String = GroupPlayClassicParty.formatStory(seed, hostLabel)

    fun parseStory(content: String): String? = GroupPlayClassicParty.parseStory(content)

    fun formatCountdown(seconds: Int, hostLabel: String): String = GroupPlayClassicSprint.formatCountdown(seconds, hostLabel)

    fun parseCountdown(content: String): Int? = GroupPlayClassicSprint.parseCountdown(content)

    const val BINGO_PREFIX = "BINGO:"
    const val LOTTERY_PREFIX = "LOTTERY:"
    const val HOTSEAT_PREFIX = "HOTSEAT:"

    fun formatBingo(board: List<String>, hostLabel: String): String = GroupPlayClassicDuel.formatBingo(board, hostLabel)

    fun parseBingo(content: String): List<String>? = GroupPlayClassicDuel.parseBingo(content)

    fun formatLottery(pool: List<String>, winner: String, hostLabel: String): String = GroupPlayClassicDuel.formatLottery(pool, winner, hostLabel)

    fun parseLottery(content: String): Pair<String, List<String>>? = GroupPlayClassicDuel.parseLottery(content)

    fun formatHotSeat(target: String, hostLabel: String): String = GroupPlayClassicParty.formatHotSeat(target, hostLabel)

    fun parseHotSeat(content: String): String? = GroupPlayClassicParty.parseHotSeat(content)

    const val COINFLIP_PREFIX = "COINFLIP:"
    const val REDPACKET_PREFIX = "REDPACKET:"

    fun formatCoinFlip(side: String, hostLabel: String): String = GroupPlayClassicDuel.formatCoinFlip(side, hostLabel)

    fun parseCoinFlip(content: String): String? = GroupPlayClassicDuel.parseCoinFlip(content)

    fun formatRedPacketJoke(amountLabel: String, hostLabel: String): String = GroupPlayClassicParty.formatRedPacketJoke(amountLabel, hostLabel)

    fun parseRedPacketJoke(content: String): String? = GroupPlayClassicParty.parseRedPacketJoke(content)

    const val CHARADES_PREFIX = "CHARADES:"
    const val NUMBERGUESS_PREFIX = "NUMGUESS:"

    fun formatCharades(prompt: String, hostLabel: String): String = GroupPlayClassicQuiz.formatCharades(prompt, hostLabel)

    fun parseCharades(content: String): String? = GroupPlayClassicQuiz.parseCharades(content)

    fun formatNumberGuess(secret: Int, max: Int, hostLabel: String): String = GroupPlayClassicQuiz.formatNumberGuess(secret, max, hostLabel)

    fun parseNumberGuess(content: String): Pair<Int, Int>? = GroupPlayClassicQuiz.parseNumberGuess(content)

    const val IMPOSTOR_PREFIX = "IMPOSTOR:"
    const val RIDDLE_PREFIX = "RIDDLE:"
    const val EMOJI_STORY_PREFIX = "EMOJISTORY:"

    fun formatRiddle(q: String, a: String, hostLabel: String): String = GroupPlayClassicQuiz.formatRiddle(q, a, hostLabel)

    fun parseRiddle(content: String): Pair<String, String>? = GroupPlayClassicQuiz.parseRiddle(content)

    fun formatImpostor(word: String, hostLabel: String): String = GroupPlayClassicParty.formatImpostor(word, hostLabel)

    fun parseImpostor(content: String): String? = GroupPlayClassicParty.parseImpostor(content)

    fun formatEmojiStory(seed: String, hostLabel: String): String = GroupPlayClassicParty.formatEmojiStory(seed, hostLabel)

    fun parseEmojiStory(content: String): String? = GroupPlayClassicParty.parseEmojiStory(content)

    const val SIMON_PREFIX = "SIMON:"
    const val HOTORNOT_PREFIX = "HOTORNOT:"
    const val ALPHABET_PREFIX = "ALPHABET:"

    fun formatSimon(seq: String, hostLabel: String): String = GroupPlayClassicDuel.formatSimon(seq, hostLabel)

    fun parseSimon(content: String): String? = GroupPlayClassicDuel.parseSimon(content)

    fun formatHotOrNot(topic: String, hostLabel: String): String = GroupPlayClassicParty.formatHotOrNot(topic, hostLabel)

    fun parseHotOrNot(content: String): String? = GroupPlayClassicParty.parseHotOrNot(content)

    fun formatAlphabet(letter: String, hostLabel: String): String = GroupPlayClassicQuiz.formatAlphabet(letter, hostLabel)

    fun parseAlphabet(content: String): String? = GroupPlayClassicQuiz.parseAlphabet(content)

    const val TRIVIA_PREFIX = "TRIVIA:"
    const val SPEED_PREFIX = "SPEED:"

    fun formatTrivia(q: String, a: String, hostLabel: String): String = GroupPlayClassicQuiz.formatTrivia(q, a, hostLabel)

    fun parseTrivia(content: String): Pair<String, String>? = GroupPlayClassicQuiz.parseTrivia(content)

    fun formatSpeedChallenge(sec: Int, hostLabel: String): String = GroupPlayClassicSprint.formatSpeedChallenge(sec, hostLabel)

    fun parseSpeedChallenge(content: String): Int? = GroupPlayClassicSprint.parseSpeedChallenge(content)

    const val TRUTH_OR_DARE_PREFIX = "TRUTHDARE:"
    const val NEVER_HAVE_PREFIX = "NEVERHAVE:"
    const val MEMORY_MATCH_PREFIX = "MEMORY:"
    const val DRAW_PROMPT_PREFIX = "DRAWPROMPT:"

    fun randomMemoryBoard(): String = GroupPlayClassicParty.randomMemoryBoard()

    fun formatTruthOrDare(mode: String, prompt: String, hostLabel: String): String = GroupPlayClassicParty.formatTruthOrDare(mode, prompt, hostLabel)

    fun parseTruthOrDare(content: String): Pair<String, String>? = GroupPlayClassicParty.parseTruthOrDare(content)

    fun formatNeverHaveIEver(prompt: String, hostLabel: String): String = GroupPlayClassicParty.formatNeverHaveIEver(prompt, hostLabel)

    fun parseNeverHaveIEver(content: String): String? = GroupPlayClassicParty.parseNeverHaveIEver(content)

    fun formatMemoryMatch(board: String, hostLabel: String): String = GroupPlayClassicParty.formatMemoryMatch(board, hostLabel)

    fun parseMemoryMatch(content: String): String? = GroupPlayClassicParty.parseMemoryMatch(content)

    fun formatDrawPrompt(prompt: String, hostLabel: String): String = GroupPlayClassicParty.formatDrawPrompt(prompt, hostLabel)

    fun parseDrawPrompt(content: String): String? = GroupPlayClassicParty.parseDrawPrompt(content)

    const val ICEBREAKER_PREFIX = "ICEBREAKER:"
    const val EMOJI_DUEL_PREFIX = "EMOJIDUEL:"
    const val RAPID_FIRE_PREFIX = "RAPIDFIRE:"

    fun randomEmojiDuel(): String = GroupPlayClassicDuel.randomEmojiDuel()

    fun formatIcebreaker(prompt: String, hostLabel: String): String = GroupPlayClassicParty.formatIcebreaker(prompt, hostLabel)

    fun parseIcebreaker(content: String): String? = GroupPlayClassicParty.parseIcebreaker(content)

    fun formatEmojiDuel(pair: String, hostLabel: String): String = GroupPlayClassicDuel.formatEmojiDuel(pair, hostLabel)

    fun parseEmojiDuel(content: String): String? = GroupPlayClassicDuel.parseEmojiDuel(content)

    fun formatRapidFire(topic: String, hostLabel: String): String = GroupPlayClassicSprint.formatRapidFire(topic, hostLabel)

    fun parseRapidFire(content: String): String? = GroupPlayClassicSprint.parseRapidFire(content)

    const val SCATTER_PREFIX = "SCATTER:"
    const val MINUTE_TALK_PREFIX = "MINUTETALK:"
    const val CAPTION_THIS_PREFIX = "CAPTION:"

    fun formatScatter(letter: String, category: String, hostLabel: String): String = GroupPlayClassicQuiz.formatScatter(letter, category, hostLabel)

    fun parseScatter(content: String): Pair<String, String>? = GroupPlayClassicQuiz.parseScatter(content)

    fun formatMinuteTalk(topic: String, hostLabel: String): String = GroupPlayClassicParty.formatMinuteTalk(topic, hostLabel)

    fun parseMinuteTalk(content: String): String? = GroupPlayClassicParty.parseMinuteTalk(content)

    fun formatCaptionThis(seed: String, hostLabel: String): String = GroupPlayClassicParty.formatCaptionThis(seed, hostLabel)

    fun parseCaptionThis(content: String): String? = GroupPlayClassicParty.parseCaptionThis(content)

    const val STORY_SWAP_PREFIX = "STORYSWAP:"
    const val KARAOKE_PREFIX = "KARAOKE:"
    const val BLIND_Q_PREFIX = "BLINDQ:"

    fun formatStorySwap(opener: String, hostLabel: String): String = GroupPlayClassicParty.formatStorySwap(opener, hostLabel)

    fun parseStorySwap(content: String): String? = GroupPlayClassicParty.parseStorySwap(content)

    fun formatKaraoke(line: String, hostLabel: String): String = GroupPlayClassicQuiz.formatKaraoke(line, hostLabel)

    fun parseKaraoke(content: String): String? = GroupPlayClassicQuiz.parseKaraoke(content)

    fun formatBlindQ(q: String, hostLabel: String): String = GroupPlayClassicQuiz.formatBlindQ(q, hostLabel)

    fun parseBlindQ(content: String): String? = GroupPlayClassicQuiz.parseBlindQ(content)

    const val FORTUNE_PREFIX = "FORTUNE:"
    const val EMOJI_QUIZ_PREFIX = "EMOJIQUIZ:"
    const val CHAIN_REACT_PREFIX = "CHAINREACT:"

    fun randomChainSeed(): String = GroupPlayClassicParty.randomChainSeed()

    fun formatFortune(text: String, hostLabel: String): String = GroupPlayClassicParty.formatFortune(text, hostLabel)

    fun parseFortune(content: String): String? = GroupPlayClassicParty.parseFortune(content)

    fun formatEmojiQuiz(prompt: String, answer: String, hostLabel: String): String = GroupPlayClassicQuiz.formatEmojiQuiz(prompt, answer, hostLabel)

    fun parseEmojiQuiz(content: String): Pair<String, String>? = GroupPlayClassicQuiz.parseEmojiQuiz(content)

    fun formatChainReact(seed: String, hostLabel: String): String = GroupPlayClassicParty.formatChainReact(seed, hostLabel)

    fun parseChainReact(content: String): String? = GroupPlayClassicParty.parseChainReact(content)

    const val DEBATE_PREFIX = "DEBATE:"
    const val MIRROR_PREFIX = "MIRROR:"
    const val HIDESEEK_PREFIX = "HIDESEEK:"
    const val TOAST_PREFIX = "TOAST:"

    fun randomHideEmoji(): String = GroupPlayClassicParty.randomHideEmoji()

    fun formatDebate(topic: String, hostLabel: String): String = GroupPlayClassicQuiz.formatDebate(topic, hostLabel)

    fun parseDebate(content: String): String? = GroupPlayClassicQuiz.parseDebate(content)

    fun formatMirror(line: String, hostLabel: String): String = GroupPlayClassicQuiz.formatMirror(line, hostLabel)

    fun parseMirror(content: String): String? = GroupPlayClassicQuiz.parseMirror(content)

    fun formatHideSeek(emoji: String, hostLabel: String): String = GroupPlayClassicParty.formatHideSeek(emoji, hostLabel)

    fun parseHideSeek(content: String): String? = GroupPlayClassicParty.parseHideSeek(content)

    fun formatToast(line: String, hostLabel: String): String = GroupPlayClassicQuiz.formatToast(line, hostLabel)

    fun parseToast(content: String): String? = GroupPlayClassicQuiz.parseToast(content)

    const val HOTPOTATO_PREFIX = "HOTPOTATO:"
    const val WORDHINT_PREFIX = "WORDHINT:"

    fun formatHotPotato(seconds: Int, hostLabel: String): String = GroupPlayClassicDuel.formatHotPotato(seconds, hostLabel)

    fun parseHotPotato(content: String): Int? = GroupPlayClassicDuel.parseHotPotato(content)

    fun formatWordHint(hint: String, answer: String, hostLabel: String): String = GroupPlayClassicWordGames.formatWordHint(hint, answer, hostLabel)

    fun parseWordHint(content: String): Pair<String, String>? = GroupPlayClassicWordGames.parseWordHint(content)

    const val SPYFALL_PREFIX = "SPYFALL:"
    const val ACROSTIC_PREFIX = "ACROSTIC:"
    const val EMOJI_TR_PREFIX = "EMOJITR:"

    fun formatSpyfall(location: String, hostLabel: String): String = GroupPlayClassicParty.formatSpyfall(location, hostLabel)

    fun parseSpyfall(content: String): String? = GroupPlayClassicParty.parseSpyfall(content)

    fun formatAcrostic(seed: String, hostLabel: String): String = GroupPlayClassicWordGames.formatAcrostic(seed, hostLabel)

    fun parseAcrostic(content: String): String? = GroupPlayClassicWordGames.parseAcrostic(content)

    fun formatEmojiTranslate(prompt: String, answer: String, hostLabel: String): String = GroupPlayClassicQuiz.formatEmojiTranslate(prompt, answer, hostLabel)

    fun parseEmojiTranslate(content: String): Pair<String, String>? = GroupPlayClassicQuiz.parseEmojiTranslate(content)

    const val TWENTYQ_PREFIX = "TWENTYQ:"
    const val RHYME_PREFIX = "RHYME:"
    const val ODDONE_PREFIX = "ODDONE:"

    fun formatTwentyQuestions(subject: String, hostLabel: String): String = GroupPlayClassicQuiz.formatTwentyQuestions(subject, hostLabel)

    fun parseTwentyQuestions(content: String): String? = GroupPlayClassicQuiz.parseTwentyQuestions(content)

    fun formatRhyme(seed: String, hostLabel: String): String = GroupPlayClassicWordGames.formatRhyme(seed, hostLabel)

    fun parseRhyme(content: String): String? = GroupPlayClassicWordGames.parseRhyme(content)

    fun formatOddOneOut(options: String, answer: String, hostLabel: String): String = GroupPlayClassicQuiz.formatOddOneOut(options, answer, hostLabel)

    fun parseOddOneOut(content: String): Pair<String, String>? = GroupPlayClassicQuiz.parseOddOneOut(content)

    const val CATEGORIES_PREFIX = "CATEGORIES:"
    const val PASSWORD_PREFIX = "PASSWORD:"
    const val TIMECAPSULE_PREFIX = "TIMECAPSULE:"

    fun formatCategories(cat: String, hostLabel: String): String = GroupPlayClassicQuiz.formatCategories(cat, hostLabel)

    fun parseCategories(content: String): String? = GroupPlayClassicQuiz.parseCategories(content)

    fun formatPasswordGame(hint: String, hostLabel: String): String = GroupPlayClassicWordGames.formatPasswordGame(hint, hostLabel)

    fun parsePasswordGame(content: String): String? = GroupPlayClassicWordGames.parsePasswordGame(content)

    fun formatTimeCapsule(note: String, hostLabel: String): String = GroupPlayClassicParty.formatTimeCapsule(note, hostLabel)

    fun parseTimeCapsule(content: String): String? = GroupPlayClassicParty.parseTimeCapsule(content)

    const val TABOO_PREFIX = "TABOO:"
    const val LIGHTNING_PREFIX = "LIGHTNING:"
    const val TWO_WORDS_PREFIX = "TWOWORDS:"

    fun formatTaboo(card: String, hostLabel: String): String = GroupPlayClassicWordGames.formatTaboo(card, hostLabel)

    fun parseTaboo(content: String): String? = GroupPlayClassicWordGames.parseTaboo(content)

    fun formatLightning(prompt: String, hostLabel: String): String = GroupPlayClassicSprint.formatLightning(prompt, hostLabel)

    fun parseLightning(content: String): String? = GroupPlayClassicSprint.parseLightning(content)

    fun formatTwoWords(seed: String, hostLabel: String): String = GroupPlayClassicWordGames.formatTwoWords(seed, hostLabel)

    fun parseTwoWords(content: String): String? = GroupPlayClassicWordGames.parseTwoWords(content)

    const val WHISPER_PREFIX = "WHISPER:"
    const val COUNTDOWN_RACE_PREFIX = "COUNTRACE:"

    fun formatWhisper(prompt: String, hostLabel: String): String = GroupPlayClassicParty.formatWhisper(prompt, hostLabel)

    fun parseWhisper(content: String): String? = GroupPlayClassicParty.parseWhisper(content)

    fun formatCountdownRace(seconds: Int, hostLabel: String): String = GroupPlayClassicDuel.formatCountdownRace(seconds, hostLabel)

    fun parseCountdownRace(content: String): String? = GroupPlayClassicDuel.parseCountdownRace(content)

    const val EMOJI_MEMORY_PREFIX = "EMOJIMEM:"
    const val GEO_GUESS_PREFIX = "GEOGUESS:"

    fun formatEmojiMemory(board: String, hostLabel: String): String = GroupPlayClassicParty.formatEmojiMemory(board, hostLabel)

    fun parseEmojiMemory(content: String): String? = GroupPlayClassicParty.parseEmojiMemory(content)

    fun formatGeoGuess(clue: String, hostLabel: String): String = GroupPlayClassicQuiz.formatGeoGuess(clue, hostLabel)

    fun parseGeoGuess(content: String): String? = GroupPlayClassicQuiz.parseGeoGuess(content)

    const val ONE_WORD_PREFIX = "ONEWORD:"
    const val SPEED_MATH_PREFIX = "SPEEDMATH:"
    const val STORY_SEED_PREFIX = "STORYSEED:"

    fun formatOneWord(word: String, hostLabel: String): String = GroupPlayClassicWordGames.formatOneWord(word, hostLabel)

    fun parseOneWord(content: String): String? = GroupPlayClassicWordGames.parseOneWord(content)

    fun formatSpeedMath(q: String, hostLabel: String): String = GroupPlayClassicQuiz.formatSpeedMath(q, hostLabel)

    fun parseSpeedMath(content: String): String? = GroupPlayClassicQuiz.parseSpeedMath(content)

    fun formatStorySeed(seed: String, hostLabel: String): String = GroupPlayClassicParty.formatStorySeed(seed, hostLabel)

    fun parseStorySeed(content: String): String? = GroupPlayClassicParty.parseStorySeed(content)

    const val WOULD_YOU_PREFIX2 = "WOULD2:"
    const val EMOJI_ONLY_PREFIX = "EMOJIONLY:"
    const val BLIND_DRAW_PREFIX = "BLINDDRAW:"

    fun formatWould2(a: String, b: String, hostLabel: String): String = GroupPlayClassicParty.formatWould2(a, b, hostLabel)

    fun parseWould2(content: String): Pair<String, String>? = GroupPlayClassicParty.parseWould2(content)

    fun formatEmojiOnly(prompt: String, hostLabel: String): String = GroupPlayClassicParty.formatEmojiOnly(prompt, hostLabel)

    fun parseEmojiOnly(content: String): String? = GroupPlayClassicParty.parseEmojiOnly(content)

    fun formatBlindDraw(token: String, hostLabel: String): String = GroupPlayClassicParty.formatBlindDraw(token, hostLabel)

    fun parseBlindDraw(content: String): String? = GroupPlayClassicParty.parseBlindDraw(content)

    const val ALPHABET_RACE_PREFIX = "ALPHARACE:"
    const val SILENT_MOVIE_PREFIX = "SILENTMOVIE:"
    const val COLOR_WORD_PREFIX = "COLORWORD:"

    fun formatAlphabetRace(start: String, hostLabel: String): String = GroupPlayClassicQuiz.formatAlphabetRace(start, hostLabel)

    fun parseAlphabetRace(content: String): String? = GroupPlayClassicQuiz.parseAlphabetRace(content)

    fun formatSilentMovie(prompt: String, hostLabel: String): String = GroupPlayClassicParty.formatSilentMovie(prompt, hostLabel)

    fun parseSilentMovie(content: String): String? = GroupPlayClassicParty.parseSilentMovie(content)

    fun formatColorWord(pair: String, hostLabel: String): String = GroupPlayClassicParty.formatColorWord(pair, hostLabel)

    fun parseColorWord(content: String): String? = GroupPlayClassicParty.parseColorWord(content)

    const val DEBATE_FLASH_PREFIX = "DEBATEFLASH:"
    const val QUICK_POLL_PREFIX = "QUICKPOLL:"

    fun formatDebateFlash(topic: String, hostLabel: String): String = GroupPlayClassicQuiz.formatDebateFlash(topic, hostLabel)

    fun parseDebateFlash(content: String): String? = GroupPlayClassicQuiz.parseDebateFlash(content)

    fun formatQuickPoll(options: String, hostLabel: String): String = GroupPlayClassicQuiz.formatQuickPoll(options, hostLabel)

    fun parseQuickPoll(content: String): String? = GroupPlayClassicQuiz.parseQuickPoll(content)

    const val MIRROR_ECHO_PREFIX = "MIRRORECHO:"
    const val SYNC_CLAP_PREFIX = "SYNCCLAP:"
    const val FACT_OR_FICTION_PREFIX = "FACTORFICTION:"

    fun formatMirrorEcho(line: String, hostLabel: String): String = GroupPlayClassicQuiz.formatMirrorEcho(line, hostLabel)

    fun parseMirrorEcho(content: String): String? = GroupPlayClassicQuiz.parseMirrorEcho(content)

    fun formatSyncClap(count: String, hostLabel: String): String = GroupPlayClassicSprint.formatSyncClap(count, hostLabel)

    fun parseSyncClap(content: String): String? = GroupPlayClassicSprint.parseSyncClap(content)

    fun formatFactOrFiction(item: String, hostLabel: String): String = GroupPlayClassicQuiz.formatFactOrFiction(item, hostLabel)

    fun parseFactOrFiction(content: String): String? = GroupPlayClassicQuiz.parseFactOrFiction(content)

    const val IMPULSE_DRAW_PREFIX = "IMPULSEDRAW:"
    const val WORD_SCRAMBLE_PREFIX = "WORDSCRAMBLE:"
    const val REACTION_DUEL_PREFIX = "REACTDUEL:"

    fun formatImpulseDraw(token: String, hostLabel: String): String = GroupPlayClassicParty.formatImpulseDraw(token, hostLabel)

    fun parseImpulseDraw(content: String): String? = GroupPlayClassicParty.parseImpulseDraw(content)

    fun formatWordScramble(pair: String, hostLabel: String): String = GroupPlayClassicWordGames.formatWordScramble(pair, hostLabel)

    fun parseWordScramble(content: String): String? = GroupPlayClassicWordGames.parseWordScramble(content)

    fun formatReactionDuel(pair: String, hostLabel: String): String = GroupPlayClassicDuel.formatReactionDuel(pair, hostLabel)

    fun parseReactionDuel(content: String): String? = GroupPlayClassicDuel.parseReactionDuel(content)

    const val CODE_BREAKER_PREFIX = "CODEBREAKER:"
    const val SILLY_LAW_PREFIX = "SILLYLAW:"
    const val EMOJI_MATH_PREFIX = "EMOJIMATH:"

    fun formatCodeBreaker(code: String, hostLabel: String): String = GroupPlayClassicQuiz.formatCodeBreaker(code, hostLabel)

    fun parseCodeBreaker(content: String): String? = GroupPlayClassicQuiz.parseCodeBreaker(content)

    fun formatSillyLaw(law: String, hostLabel: String): String = GroupPlayClassicParty.formatSillyLaw(law, hostLabel)

    fun parseSillyLaw(content: String): String? = GroupPlayClassicParty.parseSillyLaw(content)

    fun formatEmojiMath(expr: String, hostLabel: String): String = GroupPlayClassicQuiz.formatEmojiMath(expr, hostLabel)

    fun parseEmojiMath(content: String): String? = GroupPlayClassicQuiz.parseEmojiMath(content)

    const val PIN_THE_MOOD_PREFIX = "PINTHEMOOD:"
    const val REVOKE_RUSH_PREFIX = "REVOKERUSH:"
    const val SECRET_SIGNAL_PREFIX = "SECRETSIGNAL:"

    fun formatPinTheMood(mood: String, hostLabel: String): String = GroupPlayClassicParty.formatPinTheMood(mood, hostLabel)

    fun parsePinTheMood(content: String): String? = GroupPlayClassicParty.parsePinTheMood(content)

    fun formatRevokeRush(window: String, hostLabel: String): String = GroupPlayClassicParty.formatRevokeRush(window, hostLabel)

    fun parseRevokeRush(content: String): String? = GroupPlayClassicParty.parseRevokeRush(content)

    fun formatSecretSignal(signal: String, hostLabel: String): String = GroupPlayClassicParty.formatSecretSignal(signal, hostLabel)

    fun parseSecretSignal(content: String): String? = GroupPlayClassicParty.parseSecretSignal(content)

    const val IDEA_RELAY_PREFIX = "IDEARELAY:"
    const val TEMPO_TAP_PREFIX = "TEMPOTAP:"
    const val TRANSLATE_RELAY_PREFIX = "TRANSRELAY:"

    fun formatIdeaRelay(seed: String, hostLabel: String): String = GroupPlayClassicParty.formatIdeaRelay(seed, hostLabel)

    fun parseIdeaRelay(content: String): String? = GroupPlayClassicParty.parseIdeaRelay(content)

    fun formatTempoTap(beat: String, hostLabel: String): String = GroupPlayClassicSprint.formatTempoTap(beat, hostLabel)

    fun parseTempoTap(content: String): String? = GroupPlayClassicSprint.parseTempoTap(content)

    fun formatTranslateRelay(pair: String, hostLabel: String): String = GroupPlayClassicQuiz.formatTranslateRelay(pair, hostLabel)

    fun parseTranslateRelay(content: String): String? = GroupPlayClassicQuiz.parseTranslateRelay(content)

    const val INVITE_RACE_PREFIX = "INVITERACE:"
    const val MENTION_MAYHEM_PREFIX = "MENTIONMAY:"
    const val LINK_HUNT_PREFIX = "LINKHUNT:"

    fun formatInviteRace(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatInviteRace(mode, hostLabel)

    fun parseInviteRace(content: String): String? = GroupPlayClassicSprint.parseInviteRace(content)

    fun formatMentionMayhem(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatMentionMayhem(mode, hostLabel)

    fun parseMentionMayhem(content: String): String? = GroupPlayClassicSprint.parseMentionMayhem(content)

    fun formatLinkHunt(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatLinkHunt(mode, hostLabel)

    fun parseLinkHunt(content: String): String? = GroupPlayClassicSprint.parseLinkHunt(content)

    const val NUDGE_DASH_PREFIX = "NUDGEDASH:"
    const val CODE_CHECK_PREFIX = "CODECHECK:"
    const val TRUST_SPRINT_PREFIX = "TRUSTSPRINT:"

    fun formatNudgeDash(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatNudgeDash(mode, hostLabel)

    fun parseNudgeDash(content: String): String? = GroupPlayClassicSprint.parseNudgeDash(content)

    fun formatCodeCheck(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatCodeCheck(mode, hostLabel)

    fun parseCodeCheck(content: String): String? = GroupPlayClassicSprint.parseCodeCheck(content)

    fun formatTrustSprint(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatTrustSprint(mode, hostLabel)

    fun parseTrustSprint(content: String): String? = GroupPlayClassicSprint.parseTrustSprint(content)

    const val MOOD_METER_PREFIX = "MOODMETER:"
    const val FOCUS_SPRINT_PREFIX = "FOCUSPRINT:"
    const val GRATITUDE_ROUND_PREFIX = "GRATROUND:"

    fun formatMoodMeter(scale: String, hostLabel: String): String = GroupPlayClassicParty.formatMoodMeter(scale, hostLabel)

    fun parseMoodMeter(content: String): String? = GroupPlayClassicParty.parseMoodMeter(content)

    fun formatFocusSprint(window: String, hostLabel: String): String = GroupPlayClassicSprint.formatFocusSprint(window, hostLabel)

    fun parseFocusSprint(content: String): String? = GroupPlayClassicSprint.parseFocusSprint(content)

    fun formatGratitudeRound(prompt: String, hostLabel: String): String = GroupPlayClassicParty.formatGratitudeRound(prompt, hostLabel)

    fun parseGratitudeRound(content: String): String? = GroupPlayClassicParty.parseGratitudeRound(content)

    const val QR_QUEST_PREFIX = "QRQUEST:"
    const val CONTACT_SWAP_PREFIX = "CONTACTSWAP:"
    const val SCAN_SPRINT_PREFIX = "SCANSPRINT:"

    fun formatQrQuest(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatQrQuest(mode, hostLabel)

    fun parseQrQuest(content: String): String? = GroupPlayClassicSprint.parseQrQuest(content)

    fun formatContactSwap(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatContactSwap(mode, hostLabel)

    fun parseContactSwap(content: String): String? = GroupPlayClassicSprint.parseContactSwap(content)

    fun formatScanSprint(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatScanSprint(mode, hostLabel)

    fun parseScanSprint(content: String): String? = GroupPlayClassicSprint.parseScanSprint(content)

    const val SPOILER_RACE_PREFIX = "SPOILERRACE:"
    const val BLUR_BATTLE_PREFIX = "BLURBATTLE:"
    const val DOWNLOAD_DASH_PREFIX = "DLDASH:"

    fun formatSpoilerRace(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatSpoilerRace(mode, hostLabel)
    fun parseSpoilerRace(content: String): String? = GroupPlayClassicSprint.parseSpoilerRace(content)
    fun formatBlurBattle(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatBlurBattle(mode, hostLabel)
    fun parseBlurBattle(content: String): String? = GroupPlayClassicSprint.parseBlurBattle(content)
    fun formatDownloadDash(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatDownloadDash(mode, hostLabel)
    fun parseDownloadDash(content: String): String? = GroupPlayClassicSprint.parseDownloadDash(content)

    const val PIN_DROP_PREFIX = "PINDROP:"
    const val FILE_RELAY_PREFIX = "FILERELAY:"
    const val MAP_DASH_PREFIX = "MAPDASH:"
    const val VAULT_LOCK_PREFIX = "VAULTLOCK:"
    const val WATERMARK_HUNT_PREFIX = "WMHUNT:"
    const val SECURE_SPRINT_PREFIX = "SECURESPRINT:"

    fun formatPinDrop(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatPinDrop(mode, hostLabel)
    fun parsePinDrop(content: String): String? = GroupPlayClassicSprint.parsePinDrop(content)
    fun formatFileRelay(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatFileRelay(mode, hostLabel)
    fun parseFileRelay(content: String): String? = GroupPlayClassicSprint.parseFileRelay(content)
    fun formatMapDash(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatMapDash(mode, hostLabel)
    fun parseMapDash(content: String): String? = GroupPlayClassicSprint.parseMapDash(content)
    fun formatVaultLock(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatVaultLock(mode, hostLabel)
    fun parseVaultLock(content: String): String? = GroupPlayClassicSprint.parseVaultLock(content)
    fun formatWatermarkHunt(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatWatermarkHunt(mode, hostLabel)
    fun parseWatermarkHunt(content: String): String? = GroupPlayClassicSprint.parseWatermarkHunt(content)
    fun formatSecureSprint(mode: String, hostLabel: String): String = GroupPlayClassicSprint.formatSecureSprint(mode, hostLabel)
    fun parseSecureSprint(content: String): String? = GroupPlayClassicSprint.parseSecureSprint(content)
}
