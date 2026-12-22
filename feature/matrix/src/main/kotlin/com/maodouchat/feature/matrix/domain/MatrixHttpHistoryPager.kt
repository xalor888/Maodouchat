package com.maodouchat.feature.matrix.domain

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One page of room history: messages in chronological order plus the token for
 * the next older page (`null`/blank means the history end was reached).
 */
data class MatrixMessagePage(
    val messages: List<MatrixMessage>,
    val nextFrom: String?,
) {
    val hasMore: Boolean get() = !nextFrom.isNullOrBlank()
}

/**
 * [MatrixRoomHistoryPager] over an HTTP-backed page loader.
 *
 * The HTTP fallback (no Rust SDK) has no local store, so history is fetched one
 * `/messages` page at a time with the server `end` token. Each page is merged
 * into the loaded list by event id and timestamp, so a hit found on page 3 is
 * still displayed in the same room timeline.
 */
class MatrixHttpHistoryPager(
    initialMessages: List<MatrixMessage>,
    initialNextFrom: String?,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val loadPage: suspend (from: String?, limit: Int) -> MatrixMessagePage,
    private val onMessages: (List<MatrixMessage>) -> Unit = {},
) : MatrixRoomHistoryPager {

    private val mutex = Mutex()

    @Volatile
    private var snapshot: List<MatrixMessage> = initialMessages.sortedBy { it.timestamp }

    private var nextFrom: String? = initialNextFrom
    private var exhausted: Boolean = initialNextFrom.isNullOrBlank()

    override fun currentMessages(): List<MatrixMessage> = snapshot

    override suspend fun loadOlderPage(): Boolean = mutex.withLock {
        if (exhausted) return@withLock false
        val page = loadPage(nextFrom, pageSize)
        val merged = (page.messages + snapshot)
            .distinctBy { it.eventId }
            .sortedBy { it.timestamp }
        snapshot = merged
        nextFrom = page.nextFrom
        exhausted = !page.hasMore
        onMessages(merged)
        !exhausted
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 50
    }
}
