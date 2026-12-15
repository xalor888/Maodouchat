package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixHistorySearchPolicy
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageKind
import com.maodouchat.feature.matrix.domain.MatrixRoomHistoryPager
import com.maodouchat.feature.matrix.domain.MatrixSearchPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cross-history search: hits must come from pages that are NOT in the loaded
 * window, while the existing 200 cap / de-dupe / placeholder rules still hold.
 */
class MatrixHistorySearchTest {

    @Test
    fun `hit that only exists in older history is returned`() = runBlocking {
        val loaded = listOf(message("\$recent", "recent unrelated"))
        val pager = FakePager(
            initial = loaded,
            pages = listOf(listOf(message("\$old", "the needle is here"))),
        )

        val hits = MatrixHistorySearchPolicy.search(pager, loaded, "needle")

        assertEquals(listOf("\$old"), hits.map { it.eventId })
        assertEquals(1, pager.calls)
    }

    @Test
    fun `already loaded matches stop the scan early`() = runBlocking {
        val loaded = listOf(message("\$recent", "needle already loaded"))
        val pager = FakePager(initial = loaded, pages = listOf(listOf(message("\$old", "needle older"))))

        val hits = MatrixHistorySearchPolicy.search(pager, loaded, "needle", maxResults = 1)

        assertEquals(listOf("\$recent"), hits.map { it.eventId })
        assertEquals(0, pager.calls)
    }

    @Test
    fun `paging stops at the page bound when nothing matches`() = runBlocking {
        val loaded = listOf(message("\$recent", "nothing"))
        val pages = (1..10).map { page -> listOf(message("\$page", "page \$page")) }
        val pager = FakePager(initial = loaded, pages = pages)

        val hits = MatrixHistorySearchPolicy.search(pager, loaded, "missing", maxPages = 3)

        assertTrue(hits.isEmpty())
        assertEquals(3, pager.calls)
    }

    @Test
    fun `the same event id on two pages only yields one hit`() = runBlocking {
        val loaded = listOf(message("\$recent", "recent"))
        val pager = FakePager(
            initial = loaded,
            pages = listOf(
                listOf(message("\$dup", "needle one")),
                listOf(message("\$dup", "needle two")),
            ),
        )

        val hits = MatrixHistorySearchPolicy.search(pager, loaded, "needle")

        assertEquals(1, hits.size)
        assertEquals("\$dup", hits.single().eventId)
    }

    @Test
    fun `undecryptable placeholder in history never matches`() = runBlocking {
        val loaded = listOf(message("\$recent", "recent"))
        val pager = FakePager(
            initial = loaded,
            pages = listOf(
                listOf(
                    message(
                        "\$enc",
                        "无法解密的消息",
                        kind = MatrixMessageKind.ENCRYPTED,
                        decryptionFailed = true,
                    ),
                ),
            ),
        )

        val hits = MatrixHistorySearchPolicy.search(pager, loaded, "无法解密", maxPages = 1)

        assertTrue(hits.isEmpty())
    }

    @Test
    fun `progress reports every paged page`() = runBlocking {
        val loaded = listOf(message("\$recent", "recent"))
        val pager = FakePager(
            initial = loaded,
            pages = listOf(
                listOf(message("\$p1", "page one")),
                listOf(message("\$p2", "page two")),
            ),
        )
        val progress = mutableListOf<Int>()

        MatrixHistorySearchPolicy.search(pager, loaded, "missing", onProgress = { progress += it })

        assertEquals(listOf(1, 2), progress)
    }

    @Test
    fun `history hits honour the result cap`() = runBlocking {
        val loaded = emptyList<MatrixMessage>()
        val pages = listOf((1..300).map { index -> message("h$index", "match $index") })
        val pager = FakePager(initial = loaded, pages = pages)

        val hits = MatrixHistorySearchPolicy.search(pager, loaded, "match")

        assertEquals(MatrixSearchPolicy.MAX_MESSAGE_RESULTS, hits.size)
    }

    @Test
    fun `no pager falls back to the loaded window`() = runBlocking {
        val loaded = listOf(message("\$recent", "needle loaded"))

        val hits = MatrixHistorySearchPolicy.search(null, loaded, "needle")

        assertEquals(listOf("\$recent"), hits.map { it.eventId })
    }

    private class FakePager(
        initial: List<MatrixMessage>,
        private val pages: List<List<MatrixMessage>>,
    ) : MatrixRoomHistoryPager {
        private val all = initial.toMutableList()
        private var next = 0
        var calls = 0
            private set

        override fun currentMessages(): List<MatrixMessage> = all.toList()

        override suspend fun loadOlderPage(): Boolean {
            calls++
            if (next >= pages.size) return false
            all.addAll(0, pages[next])
            next++
            return next < pages.size
        }
    }

    private fun message(
        id: String,
        body: String,
        kind: MatrixMessageKind = MatrixMessageKind.TEXT,
        decryptionFailed: Boolean = false,
    ) = MatrixMessage(
        eventId = id,
        roomId = "!room:mdmatrix.local",
        senderId = "@alice:mdmatrix.local",
        senderName = "Alice",
        body = body,
        timestamp = 1_700_000_000_000,
        isOwn = false,
        kind = kind,
        decryptionFailed = decryptionFailed,
    )
}
