package com.maodouchat.server.service

import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.AiRepository
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.EncryptedAttachmentRepository
import com.maodouchat.server.repository.FriendRepository
import com.maodouchat.server.repository.GroupAuditRepository
import com.maodouchat.server.repository.GroupMediaReferenceRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.ReportWorkflow
import com.maodouchat.server.repository.SignalKeyRepository
import com.maodouchat.server.repository.UserEventKind
import com.maodouchat.server.repository.UserSyncRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 维护运行时的启停契约（配合 [MaintenanceDatabaseIsolationTest]）。
 *
 * - 开关默认开启（生产行为不变），显式 false 时不启动任何循环；
 * - [MaintenanceRunner.stop] 必须等到循环真正退出才返回，旧实现只 `cancel()`，
 *   而循环在 `delay()` 之前没有挂起点，返回时清理 SQL 仍在跑。
 */
class MaintenanceRunnerShutdownTest {

    @Test
    fun `enabled by default and gated by the switch`() {
        assertTrue(MaintenanceRunner.isEnabled(readEnv = { null }, readProperty = { null }), "默认必须开启")
        assertTrue(MaintenanceRunner.isEnabled(readEnv = { null }, readProperty = { "true" }))
        assertFalse(MaintenanceRunner.isEnabled(readEnv = { null }, readProperty = { "false" }))
        // 真实环境变量优先于系统属性（与 ServerConfig.env 一致）
        assertFalse(MaintenanceRunner.isEnabled(readEnv = { "false" }, readProperty = { "true" }))
    }

    @Test
    fun `disabled switch launches no loop`() = runBlocking {
        withSwitch("false") {
            connectFreshDatabase()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                assertTrue(newRunner().start(scope).isEmpty(), "开关为 false 时不得启动维护循环")
            } finally {
                scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
            }
        }
    }

    @Test
    fun `stop returns only after every loop has completed`() = runBlocking {
        // 强行开启：证明修复不是只有「测试里关掉」一条腿，生产关停路径也真的会等。
        withSwitch("true") {
            connectFreshDatabase()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val runner = newRunner()
            val before = BackgroundTaskHealth.global.snapshot()
            val jobs = runner.start(scope)
            assertEquals(3, jobs.size, "三条循环：6h 清理组 + mailbox retention + 15min 会话过期组")

            // 循环启动即跑首轮（无初始 delay），等到首轮结果落地，证明它们确实在飞。
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline &&
                BackgroundTaskHealth.global.snapshot() == before
            ) {
                delay(20)
            }
            assertTrue(
                BackgroundTaskHealth.global.snapshot() != before,
                "循环启动后应立即执行首轮（heartbeat 或 failure 都应可见）",
            )

            runner.stop(jobs)
            assertTrue(
                jobs.all { it.isCompleted },
                "stop() 返回时维护协程必须已收敛，实际 isCompleted=${jobs.map { it.isCompleted }}",
            )
            assertFalse(jobs.any { it.isActive }, "stop() 返回后不得还有活跃的维护协程")
        }
    }

    @Test
    fun `userEventsPurge runs under lease and purges only expired user events`() = runBlocking {
        val previousRetention = System.getProperty("USER_EVENT_RETENTION_DAYS")
        System.setProperty("USER_EVENT_RETENTION_DAYS", "30")
        try {
            withSwitch("true") {
                connectFreshDatabase()
                val userSyncRepo = UserSyncRepository()
                val now = System.currentTimeMillis()
                val dayMs = 86_400_000L
                val expiredId = userSyncRepo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "old", nowMs = now - 40L * dayMs)
                val freshId = userSyncRepo.recordEvent("u1", UserEventKind.MESSAGE, "c1", "new", nowMs = now - 1L * dayMs)

                val before = BackgroundTaskHealth.global.snapshot()["userEventsPurge"]
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val runner = newRunner(userSyncRepo = userSyncRepo)
                val jobs = runner.start(scope)
                try {
                    val deadline = System.currentTimeMillis() + 10_000
                    while (System.currentTimeMillis() < deadline &&
                        BackgroundTaskHealth.global.snapshot()["userEventsPurge"] == before
                    ) {
                        delay(20)
                    }
                    val status = BackgroundTaskHealth.global.snapshot()["userEventsPurge"]
                    assertTrue(status != null && status != before, "userEventsPurge 必须在首轮维护中执行并上报健康状态")
                    assertEquals(0, status.consecutiveFailures, "userEventsPurge 不应失败：$status")
                } finally {
                    runner.stop(jobs)
                }

                val remainingIds = transaction {
                    UserEvents.selectAll().map { it[UserEvents.id] }
                }
                assertFalse(expiredId in remainingIds, "超过 30 天的 user_events 行应被清理")
                assertTrue(freshId in remainingIds, "未超期的 user_events 行应保留")
            }
        } finally {
            if (previousRetention == null) {
                System.clearProperty("USER_EVENT_RETENTION_DAYS")
            } else {
                System.setProperty("USER_EVENT_RETENTION_DAYS", previousRetention)
            }
        }
    }

    private suspend fun withSwitch(value: String, block: suspend () -> Unit) {
        val previous = System.getProperty(MaintenanceRunner.ENABLED_PROPERTY)
        System.setProperty(MaintenanceRunner.ENABLED_PROPERTY, value)
        try {
            block()
        } finally {
            if (previous == null) {
                System.clearProperty(MaintenanceRunner.ENABLED_PROPERTY)
            } else {
                System.setProperty(MaintenanceRunner.ENABLED_PROPERTY, previous)
            }
        }
    }

    private fun connectFreshDatabase() {
        val url = "jdbc:h2:mem:maint-shutdown-${System.nanoTime()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        System.setProperty("DATABASE_URL", url)
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        Database.connect(url, driver = "org.h2.Driver")
        initDatabase()
    }

    private fun newRunner(userSyncRepo: UserSyncRepository = UserSyncRepository()): MaintenanceRunner {
        val attachmentRepo = EncryptedAttachmentRepository()
        val postRepo = PostRepository()
        return MaintenanceRunner(
            orphanGcJob = OrphanGcJob(
                attachmentRepository = attachmentRepo,
                postRepository = postRepo,
                mediaReferenceService = MediaReferenceService(attachmentRepo, GroupMediaReferenceRepository()),
            ),
            aiRepo = AiRepository(),
            friendRepo = FriendRepository(),
            groupAuditRepo = GroupAuditRepository(),
            signalKeyRepo = SignalKeyRepository(),
            postRepo = postRepo,
            reportRepo = ReportWorkflow(),
            authTokenRepo = AuthTokenRepository(),
            userSyncRepo = userSyncRepo,
        )
    }
}
