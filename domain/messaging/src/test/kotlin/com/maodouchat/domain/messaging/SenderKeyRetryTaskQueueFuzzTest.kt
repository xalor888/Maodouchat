package com.maodouchat.domain.messaging

import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// fuzz 第二百二十二块：SenderKeyRetryTaskQueue 的队列编排。退避公式本身
// 已由 SenderKeyRetryPolicyFuzzTest 覆盖，这里测队列层：新 epoch 重置、
// 同 epoch 取 max、失败计数与放弃阈值、会话失效时不写不刷。

// ---------- oracle ----------

// isTransientNetworkError 的独立转录。
private fun isTransientOracle222b(error: Throwable): Boolean {
    if (error is IOException) return true
    val message = error.message ?: return false
    return message.contains("network", ignoreCase = true) ||
        message.contains("timeout", ignoreCase = true) ||
        message.contains("unreachable", ignoreCase = true) ||
        message.contains("canceled", ignoreCase = true)
}

// retryDelayMs 的独立转录。
private fun retryDelayOracle222b(attempts: Int, isNetworkError: Boolean, jitterFactor: Double): Long {
    val baseDelay = if (isNetworkError) SenderKeyRetryPolicy.NETWORK_INITIAL_DELAY_MS else SenderKeyRetryPolicy.INITIAL_DELAY_MS
    val maxDelay = if (isNetworkError) SenderKeyRetryPolicy.NETWORK_MAX_DELAY_MS else SenderKeyRetryPolicy.MAX_DELAY_MS
    val expDelay = (baseDelay * (1L shl (attempts - 1))).coerceAtMost(maxDelay)
    val jitter = (expDelay * 0.25 * (jitterFactor - 0.5) * 2).toLong()
    return (expDelay + jitter).coerceAtLeast(baseDelay / 2)
}

private fun enqueueOracle222b(
    existing: SenderKeyRetryTask?,
    now: Long,
    ownerUserId: String,
    chatId: String,
    epoch: Long,
    reason: String,
    delayMs: Long,
): SenderKeyRetryTask {
    val freshEpoch = existing == null || existing.epoch != epoch
    val nextAttemptAt = if (freshEpoch) {
        now + delayMs
    } else {
        maxOf(existing.nextAttemptAt, now + delayMs)
    }
    return SenderKeyRetryTask(
        ownerUserId = ownerUserId,
        chatId = chatId,
        epoch = epoch,
        reason = reason.take(80),
        attempts = if (existing?.epoch == epoch) existing.attempts else 0,
        nextAttemptAt = nextAttemptAt,
        lastError = existing?.lastError,
        updatedAt = now,
    )
}

// 返回 null 表示不写库、不刷新。
private fun markFailureOracle222b(
    task: SenderKeyRetryTask,
    error: Throwable,
    sessionActive: Boolean,
    now: Long,
    jitterFactor: Double,
): SenderKeyRetryTask? {
    if (!sessionActive) return null
    val attempts = task.attempts + 1
    val isNetworkError = isTransientOracle222b(error)
    val lastError = (error.message ?: "retry failed").take(200)
    val maxAttempts = if (isNetworkError) SenderKeyRetryPolicy.MAX_ATTEMPTS_NETWORK else SenderKeyRetryPolicy.MAX_ATTEMPTS
    if (attempts >= maxAttempts) {
        return task.copy(attempts = attempts, nextAttemptAt = Long.MAX_VALUE, lastError = lastError, updatedAt = now)
    }
    val delayMs = retryDelayOracle222b(attempts, isNetworkError, jitterFactor)
    return task.copy(attempts = attempts, nextAttemptAt = now + delayMs, lastError = lastError, updatedAt = now)
}

// ---------- fake ----------

private class FakeStore222b : SenderKeyRetryTaskStore {
    val tasks = mutableMapOf<Pair<String, String>, SenderKeyRetryTask>()
    override suspend fun get(ownerUserId: String, chatId: String): SenderKeyRetryTask? =
        tasks[ownerUserId to chatId]

    override suspend fun upsert(task: SenderKeyRetryTask) {
        tasks[task.ownerUserId to task.chatId] = task
    }
}

private val NOWS_222B = listOf(0L, 1_000_000L, 1_700_000_000_000L, 123_456_789L)
private val REASONS_222B = listOf(
    "", "coverage_required", "x".repeat(79), "y".repeat(80), "z".repeat(81),
    "w".repeat(200), "epoch bump", "sender key missing", "a b c",
)
private val ERRORS_222B: List<Throwable> = listOf(
    IOException("network down"),
    IOException(""),
    SocketTimeoutException("Read timed out"),
    RuntimeException("network unreachable"),
    RuntimeException("Request Timeout"),
    RuntimeException("canceled by user"),
    RuntimeException("server error 500"),
    RuntimeException("boom"),
    RuntimeException(null as String?),
    IllegalStateException("boom"),
)
private val JITTERS_222B = listOf(0.0, 0.25, 0.5, 0.75, 1.0)

class SenderKeyRetryTaskQueueFuzzTest {

