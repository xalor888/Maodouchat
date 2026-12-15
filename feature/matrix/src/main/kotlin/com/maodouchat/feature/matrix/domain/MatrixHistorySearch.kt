package com.maodouchat.feature.matrix.domain

/**
 * Pages the room's older history in, one page at a time.
 *
 * The Matrix slice has no app-owned message table: the Rust SDK keeps the
 * room timeline in its encrypted SQLite store, and `Timeline.paginateBackwards`
 * is the only way this client can reach events outside the loaded window.
 */
interface MatrixRoomHistoryPager {
    /** The timeline as the SDK currently holds it (loaded window + paged-in pages). */
    fun currentMessages(): List<MatrixMessage>

    /** Loads one older page; returns true while older history may still exist. */
    suspend fun loadOlderPage(): Boolean
}

/**
 * Cross-history message search.
 *
 * Walks older pages (bounded by [maxPages]) while re-using [MatrixSearchPolicy]
 * for matching, de-duplication, placeholder skipping and snippets, so a hit can
 * come from history the screen had never loaded. Paged-in events land in the
 * same live timeline, which is why tapping a hit still scrolls to it like any
 * other message.
 */
object MatrixHistorySearchPolicy {
    const val MAX_HISTORY_PAGES = 30

    suspend fun search(
        pager: MatrixRoomHistoryPager?,
        loaded: List<MatrixMessage>,
        query: String,
        maxResults: Int = MatrixSearchPolicy.MAX_MESSAGE_RESULTS,
        maxPages: Int = MAX_HISTORY_PAGES,
        onProgress: (pagesLoaded: Int) -> Unit = {},
    ): List<MatrixMessageSearchHit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val safeMax = maxResults.coerceAtLeast(1)
        val hits = LinkedHashMap<String, MatrixMessageSearchHit>()

        fun collect(messages: List<MatrixMessage>) {
            MatrixSearchPolicy.searchMessages(messages, trimmed, safeMax).forEach { hit ->
                hits.putIfAbsent(hit.eventId, hit)
            }
        }

        // `loaded` is the caller's snapshot (it may contain a message sent after
        // the pager was created); the pager holds the authoritative history.
        collect(loaded)
        if (pager != null) {
            collect(pager.currentMessages())
            var pages = 0
            while (hits.size < safeMax && pages < maxPages.coerceAtLeast(0)) {
                val more = pager.loadOlderPage()
                pages++
                onProgress(pages)
                collect(pager.currentMessages())
                if (!more) break
            }
        }
        return hits.values
            .sortedByDescending { it.timestamp ?: 0L }
            .take(safeMax)
    }
}
