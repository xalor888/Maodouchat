package com.maodouchat.domain.groups

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// 经典群玩法门面 format/parse 往返的 fuzz 测试（清单 931 行 228 块）：
// GroupPlayClassicPolicy 本身此前零 FuzzTest 覆盖（各游戏族实现另有专测，
// 这里只钉门面入口的接线与往返语义）。oracle 按生产代码手写：前缀、
// take 上限、trim 顺序、coerce 区间、空值守卫逐对抄录。
class GroupPlayClassicPolicyFuzzTest {

    private companion object {
        private val RPS_CHOICES = listOf("rock", "paper", "scissors")
        private val PREFIXES = listOf(
            "RPS:", "BOMB:", "RACE:", "SPIN:", "BINGO:", "LOTTERY:", "COINFLIP:",
            "SIMON:", "COUNTDOWN:", "SPEED:", "HOTPOTATO:", "COUNTRACE:",
            "REACTDUEL:", "RAPIDFIRE:", "LIGHTNING:"
        )
        private const val LABEL_ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 _|^中文"
        private const val TOKEN_ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 _|^#@中文"
        private const val GARBAGE_ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 _|^/\\{}[]()@#中文"
    }

    private fun esc228(s: String): String = s.replace("|", "\u0001").replace("^", "\u0002")
    private fun unesc228(s: String): String = s.replace("\u0001", "|").replace("\u0002", "^")