    private fun queue222b(
        store: FakeStore222b,
        activeOwners: Set<String>,
        refreshed: MutableList<String>,
        now: Long,
        jitter: Double,
    ) = SenderKeyRetryTaskQueue(
        store = store,
        sessionActive = { it in activeOwners },
        refreshSchedule = { refreshed.add(it) },
        nowMs = { now },
        jitterFactor = { jitter },
    )

    private fun randomTask222b(r: Random, owner: String, chat: String, now: Long): SenderKeyRetryTask =
        SenderKeyRetryTask(
            ownerUserId = owner,
            chatId = chat,
            epoch = r.nextInt(1, 4).toLong(),
            reason = "old",
            attempts = r.nextInt(0, 11),
            nextAttemptAt = r.nextBoolean().let { if (it) 0L else now + 1000L },
            lastError = r.nextBoolean().let { if (it) "prev" else null },
            updatedAt = now,
        )

    @Test
    fun randomCases() = runTest {
        val r = Random(222201)
        repeat(300) {
            val now = NOWS_222B.random(r)
            val owner = listOf("u1", "u2", "owner-x").random(r)
            val chat = listOf("c1", "c2", "chat-9").random(r)
            if (r.nextBoolean()) {
                val epoch = listOf(0L, 1L, 2L, 3L, 7L, 1_000_000_000_000L).random(r)
                val reason = REASONS_222B.random(r)
                val delay = listOf(0L, 1L, 30_000L, 60_000L, 300_000L, -1000L, 86_400_000L).random(r)
                val store = FakeStore222b()
                val pre = if (r.nextFloat() < 0.6f) {
                    randomTask222b(r, owner, chat, now).copy(
                        epoch = listOf(epoch, epoch + 1, 1L).random(r),
                    )
                } else {
                    null
                }
                if (pre != null) store.upsert(pre)
                val refreshed = mutableListOf<String>()
                queue222b(store, setOf("u1", "u2"), refreshed, now, 0.5).enqueueLocked(owner, chat, epoch, reason, delay)
                val want = enqueueOracle222b(pre, now, owner, chat, epoch, reason, delay)
                assertEquals(want, store.get(owner, chat), "enqueue owner=$owner chat=$chat epoch=$epoch reason=<$reason> delay=$delay pre=$pre")
                assertEquals(1, store.tasks.size, "enqueue store size")
                assertTrue(refreshed.isEmpty(), "enqueue must not refresh")
            } else {
                val task = randomTask222b(r, owner, chat, now)
                val error = ERRORS_222B.random(r)
                val activeOwners = setOf("u1", "u2").filter { r.nextBoolean() }.toSet()
                val jitter = JITTERS_222B.random(r)
                val store = FakeStore222b()
                store.upsert(task)
                val refreshed = mutableListOf<String>()
                queue222b(store, activeOwners, refreshed, now, jitter).markFailure(task, error)
                val want = markFailureOracle222b(task, error, owner in activeOwners, now, jitter)
                if (want == null) {
                    assertEquals(task, store.get(owner, chat), "markFailure inactive must not write")
                    assertTrue(refreshed.isEmpty(), "markFailure inactive must not refresh")
                } else {
                    assertEquals(want, store.get(owner, chat), "markFailure task=$task error=$error active=$activeOwners jitter=$jitter")
                    assertEquals(listOf(owner), refreshed, "markFailure must refresh owner once")
                }
            }
        }
    }

    @Test
    fun boundaryCases() = runTest {
        val now = 1_000_000L
        // 放弃阈值两侧：协议错 4 次放弃、网络错 8 次放弃。
        repeat(200) { i ->
            val isNetwork = i % 2 == 0
            val attempts = when (i % 5) {
                0 -> if (isNetwork) 6 else 3
                1 -> if (isNetwork) 7 else 4
                2 -> if (isNetwork) 8 else 5
                3 -> if (isNetwork) 0 else 0
                else -> if (isNetwork) 1 else 1
            }
            val error: Throwable = if (isNetwork) IOException("network down") else RuntimeException("server error")
            val jitter = JITTERS_222B[i % JITTERS_222B.size]
            val task = SenderKeyRetryTask(
                ownerUserId = "u1", chatId = "c1", epoch = 1L, reason = "x",
                attempts = attempts, nextAttemptAt = 0L, lastError = null, updatedAt = now,
            )
            val store = FakeStore222b()
            store.upsert(task)
            val refreshed = mutableListOf<String>()
            queue222b(store, setOf("u1"), refreshed, now, jitter).markFailure(task, error)
            val want = markFailureOracle222b(task, error, true, now, jitter)!!
            assertEquals(want, store.get("u1", "c1"), "boundary mark attempts=$attempts net=$isNetwork jitter=$jitter")
            assertEquals(listOf("u1"), refreshed)
        }
        // reason/lastError 截断边界、epoch 极值、now=0。
        val store = FakeStore222b()
        queue222b(store, setOf("u1"), mutableListOf(), 0L, 0.5).enqueueLocked("u1", "c1", Long.MAX_VALUE, "r".repeat(81), 0L)
        assertEquals("r".repeat(80), store.get("u1", "c1")!!.reason, "reason take(80)")
        val longError = RuntimeException("e".repeat(201))
        val task = store.get("u1", "c1")!!
        queue222b(store, setOf("u1"), mutableListOf(), 0L, 0.5).markFailure(task, longError)
        assertEquals("e".repeat(200), store.get("u1", "c1")!!.lastError, "lastError take(200)")
    }

