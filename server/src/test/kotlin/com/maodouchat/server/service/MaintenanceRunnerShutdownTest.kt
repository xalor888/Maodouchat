package com.maodouchat.server.service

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 维护运行时的启停契约（配合 [MaintenanceDatabaseIsolationTest]）。
 *
 * - 开关默认开启（生产行为不变），显式 false 时不启动任何循环；
 * - [MaintenanceRunner.stop] 必须**等到循环真正退出**才返回——旧实现只 `cancel()`，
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

            // 循环启动即跑首轮（无初始 delay）——等到首轮结果落地，证明它们确实在飞。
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

    private fun newRunner(): MaintenanceRunner {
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
        )
    }
}
