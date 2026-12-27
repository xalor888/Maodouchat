package com.maodouchat.domain.groups


// 派对社交类（表情玩法/社交破冰/创意接龙等）：编解码实现（从 GroupPlayClassicPolicy 逐字搬出，零行为改动）。
internal object GroupPlayClassicParty {

    fun randomWordSeed(): String = GroupChainPolicy.randomWordSeed()

    fun formatWordChain(seed: String, userLabel: String): String =
        GroupChainPolicy.formatWordChain(seed, userLabel)

    fun formatWouldYouRather(a: String, b: String, hostLabel: String): String {
        val left = a.trim().take(80)
        val right = b.trim().take(80)
        return "${GroupPlayPolicy.WOULD_PREFIX}${GroupPlayFieldEscape.esc(left)}|${GroupPlayFieldEscape.esc(right)}|${hostLabel} would you rather"
    }

    fun parseWouldYouRather(content: String): Triple<String, String, String>? {
        if (!content.startsWith(GroupPlayPolicy.WOULD_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.WOULD_PREFIX)
        val parts = body.split('|').map { GroupPlayFieldEscape.unesc(it) }
        if (parts.size < 2) return null
        val a = parts[0]
        val b = parts[1]
        val label = parts.getOrNull(2).orEmpty()
        if (a.isBlank() || b.isBlank()) return null
        return Triple(a, b, label)
    }

    fun formatEmojiRain(hostLabel: String, emoji: String = rainEmojis.random()): String {
        val e = emoji.take(4).ifBlank { "🎉" }
        return "${GroupPlayPolicy.EMOJI_RAIN_PREFIX}${GroupPlayFieldEscape.esc(e)}|${hostLabel} started emoji rain $e"
    }

    fun parseEmojiRain(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.EMOJI_RAIN_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.EMOJI_RAIN_PREFIX)
        val emoji = GroupPlayFieldEscape.unesc(body.substringBefore('|')).ifBlank { return null }
        val rest = body.substringAfter('|', "")
        return emoji to rest
    }

    fun formatStory(seed: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.STORY_PREFIX,
            seed.trim().ifBlank { "Once upon a time in a chat group..." },
            hostLabel,
            "started a story",
            maxLength = 160,
        )

    fun parseStory(content: String): String? {
        if (!content.startsWith(GroupPlayPolicy.STORY_PREFIX)) return null
        return GroupPlayFieldEscape.unesc(content.removePrefix(GroupPlayPolicy.STORY_PREFIX).substringBefore('|'))
    }

