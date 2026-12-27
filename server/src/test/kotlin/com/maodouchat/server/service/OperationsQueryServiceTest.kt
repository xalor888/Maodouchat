package com.maodouchat.server.service

import com.maodouchat.server.db.AiAuditLogs
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.PostComments
import com.maodouchat.server.db.PostLikes
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.PushTokens
import com.maodouchat.server.db.Reports
import com.maodouchat.server.db.RiskEvents
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 运营统计只读 query model 的仪表盘与审计查询行为。
 */
class OperationsQueryServiceTest {

    private var database: Database? = null

    private val dbUrl =
        "jdbc:h2:mem:ops-query-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

    private fun setupDb() {
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `dashboard counts active vs deactivated users`() = runBlocking {
        setupDb()
        val now = System.currentTimeMillis()
        transaction {
            Users.insert {
                it[Users.id] = "u1"
                it[Users.name] = "u1"
                it[Users.email] = "u1@test.local"
                it[Users.passwordHash] = "x"
                it[Users.lastSeen] = now
            }
            Users.insert {
                it[Users.id] = "u2"
                it[Users.name] = "u2"
                it[Users.email] = "u2@test.local"
                it[Users.passwordHash] = "x"
                it[Users.deletedAt] = now
            }
        }
        val d = OperationsQueryService.dashboard(now)
        assertEquals(2L, d.totalUsers + d.deactivatedUsers, "2 rows total across active+deactivated")
        assertEquals(1L, d.activeUsers24h)
        assertEquals(1L, d.deactivatedUsers)
    }

    @Test
    fun `audit logs filter by action and free text`() = runBlocking {
        setupDb()
        val now = System.currentTimeMillis()
        transaction {
            ModerationAuditLog.insert {
                it[id] = "a1"
                it[actorId] = "admin-1"
                it[action] = "ADMIN_SUSPEND"
                it[detail] = "banned user"
                it[createdAt] = now
            }
            ModerationAuditLog.insert {
                it[id] = "a2"
                it[actorId] = "admin-2"
                it[action] = "ADMIN_SETTINGS_UPDATE"
                it[detail] = "changed config"
                it[createdAt] = now + 1
            }
        }
        val byAction = OperationsQueryService.auditLogs(10, 0, "ADMIN_SUSPEND", null)
        assertEquals(1, byAction.size)
        assertEquals("admin-1", byAction.single().actorId)

        val byText = OperationsQueryService.auditLogs(10, 0, null, "config")
        assertEquals(1, byText.size)
        assertEquals("ADMIN_SETTINGS_UPDATE", byText.single().action)

        val exported = OperationsQueryService.auditLogsExport(10, 0)
        assertEquals(2, exported.size)
        assertTrue(exported[0].createdAt >= exported[1].createdAt, "descending by createdAt")
    }

    @Test
    fun `storage aggregates committed attachments in SQL`() = runBlocking {
        setupDb()
        transaction {
            Users.insert {
                it[id] = "u1"
                it[name] = "u1"
                it[email] = "u1@test.local"
                it[passwordHash] = "x"
            }
            Users.insert {
                it[id] = "u2"
                it[name] = "u2"
                it[email] = "u2@test.local"
                it[passwordHash] = "x"
            }
            Chats.insert {
                it[id] = "c1"
                it[chatType] = "DIRECT"
            }
            fun attachment(id: String, uploader: String, size: Long, messageId: String?, status: String = "COMMITTED") {
                EncryptedAttachments.insert {
                    it[EncryptedAttachments.id] = id
                    it[chatId] = "c1"
                    it[uploaderId] = uploader
                    it[EncryptedAttachments.messageId] = messageId
                    it[cipherSha256] = "sha-$id"
                    it[cipherSize] = size
                    it[createdAt] = 1L
                    it[EncryptedAttachments.status] = status
                }
            }
            attachment("a1", "u1", 60, "m1")
            attachment("a2", "u1", 30, null)
            attachment("a3", "u2", 50, "m2")
            attachment("a4", "u2", 100, "m3", status = "UPLOADED")
        }

        val storage = OperationsQueryService.storage(quotaBytes = 100)
        assertEquals(140L, storage.totalBytes)
        assertEquals(3L, storage.totalFiles)
        assertEquals(
            listOf("encrypted" to 110L, "orphan" to 30L),
            storage.byCategory.map { it.category to it.totalBytes },
        )
        assertEquals(1L, storage.usersNearQuota, "u1=90 >= 80，u2 只有 50")
    }

    @Test
    fun `systemStats excludes non-message records and counts errors and online users`() = runBlocking {
        setupDb()
        transaction {
            Users.insert {
                it[id] = "u1"
                it[name] = "u1"
                it[email] = "u1@test.local"
                it[passwordHash] = "x"
                it[isOnline] = true
            }
            Users.insert {
                it[id] = "u2"
                it[name] = "u2"
                it[email] = "u2@test.local"
                it[passwordHash] = "x"
                it[isOnline] = true
                it[deletedAt] = 100L
            }
            Chats.insert {
                it[id] = "c1"
                it[isGroup] = false
                it[chatType] = "DIRECT"
            }
            Chats.insert {
                it[id] = "g1"
                it[isGroup] = true
                it[chatType] = "GROUP"
            }
            MessagingV2Messages.insert {
                it[id] = "m1"
                it[conversationId] = "c1"
                it[senderUserId] = "u1"
                it[senderDeviceId] = 1
                it[kind] = "TEXT"
                it[recordClass] = MessagingV2RecordClass.MESSAGE
                it[clientTimestamp] = 10L
                it[serverTimestamp] = 10L
                it[requestDigest] = "d1"
            }
            MessagingV2Messages.insert {
                it[id] = "m2"
                it[conversationId] = "g1"
                it[senderUserId] = "u1"
                it[senderDeviceId] = 1
                it[kind] = "EVENT"
                it[recordClass] = MessagingV2RecordClass.INTERNAL
                it[clientTimestamp] = 11L
                it[serverTimestamp] = 11L
                it[requestDigest] = "d2"
            }
            EncryptedAttachments.insert {
                it[id] = "a1"
                it[chatId] = "c1"
                it[uploaderId] = "u1"
                it[cipherSha256] = "sha-a1"
                it[cipherSize] = 42L
                it[createdAt] = 10L
                it[status] = "COMMITTED"
            }
            PushTokens.insert {
                it[userId] = "u1"
                it[deviceId] = "dev1"
                it[token] = "tok1"
            }
            AiAuditLogs.insert {
                it[id] = "ai1"
                it[userId] = "u1"
                it[feature] = "summarize"
                it[status] = "ok"
                it[createdAt] = 10L
            }
            AiAuditLogs.insert {
                it[id] = "ai2"
                it[userId] = "u1"
                it[feature] = "summarize"
                it[status] = "ERROR"
                it[createdAt] = 11L
            }
            RiskEvents.insert {
                it[id] = "r1"
                it[userId] = "u1"
                it[sourceValue] = "POST"
                it[action] = "FLAG"
                it[needsReview] = true
                it[createdAt] = 10L
            }
            Posts.insert {
                it[id] = "p1"
                it[authorId] = "u1"
                it[content] = "hello"
                it[createdAt] = 10L
            }
            PostComments.insert {
                it[id] = "cm1"
                it[postId] = "p1"
                it[authorId] = "u1"
                it[content] = "hi"
                it[createdAt] = 11L
            }
            PostLikes.insert {
                it[postId] = "p1"
                it[userId] = "u1"
                it[createdAt] = 12L
            }
        }

        val stats = OperationsQueryService.systemStats(
            uptimeMs = 1000L,
            jvmMaxMemoryBytes = 2000L,
            jvmUsedMemoryBytes = 500L,
            activeThreads = 7,
        )
        assertEquals(1L, stats.totalMessages)
        assertEquals(2L, stats.totalChats)
        assertEquals(1L, stats.totalGroups)
        assertEquals(1L, stats.totalAttachments)
        assertEquals(42L, stats.attachmentStorageBytes)
        assertEquals(1L, stats.totalPushTokens)
        assertEquals(2L, stats.totalAiCalls)
        assertEquals(1L, stats.aiErrorCount)
        assertEquals(1L, stats.totalRiskEvents)
        assertEquals(1L, stats.pendingRiskEvents)
        assertEquals(1L, stats.totalComments)
        assertEquals(1L, stats.totalPostLikes)
        assertEquals(1000L, stats.serverUptimeMs)
        assertEquals(2000L, stats.jvmMaxMemoryBytes)
        assertEquals(500L, stats.jvmUsedMemoryBytes)
        assertEquals(7, stats.activeThreads)
        assertEquals(1L, stats.onlineUsers)
    }

    @Test
    fun `trends buckets users messages and posts across requested days`() = runBlocking {
        setupDb()
        val dayMs = OperationsQueryService.DAY_MS
        val todayStart = 100L * dayMs
        val yesterdayStart = 99L * dayMs
        val now = todayStart + 1_000L
        transaction {
            Users.insert {
                it[id] = "u1"
                it[name] = "u1"
                it[email] = "u1@test.local"
                it[passwordHash] = "x"
                it[lastSeen] = todayStart + 500L
            }
            Users.insert {
                it[id] = "u2"
                it[name] = "u2"
                it[email] = "u2@test.local"
                it[passwordHash] = "x"
                it[lastSeen] = yesterdayStart + 500L
            }
            Chats.insert {
                it[id] = "c1"
                it[chatType] = "DIRECT"
            }
            MessagingV2Messages.insert {
                it[id] = "m1"
                it[conversationId] = "c1"
                it[senderUserId] = "u1"
                it[senderDeviceId] = 1
                it[kind] = "TEXT"
                it[recordClass] = MessagingV2RecordClass.MESSAGE
                it[clientTimestamp] = todayStart
                it[serverTimestamp] = todayStart + 10L
                it[requestDigest] = "d1"
            }
            MessagingV2Messages.insert {
                it[id] = "m-internal"
                it[conversationId] = "c1"
                it[senderUserId] = "u1"
                it[senderDeviceId] = 1
                it[kind] = "EVENT"
                it[recordClass] = MessagingV2RecordClass.INTERNAL
                it[clientTimestamp] = todayStart
                it[serverTimestamp] = todayStart + 11L
                it[requestDigest] = "d2"
            }
            Posts.insert {
                it[id] = "p1"
                it[authorId] = "u1"
                it[content] = "yesterday"
                it[createdAt] = yesterdayStart + 10L
            }
        }

        val trends = OperationsQueryService.trends(now = now, points = 2)
        assertEquals(listOf(yesterdayStart to 1L, todayStart to 1L), trends.newUsers.map { it.timestamp to it.value })
        assertEquals(listOf(yesterdayStart to 0L, todayStart to 1L), trends.newMessages.map { it.timestamp to it.value })
        assertEquals(listOf(yesterdayStart to 1L, todayStart to 0L), trends.newPosts.map { it.timestamp to it.value })
    }

    @Test
    fun `richTrends includes reports ai attachments and cumulative active users`() = runBlocking {
        setupDb()
        val dayMs = OperationsQueryService.DAY_MS
        val todayStart = 100L * dayMs
        val yesterdayStart = 99L * dayMs
        val now = todayStart + 1_000L
        transaction {
            Users.insert {
                it[id] = "u1"
                it[name] = "u1"
                it[email] = "u1@test.local"
                it[passwordHash] = "x"
                it[lastSeen] = todayStart + 500L
            }
            Users.insert {
                it[id] = "u2"
                it[name] = "u2"
                it[email] = "u2@test.local"
                it[passwordHash] = "x"
                it[lastSeen] = yesterdayStart + 500L
            }
            Chats.insert {
                it[id] = "c1"
                it[chatType] = "DIRECT"
            }
            MessagingV2Messages.insert {
                it[id] = "m1"
                it[conversationId] = "c1"
                it[senderUserId] = "u1"
                it[senderDeviceId] = 1
                it[kind] = "TEXT"
                it[recordClass] = MessagingV2RecordClass.MESSAGE
                it[clientTimestamp] = todayStart
                it[serverTimestamp] = todayStart + 10L
                it[requestDigest] = "d1"
            }
            Posts.insert {
                it[id] = "p1"
                it[authorId] = "u1"
                it[content] = "post"
                it[createdAt] = todayStart + 10L
            }
            Reports.insert {
                it[id] = "rep1"
                it[reporterId] = "u1"
                it[targetType] = "USER"
                it[targetId] = "u2"
                it[reason] = "spam"
                it[createdAt] = yesterdayStart + 10L
            }
            AiAuditLogs.insert {
                it[id] = "ai1"
                it[userId] = "u1"
                it[feature] = "reply"
                it[status] = "SUCCESS"
                it[createdAt] = todayStart + 20L
            }
            EncryptedAttachments.insert {
                it[id] = "a1"
                it[chatId] = "c1"
                it[uploaderId] = "u1"
                it[cipherSha256] = "sha-a1"
                it[cipherSize] = 12L
                it[createdAt] = yesterdayStart + 30L
                it[status] = "COMMITTED"
            }
        }

        val rich = OperationsQueryService.richTrends(now = now, points = 2)
        assertEquals(listOf(yesterdayStart to 1L, todayStart to 1L), rich.newUsers.map { it.timestamp to it.value })
        assertEquals(listOf(yesterdayStart to 0L, todayStart to 1L), rich.newMessages.map { it.timestamp to it.value })
        assertEquals(listOf(yesterdayStart to 0L, todayStart to 1L), rich.newPosts.map { it.timestamp to it.value })
        assertEquals(listOf(yesterdayStart to 1L, todayStart to 0L), rich.newReports.map { it.timestamp to it.value })
        assertEquals(listOf(yesterdayStart to 0L, todayStart to 1L), rich.newAiCalls.map { it.timestamp to it.value })
        assertEquals(listOf(yesterdayStart to 1L, todayStart to 0L), rich.newAttachments.map { it.timestamp to it.value })
        assertEquals(listOf(yesterdayStart to 2L, todayStart to 1L), rich.activeUsers.map { it.timestamp to it.value })
    }

    @Test
    fun `ranking orders messagers posters storage users and active groups`() = runBlocking {
        setupDb()
        transaction {
            Users.insert {
                it[id] = "u1"
                it[name] = "Alice"
                it[email] = "u1@test.local"
                it[passwordHash] = "x"
            }
            Users.insert {
                it[id] = "u2"
                it[name] = "Bob"
                it[email] = "u2@test.local"
                it[passwordHash] = "x"
            }
            Users.insert {
                it[id] = "u-deleted"
                it[name] = "Gone"
                it[email] = "gone@test.local"
                it[passwordHash] = "x"
                it[deletedAt] = 100L
            }
            Chats.insert {
                it[id] = "g1"
                it[isGroup] = true
                it[chatType] = "GROUP"
                it[groupName] = "Core"
            }
            Chats.insert {
                it[id] = "c1"
                it[isGroup] = false
                it[chatType] = "DIRECT"
            }
            fun insertMessage(id: String, chatId: String, sender: String, recordClass: String = MessagingV2RecordClass.MESSAGE) {
                MessagingV2Messages.insert {
                    it[MessagingV2Messages.id] = id
                    it[conversationId] = chatId
                    it[senderUserId] = sender
                    it[senderDeviceId] = 1
                    it[kind] = "TEXT"
                    it[MessagingV2Messages.recordClass] = recordClass
                    it[clientTimestamp] = 10L
                    it[serverTimestamp] = 10L
                    it[requestDigest] = "d-$id"
                }
            }
            insertMessage("m1", "g1", "u1")
            insertMessage("m2", "g1", "u1")
            insertMessage("m3", "c1", "u2")
            insertMessage("m4", "g1", "u-deleted")
            insertMessage("m5", "g1", "u2", recordClass = MessagingV2RecordClass.INTERNAL)
            Posts.insert {
                it[id] = "p1"
                it[authorId] = "u2"
                it[content] = "pub"
                it[status] = "PUBLISHED"
                it[createdAt] = 10L
            }
            Posts.insert {
                it[id] = "p2"
                it[authorId] = "u1"
                it[content] = "draft"
                it[status] = "DRAFT"
                it[createdAt] = 10L
            }
            EncryptedAttachments.insert {
                it[id] = "a1"
                it[chatId] = "c1"
                it[uploaderId] = "u2"
                it[cipherSha256] = "sha-1"
                it[cipherSize] = 90L
                it[createdAt] = 10L
                it[status] = "COMMITTED"
            }
            EncryptedAttachments.insert {
                it[id] = "a2"
                it[chatId] = "c1"
                it[uploaderId] = "u1"
                it[cipherSha256] = "sha-2"
                it[cipherSize] = 500L
                it[createdAt] = 10L
                it[status] = "UPLOADED"
            }
        }

        val ranking = OperationsQueryService.ranking(topN = 5)
        assertEquals(listOf("u1" to 2L, "u2" to 1L), ranking.topMessagers.map { it.userId to it.value })
        assertEquals(listOf("u2" to 1L), ranking.topPosters.map { it.userId to it.value })
        assertEquals(listOf("u2" to 90L), ranking.topStorageUsers.map { it.userId to it.value })
        assertEquals(listOf("bytes"), ranking.topStorageUsers.map { it.detail })
        assertEquals(listOf("g1" to 3L), ranking.mostActiveGroups.map { it.userId to it.value })
        assertEquals(listOf("Core"), ranking.mostActiveGroups.map { it.userName })
    }

    @Test
    fun `onlineUsers filters deleted and offline users and orders by lastSeen desc`() = runBlocking {
        setupDb()
        transaction {
            Users.insert {
                it[id] = "u-older"
                it[name] = "Older"
                it[email] = "older@test.local"
                it[passwordHash] = "x"
                it[isOnline] = true
                it[lastSeen] = 100L
            }
            Users.insert {
                it[id] = "u-newer"
                it[name] = "Newer"
                it[email] = "newer@test.local"
                it[passwordHash] = "x"
                it[isOnline] = true
                it[lastSeen] = 200L
                it[isModerator] = true
            }
            Users.insert {
                it[id] = "u-offline"
                it[name] = "Offline"
                it[email] = "offline@test.local"
                it[passwordHash] = "x"
                it[isOnline] = false
                it[lastSeen] = 300L
            }
            Users.insert {
                it[id] = "u-deleted"
                it[name] = "Deleted"
                it[email] = "deleted@test.local"
                it[passwordHash] = "x"
                it[isOnline] = true
                it[lastSeen] = 400L
                it[deletedAt] = 500L
            }
        }

        val allOnline = OperationsQueryService.onlineUsers(limit = 10)
        assertEquals(listOf("u-newer", "u-older"), allOnline.map { it.id })
        assertEquals(listOf(true, false), allOnline.map { it.isModerator })
        assertEquals(listOf("u-newer"), OperationsQueryService.onlineUsers(limit = 1).map { it.id })
    }
}
