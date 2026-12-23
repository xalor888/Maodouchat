package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubDeliveryWorker
import com.maodouchat.server.plugins.ActivityPubFederationService
import com.maodouchat.server.plugins.InMemoryActivityPubDeliveryQueue
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ActivityPubFederationServiceTest {

    private val inbox = "https://b.test/ap/channels/x/inbox"

    private fun service(
        queue: InMemoryActivityPubDeliveryQueue = InMemoryActivityPubDeliveryQueue(),
        delivered: MutableList<String> = mutableListOf(),
    ): ActivityPubFederationService = ActivityPubFederationService(
        queue = queue,
        deliveryWorker = ActivityPubDeliveryWorker(
            queue = queue,
            sender = { p -> delivered += p.activityId; true },
            clock = { 0L },
            jitter = { 0.0 },
        ),
        inboxProcessor = null,
        clock = { 0L },
    )

    @Test
    fun `accept is queued idempotently and shows up in backlog`() {
        val queue = InMemoryActivityPubDeliveryQueue()
        val s = service(queue)

        s.enqueueFollowAccept(inbox, "act-1", """{"type":"Accept"}""")
        s.enqueueFollowAccept(inbox, "act-1", """{"type":"Accept"}""")

        assertEquals(1, s.backlog(), "同一活动重复入队不应增加积压")
    }

    @Test
    fun `pump delivers queued accepts and drains the backlog`() = runBlocking {
        val delivered = mutableListOf<String>()
        val s = service(delivered = delivered)
        s.enqueueFollowAccept(inbox, "act-1", """{"type":"Accept"}""")
        s.enqueueFollowAccept(inbox, "act-2", """{"type":"Accept"}""")

        val result = s.pumpDeliveries()

        assertEquals(2, result.delivered)
        assertEquals(setOf("act-1", "act-2"), delivered.toSet())
        assertEquals(0, s.backlog())
    }

    @Test
    fun `inbox is null by default so the route keeps returning 501`() {
        assertNull(service().inbox(), "未注入处理器时不得假装已实现 inbox")
    }
}