    fun formatHotSeat(target: String, hostLabel: String): String {
        val t = target.trim().ifBlank { "someone" }.take(40)
        return GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.HOTSEAT_PREFIX, t, hostLabel, "put $t on the hot seat — ask a question!")
    }

    fun parseHotSeat(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.HOTSEAT_PREFIX, content)

    fun formatRedPacketJoke(amountLabel: String, hostLabel: String): String {
        val a = amountLabel.trim().ifBlank { "lucky" }.take(24)
        return GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.REDPACKET_PREFIX,
            a,
            hostLabel,
            "sent a fun red packet ($a) — claim in chat!",
            maxLength = 24,
        )
    }

    fun parseRedPacketJoke(content: String): String? {
        if (!content.startsWith(GroupPlayPolicy.REDPACKET_PREFIX)) return null
        return GroupPlayFieldEscape.unesc(content.removePrefix(GroupPlayPolicy.REDPACKET_PREFIX).substringBefore('|'))
    }

    fun formatImpostor(word: String, hostLabel: String): String {
        // Secret word in E2EE body; host privately knows; others discuss.
        return GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.IMPOSTOR_PREFIX,
            word.trim().ifBlank { "apple" },
            hostLabel,
            "started impostor — find the odd one out!",
            maxLength = 24,
        )
    }

    fun parseImpostor(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.IMPOSTOR_PREFIX, content)

    fun formatEmojiStory(seed: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.EMOJI_STORY_PREFIX,
            seed.trim().ifBlank { "✨" },
            hostLabel,
            "emoji story — continue in chat!",
            maxLength = 24,
        )

    fun parseEmojiStory(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.EMOJI_STORY_PREFIX, content)

    fun formatHotOrNot(topic: String, hostLabel: String): String {
        val t = topic.trim().ifBlank { "this idea" }.take(60)
        return GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.HOTORNOT_PREFIX, t, hostLabel, "hot or not: $t", maxLength = 60)
    }

    fun parseHotOrNot(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.HOTORNOT_PREFIX, content)

    fun randomMemoryBoard(): String = memoryEmojis.random()

    fun formatTruthOrDare(mode: String, prompt: String, hostLabel: String): String {
        val m = mode.trim().lowercase().let { if (it == "dare") "dare" else "truth" }
        val p = prompt.trim().take(80)
        return "${GroupPlayPolicy.TRUTH_OR_DARE_PREFIX}${GroupPlayFieldEscape.esc(m)}|${GroupPlayFieldEscape.esc(p)}|${hostLabel} truth-or-dare"
    }

    fun parseTruthOrDare(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.TRUTH_OR_DARE_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.TRUTH_OR_DARE_PREFIX)
        if (!body.contains('|')) return null
        val mode = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val prompt = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|'))
        if (prompt.isBlank()) return null
        return mode to prompt
    }

    fun formatNeverHaveIEver(prompt: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.NEVER_HAVE_PREFIX, prompt, hostLabel, "never-have-I-ever — react if you have!", maxLength = 100)

    fun parseNeverHaveIEver(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.NEVER_HAVE_PREFIX, content)

    fun formatMemoryMatch(board: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.MEMORY_MATCH_PREFIX,
            board.trim().ifBlank { randomMemoryBoard() },
            hostLabel,
            "memory match — find pairs!",
            maxLength = 24,
        )

    fun parseMemoryMatch(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MEMORY_MATCH_PREFIX, content)

    fun formatDrawPrompt(prompt: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.DRAW_PROMPT_PREFIX, prompt, hostLabel, "draw this (no words)!", maxLength = 60)

    fun parseDrawPrompt(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.DRAW_PROMPT_PREFIX, content)

    fun formatIcebreaker(prompt: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.ICEBREAKER_PREFIX, prompt, hostLabel, "icebreaker", maxLength = 100)

    fun parseIcebreaker(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.ICEBREAKER_PREFIX, content)

    fun formatMinuteTalk(topic: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.MINUTE_TALK_PREFIX, topic, hostLabel, "60s talk — go!", maxLength = 80)

    fun parseMinuteTalk(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MINUTE_TALK_PREFIX, content)

    fun formatCaptionThis(seed: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.CAPTION_THIS_PREFIX, seed, hostLabel, "caption this!")

    fun parseCaptionThis(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CAPTION_THIS_PREFIX, content)

    fun formatStorySwap(opener: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.STORY_SWAP_PREFIX, opener, hostLabel, "story swap — continue!", maxLength = 80)

    fun parseStorySwap(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.STORY_SWAP_PREFIX, content)

    fun randomChainSeed(): String = chainSeeds.random()

    fun formatFortune(text: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FORTUNE_PREFIX, text, hostLabel, "fortune cookie", maxLength = 80)

    fun parseFortune(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FORTUNE_PREFIX, content)

    fun formatChainReact(seed: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.CHAIN_REACT_PREFIX,
            seed.trim().ifBlank { randomChainSeed() },
            hostLabel,
            "chain react — reply with related emoji!",
            maxLength = 8,
        )

    fun parseChainReact(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CHAIN_REACT_PREFIX, content)

    fun randomHideEmoji(): String = hideEmojis.random()

    fun formatHideSeek(emoji: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.HIDESEEK_PREFIX,
            emoji.trim().ifBlank { randomHideEmoji() },
            hostLabel,
            "hide & seek — find the emoji in chat history!",
            maxLength = 8,
        )

    fun parseHideSeek(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.HIDESEEK_PREFIX, content)

    fun formatSpyfall(location: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SPYFALL_PREFIX, location, hostLabel, "spyfall — one spy doesn't know the place!")

    fun parseSpyfall(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SPYFALL_PREFIX, content)

    fun formatTimeCapsule(note: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.TIMECAPSULE_PREFIX, note, hostLabel, "time capsule — open later", maxLength = 80)

    fun parseTimeCapsule(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.TIMECAPSULE_PREFIX, content)

    fun formatWhisper(prompt: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.WHISPER_PREFIX, prompt, hostLabel, "whisper challenge", maxLength = 60)

    fun parseWhisper(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.WHISPER_PREFIX, content)

    fun formatEmojiMemory(board: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.EMOJI_MEMORY_PREFIX, board, hostLabel, "emoji memory — memorize then recall", maxLength = 24)

    fun parseEmojiMemory(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.EMOJI_MEMORY_PREFIX, content)

    fun formatStorySeed(seed: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.STORY_SEED_PREFIX, seed, hostLabel, "story seed — write the next sentence", maxLength = 50)

    fun parseStorySeed(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.STORY_SEED_PREFIX, content)

    fun formatWould2(a: String, b: String, hostLabel: String): String {
        return "${GroupPlayPolicy.WOULD_YOU_PREFIX2}${GroupPlayFieldEscape.esc(a.trim().take(30))}|${GroupPlayFieldEscape.esc(b.trim().take(30))}|${hostLabel} would you rather"
    }

    fun parseWould2(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.WOULD_YOU_PREFIX2)) return null
        val body = content.removePrefix(GroupPlayPolicy.WOULD_YOU_PREFIX2)
        val a = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val b = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|'))
        if (a.isBlank() || b.isBlank()) return null
        return a to b
    }

    fun formatEmojiOnly(prompt: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.EMOJI_ONLY_PREFIX, prompt, hostLabel, "emoji-only challenge", maxLength = 50)

    fun parseEmojiOnly(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.EMOJI_ONLY_PREFIX, content)

    fun formatBlindDraw(token: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.BLIND_DRAW_PREFIX, token, hostLabel, "blind draw — guess the emoji", maxLength = 8)

    fun parseBlindDraw(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.BLIND_DRAW_PREFIX, content)

    fun formatSilentMovie(prompt: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SILENT_MOVIE_PREFIX, prompt, hostLabel, "silent movie")

    fun parseSilentMovie(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SILENT_MOVIE_PREFIX, content)

    fun formatColorWord(pair: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.COLOR_WORD_PREFIX, pair, hostLabel, "color-word", maxLength = 30)

    fun parseColorWord(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.COLOR_WORD_PREFIX, content)

    fun formatImpulseDraw(token: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.IMPULSE_DRAW_PREFIX, token, hostLabel, "impulse draw", maxLength = 8)

    fun parseImpulseDraw(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.IMPULSE_DRAW_PREFIX, content)

    fun formatSillyLaw(law: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SILLY_LAW_PREFIX, law, hostLabel, "silly law", maxLength = 50)

    fun parseSillyLaw(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SILLY_LAW_PREFIX, content)

    fun formatPinTheMood(mood: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.PIN_THE_MOOD_PREFIX, mood, hostLabel, "pin the mood", maxLength = 20)

    fun parsePinTheMood(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.PIN_THE_MOOD_PREFIX, content)

    fun formatRevokeRush(window: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.REVOKE_RUSH_PREFIX, window, hostLabel, "revoke rush", maxLength = 10)

    fun parseRevokeRush(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.REVOKE_RUSH_PREFIX, content)

    fun formatSecretSignal(signal: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SECRET_SIGNAL_PREFIX, signal, hostLabel, "secret signal", maxLength = 30)

    fun parseSecretSignal(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SECRET_SIGNAL_PREFIX, content)

    fun formatIdeaRelay(seed: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.IDEA_RELAY_PREFIX, seed, hostLabel, "idea relay")

    fun parseIdeaRelay(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.IDEA_RELAY_PREFIX, content)

    fun formatMoodMeter(scale: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.MOOD_METER_PREFIX, scale, hostLabel, "mood meter", maxLength = 30)

    fun parseMoodMeter(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MOOD_METER_PREFIX, content)

    fun formatGratitudeRound(prompt: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.GRATITUDE_ROUND_PREFIX, prompt, hostLabel, "gratitude round")

    fun parseGratitudeRound(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.GRATITUDE_ROUND_PREFIX, content)
}
