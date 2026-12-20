package com.maodouchat.messaging.v2

import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshot
import com.maodouchat.domain.messaging.MessagingV2ConversationSnapshotProvider

/** 会话快照缓存键：严格按 (账号, 会话) 隔离，避免切换账号时串用快照。 */
internal data class SnapshotCacheKey(
    val ownerUserId: String,
    val conversationId: String,
)

/** 带来源标记的快照读取结果，用于准备器区分缓存命中与实时刷新。 */
internal data class SnapshotLookupResult(
    val snapshot: MessagingV2ConversationSnapshot,
    val fromCache: Boolean,
)

/**
 * 进程内有界 TTL 会话设备快照缓存（线程安全 LRU）。
 *
 * 失效路径：
 * 1. TTL 到期自动失效；
 * 2. 收到 `GROUP_REVISION_CHANGED` 或 WS 重连时主动失效；
 * 3. 发送返回 409 `DEVICE_COVERAGE_MISMATCH` / `GROUP_REVISION_MISMATCH` 或覆盖校验失败时强制刷新；
 * 4. 登出/清库/停止 runtime 时整体清空。
 */
class MessagingV2ConversationSnapshotCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(
        val snapshot: MessagingV2ConversationSnapshot,
        val expiresAtMs: Long,
    )

    private val entries = object : LinkedHashMap<SnapshotCacheKey, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SnapshotCacheKey, Entry>?): Boolean =
            size > maxEntries
    }

    init {
        require(ttlMs > 0L) { "snapshot_cache_ttl_must_be_positive" }
        require(maxEntries > 0) { "snapshot_cache_max_entries_must_be_positive" }
    }

    @Synchronized
    fun get(ownerUserId: String, conversationId: String): MessagingV2ConversationSnapshot? {
        if (ownerUserId.isBlank() || conversationId.isBlank()) return null
        val key = SnapshotCacheKey(ownerUserId, conversationId)
        val entry = entries[key] ?: return null
        if (clock() >= entry.expiresAtMs) {
            entries.remove(key)
            return null
        }
        return entry.snapshot
    }

    @Synchronized
    fun put(snapshot: MessagingV2ConversationSnapshot) {
        if (snapshot.ownerUserId.isBlank() || snapshot.conversationId.isBlank()) return
        val key = SnapshotCacheKey(snapshot.ownerUserId, snapshot.conversationId)
        entries[key] = Entry(
            snapshot = snapshot,
            expiresAtMs = clock() + ttlMs,
        )
    }

    @Synchronized
    fun invalidate(ownerUserId: String, conversationId: String) {
        if (ownerUserId.isBlank() || conversationId.isBlank()) return
        entries.remove(SnapshotCacheKey(ownerUserId, conversationId))
    }

    @Synchronized
    fun invalidateConversation(conversationId: String) {
        if (conversationId.isBlank()) return
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().key.conversationId == conversationId) {
                iterator.remove()
            }
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    internal fun size(): Int = entries.size

    companion object {
        const val DEFAULT_TTL_MS: Long = 60_000L
        const val DEFAULT_MAX_ENTRIES: Int = 128
    }
}

/**
 * 为 [MessagingV2ConversationSnapshotProvider] 提供内存 TTL 缓存与按需强制刷新能力。
 * 快照归属或会话 ID 与请求不一致时不会写入缓存，确保后续严格校验原样拒绝异常快照。
 */
class CachingMessagingV2ConversationSnapshotProvider(
    private val delegate: MessagingV2ConversationSnapshotProvider,
    private val ownerUserId: () -> String,
    internal val cache: MessagingV2ConversationSnapshotCache = MessagingV2ConversationSnapshotCache(),
) : MessagingV2ConversationSnapshotProvider {

    override suspend fun get(token: String, conversationId: String): MessagingV2ConversationSnapshot =
        getWithOrigin(
            token = token,
            expectedOwnerUserId = ownerUserId(),
            conversationId = conversationId,
            forceRefresh = false,
        ).snapshot

    internal suspend fun getWithOrigin(
        token: String,
        expectedOwnerUserId: String,
        conversationId: String,
        forceRefresh: Boolean = false,
    ): SnapshotLookupResult {
        val owner = expectedOwnerUserId.takeIf(String::isNotBlank)
        if (!forceRefresh && owner != null) {
            cache.get(owner, conversationId)?.let { cached ->
                return SnapshotLookupResult(snapshot = cached, fromCache = true)
            }
        }
        val fetched = delegate.get(token, conversationId)
        val liveOwner = owner ?: fetched.ownerUserId
        if (
            liveOwner.isNotBlank() &&
            fetched.ownerUserId == liveOwner &&
            fetched.conversationId == conversationId
        ) {
            cache.put(fetched)
        }
        return SnapshotLookupResult(snapshot = fetched, fromCache = false)
    }

    fun invalidate(ownerUserId: String, conversationId: String) {
        cache.invalidate(ownerUserId, conversationId)
    }

    fun invalidateConversation(conversationId: String) {
        cache.invalidateConversation(conversationId)
    }

    fun clear() {
        cache.clear()
    }
}
