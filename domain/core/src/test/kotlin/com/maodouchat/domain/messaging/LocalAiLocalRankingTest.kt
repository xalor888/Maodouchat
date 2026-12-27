package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class LocalAiLocalRankingTest {

    @Test
    fun `blank query returns empty list`() = runTest {
        assertTrue(LocalAiLocalRanking.rankSemantic("   ", listOf("a" to "hello world")).isEmpty())
    }

    @Test
    fun `scores case-insensitively drops misses and orders descending`() = runTest {
        val candidates = listOf(
            "miss" to "unrelated text",
            "one" to "Alpha only",
            "two" to "beta meets ALPHA",
        )
        assertEquals(listOf("two" to 2.0, "one" to 1.0), LocalAiLocalRanking.rankSemanticScored("alpha   BETA", candidates))
        assertEquals(listOf("two", "one"), LocalAiLocalRanking.rankSemantic("alpha BETA", candidates))
    }

    @Test
    fun `caps query tokens at twelve`() = runTest {
        val query = (1..15).joinToString(" ") { "tok${it.toString().padStart(2, '0')}" }
        assertTrue(LocalAiLocalRanking.rankSemantic(query, listOf("late" to "tok13 tok14 tok15")).isEmpty())
        assertEquals(listOf("early" to 1.0), LocalAiLocalRanking.rankSemanticScored(query, listOf("early" to "tok12")))
    }
}
