package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixHistorySearchPolicy
import com.maodouchat.feature.matrix.domain.MatrixHttpHistoryPager
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessagePage
import com.maodouchat.feature.matrix.domain.MatrixSearchPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HTTP fallback cross-history search: the pager turns `/messages` pages (with
 * `end` tokens) into the same [MatrixRoomHistoryPager] contract the Rust SDK
 * path implements, so [MatrixHistorySearchPolicy] can walk history without a
 * local store.
 */
class MatrixHttpHistoryPagerTest {

    @Test
    fun `hit on a later page is returned`() = runBlocking {
        val initial = listOf(message("recent", "unrelated", 300))
        val pages = listOf(
            MatrixMessagePage(listOf(message("mid", "still unrelated", 200)), "p2"),
            MatrixMessagePage(listOf(message("old", "the needle is here", 100)), null),
        )
        val calls = mutableListOf<String?>()
        val pager = pager(initial, "p1", pages, calls)

        val hits = MatrixHistorySearchPolicy.search(pager, initial, "needle")

        assertEquals(listOf("old"), hits.map { it.eventId })
        assertEquals(listOf("p1", "p2"), calls)
    }

    @Test
    fun `missing end token stops after one page`() = runBlocking {
        val initial = listOf(message("recent", "unrelated", 300))
        val pages = listOf(MatrixMessagePage(listOf(message("mid", "nothing", 200)), null))
        val calls = mutableListOf<String?>()
        val pager = pager(initial, "p1", pages, calls)

        val hits = MatrixHistorySearchPolicy.search(pager, initial, "needle")

        assertTrue(hits.isEmpty())
        assertEquals(1, calls.size)
    }

    @Test
    fun `paging stops at the thirty page bound`() = runBlocking {
        val initial = listOf(message("recent", "unrelated", 10_000))
        val endless = (1..40).map { index ->
            MatrixMessagePage(listOf(message("p$index", "nothing", 9_000L - index)), "next-$index")
        }
        val calls = mutableListOf<String?>()
        val pager = pager(initial, "p1", endless, calls)

        val hits = MatrixHistorySearchPolicy.search(pager, initial, "needle")

        assertTrue(hits.isEmpty())
        assertEquals(MatrixHistorySearchPolicy.MAX_HISTORY_PAGES, calls.size)
    }

    @Test
    fun `two hundred hits stop the scan early`() = runBlocking {
        val initial = emptyList<MatrixMessage>()
        val many = (1..300).map { index -> message("e$index", "match $index", 1_000L + index) }
        val pages = listOf(MatrixMessagePage(many, "p2"))
        val calls = mutableListOf<String?>()
        val pager = pager(initial, "p1", pages, calls)

        val hits = MatrixHistorySearchPolicy.search(pager, initial, "match")

        assertEquals(MatrixSearchPolicy.MAX_MESSAGE_RESULTS, hits.size)
        assertEquals(1, calls.size)
    }

    @Test
    fun `duplicate event id across pages is one hit`() = runBlocking {
        val initial = emptyList<MatrixMessage>()
        val pages = listOf(
            MatrixMessagePage(listOf(message("dup", "needle one", 200)), "p2"),
            MatrixMessagePage(listOf(message("dup", "needle two", 100)), null),
        )
        val calls = mutableListOf<String?>()
        val pager = pager(initial, "p1", pages, calls)

        val hits = MatrixHistorySearchPolicy.search(pager, initial, "needle")

        assertEquals(1, hits.size)
        assertEquals("dup", hits.single().eventId)
    }

    @Test
    fun `empty query never pages`() = runBlocking {
        val calls = mutableListOf<String?>()
        val pager = pager(listOf(message("recent", "anything", 300)), "p1", emptyList(), calls)

        val hits = MatrixHistorySearchPolicy.search(pager, listOf(message("recent", "anything", 300)), "  ")

        assertTrue(hits.isEmpty())
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `special characters are literal and unicode folds`() = runBlocking {
        val initial = emptyList<MatrixMessage>()
        val pages = listOf(
            MatrixMessagePage(
                listOf(
                    message("regex", "price is 10.5 (approx) [draft]", 200),
                    message("wide", "ＷＯＲＬＤ domination", 100),
                ),
                null,
            ),
        )
        val calls = mutableListOf<String?>()
        val pager = pager(initial, "p1", pages, calls)

        assertEquals(
            listOf("regex"),
            MatrixHistorySearchPolicy.search(pager, initial, "10.5 (approx) [draft]").map { it.eventId },
        )
        assertEquals(
            listOf("wide"),
            MatrixHistorySearchPolicy.search(
                pager(initial, "p1", pages, mutableListOf()),
                initial,
                "world",
            ).map { it.eventId },
        )
    }

    @Test
    fun `paged messages merge into one chronological snapshot`() = runBlocking {
        val initial = listOf(message("recent", "recent", 300))
        val pages = listOf(MatrixMessagePage(listOf(message("old", "older", 100)), null))
        val calls = mutableListOf<String?>()
        val emitted = mutableListOf<List<MatrixMessage>>()
        val pager = MatrixHttpHistoryPager(
            initialMessages = initial,
            initialNextFrom = "p1",
            loadPage = { from, _ ->
                calls += from
                pages.getOrElse(calls.size - 1) { MatrixMessagePage(emptyList(), null) }
            },
            onMessages = { emitted += it },
        )

        pager.loadOlderPage()

        assertEquals(listOf("old", "recent"), pager.currentMessages().map { it.eventId })
        assertEquals(listOf("old", "recent"), emitted.single().map { it.eventId })
    }

    private fun pager(
        initial: List<MatrixMessage>,
        initialNextFrom: String?,
        pages: List<MatrixMessagePage>,
        calls: MutableList<String?>,
    ) = MatrixHttpHistoryPager(
        initialMessages = initial,
        initialNextFrom = initialNextFrom,
        loadPage = { from, _ ->
            calls += from
            pages.getOrElse(calls.size - 1) { MatrixMessagePage(emptyList(), null) }
        },
    )

    private fun message(id: String, body: String, timestamp: Long) = MatrixMessage(
        eventId = id,
        roomId = "!room:mdmatrix.local",
        senderId = "@alice:mdmatrix.local",
        senderName = "Alice",
        body = body,
        timestamp = timestamp,
        isOwn = false,
    )
}