    @Test
    fun pinnedCases() = runTest {
        val now = 1_000_000L
        // 新 epoch 重置 attempts 与 nextAttemptAt。
        val store = FakeStore222b()
        store.upsert(SenderKeyRetryTask("u1", "c1", 1L, "old", 4, now + 999_999L, "prev", now))
        queue222b(store, setOf("u1"), mutableListOf(), now, 0.5).enqueueLocked("u1", "c1", 2L, "coverage_required", 30_000L)
        val fresh = store.get("u1", "c1")!!
        assertEquals(0, fresh.attempts)
        assertEquals(now + 30_000L, fresh.nextAttemptAt)
        assertEquals("prev", fresh.lastError)
        // 同 epoch 保留 attempts，nextAttemptAt 取 max。
        queue222b(store, setOf("u1"), mutableListOf(), now, 0.5).enqueueLocked("u1", "c1", 2L, "again", 1000L)
        val same = store.get("u1", "c1")!!
        assertEquals(0, same.attempts)
        assertEquals(now + 30_000L, same.nextAttemptAt)
        // 协议错第 5 次放弃：nextAttemptAt = Long.MAX_VALUE，并刷新。
        val refreshed = mutableListOf<String>()
        val abandonTask = SenderKeyRetryTask("u1", "c1", 1L, "x", 4, 0L, null, now)
        store.upsert(abandonTask)
        queue222b(store, setOf("u1"), refreshed, now, 0.5).markFailure(abandonTask, RuntimeException("server error"))
        assertEquals(Long.MAX_VALUE, store.get("u1", "c1")!!.nextAttemptAt)
        assertEquals(5, store.get("u1", "c1")!!.attempts)
        assertEquals(listOf("u1"), refreshed)
        // 网络错第 8 次放弃。
        val refreshed2 = mutableListOf<String>()
        val netTask = SenderKeyRetryTask("u1", "c1", 1L, "x", 7, 0L, null, now)
        store.upsert(netTask)
        queue222b(store, setOf("u1"), refreshed2, now, 0.5).markFailure(netTask, IOException("network down"))
        assertEquals(Long.MAX_VALUE, store.get("u1", "c1")!!.nextAttemptAt)
        assertEquals(8, store.get("u1", "c1")!!.attempts)
        // 协议错第 4 次：30s * 2^3 = 240s，jitter 0.5 为 0。
        val refreshed3 = mutableListOf<String>()
        val retryTask = SenderKeyRetryTask("u1", "c1", 1L, "x", 3, 0L, null, now)
        store.upsert(retryTask)
        queue222b(store, setOf("u1"), refreshed3, now, 0.5).markFailure(retryTask, RuntimeException("server error"))
        assertEquals(now + 240_000L, store.get("u1", "c1")!!.nextAttemptAt)
        // 网络错第 1 次、jitter 0.0：10s - 25% = 7.5s。
        val refreshed4 = mutableListOf<String>()
        val netRetry = SenderKeyRetryTask("u1", "c1", 1L, "x", 0, 0L, null, now)
        store.upsert(netRetry)
        queue222b(store, setOf("u1"), refreshed4, now, 0.0).markFailure(netRetry, IOException("network down"))
        assertEquals(now + 7_500L, store.get("u1", "c1")!!.nextAttemptAt)
        // 会话失效：不写不刷。
        val refreshed5 = mutableListOf<String>()
        val idle = SenderKeyRetryTask("u9", "c1", 1L, "x", 2, 555L, "keep", now)
        store.upsert(idle)
        queue222b(store, setOf("u1"), refreshed5, now, 0.5).markFailure(idle, RuntimeException("boom"))
        assertEquals(idle, store.get("u9", "c1"))
        assertTrue(refreshed5.isEmpty())
        // 委托本身：IOException 为真、普通错看消息、空消息为假。
        val queue = queue222b(store, setOf("u1"), mutableListOf(), now, 0.5)
        assertTrue(queue.isTransientNetworkError(IOException("x")))
        assertTrue(queue.isTransientNetworkError(SocketTimeoutException("x")))
        assertTrue(queue.isTransientNetworkError(RuntimeException("NETWORK down")))
        assertTrue(!queue.isTransientNetworkError(RuntimeException("boom")))
        // 无既有任务入队：attempts 0、lastError null。
        val store2 = FakeStore222b()
        queue222b(store2, setOf("u1"), mutableListOf(), now, 0.5).enqueueLocked("u1", "c1", 1L, "first", 30_000L)
        val first = store2.get("u1", "c1")!!
        assertEquals(0, first.attempts)
        assertNull(first.lastError)
    }
}
