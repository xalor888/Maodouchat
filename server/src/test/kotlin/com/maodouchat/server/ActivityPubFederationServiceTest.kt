package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubActivities
import com.maodouchat.server.plugins.ActivityPubDeliveryWorker
import com.maodouchat.server.plugins.ActivityPubFederationService
import com.maodouchat.server.plugins.InMemoryActivityPubDeliveryQueue
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
    fun `accept is queued idempotently and shows up in backlog`() = runBlocking {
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

    @Test
    fun `acceptFollow enqueues an Accept addressed to the remote inbox`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        var inboxAskedFor: String? = null
        val service = ActivityPubFederationService(
            queue = queue,
            deliveryWorker = ActivityPubDeliveryWorker(queue = queue, sender = { true }, clock = { 0L }, jitter = { 0.0 }),
            inboxProcessor = null,
            actorInboxResolver = { actorUri -> inboxAskedFor = actorUri; "https://b.test/users/bob/inbox" },
            clock = { 0L },
        )
        val follow = ActivityPubActivities.FollowActivity(
            activityId = "https://b.test/f/1",
            actorUri = "https://b.test/users/bob",
            objectUri = "https://a.test/ap/channels/news",
        )

        assertTrue(service.acceptFollow(follow, "https://a.test/ap/channels/news", "https://a.test/ap/accept/1"))
        assertEquals("https://b.test/users/bob", inboxAskedFor)
        assertEquals(1, service.backlog(), "Accept 应已入队")
    }

    @Test
    fun `without a resolver acceptFollow does nothing instead of guessing an address`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        val service = ActivityPubFederationService(
            queue = queue,
            deliveryWorker = ActivityPubDeliveryWorker(queue = queue, sender = { true }, clock = { 0L }, jitter = { 0.0 }),
            inboxProcessor = null,
            actorInboxResolver = null,
            clock = { 0L },
        )
        val follow = ActivityPubActivities.FollowActivity("i", "https://b.test/users/bob", "https://a.test/ap/channels/news")

        assertFalse(service.acceptFollow(follow, "https://a.test/ap/channels/news", "https://a.test/ap/accept/1"))
        assertEquals(0, service.backlog(), "没有解析器时不得入队")
    }

    @Test
    fun `followRemote enqueues a Follow addressed to the remote inbox`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        val service = ActivityPubFederationService(
            queue = queue,
            deliveryWorker = ActivityPubDeliveryWorker(queue = queue, sender = { true }, clock = { 0L }, jitter = { 0.0 }),
            inboxProcessor = null,
            actorInboxResolver = { "https://b.test/users/bob/inbox" },
            clock = { 0L },
        )

        assertTrue(service.followRemote("https://b.test/users/bob", "https://a.test/ap/channels/news", "https://a.test/f/1"))
        assertEquals(1, service.backlog())
        val payload = queue.due(0).single().payload
        assertTrue(payload.contains("\"type\":\"Follow\""), "载荷应是 Follow 活动")
        assertTrue(payload.contains("https://b.test/users/bob"), "object 应指向对端 actor")
    }

    @Test
    fun `followRemote refuses when no resolver is configured or addresses are invalid`() = runBlocking {
        val queue = InMemoryActivityPubDeliveryQueue()
        val noResolver = ActivityPubFederationService(
            queue = queue,
            deliveryWorker = ActivityPubDeliveryWorker(queue = queue, sender = { true }, clock = { 0L }, jitter = { 0.0 }),
            inboxProcessor = null,
            actorInboxResolver = null,
            clock = { 0L },
        )
        assertFalse(noResolver.followRemote("https://b.test/u", "https://a.test/ap/channels/n", "https://a.test/f/1"))
        assertEquals(0, noResolver.backlog())

        val httpInbox = ActivityPubFederationService(
            queue = queue,
            deliveryWorker = ActivityPubDeliveryWorker(queue = queue, sender = { true }, clock = { 0L }, jitter = { 0.0 }),
            inboxProcessor = null,
            actorInboxResolver = { "http://b.test/inbox" },
            clock = { 0L },
        )
        assertFalse(httpInbox.followRemote("https://b.test/u", "https://a.test/ap/channels/n", "https://a.test/f/2"), "非 https inbox 必须拒绝")
        assertEquals(0, httpInbox.backlog())
    }
}
