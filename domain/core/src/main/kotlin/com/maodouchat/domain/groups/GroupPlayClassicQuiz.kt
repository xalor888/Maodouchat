package com.maodouchat.domain.groups


// 问答知识类（测验/谜语/知识竞答等）：编解码实现（从 GroupPlayClassicPolicy 逐字搬出，零行为改动）。
internal object GroupPlayClassicQuiz {

    fun formatTwoTruthsOneLie(t1: String, t2: String, lie: String, hostLabel: String): String {
        val a = t1.trim().take(80)
        val b = t2.trim().take(80)
        val c = lie.trim().take(80)
        // Order shuffled client-side for display; lie index embedded for E2EE peers
        return "${GroupPlayPolicy.TRUTHS_PREFIX}2|${GroupPlayFieldEscape.esc(a)}|${GroupPlayFieldEscape.esc(b)}|${GroupPlayFieldEscape.esc(c)}|${hostLabel} two truths & one lie"
    }

    fun parseTwoTruthsOneLie(content: String): List<String>? {
        if (!content.startsWith(GroupPlayPolicy.TRUTHS_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.TRUTHS_PREFIX)
        val parts = body.split('|').map { GroupPlayFieldEscape.unesc(it) }
        if (parts.size < 4) return null
        return listOf(parts[1], parts[2], parts[3]).filter { it.isNotBlank() }
    }

    fun formatQuiz(question: String, answer: String, options: List<String>, hostLabel: String): String {
        // 先逐项 esc 再 join，此前 join 后才 esc，选项内的 ^/| 与连接符
        // 一并被转义，解析端无法区分导致选项断裂（round-trip 破坏）
        val opts = options.joinToString("^") { GroupPlayFieldEscape.esc(it.take(40)) }
        return "${GroupPlayPolicy.QUIZ_PREFIX}${GroupPlayFieldEscape.esc(question.take(120))}|${GroupPlayFieldEscape.esc(answer)}|${opts}|${hostLabel} quiz"
    }

    fun parseQuiz(content: String): Triple<String, String, List<String>>? {
        if (!content.startsWith(GroupPlayPolicy.QUIZ_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.QUIZ_PREFIX)
        // 选项段先按 ^ 切分再逐项 unesc，与 format 的「先 esc 再 join」对偶；
        // q/ans 仍整段 unesc。旧格式（无真 ^ 分隔）退化为单项展示，不崩溃。
        val parts = body.split('|')
        if (parts.size < 3) return null
        val q = GroupPlayFieldEscape.unesc(parts[0])
        val ans = GroupPlayFieldEscape.unesc(parts[1])
        val opts = parts[2].split('^').filter { it.isNotBlank() }.map { GroupPlayFieldEscape.unesc(it) }
        return Triple(q, ans, opts)
    }

    fun formatCharades(prompt: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.CHARADES_PREFIX,
            prompt.trim().ifBlank { "mystery" },
            hostLabel,
            "charades — act it out!",
        )

    fun parseCharades(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CHARADES_PREFIX, content)

    fun formatNumberGuess(secret: Int, max: Int, hostLabel: String): String {
        // Secret is client-local in E2EE body; others only see range.
        return "${GroupPlayPolicy.NUMBERGUESS_PREFIX}$secret|$max|${hostLabel} number guess 1..$max"
    }

    fun parseNumberGuess(content: String): Pair<Int, Int>? {
        if (!content.startsWith(GroupPlayPolicy.NUMBERGUESS_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.NUMBERGUESS_PREFIX)
        val secret = GroupPlayFieldEscape.unesc(body.substringBefore('|')).toIntOrNull() ?: return null
        val max = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|')).toIntOrNull() ?: return null
        return secret to max
    }

    fun formatRiddle(q: String, a: String, hostLabel: String): String {
        val qq = q.trim().take(80)
        val aa = a.trim().take(40)
        return "${GroupPlayPolicy.RIDDLE_PREFIX}${GroupPlayFieldEscape.esc(qq)}|${GroupPlayFieldEscape.esc(aa)}|${hostLabel} riddle"
    }

    fun parseRiddle(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.RIDDLE_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.RIDDLE_PREFIX)
        // 畸形格式（缺分隔符）拒绝解析，避免 a 回退为 q 的错误展示
        if (!body.contains('|')) return null
        val q = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val a = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|'))
        if (q.isBlank()) return null
        return q to a
    }

    fun formatAlphabet(letter: String, hostLabel: String): String {
        val L = letter.trim().take(1).uppercase().ifBlank { "A" }
        return "${GroupPlayPolicy.ALPHABET_PREFIX}$L|${hostLabel} alphabet race — name something starting with $L"
    }

    fun parseAlphabet(content: String): String? {
        if (!content.startsWith(GroupPlayPolicy.ALPHABET_PREFIX)) return null
        return GroupPlayFieldEscape.unesc(content.removePrefix(GroupPlayPolicy.ALPHABET_PREFIX).substringBefore('|')).ifBlank { null }
    }

    fun formatTrivia(q: String, a: String, hostLabel: String): String {
        return "${GroupPlayPolicy.TRIVIA_PREFIX}${GroupPlayFieldEscape.esc(q.take(80))}|${GroupPlayFieldEscape.esc(a.take(40))}|${hostLabel} trivia"
    }

    fun parseTrivia(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.TRIVIA_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.TRIVIA_PREFIX)
        // 同 riddle，缺分隔符的畸形格式拒绝解析
        if (!body.contains('|')) return null
        val q = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val a = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|'))
        if (q.isBlank()) return null
        return q to a
    }

    fun formatScatter(letter: String, category: String, hostLabel: String): String {
        val l = letter.trim().take(2).uppercase()
        val c = category.trim().take(24)
        return "${GroupPlayPolicy.SCATTER_PREFIX}${GroupPlayFieldEscape.esc(l)}|${GroupPlayFieldEscape.esc(c)}|${hostLabel} scattergories — name one!"
    }

    fun parseScatter(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.SCATTER_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.SCATTER_PREFIX)
        val letter = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val cat = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|'))
        if (letter.isBlank() || cat.isBlank()) return null
        return letter to cat
    }

