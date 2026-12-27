package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StickerStorePolicyTest {

    private val sha = "b".repeat(64)

    private fun samplePack(
        id: String,
        title: String? = null,
        author: String? = null,
        description: String? = null,
        tags: List<String> = emptyList(),
        coverUrl: String? = null,
        stickerNames: List<String> = listOf("a.webp", "b.webp"),
    ): RemotePack = RemotePack(
        id = id,
        stickers = stickerNames.map { RemoteSticker(it, "https://example.com/$id/$it", sha) },
        title = title,
        author = author,
        description = description,
        tags = tags,
        coverUrl = coverUrl,
    )

    @Test
    fun displayTitle_and_resolvedCoverUrl_fallback_cleanly() {
        val rich = samplePack(
            id = "cats",
            title = "  Cozy Cats  ",
            coverUrl = "https://example.com/cover.webp",
        )
        val minimal = samplePack(id = "dogs", title = "   ", coverUrl = "")
        val empty = RemotePack(id = "empty", stickers = emptyList())

        assertEquals("Cozy Cats", StickerStorePolicy.displayTitle(rich))
        assertEquals("https://example.com/cover.webp", StickerStorePolicy.resolvedCoverUrl(rich))
        assertEquals("dogs", StickerStorePolicy.displayTitle(minimal))
        assertEquals("https://example.com/dogs/a.webp", StickerStorePolicy.resolvedCoverUrl(minimal))
        assertNull(StickerStorePolicy.resolvedCoverUrl(empty))
    }

    @Test
    fun computeLocalInfo_classifies_none_partial_and_installed() {
        val pack = samplePack(id = "cats", stickerNames = listOf("a.webp", "b.webp", "b.webp"))

        val none = StickerStorePolicy.computeLocalInfo(pack, emptyMap())
        assertEquals(StickerPackInstallState.NOT_INSTALLED, none.installState)
        assertEquals(0, none.cachedFiles)
        assertEquals(2, none.totalFiles)
        assertEquals(0L, none.sizeBytes)

        val partial = StickerStorePolicy.computeLocalInfo(pack, mapOf("a.webp" to 512L, "b.webp" to 0L))
        assertEquals(StickerPackInstallState.PARTIAL, partial.installState)
        assertEquals(1, partial.cachedFiles)
        assertEquals(512L, partial.sizeBytes)

        val installed = StickerStorePolicy.computeLocalInfo(pack, mapOf("a.webp" to 512L, "b.webp" to 1024L))
        assertEquals(StickerPackInstallState.INSTALLED, installed.installState)
        assertEquals(2, installed.cachedFiles)
        assertEquals(1536L, installed.sizeBytes)
    }

    @Test
    fun availableTags_and_filterItems_cover_status_tag_and_search() {
        val cats = StickerStoreItem(
            pack = samplePack(
                id = "cats",
                title = "Cozy Cats",
                author = "Alice",
                description = "Warm paws",
                tags = listOf("Cute", "animal"),
                stickerNames = listOf("purr.webp"),
            ),
            local = StickerPackLocalInfo("cats", 1, 1, 4096L, StickerPackInstallState.INSTALLED),
        )
        val work = StickerStoreItem(
            pack = samplePack(
                id = "office",
                title = "Office Vibes",
                author = "Bob",
                description = "Meetings and coffee",
                tags = listOf("work"),
                stickerNames = listOf("coffee_break.webp"),
            ),
            local = StickerPackLocalInfo("office", 1, 2, 2048L, StickerPackInstallState.PARTIAL),
        )
        val party = StickerStoreItem(
            pack = samplePack(
                id = "party",
                title = "Neon Party",
                tags = listOf("fun", "cute"),
                stickerNames = listOf("confetti.webp"),
            ),
            local = StickerPackLocalInfo("party", 0, 1, 0L, StickerPackInstallState.NOT_INSTALLED),
        )
        val all = listOf(cats, work, party)

        assertEquals(listOf("animal", "cute", "fun", "work"), StickerStorePolicy.availableTags(all.map { it.pack }))
        assertEquals(listOf("cats"), StickerStorePolicy.filterItems(all, "", StickerStoreFilter.INSTALLED).map { it.pack.id })
        assertEquals(listOf("office", "party"), StickerStorePolicy.filterItems(all, "", StickerStoreFilter.AVAILABLE).map { it.pack.id })
        assertEquals(listOf("cats", "party"), StickerStorePolicy.filterItems(all, "", selectedTag = "CUTE").map { it.pack.id })
        assertEquals(listOf("cats"), StickerStorePolicy.filterItems(all, "alice").map { it.pack.id })
        assertEquals(listOf("office"), StickerStorePolicy.filterItems(all, "coffee_break").map { it.pack.id })
        assertEquals(listOf("work"), StickerStorePolicy.availableTags(listOf(work.pack)))
    }

    @Test
    fun summarizeDiskCache_and_formatByteSize_behave_deterministically() {
        val summary = StickerStorePolicy.summarizeDiskCache(
            packSizesBytes = mapOf("a" to 2048L, "empty" to 0L, "b" to 1024L),
            maxPacks = 6,
            maxTotalBytes = 24L * 1024L * 1024L,
        )
        assertEquals(2, summary.installedPackCount)
        assertEquals(6, summary.maxPacks)
        assertEquals(3072L, summary.totalCachedBytes)

        assertEquals("0 B", StickerStorePolicy.formatByteSize(-10L))
        assertEquals("512 B", StickerStorePolicy.formatByteSize(512L))
        assertEquals("2 KB", StickerStorePolicy.formatByteSize(2048L))
        assertEquals("1.5 MB", StickerStorePolicy.formatByteSize(1572864L))
    }
}
