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
 * 拉黑域切到 `serverTransaction` 后的行为回归：写入/读取/批量可见性判定与解除拉黑
 * 语义不变，且已持锁路径的 `*InTx` 变体可以在外层事务里复用。
 */
class BlockDomainTransactionTest {

    private var database: Database? = null
    private val userRepo = UserRepository()

    @BeforeTest
    fun setUp() {
        val url =
            "jdbc:h2:mem:block-domain-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        database = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("u1", "u2", "u3").forEach { id ->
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
    fun `block and unblock keep read and batch visibility semantics`() = runBlocking {
        assertTrue(userRepo.blockUser("u1", "u2"))

        assertTrue(userRepo.isBlockedEitherWay("u1", "u2"))
        assertTrue(userRepo.isBlockedEitherWay("u2", "u1"))
        assertFalse(userRepo.isBlockedEitherWay("u1", "u3"))
        assertTrue(userRepo.hasBlocked("u1", "u2"))
        assertFalse(userRepo.hasBlocked("u2", "u1"))
        assertEquals(listOf("u2"), userRepo.getBlockedUsers("u1"))
        assertEquals(setOf("u2"), userRepo.blockedEitherWayIds("u1", listOf("u2", "u3")))
        assertEquals(emptySet(), userRepo.blockedEitherWayIds("u1", emptyList()))
        assertTrue(userRepo.hasBlockedPair(listOf("u1", "u2")))
        assertFalse(userRepo.hasBlockedPair(listOf("u2", "u3")))

        // 已持锁路径的同步变体必须能在外层事务里直接复用。
        assertTrue(
            transaction { userRepo.isBlockedEitherWayInTx("u1", "u2") },
            "isBlockedEitherWayInTx 必须复用调用方事务",
        )

        userRepo.unblockUser("u1", "u2")
        assertFalse(userRepo.isBlockedEitherWay("u1", "u2"))
        assertEquals(emptyList(), userRepo.getBlockedUsers("u1"))
    }
}
