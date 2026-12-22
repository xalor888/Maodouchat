package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BotInlineQueryRegistry
import com.maodouchat.server.plugins.BotInlineQueryRegistry.AnswerOutcome
import com.maodouchat.server.plugins.BotInlineQueryRegistry.ResultItem
import com.maodouchat.server.plugins.BotInlineQueryRegistry.Status
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotInlineQueryRegistryTest {

    private lateinit var now: AtomicLong

    @BeforeEach
    fun setUp() {
        BotInlineQueryRegistry.clearForTest()
        now = AtomicLong(1_000_000L)
        BotInlineQueryRegistry.setClockForTest { now.get() }
    }

    @AfterEach
    fun tearDown() {
        BotInlineQueryRegistry.clearForTest()
    }

    private fun sampleItem(id: String = "r1", title: String = "Title", description: String? = "Desc", text: String = "Hello") =
        ResultItem(id = id, title = title, description = description, inputMessageText = text)

    @Test
    fun `record get and answer follow PENDING to READY lifecycle`() {
        val created = BotInlineQueryRegistry.record("iq_1", "bot_a", "chat_1", "u1", "hi")
        assertEquals(Status.PENDING, created.status)
        assertNull(created.results)

        val fetchedPending = assertNotNull(BotInlineQueryRegistry.get("iq_1"))
        assertEquals(Status.PENDING, fetchedPending.status)
        assertEquals("hi", fetchedPending.query)

        val outcome = BotInlineQueryRegistry.answer(
            id = "iq_1",
            botId = "bot_a",
            results = listOf(sampleItem("r1"), sampleItem("r2", description = null)),
            cacheTime = -5,
        )
        assertEquals(AnswerOutcome.Ok(2), outcome)

        val fetchedReady = assertNotNull(BotInlineQueryRegistry.get("iq_1"))
        assertEquals(Status.READY, fetchedReady.status)
        assertEquals(2, fetchedReady.results?.size)
        assertEquals(0, fetchedReady.cacheTime)
        assertNull(fetchedReady.results?.get(1)?.description)
    }

    @Test
    fun `duplicate answer returns AlreadyAnswered and keeps original results`() {
        BotInlineQueryRegistry.record("iq_dup", "bot_a", "chat_1", "u1", "q")
        assertEquals(AnswerOutcome.Ok(1), BotInlineQueryRegistry.answer("iq_dup", "bot_a", listOf(sampleItem(title = "First"))))

        val second = BotInlineQueryRegistry.answer("iq_dup", "bot_a", listOf(sampleItem(title = "Second")))
        assertIs<AnswerOutcome.AlreadyAnswered>(second)
        assertEquals("First", BotInlineQueryRegistry.get("iq_dup")?.results?.single()?.title)
    }

    @Test
    fun `answer by wrong bot returns Forbidden and leaves query PENDING`() {
        BotInlineQueryRegistry.record("iq_own", "bot_a", "chat_1", "u1", "q")
        assertIs<AnswerOutcome.Forbidden>(
            BotInlineQueryRegistry.answer("iq_own", "bot_b", listOf(sampleItem())),
        )
        assertEquals(Status.PENDING, BotInlineQueryRegistry.get("iq_own")?.status)
    }

    @Test
    fun `entries expire strictly at TTL boundary`() {
        BotInlineQueryRegistry.record("iq_ttl", "bot_a", "chat_1", "u1", "q")
        now.addAndGet(BotInlineQueryRegistry.TTL_MS - 1L)
        assertNotNull(BotInlineQueryRegistry.get("iq_ttl"))

        now.addAndGet(1L)
        assertNull(BotInlineQueryRegistry.get("iq_ttl"))
        assertIs<AnswerOutcome.NotFound>(
            BotInlineQueryRegistry.answer("iq_ttl", "bot_a", listOf(sampleItem())),
        )
        assertEquals(0, BotInlineQueryRegistry.sizeForTest())
    }

    @Test
    fun `capacity cap evicts eldest entries in insertion order`() {
        val overflow = 10
        val total = BotInlineQueryRegistry.MAX_ENTRIES + overflow
        repeat(total) { i ->
            now.incrementAndGet()
            BotInlineQueryRegistry.record("iq_$i", "bot_a", "chat_1", "u1", "q$i")
        }
        assertEquals(BotInlineQueryRegistry.MAX_ENTRIES, BotInlineQueryRegistry.sizeForTest())
        repeat(overflow) { i ->
            assertNull(BotInlineQueryRegistry.get("iq_$i"), "eldest entry iq_$i should be evicted")
        }
        assertNotNull(BotInlineQueryRegistry.get("iq_$overflow"))
        assertNotNull(BotInlineQueryRegistry.get("iq_${total - 1}"))
    }

    @Test
    fun `validateResults enforces count and field limits`() {
        BotInlineQueryRegistry.record("iq_val", "bot_a", "chat_1", "u1", "q")

        val invalidCases = listOf<List<ResultItem>?>(
            null,
            emptyList(),
            List(BotInlineQueryRegistry.MAX_RESULTS + 1) { sampleItem(id = "r$it") },
            listOf(sampleItem(id = "   ")),
            listOf(sampleItem(id = "a".repeat(BotInlineQueryRegistry.MAX_RESULT_ID_CHARS + 1))),
            listOf(sampleItem(title = "")),
            listOf(sampleItem(title = "   ")),
            listOf(sampleItem(title = "t".repeat(BotInlineQueryRegistry.MAX_TITLE_CHARS + 1))),
            listOf(sampleItem(description = "d".repeat(BotInlineQueryRegistry.MAX_DESCRIPTION_CHARS + 1))),
            listOf(sampleItem(text = "")),
            listOf(sampleItem(text = "   ")),
            listOf(sampleItem(text = "m".repeat(BotInlineQueryRegistry.MAX_INPUT_MESSAGE_TEXT_CHARS + 1))),
        )
        invalidCases.forEach { items ->
            val outcome = BotInlineQueryRegistry.answer("iq_val", "bot_a", items)
            assertIs<AnswerOutcome.InvalidResults>(outcome, "expected invalid for $items")
        }

        val maxValid = List(BotInlineQueryRegistry.MAX_RESULTS) { idx ->
            ResultItem(
                id = "id".padEnd(BotInlineQueryRegistry.MAX_RESULT_ID_CHARS, '0'),
                title = "t".repeat(BotInlineQueryRegistry.MAX_TITLE_CHARS),
                description = "d".repeat(BotInlineQueryRegistry.MAX_DESCRIPTION_CHARS),
                inputMessageText = "m".repeat(BotInlineQueryRegistry.MAX_INPUT_MESSAGE_TEXT_CHARS),
            )
        }
        assertEquals(AnswerOutcome.Ok(BotInlineQueryRegistry.MAX_RESULTS), BotInlineQueryRegistry.answer("iq_val", "bot_a", maxValid))
    }

    @Test
    fun `concurrent record and answer stay consistent`() {
        val threads = 8
        val perThread = 50
        val pool = Executors.newFixedThreadPool(threads)
        val latch = CountDownLatch(threads)
        try {
            repeat(threads) { t ->
                pool.submit {
                    try {
                        repeat(perThread) { i ->
                            val id = "iq_c_${t}_$i"
                            BotInlineQueryRegistry.record(id, "bot_$t", "chat_1", "u1", "q")
                            val ans = BotInlineQueryRegistry.answer(id, "bot_$t", listOf(sampleItem()))
                            assertEquals(AnswerOutcome.Ok(1), ans)
                            assertEquals(Status.READY, BotInlineQueryRegistry.get(id)?.status)
                        }
                    } finally {
                        latch.countDown()
                    }
                }
            }
            latch.await()
            assertTrue(BotInlineQueryRegistry.sizeForTest() == threads * perThread)
        } finally {
            pool.shutdownNow()
        }
    }
}
