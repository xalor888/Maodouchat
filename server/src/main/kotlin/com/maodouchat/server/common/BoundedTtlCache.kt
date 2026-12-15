package com.maodouchat.server.common

/**
 * Small bounded LRU cache with per-entry TTL.
 *
 * Used for process-local bookkeeping that must never grow with attacker-controlled input
 * (rate-limit log throttles, revoked TURN call ids). Access order makes [put] evict the
 * least-recently-used entry when [capacity] is reached; expired entries are dropped on
 * access and opportunistically from the LRU head on writes.
 */
internal class BoundedTtlCache<K : Any, V : Any>(
    private val capacity: Int,
    private val ttlMillis: Long,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private data class Entry<V>(val value: V, val expiresAt: Long)

    private val entries = object : LinkedHashMap<K, Entry<V>>(capacity.coerceAtLeast(1), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean =
            size > capacity
    }

    init {
        require(capacity > 0) { "capacity must be positive" }
        require(ttlMillis > 0L) { "ttlMillis must be positive" }
    }

    @Synchronized
    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (entry.expiresAt <= nowMillis()) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V) {
        val now = nowMillis()
        entries[key] = Entry(value, now + ttlMillis)
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.expiresAt <= now) iterator.remove() else break
        }
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun clear() = entries.clear()
}
