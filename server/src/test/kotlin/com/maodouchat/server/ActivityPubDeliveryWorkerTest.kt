package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubDeliveryPolicy
import com.maodouchat.server.plugins.ActivityPubDeliveryQueue
import com.maodouchat.server.plugins.ActivityPubDeliveryWorker
import com.maodouchat.server.plugins.InMemoryActivityPubDeliveryQueue
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class ActivityPubDeliveryWorkerTest {

    private val inbox = "https://b.test/inbox"

    private fun worker(
        queue: ActivityPubDeliveryQueue,
        now: Long = 0L,
        sender: suspend (ActivityPubDeliveryQueue.Pending) -> Boolean,
    ) = ActivityPubDeliveryWorker(queue = queue, sender = sender, clock = { now }, jitter = { 0.0 })

    @Test
    fun `successful delivery removes the item`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        queue.enqueue(inbox, "a-1", "x", nowMs = 0)

        val result = worker(queue) { true }.runOnce()

        assertEquals(ActivityPubDeliveryWorker.Result(1, 1, 0, 0), result)
        assertEquals(0, queue.size())
    }

    @Test
    fun `failed delivery is rescheduled with backoff`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        queue.enqueue(inbox, "a-1", "x", nowMs = 0)

        val result = worker(queue) { false }.runOnce()

        assertEquals(ActivityPubDeliveryWorker.Result(1, 0, 1, 0), result)
        assertEquals(1, queue.size(), "失败后仍应在队列里等重试")
        assertEquals(ActivityPubDeliveryPolicy.BASE_DELAY_MS, queue.due(30_000).single().nextAttemptAtMs)
    }

    @Test
    fun `sender exception is treated exactly like a failed delivery`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        queue.enqueue(inbox, "a-1", "x", nowMs = 0)

        val result = worker(queue) { error("boom") }.runOnce()

        assertEquals(ActivityPubDeliveryWorker.Result(1, 0, 1, 0), result)
        assertEquals(1, queue.size(), "抛异常也必须计入一次失败，否则该条会永远停留在队列里")
    }

    @Test
    fun `respects the batch limit and skips not yet due items`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        repeat(3) { queue.enqueue(inbox, "a-$it", "x", nowMs = 0) }
        queue.enqueue("https://c.test/inbox", "later", "y", nowMs = 0)
        queue.recordFailure("https://c.test/inbox", "later", nowMs = 0) // 推到 30s 后

        val result = worker(queue) { true }.runOnce(limit = 2)

        assertEquals(2, result.attempted)
        assertEquals(2, result.delivered)
        assertEquals(2, queue.size(), "未处理的两条应留在队列（含 1 条未到期）")
    }

    @Test
    fun `gives up after exhausting attempts and reports it`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        queue.enqueue(inbox, "a-1", "x", nowMs = 0)

        var givenUpTotal = 0
        repeat(ActivityPubDeliveryPolicy.MAX_ATTEMPTS + 1) { i ->
            val result = ActivityPubDeliveryWorker(
                queue = queue,
                sender = { false },
                clock = { i.toLong() * ActivityPubDeliveryPolicy.MAX_DELAY_MS },
                jitter = { 0.0 },
            ).runOnce()
            givenUpTotal += result.givenUp
        }

        assertEquals(1, givenUpTotal, "只应报告一次放弃")
        assertEquals(0, queue.size())
    }
}