    fun formatKaraoke(line: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.KARAOKE_PREFIX, line, hostLabel, "karaoke challenge", maxLength = 80)

    fun parseKaraoke(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.KARAOKE_PREFIX, content)

    fun formatBlindQ(q: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.BLIND_Q_PREFIX, q, hostLabel, "blind Q — guess about someone!", maxLength = 80)

    fun parseBlindQ(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.BLIND_Q_PREFIX, content)

    fun formatEmojiQuiz(prompt: String, answer: String, hostLabel: String): String {
        val p = prompt.trim().take(24)
        val a = answer.trim().take(40)
        return "${GroupPlayPolicy.EMOJI_QUIZ_PREFIX}${GroupPlayFieldEscape.esc(p)}|${GroupPlayFieldEscape.esc(a)}|${hostLabel} emoji quiz"
    }

    fun parseEmojiQuiz(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.EMOJI_QUIZ_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.EMOJI_QUIZ_PREFIX)
        if (!body.contains('|')) return null
        val p = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val a = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|'))
        if (p.isBlank()) return null
        return p to a
    }

    fun formatDebate(topic: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.DEBATE_PREFIX, topic, hostLabel, "debate — pick a side!", maxLength = 80)

    fun parseDebate(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.DEBATE_PREFIX, content)

    fun formatMirror(line: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.MIRROR_PREFIX, line, hostLabel, "mirror — repeat in your style", maxLength = 100)

    fun parseMirror(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MIRROR_PREFIX, content)

    fun formatToast(line: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.TOAST_PREFIX, line, hostLabel, "friendly roast", maxLength = 80)

    fun parseToast(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.TOAST_PREFIX, content)

    fun formatWordHint(hint: String, answer: String, hostLabel: String): String = GroupPlayClassicWordGames.formatWordHint(hint, answer, hostLabel)

    fun parseWordHint(content: String): Pair<String, String>? = GroupPlayClassicWordGames.parseWordHint(content)

    fun formatAcrostic(seed: String, hostLabel: String): String = GroupPlayClassicWordGames.formatAcrostic(seed, hostLabel)

    fun parseAcrostic(content: String): String? = GroupPlayClassicWordGames.parseAcrostic(content)

    fun formatEmojiTranslate(prompt: String, answer: String, hostLabel: String): String {
        val p = prompt.trim().take(24)
        val a = answer.trim().take(40)
        return "${GroupPlayPolicy.EMOJI_TR_PREFIX}${GroupPlayFieldEscape.esc(p)}|${GroupPlayFieldEscape.esc(a)}|${hostLabel} emoji translate"
    }

    fun parseEmojiTranslate(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.EMOJI_TR_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.EMOJI_TR_PREFIX)
        val p = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val a = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|'))
        if (p.isBlank()) return null
        return p to a
    }

    fun formatTwentyQuestions(subject: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.TWENTYQ_PREFIX, subject, hostLabel, "20 questions — yes/no only!")

    fun parseTwentyQuestions(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.TWENTYQ_PREFIX, content)

    fun formatRhyme(seed: String, hostLabel: String): String = GroupPlayClassicWordGames.formatRhyme(seed, hostLabel)

    fun parseRhyme(content: String): String? = GroupPlayClassicWordGames.parseRhyme(content)

    fun formatOddOneOut(options: String, answer: String, hostLabel: String): String {
        val o = options.trim().take(80)
        val a = answer.trim().take(40)
        return "${GroupPlayPolicy.ODDONE_PREFIX}${GroupPlayFieldEscape.esc(o)}|${GroupPlayFieldEscape.esc(a)}|${hostLabel} odd one out"
    }

    fun parseOddOneOut(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.ODDONE_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.ODDONE_PREFIX)
        val o = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val a = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|'))
        if (o.isBlank()) return null
        return o to a
    }

    fun formatCategories(cat: String, hostLabel: String): String {
        val c = cat.trim().take(30)
        return GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.CATEGORIES_PREFIX, c, hostLabel, "categories — name things in '$c'", maxLength = 30)
    }

    fun parseCategories(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CATEGORIES_PREFIX, content)

    fun formatPasswordGame(hint: String, hostLabel: String): String = GroupPlayClassicWordGames.formatPasswordGame(hint, hostLabel)

    fun parsePasswordGame(content: String): String? = GroupPlayClassicWordGames.parsePasswordGame(content)

    fun formatTaboo(card: String, hostLabel: String): String = GroupPlayClassicWordGames.formatTaboo(card, hostLabel)

    fun parseTaboo(content: String): String? = GroupPlayClassicWordGames.parseTaboo(content)

    fun formatTwoWords(seed: String, hostLabel: String): String = GroupPlayClassicWordGames.formatTwoWords(seed, hostLabel)

    fun parseTwoWords(content: String): String? = GroupPlayClassicWordGames.parseTwoWords(content)

    fun formatGeoGuess(clue: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.GEO_GUESS_PREFIX, clue, hostLabel, "geo guess", maxLength = 50)

    fun parseGeoGuess(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.GEO_GUESS_PREFIX, content)

    fun formatOneWord(word: String, hostLabel: String): String = GroupPlayClassicWordGames.formatOneWord(word, hostLabel)

    fun parseOneWord(content: String): String? = GroupPlayClassicWordGames.parseOneWord(content)

    fun formatSpeedMath(q: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.SPEED_MATH_PREFIX, q, hostLabel, "speed math — first correct wins", maxLength = 20)

    fun parseSpeedMath(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SPEED_MATH_PREFIX, content)

    fun formatAlphabetRace(start: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.ALPHABET_RACE_PREFIX, start, hostLabel, "alphabet race", maxLength = 4)

    fun parseAlphabetRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.ALPHABET_RACE_PREFIX, content)

    fun formatDebateFlash(topic: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.DEBATE_FLASH_PREFIX, topic, hostLabel, "debate flash - 30s side", maxLength = 50)

    fun parseDebateFlash(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.DEBATE_FLASH_PREFIX, content)

    fun formatQuickPoll(options: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.QUICK_POLL_PREFIX, options, hostLabel, "quick poll", maxLength = 60)

    fun parseQuickPoll(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.QUICK_POLL_PREFIX, content)

    fun formatMirrorEcho(line: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.MIRROR_ECHO_PREFIX, line, hostLabel, "mirror echo — reverse it", maxLength = 50)

    fun parseMirrorEcho(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.MIRROR_ECHO_PREFIX, content)

    fun formatFactOrFiction(item: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.FACT_OR_FICTION_PREFIX, item, hostLabel, "fact or fiction", maxLength = 60)

    fun parseFactOrFiction(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.FACT_OR_FICTION_PREFIX, content)

    fun formatWordScramble(pair: String, hostLabel: String): String = GroupPlayClassicWordGames.formatWordScramble(pair, hostLabel)

    fun parseWordScramble(content: String): String? = GroupPlayClassicWordGames.parseWordScramble(content)

    fun formatCodeBreaker(code: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.CODE_BREAKER_PREFIX, code, hostLabel, "code breaker — guess digits", maxLength = 8)

    fun parseCodeBreaker(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.CODE_BREAKER_PREFIX, content)

    fun formatEmojiMath(expr: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.EMOJI_MATH_PREFIX, expr, hostLabel, "emoji math", maxLength = 20)

    fun parseEmojiMath(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.EMOJI_MATH_PREFIX, content)

    fun formatTranslateRelay(pair: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.TRANSLATE_RELAY_PREFIX, pair, hostLabel, "translate relay", maxLength = 20)

    fun parseTranslateRelay(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.TRANSLATE_RELAY_PREFIX, content)
}
