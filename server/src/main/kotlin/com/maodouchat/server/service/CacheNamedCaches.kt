package com.maodouchat.server.service

import com.maodouchat.server.repository.PublicChannelDirectoryPage
import com.maodouchat.server.repository.PublicChannelRecord

fun CacheService.getUserProfile(key: String): Any? {
    val value = userProfiles.get(key)
    if (value != null) globalHits.incrementAndGet() else globalMisses.incrementAndGet()
    return value
}

fun CacheService.putUserProfile(key: String, value: Any) {
    userProfiles.put(key, value)
}

fun CacheService.invalidateUserProfile(key: String) {
    userProfiles.remove(key)
}

fun CacheService.getChatMetadata(key: String): Any? {
    val value = chatMetadata.get(key)
    if (value != null) globalHits.incrementAndGet() else globalMisses.incrementAndGet()
    return value
}

fun CacheService.putChatMetadata(key: String, value: Any) {
    chatMetadata.put(key, value)
}

fun CacheService.invalidateChatMetadata(key: String) {
    chatMetadata.remove(key)
}

fun CacheService.getPublicStatus(key: String): Any? {
    val value = publicStatus.get(key)
    if (value != null) globalHits.incrementAndGet() else globalMisses.incrementAndGet()
    return value
}

fun CacheService.putPublicStatus(key: String, value: Any) {
    publicStatus.put(key, value)
}

fun CacheService.currentPublicChannelEpoch(): Long = publicChannelEpoch.get()

fun CacheService.getPublicChannel(key: String): PublicChannelRecord? {
    val value = publicChannels.get(key) as? PublicChannelRecord
    if (value != null) globalHits.incrementAndGet() else globalMisses.incrementAndGet()
    return value
}

fun CacheService.putPublicChannelIfEpochMatches(expectedEpoch: Long, key: String, value: PublicChannelRecord) {
    synchronized(publicChannelEpoch) {
        if (publicChannelEpoch.get() == expectedEpoch) {
            publicChannels.put(key, value)
        }
    }
}

fun CacheService.getPublicChannelDirectory(key: String): PublicChannelDirectoryPage? {
    val value = publicChannelDirectory.get(key) as? PublicChannelDirectoryPage
    if (value != null) globalHits.incrementAndGet() else globalMisses.incrementAndGet()
    return value
}

fun CacheService.putPublicChannelDirectoryIfEpochMatches(expectedEpoch: Long, key: String, value: PublicChannelDirectoryPage) {
    synchronized(publicChannelEpoch) {
        if (publicChannelEpoch.get() == expectedEpoch) {
            publicChannelDirectory.put(key, value)
        }
    }
}

fun CacheService.invalidatePublicChannels() {
    synchronized(publicChannelEpoch) {
        publicChannelEpoch.incrementAndGet()
        publicChannels.clear()
        publicChannelDirectory.clear()
    }
}

fun CacheService.getOrCreateCache(
    name: String,
    maxEntries: Int = 500,
    ttlMs: Long = customDefaultTtlMs
): LRUCache<String, Any> {
    check(!closed.get()) { "Cache service is shut down" }
    customCaches[name]?.let { return it }
    return synchronized(customCaches) {
        check(!closed.get()) { "Cache service is shut down" }
        customCaches[name]?.let { return@synchronized it }
        if (customCaches.size >= maxNamedCaches) {
            logger.warn("Named cache cap reached ({}) for '{}'", maxNamedCaches, name)
            throw IllegalStateException("Named cache limit reached")
        }
        LRUCache<String, Any>(maxEntries.coerceAtLeast(1), ttlMs.coerceAtLeast(1L), name).also {
            customCaches[name] = it
        }
    }
}
