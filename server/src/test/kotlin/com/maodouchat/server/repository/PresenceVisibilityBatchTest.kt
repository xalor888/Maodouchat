package com.maodouchat.server.repository

import com.maodouchat.server.db.Friendships
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 在线状态广播的批量可见性必须与单条 [UserRepository.shouldShowOnlineTo] 逐 viewer 等价，
 * 否则把广播循环的 N+1（每人 1~2 条 SQL）改成一次查询时会悄悄改变隐私口径。
 */
class PresenceVisibilityBatchTest {

    private var database: Database? = null
    private val userRepo = UserRepository()
    private val viewers = listOf("friend", "stranger", "target")

    @BeforeTest
    fun setUp() {
        val url =
            "jdbc:h2:mem:presence-batch-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        database = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("target", "friend", "stranger", "everyone", "hidden", "nobody").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@test.local"
                    it[Users.passwordHash] = "x"
                }
            }
            // 好友关系按 (low, high) 字典序存。
            Friendships.insert {
                it[userLowId] = "friend"
                it[userHighId] = "target"
                it[createdAt] = System.currentTimeMillis()
            }
            setVisibility("target", showOnline = true, visibility = "contacts")
            setVisibility("everyone", showOnline = true, visibility = "everyone")
            setVisibility("hidden", showOnline = false, visibility = "everyone")
            setVisibility("nobody", showOnline = true, visibility = "nobody")
        }
    }

    @AfterTest
    fun tearDown() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `batch visibility matches the per-viewer predicate for every visibility mode`() = runBlocking {
        listOf("target", "everyone", "hidden", "nobody").forEach { targetId ->
            val batch = userRepo.onlineVisibleViewerIds(targetId, viewers)
            assertFalse(targetId in batch, "批量结果不得包含 target 自己")
            viewers.filter { it != targetId }.forEach { viewerId ->
                assertEquals(
                    userRepo.shouldShowOnlineTo(targetId, viewerId),
                    viewerId in batch,
                    "target=$targetId viewer=$viewerId 的批量结果与单条判定不一致",
                )
            }
        }

        // 显式钉住隐私口径本身，避免两边一起错。
        assertEquals(setOf("friend"), userRepo.onlineVisibleViewerIds("target", viewers))
        assertTrue(userRepo.onlineVisibleViewerIds("everyone", viewers).containsAll(listOf("friend", "stranger")))
        assertEquals(emptySet(), userRepo.onlineVisibleViewerIds("hidden", viewers))
        assertEquals(emptySet(), userRepo.onlineVisibleViewerIds("nobody", viewers))
    }

    private fun setVisibility(userId: String, showOnline: Boolean, visibility: String) {
        transaction {
            Users.update({ Users.id eq userId }) {
                it[Users.showOnline] = showOnline
                it[Users.onlineVisibility] = visibility
            }
        }
    }
}
