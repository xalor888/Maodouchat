package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * `chat_participants.joined_at` 的**无默认值**契约守卫。
 *
 * 背景（Phase 4 债务）：该列曾写成 `.default(System.currentTimeMillis())`，而 Exposed 的
 * `default(value)` 只在**表对象初始化时求值一次**，于是同进程内所有未显式赋值的插入都会拿到
 * 「进程启动时刻」这个陈旧时间戳。群哨兵事件的可见性过滤是
 * `events.created_at >= chat_participants.joined_at`，陈旧值会让后入群成员看到入群前的群事件。
 *
 * 删掉默认值后，遗漏 `joinedAt` 的插入会立刻以 NOT NULL 失败（而不是静默写错时间）。
 * 本测试用真实插入行为锁死这一点——如果有人把默认值加回来，第一个用例会红。
 */
class ChatParticipantJoinedAtContractTest {

    private var database: Database? = null

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:joined-at-contract-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("u1", "u2").forEach { uid ->
                Users.insert {
                    it[id] = uid
                    it[name] = uid
                    it[username] = uid
                    it[email] = "$uid@test.local"
                    it[passwordHash] = "hash"
                }
            }
            Chats.insert {
                it[id] = "c_joined_at"
                it[isGroup] = true
                it[memberRevision] = 1L
                it[chatType] = "GROUP"
                it[groupName] = "joined-at"
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `inserting a participant without joinedAt fails instead of writing a stale timestamp`() {
        setupDb()
        assertFailsWith<Exception> {
            transaction {
                ChatParticipants.insert {
                    it[chatId] = "c_joined_at"
                    it[userId] = "u1"
                    it[role] = "OWNER"
                }
            }
        }
        val count = transaction {
            ChatParticipants.selectAll().count()
        }
        assertEquals(0L, count, "失败插入不得留下半行数据")
    }

    @Test
    fun `explicit joinedAt insert still works`() {
        setupDb()
        val joinedAt = System.currentTimeMillis()
        transaction {
            ChatParticipants.insert {
                it[chatId] = "c_joined_at"
                it[userId] = "u1"
                it[role] = "OWNER"
                it[ChatParticipants.joinedAt] = joinedAt
            }
        }
        val stored = transaction {
            ChatParticipants.selectAll().single()[ChatParticipants.joinedAt]
        }
        assertEquals(joinedAt, stored)
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
