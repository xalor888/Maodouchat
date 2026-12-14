package com.maodouchat.ui.component

import com.maodouchat.domain.groups.GroupPlayPolicy

/**
 * 群玩消息的「单行文案」解析：Dice / Poll / RPS / Lucky / 签到 / 各种派对玩法。
 *
 * 这段逻辑原来直接长在 `TextBubble` 的组合体里（170 行 `run { … }`，约 156 次
 * `GroupPlayPolicy.parseXxx` 调用）。每条**普通文本消息**都要把这 156 个
 * `startsWith` 走一遍——实测 28 行文本气泡合计 8.3ms（Robolectric，2026-12-07），
 * 而它对普通消息永远返回 null。
 *
 * 收进策略对象后：
 * 1. 闸门 [isCandidate] 只看首字符：所有玩法载荷都以大写 ASCII 字母开头
 *    （`DICE:` / `POLL:` / `CHECKIN:` …），普通中文/小写文本直接短路；
 * 2. 解析链可单测（黄金样例 + 「所有前缀都能过闸门」的反射守卫）；
 * 3. 组合体不再携带 170 行解析代码，重组时的字节码更大也无解析开销。
 */
internal object MessagePlayLabel {

    /**
     * 便宜的前缀闸门。所有 `GroupPlayPolicy.*_PREFIX` 常量都以 `A..Z` 或 `~` 开头
     * （见 `MessagePlayLabelTest.everyGroupPlayPrefixPassesGate`），所以普通文本在这里
     * 直接返回 false，不进入 156 次解析。
     */
    fun isCandidate(content: String): Boolean {
        if (content.isEmpty()) return false
        val first = content[0]
        return first in 'A'..'Z' || first == '~'
    }

