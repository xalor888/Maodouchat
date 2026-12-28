package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubReplayGuard
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActivityPubReplayGuardTest {

    private fun guard(max: Int = 100, ttl: Long = 1_000L, clock: () -> Long) =
        ActivityPubReplayGuard(maxEntries = max, ttlMs = ttl, clock = clock)

    @Test
    fun `first delivery is accepted and immediate replay is rejected`() = runBlocking {
        var now = 0L
        val g = guard { now }

        assertTrue(g.accept("keyId|sig-1"))
        assertFalse(g.accept("keyId|sig-1"), "TTL 内重复必须拒绝")
        assertEquals(1, g.size())
    }

    @Test
    fun `blank guard key is rejected so callers cannot skip the check`() = runBlocking {
        val g = guard { 0L }
        assertFalse(g.accept(""))
        assertFalse(g.accept("   "))
        assertEquals(0, g.size())
    }

    @Test
    fun `expired entry allows the same key again`() = runBlocking {
        var now = 0L
        val g = guard(ttl = 1_000L) { now }

        assertTrue(g.accept("k"))
        now = 1_001L
        assertTrue(g.accept("k"), "超过 TTL 应视为新请求")
        assertEquals(1, g.size(), "过期条目应被清理，不应无限增长")
    }

    @Test
    fun `capacity overflow evicts oldest instead of growing unbounded`() = runBlocking {
        var now = 0L
        val g = guard(max = 3, ttl = 10_000L) { now }

        repeat(5) { i ->
            now += 1
            assertTrue(g.accept("k$i"))
        }
        assertEquals(3, g.size())
    }

    @Test
    fun `distinct keys are independent`() = runBlocking {
        val g = guard { 5L }
        assertTrue(g.accept("a"))
        assertTrue(g.accept("b"))
        assertFalse(g.accept("a"))
        assertEquals(2, g.size())
    }
}
