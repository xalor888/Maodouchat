package com.maodouchat.core.realtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// 有界不回放事件总线（清单 931 行 231 块）：NonReplayingEventBus 此前零 FuzzTest 覆盖
//（手写 RealtimeEventPolicyTest 只钉了 0/1/2/3/4 固定容量；这里补随机容量、
//随机投递序列与两种订阅时机）。oracle 按生产代码手写：队列与底层 flow 共享
//coerceAtLeast(1) 的容量；消费协程未调度前投递只在队列里积压，满了丢最旧；
//replay=0，订阅前桥接出去的事件直接丢失。注意：容量过大时 ArrayChannel 会按
//容量分配环形缓冲，故随机池上限 1000，不取 Int.MAX_VALUE。
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NonReplayingEventBusFuzzTest {

    private fun effectiveCapacity231(capacity: Int): Int = maxOf(1, capacity)

    private fun randomCapacity231(random: Random): Int = when (random.nextInt(12)) {
        0 -> -100
        1 -> -2
        2 -> -1
        3 -> 0
        4 -> 1
        5 -> 2
        6 -> 3
        7 -> 5
        8 -> 10
        9 -> 64
        10 -> 100
        else -> 1 + random.nextInt(1_000)
    }

    private fun <T> takeLast231(list: List<T>, capacity: Int): List<T> =
        list.takeLast(effectiveCapacity231(capacity))

    private suspend fun TestScope.collectPosted231(
        bus: NonReplayingEventBus<String>,
        capacity: Int,
        posts: List<String>,
    ): List<String> {
        val expected = takeLast231(posts, capacity)
        if (expected.isEmpty()) return emptyList()
        val got = async(start = CoroutineStart.UNDISPATCHED) {
            bus.flow.take(expected.size).toList()
        }
        posts.forEach { bus.post(it) }
        advanceUntilIdle()
        return withTimeout(10_000) { got.await() }
    }

    @Test
    fun `random subscribe-first deliveries keep the newest window`() = runTest {
        val random = Random(0x231B)
        repeat(300) { case ->
            val capacity = randomCapacity231(random)
            val effCap = effectiveCapacity231(capacity)
            val count = random.nextInt(0, 3 * effCap + 3)
            val posts = List(count) { "e$it" }
            val busScope = CoroutineScope(coroutineContext + Job())
            try {
                val bus = NonReplayingEventBus<String>(capacity = capacity, scope = busScope)
                val got = collectPosted231(bus, capacity, posts)
                assertEquals(takeLast231(posts, capacity), got, "先订阅 #$case 容量=$capacity 投递=$count")
            } finally {
                busScope.cancel()
            }
        }
    }

    // 第二批投递时桥接协程正空闲等收：第一条直接 rendezvous 交给它（不占队列），
    // 其余的才进容量为 effCap 的队列、满了丢最旧；订阅者按序取前 effCap 个。
    private fun expectedSecondBatch231(second: List<String>, capacity: Int): List<String> {
        if (second.isEmpty()) return emptyList()
        val effCap = effectiveCapacity231(capacity)
        val delivered = listOf(second.first()) + second.drop(1).takeLast(effCap)
        return delivered.take(minOf(second.size, effCap))
    }

    @Test
    fun `random post-then-subscribe only sees the second batch`() = runTest {
        val random = Random(0x231C)
        repeat(200) { case ->
            val capacity = randomCapacity231(random)
            val effCap = effectiveCapacity231(capacity)
            val firstCount = random.nextInt(0, 2 * effCap + 3)
            val secondCount = random.nextInt(0, 3 * effCap + 3)
            val first = List(firstCount) { "a$it" }
            val second = List(secondCount) { "b$it" }
            val busScope = CoroutineScope(coroutineContext + Job())
            try {
                val bus = NonReplayingEventBus<String>(capacity = capacity, scope = busScope)
                first.forEach { bus.post(it) }
                // 先排空第一批：未调度前投递只在队列里积压，只剩后 effCap 个；
                // 桥接后无订阅者直接丢失，但要把它们消费掉，否则会留在
                // SharedFlow 缓冲里污染第二批。
                val drainCount = minOf(firstCount, effCap)
                if (drainCount > 0) {
                    val drained = async(start = CoroutineStart.UNDISPATCHED) {
                        bus.flow.take(drainCount).toList()
                    }
                    advanceUntilIdle()
                    withTimeout(10_000) { drained.await() }
                } else {
                    advanceUntilIdle()
                }
                val got = collectPosted231(bus, capacity, second)
                assertEquals(
                    expectedSecondBatch231(second, capacity),
                    got,
                    "后订阅 #$case 容量=$capacity 首批=$firstCount 次批=$secondCount",
                )
            } finally {
                busScope.cancel()
            }
        }
    }

    @Test
    fun `boundary capacities and empty posts`() = runTest {
        val random = Random(0x231D)
        // 容量 0/负数钳到 1：第二个 post 把第一个挤掉。
        listOf(-100, -1, 0).forEach { capacity ->
            val busScope = CoroutineScope(coroutineContext + Job())
            try {
                val bus = NonReplayingEventBus<String>(capacity = capacity, scope = busScope)
                assertEquals(
                    listOf("second"),
                    collectPosted231(bus, capacity, listOf("first", "second")),
                    "容量 $capacity 钳到 1",
                )
            } finally {
                busScope.cancel()
            }
        }
        // 空投递：订阅者立即收到空列表。
        val busScope0 = CoroutineScope(coroutineContext + Job())
        try {
            val bus = NonReplayingEventBus<String>(capacity = 4, scope = busScope0)
            assertEquals(emptyList(), collectPosted231(bus, 4, emptyList()))
        } finally {
            busScope0.cancel()
        }
        // 恰好满容量：一个不少；多一个：只丢最旧。
        listOf(1, 2, 3, 4, 10, 64).forEach { capacity ->
            val posts = List(capacity) { "e$it" }
            val busScope = CoroutineScope(coroutineContext + Job())
            try {
                val bus = NonReplayingEventBus<String>(capacity = capacity, scope = busScope)
                assertEquals(posts, collectPosted231(bus, capacity, posts), "容量 $capacity 恰满")
                val bus2 = NonReplayingEventBus<String>(capacity = capacity, scope = busScope)
                assertEquals(
                    posts.drop(1) + "extra",
                    collectPosted231(bus2, capacity, posts + "extra"),
                    "容量 $capacity 多一个丢最旧",
                )
            } finally {
                busScope.cancel()
            }
        }
        // 大容量随机序列仍保序。
        repeat(20) {
            val capacity = 500 + random.nextInt(500)
            val posts = List(random.nextInt(0, 600)) { "x$it" }
            val busScope = CoroutineScope(coroutineContext + Job())
            try {
                val bus = NonReplayingEventBus<String>(capacity = capacity, scope = busScope)
                assertEquals(takeLast231(posts, capacity), collectPosted231(bus, capacity, posts))
            } finally {
                busScope.cancel()
            }
        }
    }

    @Test
    fun `pinned delivery windows`() = runTest {
        val busScope = CoroutineScope(coroutineContext + Job())
        try {
            // 无订阅者时投递的事件直接丢失（replay=0）。
            val bus = NonReplayingEventBus<String>(capacity = 4, scope = busScope)
            bus.post("old-delete")
            advanceUntilIdle()
            assertTrue(bus.flow.replayCache.isEmpty())
            assertEquals(
                listOf("new-message"),
                collectPosted231(bus, 4, listOf("new-message")),
            )
            // 容量 2：a、b、c 只剩 b、c。
            val bus2 = NonReplayingEventBus<String>(capacity = 2, scope = busScope)
            assertEquals(listOf("b", "c"), collectPosted231(bus2, 2, listOf("a", "b", "c")))
            // 容量 1：只剩最后一个。
            val bus3 = NonReplayingEventBus<String>(capacity = 1, scope = busScope)
            assertEquals(listOf("c"), collectPosted231(bus3, 1, listOf("a", "b", "c")))
            // 容量 3：四个只剩后三个。
            val bus4 = NonReplayingEventBus<String>(capacity = 3, scope = busScope)
            assertEquals(listOf("b", "c", "d"), collectPosted231(bus4, 3, listOf("a", "b", "c", "d")))
        } finally {
            busScope.cancel()
        }
    }
}