    private fun randomText(random: Random, alphabet: String, minLength: Int, maxLength: Int): String {
        val length = random.nextInt(minLength, maxLength + 1)
        return buildString { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
    }

    private fun randomLabel(random: Random): String =
        randomText(random, LABEL_ALPHABET, 0, 12)

    private fun randomNonBlankToken(random: Random, alphabet: String, maxLength: Int): String {
        var token = randomText(random, alphabet, 1, maxLength)
        if (token.isBlank()) token = "x"
        return token
    }

    @Test
    fun `random format parse round trips`() {
        val random = Random(0x2280F)
        repeat(300) { i ->
            val label = randomLabel(random)
            when (random.nextInt(15)) {
                0 -> {
                    // 猜拳：合法选项小写后原样返回；非法选项由生产侧随机 roll，只断言落在三选一内。
                    val choice = listOf("rock", "ROCK", "Paper", "pApEr", "scissors", "SCISSORS")[random.nextInt(6)]
                    assertEquals(
                        choice.lowercase(), GroupPlayClassicPolicy.parseRps(
                            GroupPlayClassicPolicy.formatRps(choice, label)
                        ),
                        "RPS 往返 #$i"
                    )
                }
                1 -> {
                    val secret = random.nextInt()
                    val max = random.nextInt()
                    assertEquals(
                        Triple(max, secret, "$label started number bomb (1-$max)"),
                        GroupPlayClassicPolicy.parseNumberBomb(
                            GroupPlayClassicPolicy.formatNumberBomb(secret, max, label)
                        ),
                        "数字炸弹往返 #$i"
                    )
                }
                2 -> {
                    val token = randomNonBlankToken(random, TOKEN_ALPHABET, 20)
                    val t = token.take(16)
                    assertEquals(
                        unesc228(esc228(t)) to "$label reaction race: first to reply with $t wins",
                        GroupPlayClassicPolicy.parseReactionRace(
                            GroupPlayClassicPolicy.formatReactionRace(token, label)
                        ),
                        "反应竞速往返 #$i"
                    )
                }
                3 -> {
                    val result = randomText(random, TOKEN_ALPHABET, 0, 45)
                    assertEquals(
                        unesc228(esc228(result.take(40))).ifBlank { null },
                        GroupPlayClassicPolicy.parseSpin(
                            GroupPlayClassicPolicy.formatSpin(result, label)
                        ),
                        "转盘往返 #$i"
                    )
                }
                4 -> {
                    val board = List(random.nextInt(0, 7)) { randomText(random, TOKEN_ALPHABET, 0, 6) }
                    val expected = board.map { unesc228(esc228(it.take(4))) }
                        .filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }
                    assertEquals(
                        expected,
                        GroupPlayClassicPolicy.parseBingo(
                            GroupPlayClassicPolicy.formatBingo(board, label)
                        ),
                        "宾果往返 #$i：board=$board"
                    )
                }
                5 -> {
                    val pool = List(random.nextInt(0, 6)) { randomText(random, TOKEN_ALPHABET, 0, 26) }
                    val winner = randomText(random, TOKEN_ALPHABET, 0, 20)
                    val w = unesc228(esc228(winner))
                    val expected = if (w.isBlank()) null else w to pool
                        .map { unesc228(esc228(it.take(24))) }.filter { it.isNotBlank() }
                    assertEquals(
                        expected,
                        GroupPlayClassicPolicy.parseLottery(
                            GroupPlayClassicPolicy.formatLottery(pool, winner, label)
                        ),
                        "抽奖往返 #$i：pool=$pool winner=$winner"
                    )
                }
                6 -> {
                    val side = listOf("HEADS", "heads", "Heads", "hEaDs", "TAILS", "tails", "x", "")[random.nextInt(8)]
                    val expected = if (side.equals("HEADS", ignoreCase = true)) "HEADS" else "TAILS"
                    assertEquals(
                        expected,
                        GroupPlayClassicPolicy.parseCoinFlip(
                            GroupPlayClassicPolicy.formatCoinFlip(side, label)
                        ),
                        "抛硬币往返 #$i"
                    )
                }
                7 -> {
                    val seconds = random.nextInt()
                    assertEquals(
                        seconds.coerceIn(5, 600),
                        GroupPlayClassicPolicy.parseCountdown(
                            GroupPlayClassicPolicy.formatCountdown(seconds, label)
                        ),
                        "倒计时往返 #$i"
                    )
                }
                8 -> {
                    val seconds = random.nextInt()
                    assertEquals(
                        seconds.coerceIn(5, 60),
                        GroupPlayClassicPolicy.parseSpeedChallenge(
                            GroupPlayClassicPolicy.formatSpeedChallenge(seconds, label)
                        ),
                        "竞速往返 #$i"
                    )
                }
                9 -> {
                    val seconds = random.nextInt()
                    assertEquals(
                        seconds.coerceIn(5, 30),
                        GroupPlayClassicPolicy.parseHotPotato(
                            GroupPlayClassicPolicy.formatHotPotato(seconds, label)
                        ),
                        "热土豆往返 #$i"
                    )
                }
                10 -> {
                    val seconds = random.nextInt()
                    assertEquals(
                        seconds.coerceIn(2, 30).toString(),
                        GroupPlayClassicPolicy.parseCountdownRace(
                            GroupPlayClassicPolicy.formatCountdownRace(seconds, label)
                        ),
                        "倒计时竞速往返 #$i"
                    )
                }
                11 -> {
                    val seq = randomText(random, TOKEN_ALPHABET, 0, 20)
                    assertEquals(
                        unesc228(esc228(seq.take(16))).ifBlank { null },
                        GroupPlayClassicPolicy.parseSimon(
                            GroupPlayClassicPolicy.formatSimon(seq, label)
                        ),
                        "西蒙往返 #$i"
                    )
                }
                12 -> {
                    val pair = randomText(random, TOKEN_ALPHABET, 0, 25)
                    assertEquals(
                        unesc228(esc228(pair.trim().take(20))).ifBlank { null },
                        GroupPlayClassicPolicy.parseReactionDuel(
                            GroupPlayClassicPolicy.formatReactionDuel(pair, label)
                        ),
                        "反应对决往返 #$i"
                    )
                }
                13 -> {
                    val topic = randomText(random, TOKEN_ALPHABET, 0, 45)
                    assertEquals(
                        unesc228(esc228(topic.trim().take(40))).ifBlank { null },
                        GroupPlayClassicPolicy.parseRapidFire(
                            GroupPlayClassicPolicy.formatRapidFire(topic, label)
                        ),
                        "快问快答往返 #$i"
                    )
                }
                else -> {
                    val prompt = randomText(random, TOKEN_ALPHABET, 0, 65)
                    assertEquals(
                        unesc228(esc228(prompt.trim().take(60))).ifBlank { null },
                        GroupPlayClassicPolicy.parseLightning(
                            GroupPlayClassicPolicy.formatLightning(prompt, label)
                        ),
                        "闪电轮往返 #$i"
                    )
                }
            }
        }
    }

