package com.maodouchat.server.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BoundedTtlCacheTest {

    @Test
    fun `oldest entry is evicted when writes exceed capacity`() {
        val cache = BoundedTtlCache<String, Int>(capacity = 2, ttlMillis = 10_000L, nowMillis = { 1_000L })
        cache.put("a", 1)
        cache.put("b", 2)
        cache.put("c", 3)

        assertEquals(2, cache.size())
        assertNull(cache.get("a"), "超出容量的旧条目必须被淘汰")
        assertEquals(2, cache.get("b"))
        assertEquals(3, cache.get("c"))
    }

    @Test
    fun `expired entry is not returned and is removed`() {
        var now = 1_000L
        val cache = BoundedTtlCache<String, Int>(capacity = 4, ttlMillis = 100L, nowMillis = { now })
        cache.put("a", 1)
        now = 1_100L

        assertNull(cache.get("a"), "TTL 到期必须失效")
        assertEquals(0, cache.size())
    }

    @Test
    fun `expired entries are swept from the LRU head on writes`() {
        var now = 1_000L
        val cache = BoundedTtlCache<String, Int>(capacity = 4, ttlMillis = 100L, nowMillis = { now })
        cache.put("a", 1)
        cache.put("b", 2)
        now = 1_200L
        cache.put("c", 3)

        assertEquals(1, cache.size())
        assertEquals(3, cache.get("c"))
    }
}
