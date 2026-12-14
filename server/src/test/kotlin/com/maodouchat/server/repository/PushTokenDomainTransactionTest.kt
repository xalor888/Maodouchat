package com.maodouchat.server.repository

import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * push token 域切到 `serverTransaction` 后的行为回归：注册只看活跃会话、同一 token 换账号
 * 会转移、批量查询按用户分组、四种清理入口语义不变。
 */
class PushTokenDomainTransactionTest {

    private var database: Database? = null
    private val pushRepo = PushTokenRepository()
    private val authRepo = AuthTokenRepository()

    @BeforeTest
    fun setUp() {
        val url =
            "jdbc:h2:mem:push-token-domain-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("u1", "u2").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@test.local"
                    it[Users.passwordHash] = "x"
                }
            }
        }
    }

    @AfterTest
    fun tearDown() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `register rebinds token and cleanup entries stay scoped`() = runBlocking {
        val session1 = authRepo.issueRefreshToken("u1")
        val session2 = authRepo.issueRefreshToken("u2")
        val token = "T".repeat(128)

        assertTrue(pushRepo.register("u1", "dev-1", token, "ANDROID", 480, session1.sessionId))
        assertEquals(listOf(token), pushRepo.getForUser("u1").map { it.token })
        assertEquals(emptyList(), pushRepo.getForUser("u2"))

        // 同一 FCM token 换账号：必须解除上一账号的映射。
        assertTrue(pushRepo.register("u2", "dev-2", token, "ANDROID", -300, session2.sessionId))
        assertTrue(pushRepo.getForUser("u1").isEmpty())
        assertEquals(token, pushRepo.getForUser("u2").single().token)

        // 非活跃会话不允许注册。
        assertTrue(authRepo.revokeSession("u2", session2.sessionId))
        assertFalse(pushRepo.register("u2", "dev-2", "U".repeat(128), "ANDROID", 0, session2.sessionId))
        assertTrue(pushRepo.getForUser("u2").isEmpty())

        // 批量查询按用户分组，且只返回活跃会话绑定的 token。
        val active1 = authRepo.issueRefreshToken("u1")
        val active2 = authRepo.issueRefreshToken("u2")
        assertTrue(pushRepo.register("u1", "dev-1", "A".repeat(128), "ANDROID", 0, active1.sessionId))
        assertTrue(pushRepo.register("u2", "dev-2", "B".repeat(128), "ANDROID", 0, active2.sessionId))
        val grouped = pushRepo.getForUsers(listOf("u1", "u2"))
        assertEquals(setOf("u1", "u2"), grouped.keys)
        assertEquals(emptyMap(), pushRepo.getForUsers(emptyList()))
        assertEquals(setOf("u1", "u2"), pushRepo.listUserIds().toSet())

        pushRepo.remove("u1", "dev-1")
        assertTrue(pushRepo.getForUser("u1").isEmpty())

        pushRepo.removeForAuthSession("u2", active2.sessionId)
        assertTrue(pushRepo.getForUser("u2").isEmpty())

        assertTrue(pushRepo.register("u1", "dev-3", "C".repeat(128), "ANDROID", 0, active1.sessionId))
        pushRepo.removeAllForUser("u1")
        assertTrue(pushRepo.getForUser("u1").isEmpty())

        assertTrue(pushRepo.register("u1", "dev-4", "D".repeat(128), "ANDROID", 0, active1.sessionId))
        pushRepo.removeToken("D".repeat(128))
        assertTrue(pushRepo.getForUser("u1").isEmpty())
    }
}
