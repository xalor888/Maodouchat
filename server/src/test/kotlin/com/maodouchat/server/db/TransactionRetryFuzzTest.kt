// Fuzz / random-oracle tests for TransactionRetry (checklist line 931,
// 236th block). Test-only, zero production changes. The pinned
// TransactionRetryTest nails fixed cases; this file randomises the inputs.
// The oracle is a hand-written restatement of the cause-chain walk:
// a failure is retryable iff some SQLException in the chain carries
// SQL state 40001 (H2 / PG serialization) or 40P01 (PG deadlock).
package com.maodouchat.server.db

import java.sql.SQLException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val SQL_STATE_POOL_236C: List<String?> = listOf(
    "40001", "40P01", "40002", "23505", "08006", "42P01", "", null,
    "4000", "40P0", "400011", "40p01", " 40001",
)

private fun isSerializationFailureOracle236c(error: Throwable): Boolean {
    var current: Throwable? = error
    while (current != null) {
        if (current is SQLException) {
            val state = current.sqlState
            if (state == "40001" || state == "40P01") return true
        }
        current = current.cause
    }
    return false
}

private fun randomChain236c(r: Random): Throwable {
    val depth = r.nextInt(1, 5)
    var current: Throwable? = null
    repeat(depth) {
        current = if (r.nextBoolean()) {
            val state = SQL_STATE_POOL_236C[r.nextInt(SQL_STATE_POOL_236C.size)]
            if (current == null) SQLException("sql-${r.nextInt(1000)}", state)
            else SQLException("sql-${r.nextInt(1000)}", state, current)
        } else {
            val msg = "boom-${r.nextInt(1000)}"
            if (current == null) RuntimeException(msg) else RuntimeException(msg, current)
        }
    }
    return current!!
}

class TransactionRetryFuzzTest {

    @Test
    fun randomChainsMatchOracle() {
        val r = Random(236301)
        repeat(300) { iter ->
            val chain = randomChain236c(r)
            assertEquals(
                isSerializationFailureOracle236c(chain),
                isSerializationFailure(chain),
                "chain #$iter must match the oracle"
            )
        }
    }

    @Test
    fun randomChainsDepthOne() {
        val r = Random(236302)
        repeat(100) {
            // Single-link chains: the state alone decides.
            val state = SQL_STATE_POOL_236C[r.nextInt(SQL_STATE_POOL_236C.size)]
            val expected = state == "40001" || state == "40P01"
            assertEquals(expected, isSerializationFailure(SQLException("x", state)))
            // A bare non-SQL exception is never retryable, whatever it says.
            assertFalse(isSerializationFailure(RuntimeException("40001 $state")))
            assertFalse(isSerializationFailure(IllegalStateException("40P01")))
        }
    }

    @Test
    fun retrySucceedsAfterRandomSerializationFailures() {
        val r = Random(236303)
        repeat(3) {
            val failuresBeforeSuccess = r.nextInt(1, 3)
            val attempts = AtomicInteger(0)
            val result = withSerializationRetry(maxAttempts = 5) {
                if (attempts.incrementAndGet() <= failuresBeforeSuccess) {
                    throw SQLException("deadlock", if (r.nextBoolean()) "40001" else "40P01")
                }
                "ok"
            }
            assertEquals("ok", result)
            assertEquals(failuresBeforeSuccess + 1, attempts.get())
        }
    }

    @Test
    fun retryBoundaries() {
        // maxAttempts = 1: a single serialization failure rethrows at once.
        val once = AtomicInteger(0)
        assertFailsWith<SQLException> {
            withSerializationRetry(maxAttempts = 1) {
                once.incrementAndGet()
                throw SQLException("deadlock", "40P01")
            }
        }
        assertEquals(1, once.get())
        // maxAttempts = 2 with a persistent failure: exactly two attempts.
        val twice = AtomicInteger(0)
        assertFailsWith<SQLException> {
            withSerializationRetry(maxAttempts = 2) {
                twice.incrementAndGet()
                throw SQLException("serialization", "40001")
            }
        }
        assertEquals(2, twice.get())
        // A non-serialization failure is never retried, even with headroom.
        val notRetried = AtomicInteger(0)
        assertFailsWith<SQLException> {
            withSerializationRetry(maxAttempts = 5) {
                notRetried.incrementAndGet()
                throw SQLException("unique", "23505")
            }
        }
        assertEquals(1, notRetried.get())
        // maxAttempts below 1 is a programming error.
        assertFailsWith<IllegalArgumentException> {
            withSerializationRetry(maxAttempts = 0) { "never" }
        }
    }
}
