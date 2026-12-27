package com.maodouchat.domain.groups


// 对决竞技类（RPS/数字炸弹/反应竞速等）：编解码实现（从 GroupPlayClassicPolicy 逐字搬出，零行为改动）。
internal object GroupPlayClassicDuel {

    fun rollRps(): String = GroupPkPolicy.rollRps()

    fun formatRps(choice: String, userLabel: String): String =
        GroupPkPolicy.formatRps(choice, userLabel)

    fun parseRps(content: String): String? =
        GroupPkPolicy.parseRps(content)

    fun rollNumberBomb(max: Int = 100): Pair<Int, Int> =
        GroupPkPolicy.rollNumberBomb(max)

    fun formatNumberBomb(secret: Int, max: Int, hostLabel: String): String =
        GroupPkPolicy.formatNumberBomb(secret, max, hostLabel)

    fun parseNumberBomb(content: String): Triple<Int, Int, String>? =
        GroupPkPolicy.parseNumberBomb(content)

    fun randomRaceToken(): String = GroupPkPolicy.randomRaceToken()

    fun formatReactionRace(token: String, hostLabel: String): String =
        GroupPkPolicy.formatReactionRace(token, hostLabel)

    fun parseReactionRace(content: String): Pair<String, String>? =
        GroupPkPolicy.parseReactionRace(content)

    fun spinWheel(): String = spinOptions.random()

    fun formatSpin(result: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.SPIN_PREFIX,
            result,
            hostLabel,
            "spun the wheel",
            trim = false,
        )

    fun parseSpin(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SPIN_PREFIX, content)

    fun formatBingo(board: List<String>, hostLabel: String): String {
        // 同 quiz 修复，先逐项 esc 再 join，避免格内 ^ 与连接符混淆
        val cells = GroupPlayFieldEscape.formatEscapedList(board, maxItemLength = 4)
        return "${GroupPlayPolicy.BINGO_PREFIX}$cells|${hostLabel} bingo board"
    }

    fun parseBingo(content: String): List<String>? {
        if (!content.startsWith(GroupPlayPolicy.BINGO_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.BINGO_PREFIX).substringBefore('|')
        return GroupPlayFieldEscape.parseEscapedList(body).takeIf { it.isNotEmpty() }
    }

    fun formatLottery(pool: List<String>, winner: String, hostLabel: String): String {
        // 同 quiz 修复，奖池可能含任意用户输入，必须先逐项 esc 再 join
        val p = GroupPlayFieldEscape.formatEscapedList(pool, maxItemLength = 24).take(200)
        return "${GroupPlayPolicy.LOTTERY_PREFIX}${GroupPlayFieldEscape.esc(winner)}|$p|${hostLabel} lottery"
    }

    fun parseLottery(content: String): Pair<String, List<String>>? {
        if (!content.startsWith(GroupPlayPolicy.LOTTERY_PREFIX)) return null
        val body = content.removePrefix(GroupPlayPolicy.LOTTERY_PREFIX)
        val winner = GroupPlayFieldEscape.unesc(body.substringBefore('|'))
        val rest = body.substringAfter('|', "")
        val pool = GroupPlayFieldEscape.parseEscapedList(rest.substringBefore('|'))
        if (winner.isBlank()) return null
        return winner to pool
    }

    fun formatCoinFlip(side: String, hostLabel: String): String {
        val s = if (side.equals("HEADS", true)) "HEADS" else "TAILS"
        return GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.COINFLIP_PREFIX,
            s,
            hostLabel,
            "flipped $s",
        )
    }

    fun parseCoinFlip(content: String): String? =
        GroupPlayFieldEscape.parseTaggedRaw(GroupPlayPolicy.COINFLIP_PREFIX, content)

    fun formatSimon(seq: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.SIMON_PREFIX,
            seq,
            hostLabel,
            "simon says — repeat the sequence!",
            maxLength = 16,
            trim = false,
        )

    fun parseSimon(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.SIMON_PREFIX, content)

    fun randomEmojiDuel(): String = duelEmojis.random()

    fun formatEmojiDuel(pair: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(
            GroupPlayPolicy.EMOJI_DUEL_PREFIX,
            pair.trim().ifBlank { randomEmojiDuel() },
            hostLabel,
            "emoji duel — pick a side!",
            maxLength = 16,
        )

    fun parseEmojiDuel(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.EMOJI_DUEL_PREFIX, content)

    fun formatHotPotato(seconds: Int, hostLabel: String): String {
        val s = seconds.coerceIn(5, 30)
        return GroupPlayFieldEscape.formatTaggedInt(
            GroupPlayPolicy.HOTPOTATO_PREFIX,
            s,
            hostLabel,
            "hot potato — pass in ${s}s!",
        )
    }

    fun parseHotPotato(content: String): Int? =
        GroupPlayFieldEscape.parseTaggedInt(GroupPlayPolicy.HOTPOTATO_PREFIX, content)

    fun formatCountdownRace(seconds: Int, hostLabel: String): String {
        val s = seconds.coerceIn(2, 30)
        return GroupPlayFieldEscape.formatTaggedInt(
            GroupPlayPolicy.COUNTDOWN_RACE_PREFIX,
            s,
            hostLabel,
            "countdown race - first reply wins!",
        )
    }

    fun parseCountdownRace(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.COUNTDOWN_RACE_PREFIX, content)

    fun formatReactionDuel(pair: String, hostLabel: String): String =
        GroupPlayFieldEscape.formatTaggedMode(GroupPlayPolicy.REACTION_DUEL_PREFIX, pair, hostLabel, "reaction duel", maxLength = 20)

    fun parseReactionDuel(content: String): String? =
        GroupPlayFieldEscape.parseTaggedMode(GroupPlayPolicy.REACTION_DUEL_PREFIX, content)
}
