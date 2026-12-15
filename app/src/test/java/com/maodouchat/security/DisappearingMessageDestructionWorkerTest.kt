package com.maodouchat.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DisappearingMessageDestructionWorkerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder()
                .setExecutor(SynchronousExecutor())
                .build(),
        )
        workManager = WorkManager.getInstance(context)
    }

    @Test
    fun `scan stops when logged out or owner differs`() {
        assertFalse(DisappearingMessageDestructionPolicy.shouldScan("u1", null))
        assertFalse(DisappearingMessageDestructionPolicy.shouldScan("u1", " "))
        assertFalse(DisappearingMessageDestructionPolicy.shouldScan("u1", "u2"))
        assertTrue(DisappearingMessageDestructionPolicy.shouldScan(null, "u1"))
        assertTrue(DisappearingMessageDestructionPolicy.shouldScan("u1", "u1"))
    }

    @Test
    fun `cancelAll cancels every disappearing message work by tag only`() {
        DisappearingMessageDestructionWorker.schedule(
            context = context,
            delayMs = 60_000L,
            chatId = "secret-a",
            ownerUserId = "u1",
        )
        val unrelated = OneTimeWorkRequestBuilder<DisappearingMessageDestructionWorker>()
            .setInitialDelay(1, TimeUnit.DAYS)
            .addTag("unrelated_work")
            .build()
        workManager.enqueue(unrelated).result.get()

        DisappearingMessageDestructionWorker.cancelAll(context)

        val tagged = workManager.getWorkInfosByTag(DisappearingMessageDestructionWorker.TAG_ALL).get()
        assertEquals(1, tagged.size)
        assertEquals(WorkInfo.State.CANCELLED, tagged.single().state)
        val unrelatedInfos = workManager.getWorkInfosByTag("unrelated_work").get()
        assertEquals(WorkInfo.State.ENQUEUED, unrelatedInfos.single().state)
    }

    @Test
    fun `later schedule keeps earlier pending destruction work`() {
        DisappearingMessageDestructionWorker.schedule(
            context = context,
            delayMs = 60_000L,
            chatId = "secret-a",
            ownerUserId = "u1",
        )
        val first = workManager
            .getWorkInfosForUniqueWork("disappearing_destruction_secret-a")
            .get()
            .single { it.state == WorkInfo.State.ENQUEUED }

        DisappearingMessageDestructionWorker.schedule(
            context = context,
            delayMs = 120_000L,
            chatId = "secret-a",
            ownerUserId = "u1",
        )

        val pending = workManager
            .getWorkInfosForUniqueWork("disappearing_destruction_secret-a")
            .get()
            .filter { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(1, pending.size)
        assertEquals(
            "更晚到期的新消息不得替换已排队的最早销毁任务",
            first.id,
            pending.single().id,
        )
        assertEquals(60_000L, pending.single().initialDelayMillis)
    }

    @Test
    fun `earlier schedule replaces later pending destruction work`() {
        DisappearingMessageDestructionWorker.schedule(
            context = context,
            delayMs = 120_000L,
            chatId = "secret-b",
            ownerUserId = "u1",
        )
        val first = workManager
            .getWorkInfosForUniqueWork("disappearing_destruction_secret-b")
            .get()
            .single { it.state == WorkInfo.State.ENQUEUED }

        DisappearingMessageDestructionWorker.schedule(
            context = context,
            delayMs = 30_000L,
            chatId = "secret-b",
            ownerUserId = "u1",
        )

        val pending = workManager
            .getWorkInfosForUniqueWork("disappearing_destruction_secret-b")
            .get()
            .filter { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(1, pending.size)
        assertTrue(
            "更早到期的新消息必须替换更晚的待销毁任务",
            first.id != pending.single().id,
        )
        assertEquals(30_000L, pending.single().initialDelayMillis)
    }

    @Test
    fun `cancel chat cancels the kept earliest destruction work`() {
        DisappearingMessageDestructionWorker.schedule(
            context = context,
            delayMs = 60_000L,
            chatId = "secret-c",
            ownerUserId = "u1",
        )
        DisappearingMessageDestructionWorker.schedule(
            context = context,
            delayMs = 120_000L,
            chatId = "secret-c",
            ownerUserId = "u1",
        )

        DisappearingMessageDestructionWorker.cancel(context, "secret-c")

        val infos = workManager
            .getWorkInfosForUniqueWork("disappearing_destruction_secret-c")
            .get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.CANCELLED, infos.single().state)
    }

    @Test
    fun `logout purge is wired to cancel disappearing message work`() {
        val purgeSource = File("src/main/java/com/maodouchat/security/SecureSessionManager.kt").readText()
        val teardownSource = File("src/main/java/com/maodouchat/security/SessionPurgeTeardown.kt").readText()

        assertTrue(
            "登出/换号清理必须经 SessionPurgeTeardown 取消后台 Worker",
            purgeSource.contains("SessionPurgeTeardown.cancelWorkers("),
        )
        assertTrue(
            "后台 Worker 取消必须包含 DisappearingMessageDestructionWorker.cancelAll(context)",
            teardownSource.contains("DisappearingMessageDestructionWorker.cancelAll(context)"),
        )
    }
}
