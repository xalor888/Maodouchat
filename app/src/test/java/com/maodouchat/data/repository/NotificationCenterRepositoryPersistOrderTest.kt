package com.maodouchat.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.maodouchat.core.model.NotificationCenterItem
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.dao.NotificationCenterDao
import com.maodouchat.data.local.entity.NotificationCenterItemEntity
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NotificationCenterRepositoryPersistOrderTest {

    @Test
    fun `an older snapshot cannot overwrite a newer snapshot`() {
        val context = mockk<Context>(relaxed = true)
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.getSharedPreferences(any(), any()) } returns prefs

        val tokenManager = mockk<TokenManager>()
        every { tokenManager.getUserId() } returns OWNER
        every { tokenManager.getToken() } returns "token"

        val dao = RecordingDao()
        val database = mockk<AppDatabase>()
        every { database.notificationCenterDao() } returns dao

        val repository = NotificationCenterRepository(
            context = context,
            tokenManagerProvider = { tokenManager },
            databaseProvider = { database },
            persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        )

        repository.add(item(id = "n1", mergeKey = "k1"))
        assertTrue(dao.firstWriteStarted.await(2, TimeUnit.SECONDS), "first snapshot write never started")

        repository.add(item(id = "n2", mergeKey = "k2"))
        Thread.sleep(150)
        dao.releaseFirst.countDown()

        assertTrue(dao.secondWriteFinished.await(2, TimeUnit.SECONDS), "second snapshot write never finished")
        Thread.sleep(100)
        assertEquals(listOf("n2", "n1"), dao.snapshots.last().map { it.id })
    }

    @Test
    fun `switching accounts never loads another account's center rows`() {
        var liveUser = "u1"
        val context = mockk<Context>(relaxed = true)
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.getSharedPreferences(any(), any()) } returns prefs

        val tokenManager = mockk<TokenManager>()
        every { tokenManager.getUserId() } answers { liveUser }
        every { tokenManager.getToken() } returns "token"

        val dao = InMemoryDao()
        val database = mockk<AppDatabase>()
        every { database.notificationCenterDao() } returns dao
        val repository = NotificationCenterRepository(
            context = context,
            tokenManagerProvider = { tokenManager },
            databaseProvider = { database },
            persistScope = CoroutineScope(Dispatchers.Unconfined),
        )

        repository.add(item(id = "a1", mergeKey = "ka"))
        assertEquals(listOf("a1"), repository.snapshot().map { it.id })

        liveUser = "u2"
        repository.refreshAccount()
        assertEquals(emptyList(), repository.snapshot().map { it.id })
        repository.add(item(id = "b1", mergeKey = "kb"))
        assertEquals(listOf("b1"), repository.snapshot().map { it.id })

        liveUser = "u1"
        repository.refreshAccount()
        assertEquals(listOf("a1"), repository.snapshot().map { it.id })
    }

    private fun item(id: String, mergeKey: String) = NotificationCenterItem(
        id = id,
        type = "MESSAGE",
        mergeKey = mergeKey,
        title = id,
    )

    private class RecordingDao : NotificationCenterDao {
        val firstWriteStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondWriteFinished = CountDownLatch(1)
        val snapshots = mutableListOf<List<NotificationCenterItemEntity>>()
        private var writes = 0

        override fun itemsForOwnerBlocking(ownerUserId: String): List<NotificationCenterItemEntity> = emptyList()

        override fun upsertAllBlocking(entities: List<NotificationCenterItemEntity>) = Unit

        override fun deleteForUserBlocking(ownerUserId: String): Int = 0

        override fun deleteOlderThanBlocking(ownerUserId: String, cutoff: Long): Int = 0

        override fun replaceAllBlocking(ownerUserId: String, entities: List<NotificationCenterItemEntity>) {
            val call = synchronized(this) { ++writes }
            if (call == 1) {
                firstWriteStarted.countDown()
                releaseFirst.await(2, TimeUnit.SECONDS)
            }
            synchronized(this) { snapshots += entities }
            if (call == 2) secondWriteFinished.countDown()
        }
    }

    private class InMemoryDao : NotificationCenterDao {
        private val byOwner = mutableMapOf<String, List<NotificationCenterItemEntity>>()

        override fun itemsForOwnerBlocking(ownerUserId: String): List<NotificationCenterItemEntity> =
            byOwner[ownerUserId].orEmpty()

        override fun upsertAllBlocking(entities: List<NotificationCenterItemEntity>) = Unit

        override fun deleteForUserBlocking(ownerUserId: String): Int {
            byOwner.remove(ownerUserId)
            return 1
        }

        override fun deleteOlderThanBlocking(ownerUserId: String, cutoff: Long): Int = 0

        override fun replaceAllBlocking(ownerUserId: String, entities: List<NotificationCenterItemEntity>) {
            byOwner[ownerUserId] = entities.toList()
        }
    }

    private companion object {
        const val OWNER = "u_owner"
    }
}
