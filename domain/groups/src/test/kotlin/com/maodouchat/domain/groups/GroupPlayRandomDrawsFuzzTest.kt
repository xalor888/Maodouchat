package com.maodouchat.domain.groups

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// fuzz 第二百二十二块：GroupPlayPolicy 的随机抽取一族。生产侧全是
// Random.nextInt / list.random()，测的是取值范围与表的成员关系，
// 不测具体随机值。

// oracle 表：照生产文件逐字转录。
private val WORD_SEEDS_222A = listOf(
    "apple", "banana", "cat", "dog", "elephant", "fish", "grape", "hat", "ice",
    "juice", "kite", "lemon", "monkey", "nut", "orange", "pear", "queen", "rabbit",
    "sun", "tiger", "umbrella", "van", "water", "x-ray", "yellow", "zebra",
)
private val RACE_TOKENS_222A = listOf("🚀", "⚡", "🔥", "🎯", "💎", "⭐", "🏆", "🐱")
private val SPIN_OPTIONS_222A = listOf(
    "Truth", "Dare", "Drink water", "Sing 10s", "Praise someone", "Free pass",
)
private val MEMORY_EMOJIS_222A = listOf("🍎🍌🍇🍉", "🐶🐱🐰🦊", "🚗✈️🚀🛸", "🎹🎸🥁🎺")
private val DUEL_EMOJIS_222A = listOf("⚔️🛡️", "🔥❄️", "🐱🐶", "🍕🍣", "🎸🎹")
private val CHAIN_SEEDS_222A = listOf("🚀", "🎵", "🌊", "🔥", "🍀")
private val HIDE_EMOJIS_222A = listOf("🐸", "🦄", "🦊", "🐼", "🐧", "🐝")

private val DRAW_TABLES_222A = listOf(
    WORD_SEEDS_222A, RACE_TOKENS_222A, SPIN_OPTIONS_222A, MEMORY_EMOJIS_222A,
    DUEL_EMOJIS_222A, CHAIN_SEEDS_222A, HIDE_EMOJIS_222A,
)

private fun diceSidesOracle222a(sides: Int): Int = sides.coerceIn(2, 100)
private fun bombHiOracle222a(max: Int): Int = max.coerceIn(10, 1000)

class GroupPlayRandomDrawsFuzzTest {

    private fun drawTable222a(index: Int): String = when (index) {
        0 -> GroupPlayPolicy.randomWordSeed()
        1 -> GroupPlayPolicy.randomRaceToken()
        2 -> GroupPlayPolicy.spinWheel()
        3 -> GroupPlayPolicy.randomMemoryBoard()
        4 -> GroupPlayPolicy.randomEmojiDuel()
        5 -> GroupPlayPolicy.randomChainSeed()
        else -> GroupPlayPolicy.randomHideEmoji()
    }

    @Test
    fun randomCases() {
        val r = Random(222101)
        val sidesPool = listOf(1, 2, 3, 6, 20, 100, 101, 1000, 0, -5, 7, 99)
        val maxPool = listOf(1, 9, 10, 11, 50, 100, 999, 1000, 1001, 5000, 0, -3)
        repeat(300) {
            when (r.nextInt(3)) {
                0 -> {
                    val sides = r.nextBoolean().let { if (it) sidesPool.random(r) else r.nextInt(-10, 201) }
                    val want = diceSidesOracle222a(sides)
                    val got = GroupPlayPolicy.rollDice(sides)
                    assertTrue(got in 1..want, "rollDice sides=$sides got=$got want=1..$want")
                }
                1 -> {
                    val max = r.nextBoolean().let { if (it) maxPool.random(r) else r.nextInt(-10, 2001) }
                    val wantHi = bombHiOracle222a(max)
                    val (secret, hi) = GroupPlayPolicy.rollNumberBomb(max)
                    assertEquals(wantHi, hi, "rollNumberBomb max=$max hi")
                    assertTrue(secret in 1..wantHi, "rollNumberBomb max=$max secret=$secret hi=$wantHi")
                }
                else -> {
                    val index = r.nextInt(7)
                    val got = drawTable222a(index)
                    assertTrue(got in DRAW_TABLES_222A[index], "draw table=$index got=<$got>")
                }
            }
        }
    }

