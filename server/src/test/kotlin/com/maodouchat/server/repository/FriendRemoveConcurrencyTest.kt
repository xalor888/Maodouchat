package com.maodouchat.server.repository

import com.maodouchat.server.db.Friendships
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 双向并发删除同一对好友：只能成功一次，且不能留下半边关系。 */
class FriendRemoveConcurrencyTest {

    @Test
    fun `two directions remove the same friendship exactly once`() = runBlocking {
        setupDb()
        val repo = FriendRepository()
        transaction {
            Friendships.insert {
                it[userLowId] = "u1"
                it[userHighId] = "u2"
                it[createdAt] = System.currentTimeMillis()
            }
        }

        val start = CountDownLatch(1)
        val results = listOf(
            async(Dispatchers.IO) {
                start.await()
                repo.removeFriend("u1", "u2")
            },
            async(Dispatchers.IO) {
                start.await()
                repo.removeFriend("u2", "u1")
            },
        )
        start.countDown()
        val values = results.awaitAll()

        assertEquals(1, values.count { it }, "两个方向同时删除只能有一个成功：$values")
        transaction {
            assertEquals(0L, Friendships.selectAll().count(), "删除后不得留下任何半边好友关系")
        }
        assertTrue(repo.listFriends("u1").isEmpty())
        assertTrue(repo.listFriends("u2").isEmpty())
        assertFalse(repo.removeFriend("u3", "u1"), "非好友关系不得删除成功")
        assertFalse(repo.removeFriend("u1", "u1"), "不能把自己当好友删除")
    }

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:friend-remove-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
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
}