    /** 返回玩法消息的单行文案；不是玩法载荷（或解析失败）返回 null。 */
    fun of(content: String): String? {
        if (!isCandidate(content)) return null
        GroupPlayPolicy.parseDice(content)?.let { (sides, value) -> return "Dice $value / $sides" }
        GroupPlayPolicy.parseRps(content)?.let { return "RPS: ${it}" }
        GroupPlayPolicy.parseLuckyDraw(content)?.let { (picker, target) -> return "Lucky: $picker -> $target" }
        if (content.startsWith(GroupPlayPolicy.CHECKIN_PREFIX)) { return content.removePrefix(GroupPlayPolicy.CHECKIN_PREFIX).substringAfter('|', content) }
        if (content.startsWith(GroupPlayPolicy.TRUTH_PREFIX)) { return "Truth: " + content.removePrefix(GroupPlayPolicy.TRUTH_PREFIX).substringAfter('|', content) }
        if (content.startsWith(GroupPlayPolicy.ANON_PREFIX)) { return "Anon: " + content.removePrefix(GroupPlayPolicy.ANON_PREFIX).substringAfter('|', content) }
        GroupPlayPolicy.parseReactionRace(content)?.let { (token, label) -> return "Race $token: $label" }
        GroupPlayPolicy.parseNumberBomb(content)?.let { (max, _, label) -> return "Bomb 1-$max: $label" }
        if (content.startsWith(GroupPlayPolicy.WORD_PREFIX)) { return content.removePrefix(GroupPlayPolicy.WORD_PREFIX).substringAfter('|', content) }
        GroupPlayPolicy.parseWouldYouRather(content)?.let { (a, b, _) -> return "Would you rather: $a  OR  $b" }
        if (content.startsWith(GroupPlayPolicy.EMOJI_RAIN_PREFIX)) { return content.removePrefix(GroupPlayPolicy.EMOJI_RAIN_PREFIX).substringAfter('|', content) }
        GroupPlayPolicy.parseTwoTruthsOneLie(content)?.let { items -> return "Two truths & one lie: " + items.joinToString(" / ") }
        if (content.startsWith(GroupPlayPolicy.QUIZ_PREFIX)) {
            // 9.224：走 parseQuiz 拿到 unesc 后的题目（直接 substringBefore 会残留转义符）
            val q = GroupPlayPolicy.parseQuiz(content)?.first
                ?: content.removePrefix(GroupPlayPolicy.QUIZ_PREFIX).substringBefore('|')
            return "Quiz: $q"
        }
        GroupPlayPolicy.parseCharades(content)?.let { return "Charades: ${it}" }
        GroupPlayPolicy.parseNumberGuess(content)?.let { (_, max) -> return "Number guess 1..$max" }
        GroupPlayPolicy.parseRiddle(content)?.let { (q, _) -> return "Riddle: $q" }
        GroupPlayPolicy.parseImpostor(content)?.let { return "Impostor game started" }
        GroupPlayPolicy.parseEmojiStory(content)?.let { return "Emoji story: ${it}" }
        GroupPlayPolicy.parseSimon(content)?.let { return "Simon: ${it}" }
        GroupPlayPolicy.parseHotOrNot(content)?.let { return "Hot or not: ${it}" }
        GroupPlayPolicy.parseAlphabet(content)?.let { return "Alphabet ${it}" }
        GroupPlayPolicy.parseTrivia(content)?.let { (q, _) -> return "Trivia: $q" }
        GroupPlayPolicy.parseSpeedChallenge(content)?.let { return "Speed ${it}s" }
        GroupPlayPolicy.parseFortune(content)?.let { return "Fortune: ${it}" }
        GroupPlayPolicy.parseEmojiQuiz(content)?.let { (p, _) -> return "Emoji quiz: $p" }
        GroupPlayPolicy.parseChainReact(content)?.let { return "Chain: ${it}" }
        GroupPlayPolicy.parseDebate(content)?.let { return "Debate: ${it}" }
        GroupPlayPolicy.parseMirror(content)?.let { return "Mirror: ${it}" }
        GroupPlayPolicy.parseHideSeek(content)?.let { return "Hide&Seek: ${it}" }
        GroupPlayPolicy.parseToast(content)?.let { return "Roast: ${it}" }
        GroupPlayPolicy.parseHotPotato(content)?.let { return "Hot potato ${it}s" }
        GroupPlayPolicy.parseWordHint(content)?.let { (h, _) -> return "Word hint: $h" }
        GroupPlayPolicy.parseSpyfall(content)?.let { return "Spyfall @ ${it}" }
        GroupPlayPolicy.parseAcrostic(content)?.let { return "Acrostic: ${it}" }
        GroupPlayPolicy.parseEmojiTranslate(content)?.let { (p, _) -> return "Emoji TR: $p" }
        GroupPlayPolicy.parseTwentyQuestions(content)?.let { return "20Q: ${it}" }
        GroupPlayPolicy.parseRhyme(content)?.let { return "Rhyme: ${it}" }
        GroupPlayPolicy.parseOddOneOut(content)?.let { (o, _) -> return "Odd one: $o" }
        GroupPlayPolicy.parseCategories(content)?.let { return "Categories: ${it}" }
        GroupPlayPolicy.parsePasswordGame(content)?.let { return "Password game: ${it}" }
        GroupPlayPolicy.parseTimeCapsule(content)?.let { return "Capsule: ${it}" }
        GroupPlayPolicy.parseTaboo(content)?.let { return "Taboo: ${it.substringBefore('|')}" }
        GroupPlayPolicy.parseLightning(content)?.let { return "Lightning: ${it}" }
        GroupPlayPolicy.parseTwoWords(content)?.let { return "Two words: ${it}" }
        GroupPlayPolicy.parseWhisper(content)?.let { return "Whisper: ${it}" }
        GroupPlayPolicy.parseEmojiDuel(content)?.let { return "Emoji duel: ${it}" }
        GroupPlayPolicy.parseCountdownRace(content)?.let { return "Race ${it}s" }
        GroupPlayPolicy.parseRapidFire(content)?.let { return "Rapid: ${it}" }
        GroupPlayPolicy.parseEmojiMemory(content)?.let { return "Memory: ${it}" }
        GroupPlayPolicy.parseGeoGuess(content)?.let { return "Geo: ${it}" }
        GroupPlayPolicy.parseOneWord(content)?.let { return "One word: ${it}" }
        GroupPlayPolicy.parseSpeedMath(content)?.let { return "Math: ${it}" }
        GroupPlayPolicy.parseStorySeed(content)?.let { return "Story: ${it}" }
        GroupPlayPolicy.parseWould2(content)?.let { (a, b) -> return "Would you: $a OR $b" }
        GroupPlayPolicy.parseEmojiOnly(content)?.let { return "Emoji only: ${it}" }
        GroupPlayPolicy.parseBlindDraw(content)?.let { return "Blind draw" }
        GroupPlayPolicy.parseAlphabetRace(content)?.let { return "Alphabet: ${it}" }
        GroupPlayPolicy.parseSilentMovie(content)?.let { return "Silent movie: ${it}" }
        GroupPlayPolicy.parseColorWord(content)?.let { return "Color word: ${it}" }
        GroupPlayPolicy.parseDebateFlash(content)?.let { return "Debate: ${it}" }
        GroupPlayPolicy.parseEmojiStory(content)?.let { return "Emoji story: ${it}" }
        GroupPlayPolicy.parseQuickPoll(content)?.let { return "Quick poll: ${it}" }
        GroupPlayPolicy.parseMirrorEcho(content)?.let { return "Mirror: ${it}" }
        GroupPlayPolicy.parseSyncClap(content)?.let { return "Sync clap x${it}" }
        GroupPlayPolicy.parseFactOrFiction(content)?.let { return "Fact?: ${it}" }
        GroupPlayPolicy.parseImpulseDraw(content)?.let { return "Impulse: ${it}" }
        GroupPlayPolicy.parseWordScramble(content)?.let { return "Scramble: ${it}" }
        GroupPlayPolicy.parseReactionDuel(content)?.let { return "React duel: ${it}" }
        GroupPlayPolicy.parseCodeBreaker(content)?.let { return "Code breaker" }
        GroupPlayPolicy.parseSillyLaw(content)?.let { return "Law: ${it}" }
        GroupPlayPolicy.parseEmojiMath(content)?.let { return "Emoji math: ${it}" }
        GroupPlayPolicy.parsePinTheMood(content)?.let { return "Mood pin: ${it}" }
        GroupPlayPolicy.parseRevokeRush(content)?.let { return "Revoke rush ${it}" }
        GroupPlayPolicy.parseSecretSignal(content)?.let { return "Signal: ${it}" }
        GroupPlayPolicy.parseMoodMeter(content)?.let { return "Mood meter: ${it}" }
        GroupPlayPolicy.parseFocusSprint(content)?.let { return "Focus sprint ${it}" }
        GroupPlayPolicy.parseGratitudeRound(content)?.let { return "Gratitude: ${it}" }
        GroupPlayPolicy.parseIdeaRelay(content)?.let { return "Idea relay: ${it}" }
        GroupPlayPolicy.parseTempoTap(content)?.let { return "Tempo tap ${it}" }
        GroupPlayPolicy.parseTranslateRelay(content)?.let { return "Translate: ${it}" }
        GroupPlayPolicy.parseInviteRace(content)?.let { return "Invite race: ${it}" }
        GroupPlayPolicy.parseMentionMayhem(content)?.let { return "Mention mayhem: ${it}" }
        GroupPlayPolicy.parseLinkHunt(content)?.let { return "Link hunt: ${it}" }
        GroupPlayPolicy.parseNudgeDash(content)?.let { return "Nudge dash: ${it}" }
        GroupPlayPolicy.parseCodeCheck(content)?.let { return "Code check: ${it}" }
        GroupPlayPolicy.parseTrustSprint(content)?.let { return "Trust sprint: ${it}" }
        GroupPlayPolicy.parseQrQuest(content)?.let { return "QR quest: ${it}" }
        GroupPlayPolicy.parseContactSwap(content)?.let { return "Contact swap: ${it}" }
        GroupPlayPolicy.parseScanSprint(content)?.let { return "Scan sprint: ${it}" }
        GroupPlayPolicy.parseSpoilerRace(content)?.let { return "Spoiler race: ${it}" }
        GroupPlayPolicy.parseBlurBattle(content)?.let { return "Blur battle: ${it}" }
        GroupPlayPolicy.parseDownloadDash(content)?.let { return "Download dash: ${it}" }
        GroupPlayPolicy.parsePinDrop(content)?.let { return "Pin drop: ${it}" }
        GroupPlayPolicy.parseFileRelay(content)?.let { return "File relay: ${it}" }
        GroupPlayPolicy.parseMapDash(content)?.let { return "Map dash: ${it}" }
        GroupPlayPolicy.parseVaultLock(content)?.let { return "Vault lock: ${it}" }
        GroupPlayPolicy.parseWatermarkHunt(content)?.let { return "Watermark hunt: ${it}" }
        GroupPlayPolicy.parseSecureSprint(content)?.let { return "Secure sprint: ${it}" }
        GroupPlayPolicy.parsePhotoRace(content)?.let { return "Photo race: ${it}" }
        GroupPlayPolicy.parseClipDash(content)?.let { return "Clip dash: ${it}" }
        GroupPlayPolicy.parseFrameHunt(content)?.let { return "Frame hunt: ${it}" }
        GroupPlayPolicy.parseSummaryCircle(content)?.let { return "Summary circle: ${it}" }
        GroupPlayPolicy.parseRewriteRelay(content)?.let { return "Rewrite relay: ${it}" }
        GroupPlayPolicy.parsePromptSprint(content)?.let { return "Prompt sprint: ${it}"
        }
        GroupPlayPolicy.parseSuggestCircle(content)?.let { return "Suggest circle: " + it }
        GroupPlayPolicy.parseVoiceRace(content)?.let { return "Voice race: " + it }
        GroupPlayPolicy.parseReplySprint(content)?.let { return "Reply sprint: " + it
        }
        GroupPlayPolicy.parsePixelQuest(content)?.let { return "Pixel quest: " + it }
        GroupPlayPolicy.parseAssistCircle(content)?.let { return "Assist circle: " + it }
        GroupPlayPolicy.parseDecisionDash(content)?.let { return "Decision dash: " + it
        }
        GroupPlayPolicy.parseDocHunt(content)?.let { return "Doc hunt: " + it }
        GroupPlayPolicy.parseMeaningRace(content)?.let { return "Meaning race: " + it }
        GroupPlayPolicy.parseInsightSprint(content)?.let { return "Insight sprint: " + it }
        GroupPlayPolicy.parseGifRelay(content)?.let { return "Gif relay: " + it }
        GroupPlayPolicy.parseMarkHunt(content)?.let { return "Mark hunt: " + it }
        GroupPlayPolicy.parseLeakSprint(content)?.let { return "Leak sprint: " + it }
        GroupPlayPolicy.parseVoiceRing(content)?.let { return "Voice ring: " + it }
        GroupPlayPolicy.parseVideoStage(content)?.let { return "Video stage: " + it }
        GroupPlayPolicy.parseRingDash(content)?.let { return "Ring dash: " + it }
        GroupPlayPolicy.parseWallPick(content)?.let { return "Wall pick: " + it }
        GroupPlayPolicy.parseFontRace(content)?.let { return "Font race: " + it }
        GroupPlayPolicy.parseThemeSprint(content)?.let { return "Theme sprint: " + it }
        GroupPlayPolicy.parseUnreadRush(content)?.let { return "Unread rush: " + it }
        GroupPlayPolicy.parseRingChoir(content)?.let { return "Ring choir: " + it }
        GroupPlayPolicy.parseAlertSprint(content)?.let { return "Alert sprint: " + it }
        GroupPlayPolicy.parseSoundWave(content)?.let { return "Sound wave: " + it }
        GroupPlayPolicy.parsePreviewMask(content)?.let { return "Preview mask: " + it }
        GroupPlayPolicy.parseBeepDash(content)?.let { return "Beep dash: " + it }
        GroupPlayPolicy.parsePushRace(content)?.let { return "Push race: " + it }
        GroupPlayPolicy.parseRemindCircle(content)?.let { return "Remind circle: " + it }
        GroupPlayPolicy.parseWakeSprint(content)?.let { return "Wake sprint: " + it }
        GroupPlayPolicy.parseQuietHour(content)?.let { return "Quiet hour: " + it }
        GroupPlayPolicy.parseOfflineHint(content)?.let { return "Offline hint: " + it }
        GroupPlayPolicy.parseFallbackDash(content)?.let { return "Fallback dash: " + it }
        GroupPlayPolicy.parseClickBeat(content)?.let { return "Click beat: " + it }
        GroupPlayPolicy.parseBuzzRelay(content)?.let { return "Buzz relay: " + it }
        GroupPlayPolicy.parseFeelSprint(content)?.let { return "Feel sprint: " + it }
        GroupPlayPolicy.parseSlideRace(content)?.let { return "Slide race: " + it }
        GroupPlayPolicy.parseFadeCircle(content)?.let { return "Fade circle: " + it }
        GroupPlayPolicy.parseSpringDash(content)?.let { return "Spring dash: " + it }
        GroupPlayPolicy.parseSnapGuard(content)?.let { return "Snap guard: " + it }
        GroupPlayPolicy.parseRecentsHide(content)?.let { return "Recents hide: " + it }
        GroupPlayPolicy.parseShieldSprint(content)?.let { return "Shield sprint: " + it }
        GroupPlayPolicy.parseCopyLock(content)?.let { return "Copy lock: " + it }
        GroupPlayPolicy.parseExportSeal(content)?.let { return "Export seal: " + it }
        GroupPlayPolicy.parseLeakWall(content)?.let { return "Leak wall: " + it }
        GroupPlayPolicy.parseForwardSeal(content)?.let { return "Forward seal: " + it }
        GroupPlayPolicy.parseChatExportLock(content)?.let { return "Chat export lock: " + it }
        GroupPlayPolicy.parseVaultFence(content)?.let { return "Vault fence: " + it }
        GroupPlayPolicy.parseSealSprint(content)?.let { return "Seal sprint: " + it }
        GroupPlayPolicy.parsePqxdhDash(content)?.let { return "PQXDH dash: " + it }
        GroupPlayPolicy.parseCertRelay(content)?.let { return "Cert relay: " + it }
        GroupPlayPolicy.parseMarkSprint(content)?.let { return "Mark sprint: " + it }
        GroupPlayPolicy.parseFadeTimer(content)?.let { return "Fade timer: " + it }
        GroupPlayPolicy.parseStampRelay(content)?.let { return "Stamp relay: " + it }
        GroupPlayPolicy.parseLinkLock(content)?.let { return "Link lock: " + it }
        GroupPlayPolicy.parsePreviewMute(content)?.let { return "Preview mute: " + it }
        GroupPlayPolicy.parseUrlFence(content)?.let { return "URL fence: " + it }
        GroupPlayPolicy.parseNotifMask(content)?.let { return "Notif mask: " + it }
        GroupPlayPolicy.parseListBlur(content)?.let { return "List blur: " + it }
        GroupPlayPolicy.parseTraySeal(content)?.let { return "Tray seal: " + it }
        return null
    }
}
