package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubDeliveryPolicy
import com.maodouchat.server.plugins.InMemoryActivityPubDeliveryQueue
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActivityPubDeliveryQueueTest {

    private val inbox = "https://b.test/ap/channels/x/inbox"

    @Test
    fun `enqueue is idempotent for the same inbox and activity`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        queue.enqueue(inbox, "a-1", """{"v":1}""", nowMs = 0)
        queue.enqueue(inbox, "a-1", """{"v":2}""", nowMs = 0)

        assertEquals(1, queue.size(), "同一 (inbox, activityId) 不得排两次")
        assertEquals("""{"v":2}""", queue.due(0).single().payload, "载荷应被更新为最新")
    }

    @Test
    fun `due returns only items whose time has come ordered by due time`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        queue.enqueue(inbox, "a-late", "x", nowMs = 0)
        queue.enqueue("https://c.test/inbox", "a-early", "y", nowMs = 0)

        assertEquals(2, queue.due(0).size)
        queue.recordFailure(inbox, "a-late", nowMs = 0)  // 推到 30s 后
        val dueNow = queue.due(0)
        assertEquals(listOf("a-early"), dueNow.map { it.activityId })
        assertEquals(2, queue.due(60_000).size)
    }

    @Test
    fun `failure schedules retry with backoff and success removes the item`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        queue.enqueue(inbox, "a-1", "x", nowMs = 0)

        assertTrue(queue.recordFailure(inbox, "a-1", nowMs = 0))
        assertEquals(1, queue.size())
        assertEquals(ActivityPubDeliveryPolicy.BASE_DELAY_MS, queue.due(30_000).single().nextAttemptAtMs)

        queue.recordSuccess(inbox, "a-1")
        assertEquals(0, queue.size())
    }

    @Test
    fun `item is dropped after attempts are exhausted`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        queue.enqueue(inbox, "a-1", "x", nowMs = 0)
        var now = 0L
        var retried = true
        var rounds = 0
        while (retried && rounds < 50) {
            retried = queue.recordFailure(inbox, "a-1", nowMs = now)
            now += ActivityPubDeliveryPolicy.MAX_DELAY_MS
            rounds++
        }

        assertFalse(retried, "达到上限后必须放弃")
        assertEquals(0, queue.size(), "放弃后应移出队列，避免无限增长")
        assertEquals(ActivityPubDeliveryPolicy.MAX_ATTEMPTS, rounds)
    }

    @Test
    fun `recordFailure on unknown item is a no-op`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        assertFalse(queue.recordFailure(inbox, "missing", nowMs = 0))
        queue.recordSuccess(inbox, "missing")
        assertEquals(0, queue.size())
    }
}