    @Test
    fun `boundary cases`() {
        val label = "Host"
        // coerce 区间两端：内侧通过、外侧钳制。
        for (seconds in listOf(4, 5, 600, 601, -100, Int.MAX_VALUE, Int.MIN_VALUE)) {
            assertEquals(
                seconds.coerceIn(5, 600),
                GroupPlayClassicPolicy.parseCountdown(GroupPlayClassicPolicy.formatCountdown(seconds, label)),
                "倒计时钳制 seconds=$seconds"
            )
        }
        for (seconds in listOf(4, 5, 60, 61)) {
            assertEquals(
                seconds.coerceIn(5, 60),
                GroupPlayClassicPolicy.parseSpeedChallenge(GroupPlayClassicPolicy.formatSpeedChallenge(seconds, label)),
                "竞速钳制 seconds=$seconds"
            )
        }
        for (seconds in listOf(4, 5, 30, 31)) {
            assertEquals(
                seconds.coerceIn(5, 30),
                GroupPlayClassicPolicy.parseHotPotato(GroupPlayClassicPolicy.formatHotPotato(seconds, label)),
                "热土豆钳制 seconds=$seconds"
            )
        }
        for (seconds in listOf(1, 2, 30, 31)) {
            assertEquals(
                seconds.coerceIn(2, 30).toString(),
                GroupPlayClassicPolicy.parseCountdownRace(GroupPlayClassicPolicy.formatCountdownRace(seconds, label)),
                "倒计时竞速钳制 seconds=$seconds"
            )
        }
        // take 上限：40/16 字符处截断。
        assertEquals("x".repeat(40), GroupPlayClassicPolicy.parseSpin(GroupPlayClassicPolicy.formatSpin("x".repeat(41), label)))
        assertEquals("y".repeat(16), GroupPlayClassicPolicy.parseSimon(GroupPlayClassicPolicy.formatSimon("y".repeat(17), label)))
        assertEquals("z".repeat(40), GroupPlayClassicPolicy.parseRapidFire(GroupPlayClassicPolicy.formatRapidFire("z".repeat(41), label)))
        assertEquals("w".repeat(60), GroupPlayClassicPolicy.parseLightning(GroupPlayClassicPolicy.formatLightning("w".repeat(61), label)))
        // 空白输入：带 ifBlank 守卫的回 null（反应对决同样有守卫，见 GroupPlayClassicDuel.parseReactionDuel）。
        assertNull(GroupPlayClassicPolicy.parseSpin(GroupPlayClassicPolicy.formatSpin("", label)), "转盘空串必须回 null")
        assertNull(GroupPlayClassicPolicy.parseSpin(GroupPlayClassicPolicy.formatSpin("   ", label)), "转盘空白必须回 null")
        assertNull(GroupPlayClassicPolicy.parseSimon(GroupPlayClassicPolicy.formatSimon("   ", label)), "西蒙空白必须回 null")
        assertNull(GroupPlayClassicPolicy.parseRapidFire(GroupPlayClassicPolicy.formatRapidFire("", label)), "快问快答空串必须回 null")
        assertNull(GroupPlayClassicPolicy.parseLightning(GroupPlayClassicPolicy.formatLightning("  ", label)), "闪电轮空白必须回 null")
        assertNull(GroupPlayClassicPolicy.parseReactionDuel(GroupPlayClassicPolicy.formatReactionDuel("   ", label)), "反应对决空白回 null（有 ifBlank 守卫）")
        assertEquals("ab", GroupPlayClassicPolicy.parseReactionDuel(GroupPlayClassicPolicy.formatReactionDuel("  ab  ", label)), "反应对决先 trim 再 take")
        assertEquals("abc", GroupPlayClassicPolicy.parseRapidFire(GroupPlayClassicPolicy.formatRapidFire("  abc  ", label)), "快问快答先 trim 再 take")
        // 宾果：空板回 null；空单元被滤掉；^ 与 | 靠转义往返。
        assertNull(GroupPlayClassicPolicy.parseBingo(GroupPlayClassicPolicy.formatBingo(emptyList(), label)), "空宾果板必须回 null")
        assertNull(GroupPlayClassicPolicy.parseBingo(GroupPlayClassicPolicy.formatBingo(listOf(""), label)), "全空宾果板必须回 null")
        assertEquals(listOf("a"), GroupPlayClassicPolicy.parseBingo(GroupPlayClassicPolicy.formatBingo(listOf("", "a"), label)))
        assertEquals(
            listOf("a^b", "c|d"),
            GroupPlayClassicPolicy.parseBingo(GroupPlayClassicPolicy.formatBingo(listOf("a^b", "c|d"), label)),
            "宾果单元含分隔符必须靠转义往返"
        )
        assertEquals(
            listOf("abcd"),
            GroupPlayClassicPolicy.parseBingo(GroupPlayClassicPolicy.formatBingo(listOf("abcde"), label)),
            "宾果单元先 take(4)"
        )
        // 抽奖：空 winner 回 null；空池回空列表；超 200 字符整串截断。
        assertNull(GroupPlayClassicPolicy.parseLottery(GroupPlayClassicPolicy.formatLottery(listOf("a"), "", label)), "抽奖空 winner 必须回 null")
        assertNull(GroupPlayClassicPolicy.parseLottery(GroupPlayClassicPolicy.formatLottery(listOf("a"), "   ", label)), "抽奖空白 winner 必须回 null")
        assertEquals("w" to emptyList<String>(), GroupPlayClassicPolicy.parseLottery(GroupPlayClassicPolicy.formatLottery(emptyList(), "w", label)), "抽奖空池回空列表")
        assertEquals(
            "w" to listOf("x"),
            GroupPlayClassicPolicy.parseLottery(GroupPlayClassicPolicy.formatLottery(listOf("", "x"), "w", label)),
            "抽奖空池项被滤掉"
        )
        val bigPool = List(30) { "p$it".padEnd(24, 'q') }
        val joined = bigPool.joinToString("^") { esc228(it.take(24)) }.take(200)
        val expectedPool = joined.split('^').filter { it.isNotBlank() }.map { unesc228(it) }
        assertEquals(
            "w" to expectedPool,
            GroupPlayClassicPolicy.parseLottery(GroupPlayClassicPolicy.formatLottery(bigPool, "w", label)),
            "抽奖超长池按整串 take(200) 截断"
        )
        // 抛硬币：只有 HEADS（忽略大小写）进 HEADS，其余一律 TAILS。
        for (side in listOf("HEADS", "heads", "HeAdS")) {
            assertEquals("HEADS", GroupPlayClassicPolicy.parseCoinFlip(GroupPlayClassicPolicy.formatCoinFlip(side, label)), "side=$side")
        }
        for (side in listOf("TAILS", "tails", "x", "")) {
            assertEquals("TAILS", GroupPlayClassicPolicy.parseCoinFlip(GroupPlayClassicPolicy.formatCoinFlip(side, label)), "side=$side")
        }
        // 数字炸弹 parse 的守卫：前缀不对、缺段、非数字一律 null；无尾标时 label 为空串。
        assertNull(GroupPlayClassicPolicy.parseNumberBomb("BOMB:"), "炸弹空体必须回 null")
        assertNull(GroupPlayClassicPolicy.parseNumberBomb("BOMB:abc:5|x"), "炸弹 max 非数字必须回 null")
        assertNull(GroupPlayClassicPolicy.parseNumberBomb("BOMB:10:x|y"), "炸弹 secret 非数字必须回 null")
        assertNull(GroupPlayClassicPolicy.parseNumberBomb("XXX:10:5|y"), "炸弹前缀不对必须回 null")
        assertEquals(
            Triple(10, 5, ""),
            GroupPlayClassicPolicy.parseNumberBomb("BOMB:10:5"),
            "炸弹无尾标时 label 为空串"
        )
        // RPS parse：无尾标仍能解析；空体回 null。
        assertEquals("rock", GroupPlayClassicPolicy.parseRps("RPS:rock"), "RPS 无尾标仍解析")
        assertNull(GroupPlayClassicPolicy.parseRps("RPS:"), "RPS 空体必须回 null")
        assertNull(GroupPlayClassicPolicy.parseRps("XXX:rock|x"), "RPS 前缀不对必须回 null")
        // 反应竞速空 token 走随机 token：只断言非空。
        val race = GroupPlayClassicPolicy.parseReactionRace(GroupPlayClassicPolicy.formatReactionRace("", label))
        assertTrue(race?.first?.isNotBlank() == true, "反应竞速空 token 必须落到随机 token")
        // 边界抖动：秒数在钳制区间附近随机翻转。
        val random = Random(0x22810)
        repeat(200) { i ->
            val seconds = random.nextInt(-10, 620)
            assertEquals(
                seconds.coerceIn(5, 600),
                GroupPlayClassicPolicy.parseCountdown(GroupPlayClassicPolicy.formatCountdown(seconds, label)),
                "倒计时抖动 #$i seconds=$seconds"
            )
            val token = randomNonBlankToken(random, TOKEN_ALPHABET, 20)
            assertEquals(
                unesc228(esc228(token.take(40))).ifBlank { null },
                GroupPlayClassicPolicy.parseSpin(GroupPlayClassicPolicy.formatSpin(token, label)),
                "转盘抖动 #$i token=$token"
            )
        }
    }

