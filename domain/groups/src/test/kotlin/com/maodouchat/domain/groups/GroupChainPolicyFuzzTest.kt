package com.maodouchat.domain.groups

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// ---------- oracle ----------

private fun formatWordChainOracle223(seed: String, userLabel: String): String =
    "WORD:" + seed + "|" + userLabel + " word chain: start with '" + seed + "'"

private fun parseWordChainOracle223(content: String): Pair<String, String>? {
    if (!content.startsWith(GroupChainPolicy.WORD_PREFIX)) return null
    val body = content.removePrefix(GroupChainPolicy.WORD_PREFIX)
    val seed = body.substringBefore('|').trim()
    val rest = body.substringAfter('|', "")
    if (seed.isBlank()) return null
    return seed to rest
}

// ---------- generators ----------

private val SEED_FRAGMENTS223 = listOf(
    "", " ", "apple", "banana", "cat", "a|b", " x ", "x-ray", "hello world", "WORD:apple",
    "|", "a|", "|b", "ü", "123", "a_b-c", "APPLE", "a|b|c", "\t", "sun",
)

private val USER_FRAGMENTS223 = listOf(
    "", "Alice", " Bob ", "u1", "a|b", "x", "  ", "Zoe-9",
)

private val CONTENT_FRAGMENTS223 = listOf(
    "", "WORD:", "WORD: ", "WORD:|", "WORD:||", "WORD:a", "WORD:a|", "WORD: a | b ",
    "word:apple", "WORD:apple|Bob", "WORD:apple|", "WORD:|Bob", "WORD:apple|Bob|extra",
    "WORD:apple", " WORD:apple|Bob", "WORD:apple|Bob ", "WORD:x-ray|Zoe-9",
)

private fun randomSeed223(r: Random): String {
    val parts = r.nextInt(1, 3)
    return buildString {
        repeat(parts) { append(SEED_FRAGMENTS223[r.nextInt(SEED_FRAGMENTS223.size)]) }
    }
}

private fun randomUser223(r: Random): String {
    val parts = r.nextInt(1, 3)
    return buildString {
        repeat(parts) { append(USER_FRAGMENTS223[r.nextInt(USER_FRAGMENTS223.size)]) }
    }
}

private fun randomContent223(r: Random): String {
    if (r.nextBoolean()) {
        return formatWordChainOracle223(randomSeed223(r), randomUser223(r))
    }
    val parts = r.nextInt(1, 3)
    return buildString {
        repeat(parts) { append(CONTENT_FRAGMENTS223[r.nextInt(CONTENT_FRAGMENTS223.size)]) }
    }
}

// ---------- tests ----------

class GroupChainPolicyFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(223201)
        repeat(300) {
            val seed = randomSeed223(r)
            val user = randomUser223(r)
            assertEquals(formatWordChainOracle223(seed, user), GroupChainPolicy.formatWordChain(seed, user))
            val content = randomContent223(r)
            assertEquals(parseWordChainOracle223(content), GroupChainPolicy.parseWordChain(content))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(223202)
        repeat(200) {
            val content = CONTENT_FRAGMENTS223[r.nextInt(CONTENT_FRAGMENTS223.size)]
            assertEquals(parseWordChainOracle223(content), GroupChainPolicy.parseWordChain(content))
        }
        // 干净种子（无 |、首尾无空白）才严格往返：解析只取首段、种子会 trim。
        val cleanSeeds = listOf("apple", "banana", "x-ray", "a_b-c", "123", "sun")
        val cleanUsers = listOf("Alice", "Bob", "u1", "Zoe-9")
        for (seed in cleanSeeds) {
            for (user in cleanUsers) {
                val formatted = GroupChainPolicy.formatWordChain(seed, user)
                val parsed = GroupChainPolicy.parseWordChain(formatted)
                val first = parsed?.first
                val second = parsed?.second
                assertEquals(seed, first)
                assertEquals(user + " word chain: start with '" + seed + "'", second)
            }
        }
        // 种子含 | 时解析只认首段：格式与解析不对称是既定行为。
        assertEquals(
            "a" to "b|H word chain: start with 'a|b'",
            GroupChainPolicy.parseWordChain(GroupChainPolicy.formatWordChain("a|b", "H")),
        )
        assertEquals(
            "a" to "b|H word chain: start with 'a|b'",
            GroupChainPolicy.parseWordChain("WORD:a|b|H word chain: start with 'a|b'"),
        )
    }

    @Test
    fun pinnedCases() {
        assertEquals("WORD:", GroupChainPolicy.WORD_PREFIX)
        assertEquals(
            listOf(
                "apple", "banana", "cat", "dog", "elephant", "fish", "grape", "hat", "ice",
                "juice", "kite", "lemon", "monkey", "nut", "orange", "pear", "queen", "rabbit",
                "sun", "tiger", "umbrella", "van", "water", "x-ray", "yellow", "zebra",
            ),
            GroupChainPolicy.wordChainSeeds,
        )
        assertEquals(26, GroupChainPolicy.wordChainSeeds.size)
        // 随机种子只从种子表里取。
        repeat(300) {
            assertTrue(GroupChainPolicy.randomWordSeed() in GroupChainPolicy.wordChainSeeds)
        }
        assertEquals(
            "WORD:apple|Alice word chain: start with 'apple'",
            GroupChainPolicy.formatWordChain("apple", "Alice"),
        )
        assertEquals("apple" to "Bob", GroupChainPolicy.parseWordChain("WORD:apple|Bob"))
        assertEquals("apple" to "", GroupChainPolicy.parseWordChain("WORD:apple|"))
        assertEquals("apple" to " Bob", GroupChainPolicy.parseWordChain("WORD: apple | Bob"))
        assertNull(GroupChainPolicy.parseWordChain("WORD:"))
        assertNull(GroupChainPolicy.parseWordChain("WORD: "))
        assertNull(GroupChainPolicy.parseWordChain("WORD:|Bob"))
        assertNull(GroupChainPolicy.parseWordChain("WORD: |Bob"))
        assertNull(GroupChainPolicy.parseWordChain("word:apple|Bob"))
        assertNull(GroupChainPolicy.parseWordChain("apple|Bob"))
        assertNull(GroupChainPolicy.parseWordChain(""))
    }

    @Test
    fun invariantsCases() {
        // 种子表：互不相同、非空、除 x-ray 外全小写字母。
        val seeds = GroupChainPolicy.wordChainSeeds
        assertEquals(seeds.size, seeds.distinct().size)
        for (seed in seeds) {
            assertTrue(seed.isNotBlank())
            assertTrue(seed.all { it.isLowerCase() || it == '-' })
        }
        // 格式输出恒以 WORD: 开头；能解析出的种子恒非空。
        val r = Random(223204)
        repeat(200) {
            val formatted = GroupChainPolicy.formatWordChain(randomSeed223(r), randomUser223(r))
            assertTrue(formatted.startsWith("WORD:"))
            val parsed = GroupChainPolicy.parseWordChain(formatted)
            if (parsed != null) {
                assertTrue(parsed.first.isNotBlank())
            }
        }
    }
}
