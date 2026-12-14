package com.maodouchat.crypto

import android.util.Log
import com.maodouchat.data.local.dao.SenderKeyRetryDao
import com.maodouchat.data.local.entity.SenderKeyRetryEntity
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * P1-SEC-02 B：`redistributeNow` 必须与 `processDueTasks` 共用 processMutex。
 *
 * 用阻塞 distributor 把第一条路径卡在 redistribute 里，再并发触发手动重发：
 * 修复前第二路会直接进入 distributor（maxActive=2、redistributeCalls=2）；
 * 修复后第二路在 mutex 外等待，第一条删行后读到 null，只有一次 redistribute。
 */
class SenderKeyRetryManagerConcurrencyTest {

    private val tokenManager = mockk<TokenManager>(relaxed = true)

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { tokenManager.getToken() } returns "token-1"
        every { tokenManager.getUserId() } returns "user-1"
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `redistributeNow does not overlap an in-flight processDueTasks`() = runBlocking {
        val dao = FakeRetryDao(
            listOf(
                SenderKeyRetryEntity(
                    ownerUserId = "user-1",
                    chatId = "group-1",
                    epoch = 7,
                    attempts = 2,
                    nextAttemptAt = 0,
                )
            )
        )
        val distributor = BlockingDistributor()
        val manager = SenderKeyRetryManager(
            retryDao = dao,
            signalProtocol = mockk(relaxed = true),
            tokenManager = tokenManager,
            context = null,
            distributorOverride = distributor,
        )

        val dueTask = launch(Dispatchers.Default) { manager.processDueTasks() }
        assertTrue("processDueTasks never entered redistribute", distributor.firstEntered.await(5, TimeUnit.SECONDS))

        var manualResult: Boolean? = null
        val manual = launch(Dispatchers.Default) {
            manualResult = manager.redistributeNow("group-1")
        }
        assertTrue(
            "redistributeNow never reached the distributor seam",
            distributor.secondEnsure.await(5, TimeUnit.SECONDS),
        )

        val overlapped = distributor.secondEntered.await(2, TimeUnit.SECONDS)
        distributor.release.countDown()
        dueTask.join()
        manual.join()

        assertFalse("manual redistribute overlapped the scheduled one", overlapped)
        assertEquals("two distributors ran concurrently", 1, distributor.maxActive.get())
        assertEquals("task was redistributed more than once", 1, distributor.redistributeCalls.get())
        assertEquals(false, manualResult)
    }

    private class BlockingDistributor : SenderKeyRetryDistributorPort {
        val firstEntered = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val secondEnsure = CountDownLatch(1)
        val release = CountDownLatch(1)
        val redistributeCalls = AtomicInteger()
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        private val ensureCalls = AtomicInteger()

        override suspend fun ensureSignalReady(token: String, userId: String) {
            if (ensureCalls.incrementAndGet() == 2) secondEnsure.countDown()
        }

        override suspend fun redistribute(
            task: SenderKeyRetryEntity,
            token: String,
            expectedOwnerUserId: String,
        ): Long {
            val now = active.incrementAndGet()
            maxActive.updateAndGet { maxOf(it, now) }
            if (redistributeCalls.incrementAndGet() == 1) {
                firstEntered.countDown()
            } else {
                secondEntered.countDown()
            }
            try {
                release.await(5, TimeUnit.SECONDS)
            } finally {
                active.decrementAndGet()
            }
            return task.epoch
        }

        override suspend fun verifyCoverageComplete(
            token: String,
            chatId: String,
            epoch: Long,
            expectedOwnerUserId: String,
        ): Boolean = true

        override suspend fun clearAttachmentWireForChat(chatId: String) = Unit
    }

    private class FakeRetryDao(initial: List<SenderKeyRetryEntity>) : SenderKeyRetryDao {
        private val tasks = LinkedHashMap<Pair<String, String>, SenderKeyRetryEntity>().apply {
            initial.forEach { put(it.ownerUserId to it.chatId, it) }
        }

        override suspend fun get(ownerUserId: String, chatId: String): SenderKeyRetryEntity? =
            tasks[ownerUserId to chatId]

        override suspend fun getDue(
            ownerUserId: String,
            now: Long,
            limit: Int,
        ): List<SenderKeyRetryEntity> =
            tasks.values
                .filter { it.ownerUserId == ownerUserId && it.nextAttemptAt <= now }
                .sortedBy { it.nextAttemptAt }
                .take(limit)

        override fun observeAll(ownerUserId: String): Flow<List<SenderKeyRetryEntity>> =
            flowOf(tasks.values.filter { it.ownerUserId == ownerUserId })

        override suspend fun getNextAttemptAt(ownerUserId: String): Long? =
            tasks.values.filter { it.ownerUserId == ownerUserId }.minOfOrNull { it.nextAttemptAt }

        override fun observePendingCountForChat(ownerUserId: String, chatId: String): Flow<Int> =
            flowOf(if (tasks.containsKey(ownerUserId to chatId)) 1 else 0)

        override suspend fun upsert(task: SenderKeyRetryEntity) {
            tasks[task.ownerUserId to task.chatId] = task
        }

        override suspend fun adoptOrphans(ownerUserId: String): Int = 0

        override suspend fun delete(ownerUserId: String, chatId: String) {
            tasks.remove(ownerUserId to chatId)
        }

        override suspend fun deleteForOwner(ownerUserId: String) {
            tasks.entries.removeIf { it.key.first == ownerUserId }
        }

        override suspend fun deleteAll() {
            tasks.clear()
        }
    }
}
