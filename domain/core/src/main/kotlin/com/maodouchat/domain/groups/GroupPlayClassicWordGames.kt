package com.maodouchat.domain.groups


// 文字游戏类（文字玩法/接龙/字谜等）：编解码实现（从 GroupPlayClassicQuiz 逐字搬出，零行为改动）。
internal object GroupPlayClassicWordGames {

    fun formatWordHint(hint: String, answer: String, hostLabel: String): String {
        val h = hint.trim().take(60)
        val a = answer.trim().take(40)
        return "${GroupPlayPolicy.WORDHINT_PREFIX}${GroupPlayFieldEscape.esc(h)}|${GroupPlayFieldEscape.esc(a)}|${hostLabel} word hint"
    }

    fun parseWordHint(content: String): Pair<String, String>? {
        if (!content.startsWith(GroupPlayPolicy.WORDHINT_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.WORDHINT_PREFIX)
        val h = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val a = GroupPlayFieldEscape.unesc(body.substringAfter('|').substringBefore('|'))
        if (h.isBlank()) return null
        return h to a
    }

    fun formatAcrostic(seed: String, hostLabel: String): String {
        val s = seed.trim().take(20)
        return GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.ACROSTIC_PREFIX, s, hostLabel, "acrostic — start each line with letters of '$s'", maxLength = 20)
    }

    fun parseAcrostic(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.ACROSTIC_PREFIX, content)

    fun formatRhyme(seed: String, hostLabel: String): String {
        val s = seed.trim().take(20)
        return GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.RHYME_PREFIX, s, hostLabel, "rhyme chain — rhyme with '$s'", maxLength = 20)
    }

    fun parseRhyme(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.RHYME_PREFIX, content)

    fun formatPasswordGame(hint: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.PASSWORD_PREFIX, hint, hostLabel, "password game — guess under rules")

    fun parsePasswordGame(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.PASSWORD_PREFIX, content)

    fun formatTaboo(card: String, hostLabel: String): String {
        val c = card.trim().take(60)
        val word = c.substringBefore('|')
        return GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.TABOO_PREFIX, c, hostLabel, "taboo — describe '$word' without banned words", maxLength = 60)
    }

    fun parseTaboo(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.TABOO_PREFIX, content)

    fun formatTwoWords(seed: String, hostLabel: String): String {
        val s = seed.trim().take(20)
        return GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.TWO_WORDS_PREFIX, s, hostLabel, "two-word story — start with '$s'", maxLength = 20)
    }

    fun parseTwoWords(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.TWO_WORDS_PREFIX, content)

    fun formatOneWord(word: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.ONE_WORD_PREFIX, word, hostLabel, "one-word story — continue with one word", maxLength = 20)

    fun parseOneWord(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.ONE_WORD_PREFIX, content)

    fun formatWordScramble(pair: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.WORD_SCRAMBLE_PREFIX, pair, hostLabel, "word scramble")

    fun parseWordScramble(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.WORD_SCRAMBLE_PREFIX, content)
}