    @Test
    fun boundaryCases() {
        val sidesPool = listOf(-100, -1, 0, 1, 2, 3, 99, 100, 101, Int.MAX_VALUE)
        val maxPool = listOf(-100, 0, 9, 10, 11, 1000, 1001, Int.MAX_VALUE)
        repeat(200) { i ->
            val sides = sidesPool[i % sidesPool.size]
            val want = diceSidesOracle222a(sides)
            val got = GroupPlayPolicy.rollDice(sides)
            assertTrue(got in 1..want, "boundary rollDice sides=$sides got=$got")
            val max = maxPool[i % maxPool.size]
            val wantHi = bombHiOracle222a(max)
            val (secret, hi) = GroupPlayPolicy.rollNumberBomb(max)
            assertEquals(wantHi, hi, "boundary rollNumberBomb max=$max hi")
            assertTrue(secret in 1..wantHi, "boundary rollNumberBomb max=$max secret=$secret")
        }
        // 每张表都被抽全：600 次抽 26 词表、200 次抽小表，漏任一项的概率可忽略。
        repeat(600) { assertTrue(GroupPlayPolicy.randomWordSeed() in WORD_SEEDS_222A) }
        val wordSeen = mutableSetOf<String>()
        repeat(600) { wordSeen += GroupPlayPolicy.randomWordSeed() }
        assertEquals(WORD_SEEDS_222A.toSet(), wordSeen, "word seeds coverage")
        val smallDraws = listOf(
            { GroupPlayPolicy.randomRaceToken() } to RACE_TOKENS_222A,
            { GroupPlayPolicy.spinWheel() } to SPIN_OPTIONS_222A,
            { GroupPlayPolicy.randomMemoryBoard() } to MEMORY_EMOJIS_222A,
            { GroupPlayPolicy.randomEmojiDuel() } to DUEL_EMOJIS_222A,
            { GroupPlayPolicy.randomChainSeed() } to CHAIN_SEEDS_222A,
            { GroupPlayPolicy.randomHideEmoji() } to HIDE_EMOJIS_222A,
        )
        for ((draw, table) in smallDraws) {
            val seen = mutableSetOf<String>()
            repeat(200) { seen += draw() }
            assertEquals(table.toSet(), seen, "table coverage $table")
        }
        val faces = mutableSetOf<Int>()
        repeat(300) { faces += GroupPlayPolicy.rollDice() }
        assertEquals((1..6).toSet(), faces, "default dice faces")
    }

    @Test
    fun pinnedCases() {
        // 表本身与生产逐字一致。
        assertEquals(WORD_SEEDS_222A, GroupChainPolicy.wordChainSeeds)
        assertEquals(RACE_TOKENS_222A, GroupPkPolicy.raceTokens)
        assertEquals(SPIN_OPTIONS_222A, spinOptions)
        assertEquals(MEMORY_EMOJIS_222A, memoryEmojis)
        assertEquals(DUEL_EMOJIS_222A, duelEmojis)
        assertEquals(CHAIN_SEEDS_222A, chainSeeds)
        assertEquals(HIDE_EMOJIS_222A, hideEmojis)
        // 数字炸弹的 hi 是 max 的钳制值。
        assertEquals(10, GroupPlayPolicy.rollNumberBomb(10).second)
        assertEquals(10, GroupPlayPolicy.rollNumberBomb(5).second)
        assertEquals(1000, GroupPlayPolicy.rollNumberBomb(2000).second)
        assertEquals(100, GroupPlayPolicy.rollNumberBomb(100).second)
        // 边界骰子：sides=2 只出 1..2；默认 6 面只出 1..6。
        repeat(20) { assertTrue(GroupPlayPolicy.rollDice(2) in 1..2) }
        repeat(20) { assertTrue(GroupPlayPolicy.rollDice() in 1..6) }
        // 数字炸弹的 secret 落在 1..hi。
        repeat(20) {
            val (secret, hi) = GroupPlayPolicy.rollNumberBomb(10)
            assertTrue(secret in 1..hi)
        }
    }
}