    @Test
    fun `pinned format strings`() {
        assertEquals("RPS:rock|Alice played [R] rock", GroupPlayClassicPolicy.formatRps("rock", "Alice"))
        assertEquals("RPS:paper|Bob played [P] paper", GroupPlayClassicPolicy.formatRps("PAPER", "Bob"))
        assertEquals("RPS:scissors|C played [S] scissors", GroupPlayClassicPolicy.formatRps("scissors", "C"))
        assertEquals("BOMB:100:42|Host started number bomb (1-100)", GroupPlayClassicPolicy.formatNumberBomb(42, 100, "Host"))
        assertEquals("COINFLIP:HEADS|D flipped HEADS", GroupPlayClassicPolicy.formatCoinFlip("heads", "D"))
        assertEquals("COUNTDOWN:30|E started 30s countdown", GroupPlayClassicPolicy.formatCountdown(30, "E"))
        assertEquals("HOTPOTATO:10|F hot potato — pass in 10s!", GroupPlayClassicPolicy.formatHotPotato(10, "F"))
        assertEquals("SPEED:20|G speed challenge — reply in 20s!", GroupPlayClassicPolicy.formatSpeedChallenge(20, "G"))
        assertEquals("COUNTRACE:15|H countdown race - first reply wins!", GroupPlayClassicPolicy.formatCountdownRace(15, "H"))
        assertEquals("SIMON:abcd|I simon says — repeat the sequence!", GroupPlayClassicPolicy.formatSimon("abcd", "I"))
        assertEquals("RAPIDFIRE:topic|J rapid-fire — name 5 in 20s!", GroupPlayClassicPolicy.formatRapidFire("topic", "J"))
        assertEquals("LIGHTNING:prompt|K lightning round", GroupPlayClassicPolicy.formatLightning("prompt", "K"))
        assertEquals("REACTDUEL:a\u0001b|L reaction duel", GroupPlayClassicPolicy.formatReactionDuel("a|b", "L"))
        assertEquals("SPIN:win|M spun the wheel", GroupPlayClassicPolicy.formatSpin("win", "M"))
        assertEquals("BINGO:a^b|N bingo board", GroupPlayClassicPolicy.formatBingo(listOf("a", "b"), "N"))
        assertEquals("LOTTERY:w|x^y|O lottery", GroupPlayClassicPolicy.formatLottery(listOf("x", "y"), "w", "O"))
        assertEquals("RACE:tok|P reaction race: first to reply with tok wins", GroupPlayClassicPolicy.formatReactionRace("tok", "P"))
        // parse 侧黄金串。
        assertEquals("rock", GroupPlayClassicPolicy.parseRps("RPS:rock|Alice played [R] rock"))
        assertEquals(Triple(100, 42, "Host started number bomb (1-100)"), GroupPlayClassicPolicy.parseNumberBomb("BOMB:100:42|Host started number bomb (1-100)"))
        assertEquals(30, GroupPlayClassicPolicy.parseCountdown("COUNTDOWN:30|E started 30s countdown"))
        assertEquals("TAILS", GroupPlayClassicPolicy.parseCoinFlip("COINFLIP:TAILS|X flipped TAILS"))
        assertEquals(listOf("a", "b"), GroupPlayClassicPolicy.parseBingo("BINGO:a^b|N bingo board"))
        assertEquals("w" to listOf("x", "y"), GroupPlayClassicPolicy.parseLottery("LOTTERY:w|x^y|O lottery"))
    }

    @Test
    fun `garbage without prefix parses to null`() {
        val random = Random(0x22811)
        repeat(300) { i ->
            // 字母表不含冒号，天然不带任何已知前缀。
            val garbage = randomText(random, GARBAGE_ALPHABET, 0, 60)
            assertTrue(PREFIXES.none { garbage.startsWith(it) }, "fuzz 迭代 #$i：垃圾串不应带前缀")
            assertNull(GroupPlayClassicPolicy.parseRps(garbage), "RPS 垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseNumberBomb(garbage), "炸弹垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseReactionRace(garbage), "竞速垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseSpin(garbage), "转盘垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseBingo(garbage), "宾果垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseLottery(garbage), "抽奖垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseCoinFlip(garbage), "硬币垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseCountdown(garbage), "倒计时垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseSpeedChallenge(garbage), "竞速垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseHotPotato(garbage), "热土豆垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseCountdownRace(garbage), "倒计时竞速垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseSimon(garbage), "西蒙垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseReactionDuel(garbage), "反应对决垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseRapidFire(garbage), "快问快答垃圾 #$i 必须回 null")
            assertNull(GroupPlayClassicPolicy.parseLightning(garbage), "闪电轮垃圾 #$i 必须回 null")
        }
    }
}
