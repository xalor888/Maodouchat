package com.maodouchat.domain.messaging

import java.util.Locale

enum class StickerStoreFilter {
    ALL,
    INSTALLED,
    AVAILABLE,
}

enum class StickerPackInstallState {
    NOT_INSTALLED,
    PARTIAL,
    INSTALLED,
}

data class StickerPackLocalInfo(
    val packId: String,
    val cachedFiles: Int,
    val totalFiles: Int,
    val sizeBytes: Long,
    val installState: StickerPackInstallState,
)

data class StickerStoreItem(
    val pack: RemotePack,
    val local: StickerPackLocalInfo,
)

data class StickerStoreSummary(
    val installedPackCount: Int,
    val maxPacks: Int,
    val totalCachedBytes: Long,
    val maxTotalBytes: Long,
)

object StickerStorePolicy {
    const val MAX_VISIBLE_TAGS = 12

    fun displayTitle(pack: RemotePack): String =
        pack.title?.trim()?.takeIf { it.isNotEmpty() } ?: pack.id

    fun resolvedCoverUrl(pack: RemotePack): String? =
        pack.coverUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: pack.stickers.firstOrNull()?.url

    fun computeLocalInfo(
        pack: RemotePack,
        verifiedFileSizes: Map<String, Long>,
    ): StickerPackLocalInfo {
        val expectedNames = pack.stickers
            .map { StickerNamePolicy.sanitizeFileName(it.name) }
            .filter { it.isNotEmpty() }
            .distinct()
        var cached = 0
        var totalBytes = 0L
        for (name in expectedNames) {
            val size = verifiedFileSizes[name]
            if (size != null && size > 0L) {
                cached++
                totalBytes += size
            }
        }
        val total = expectedNames.size
        val state = when {
            total > 0 && cached >= total -> StickerPackInstallState.INSTALLED
            cached > 0 -> StickerPackInstallState.PARTIAL
            else -> StickerPackInstallState.NOT_INSTALLED
        }
        return StickerPackLocalInfo(
            packId = pack.id,
            cachedFiles = cached,
            totalFiles = total,
            sizeBytes = totalBytes,
            installState = state,
        )
    }

    fun availableTags(packs: List<RemotePack>): List<String> =
        packs
            .flatMap { it.tags }
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .take(MAX_VISIBLE_TAGS)

    fun filterItems(
        items: List<StickerStoreItem>,
        query: String,
        filter: StickerStoreFilter = StickerStoreFilter.ALL,
        selectedTag: String? = null,
    ): List<StickerStoreItem> {
        val normalizedQuery = query.trim().lowercase(Locale.ROOT)
        val normalizedTag = selectedTag?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        return items.filter { item ->
            val matchesFilter = when (filter) {
                StickerStoreFilter.ALL -> true
                StickerStoreFilter.INSTALLED -> item.local.installState == StickerPackInstallState.INSTALLED
                StickerStoreFilter.AVAILABLE -> item.local.installState != StickerPackInstallState.INSTALLED
            }
            if (!matchesFilter) return@filter false
            if (normalizedTag != null && item.pack.tags.none { it.equals(normalizedTag, ignoreCase = true) }) {
                return@filter false
            }
            if (normalizedQuery.isEmpty()) return@filter true
            matchesQuery(item.pack, normalizedQuery)
        }
    }

    private fun matchesQuery(pack: RemotePack, normalizedQuery: String): Boolean {
        if (pack.id.lowercase(Locale.ROOT).contains(normalizedQuery)) return true
        if (pack.title?.lowercase(Locale.ROOT)?.contains(normalizedQuery) == true) return true
        if (pack.author?.lowercase(Locale.ROOT)?.contains(normalizedQuery) == true) return true
        if (pack.description?.lowercase(Locale.ROOT)?.contains(normalizedQuery) == true) return true
        if (pack.tags.any { it.lowercase(Locale.ROOT).contains(normalizedQuery) }) return true
        return pack.stickers.any { it.name.lowercase(Locale.ROOT).contains(normalizedQuery) }
    }

    fun summarizeDiskCache(
        packSizesBytes: Map<String, Long>,
        maxPacks: Int,
        maxTotalBytes: Long,
    ): StickerStoreSummary {
        val nonEmptyPacks = packSizesBytes.values.filter { it > 0L }
        return StickerStoreSummary(
            installedPackCount = nonEmptyPacks.size,
            maxPacks = maxPacks.coerceAtLeast(1),
            totalCachedBytes = nonEmptyPacks.sum(),
            maxTotalBytes = maxTotalBytes.coerceAtLeast(1L),
        )
    }

    fun formatByteSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        }
    }
}
