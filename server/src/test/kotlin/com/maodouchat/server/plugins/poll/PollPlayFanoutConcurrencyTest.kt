package com.maodouchat.server.plugins.poll

import com.maodouchat.server.plugins.POLL_PLAY_FANOUT_MAX_CONCURRENCY
import com.maodouchat.server.plugins.broadcastGroupPlayUpdateForMembers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertTrue

class PollPlayFanoutConcurrencyTest {

    @Test
    fun `group play fanout concurrency is bounded by semaphore`() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val members = List(64) { "u$it" }

        broadcastGroupPlayUpdateForMembers(members, "POLL_UPDATE") { uid ->
            val now = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, now) }
            delay(10)
            active.decrementAndGet()
            mapOf("userId" to uid)
        }

        assertTrue(
            peak.get() in 1..POLL_PLAY_FANOUT_MAX_CONCURRENCY,
            "并发峰值 ${peak.get()} 必须不超过 Semaphore 上限 $POLL_PLAY_FANOUT_MAX_CONCURRENCY",
        )
        assertTrue(active.get() == 0, "所有成员任务必须完成")
    }
}
