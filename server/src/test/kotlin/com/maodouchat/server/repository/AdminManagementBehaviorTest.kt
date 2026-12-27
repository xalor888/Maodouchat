package com.maodouchat.server.repository

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.GroupPollVotes
import com.maodouchat.server.db.GroupPolls
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.PostComments
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.PushTokens
import com.maodouchat.server.db.Reports
import com.maodouchat.server.db.RiskEvents
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChatType
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AdminManagementBehaviorTest {

    private var database: Database? = null
    private val repo = AdminManagementRepository()

    @BeforeEach
    fun setUpDb() {
        val dbUrl =
            "jdbc:h2:mem:admin-mgmt-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `recordAudit and recordAuditBatch persist entries and skip empty batches`() = runBlocking {
        repo.recordAuditBatch(actorId = "admin-1", action = "BULK_BAN", entries = emptyList())
        assertEquals(0L, transaction { ModerationAuditLog.selectAll().count() })

        repo.recordAudit(actorId = "admin-1", userId = "u1", action = "SINGLE_ACTION", detail = "note-1")
        repo.recordAuditBatch(
            actorId = "admin-2",
            action = "BULK_BAN",
            entries = listOf(
                Triple("u2", "reason-a", 100L),
                Triple("u3", "reason-b", 200L),
            ),
        )

        val rows = transaction { ModerationAuditLog.selectAll().toList() }
        assertEquals(3, rows.size)
        val single = rows.single { it[ModerationAuditLog.action] == "SINGLE_ACTION" }
        assertEquals("admin-1", single[ModerationAuditLog.actorId])
        assertEquals("u1", single[ModerationAuditLog.userId])
        assertEquals("note-1", single[ModerationAuditLog.detail])
        val batch = rows.filter { it[ModerationAuditLog.action] == "BULK_BAN" }.sortedBy { it[ModerationAuditLog.createdAt] }
        assertEquals(listOf("u2", "u3"), batch.map { it[ModerationAuditLog.userId] })
        assertEquals(listOf("reason-a", "reason-b"), batch.map { it[ModerationAuditLog.detail] })
        assertTrue(batch.all { it[ModerationAuditLog.actorId] == "admin-2" })
    }

    @Test
    fun `searchMessageMetadata excludes secret chats and non-message records`() = runBlocking {
        seedUser("u1")
        seedChat("group-1", isGroup = true, chatType = ChatType.GROUP, groupName = "Alpha")
        seedChat("secret-1", isGroup = false, chatType = ChatType.SECRET, groupName = null)
        seedMessage("msg-old", "group-1", "u1", "DATA", 100L, MessagingV2RecordClass.MESSAGE)
        seedMessage("msg-new", "group-1", "u1", "SERVICE", 200L, MessagingV2RecordClass.MESSAGE)
        seedMessage("msg-event", "group-1", "u1", "EVENT", 300L, MessagingV2RecordClass.EVENT)
        seedMessage("msg-secret", "secret-1", "u1", "DATA", 400L, MessagingV2RecordClass.MESSAGE)

        val all = repo.searchMessageMetadata(
            AdminMessageSearchFilter(q = "", chatId = "", userId = "", limit = 10, offset = 0),
        )
        assertEquals(listOf("msg-new", "msg-old"), all.map { it.id })

        val filtered = repo.searchMessageMetadata(
            AdminMessageSearchFilter(q = "SERVICE", chatId = "group-1", userId = "u1", limit = 10, offset = 0),
        )
        assertEquals(listOf("msg-new"), filtered.map { it.id })
        assertEquals("group-1", filtered.single().chatId)
        assertEquals("u1", filtered.single().senderId)
        assertEquals(200L, filtered.single().timestamp)
    }

    @Test
    fun `listAdminPosts and listAdminComments filter and attach author names`() = runBlocking {
        seedUser("u1", name = "Alice")
        seedUser("u2", name = "Bob")
        transaction {
            Posts.insert {
                it[id] = "post-1"
                it[authorId] = "u1"
                it[content] = "hello kotlin"
                it[status] = "PUBLISHED"
                it[createdAt] = 100L
            }
            Posts.insert {
                it[id] = "post-2"
                it[authorId] = "u2"
                it[content] = "hidden draft"
                it[status] = "HIDDEN"
                it[createdAt] = 200L
            }
            PostComments.insert {
                it[id] = "comment-1"
                it[postId] = "post-1"
                it[authorId] = "u1"
                it[content] = "first reply"
                it[createdAt] = 150L
            }
            PostComments.insert {
                it[id] = "comment-2"
                it[postId] = "post-1"
                it[authorId] = "u2"
                it[content] = "second note"
                it[createdAt] = 250L
            }
        }

        val posts = repo.listAdminPosts(limit = 10, offset = 0, authorId = "u1", status = "PUBLISHED", search = "kotlin")
        assertEquals(listOf("post-1"), posts.map { it.id })
        assertEquals("Alice", posts.single().authorName)

        val commentsByContent = repo.listAdminComments(limit = 10, offset = 0, search = "reply")
        assertEquals(listOf("comment-1"), commentsByContent.map { it.id })
        assertEquals("Alice", commentsByContent.single().authorName)

        val commentsByAuthor = repo.listAdminComments(limit = 10, offset = 0, search = "Bob")
        assertEquals(listOf("comment-2"), commentsByAuthor.map { it.id })
    }

    @Test
    fun `listRiskEvents filters needsReview and resolveRiskEvent updates existing rows only`() = runBlocking {
        seedUser("u1")
        transaction {
            RiskEvents.insert {
                it[id] = "risk-open"
                it[userId] = "u1"
                it[sourceValue] = "post"
                it[action] = "FLAG"
                it[needsReview] = true
                it[createdAt] = 200L
            }
            RiskEvents.insert {
                it[id] = "risk-closed"
                it[userId] = "u1"
                it[sourceValue] = "message"
                it[action] = "LOG"
                it[needsReview] = false
                it[createdAt] = 100L
            }
        }

        assertEquals(listOf("risk-open"), repo.listRiskEvents(10, 0, needsReviewOnly = true).map { it.id })
        assertEquals(listOf("risk-open", "risk-closed"), repo.listRiskEvents(10, 0, needsReviewOnly = false).map { it.id })

        assertFalse(repo.resolveRiskEvent("missing-risk"))
        assertTrue(repo.resolveRiskEvent("risk-open"))
        assertEquals(emptyList(), repo.listRiskEvents(10, 0, needsReviewOnly = true))
    }

    @Test
    fun `signalDevices and pushTokens return user scoped rows ordered by recency`() = runBlocking {
        seedUser("u1")
        seedUser("u2")
        transaction {
            SignalDevices.insert {
                it[userId] = "u1"
                it[deviceId] = 1
                it[deviceName] = "Phone"
                it[status] = "CONFIRMED"
                it[createdAt] = 10L
                it[lastSeenAt] = 100L
            }
            SignalDevices.insert {
                it[userId] = "u1"
                it[deviceId] = 2
                it[deviceName] = "Tablet"
                it[status] = "PENDING"
                it[createdAt] = 20L
                it[lastSeenAt] = 300L
            }
            SignalDevices.insert {
                it[userId] = "u2"
                it[deviceId] = 9
                it[deviceName] = "Other"
                it[status] = "CONFIRMED"
                it[createdAt] = 30L
                it[lastSeenAt] = 500L
            }
            PushTokens.insert {
                it[token] = "tok-old"
                it[userId] = "u1"
                it[deviceId] = "d1"
                it[platform] = "android"
                it[updatedAt] = 50L
            }
            PushTokens.insert {
                it[token] = "tok-new"
                it[userId] = "u1"
                it[deviceId] = "d2"
                it[platform] = "ios"
                it[updatedAt] = 250L
            }
        }

        assertEquals(listOf(2, 1), repo.signalDevices("u1").map { it.deviceId })
        assertEquals(listOf("d2", "d1"), repo.pushTokens("u1").map { it.deviceId })
        assertEquals(listOf("ios", "android"), repo.pushTokens("u1").map { it.platform })
    }

    @Test
    fun `listAdminChats and dissolveGroupChat respect secret and group guards`() = runBlocking {
        seedUser("u1")
        seedUser("u2")
        seedChat("group-1", isGroup = true, chatType = ChatType.GROUP, groupName = "Study Group", groupAvatar = "group-1.jpg", memberRevision = 5L)
        seedChat("direct-1", isGroup = false, chatType = ChatType.DIRECT, groupName = null, memberRevision = 3L)
        seedChat("secret-1", isGroup = false, chatType = ChatType.SECRET, groupName = "Secret", memberRevision = 9L)
        transaction {
            ChatParticipants.insert {
                it[chatId] = "group-1"
                it[userId] = "u1"
                it[role] = "OWNER"
                it[joinedAt] = 1L
            }
            ChatParticipants.insert {
                it[chatId] = "group-1"
                it[userId] = "u2"
                it[role] = "MEMBER"
                it[joinedAt] = 2L
            }
        }
        seedMessage("group-msg", "group-1", "u1", "DATA", 777L, MessagingV2RecordClass.MESSAGE)
        seedMessage("group-event", "group-1", "u1", "EVENT", 999L, MessagingV2RecordClass.EVENT)

        val groups = repo.listAdminChats(limit = 10, offset = 0, groupOnly = true, search = "Study")
        assertEquals(listOf("group-1"), groups.map { it.id })
        assertEquals(2, groups.single().memberCount)
        assertEquals(777L, groups.single().lastActivity)

        val nonSecret = repo.listAdminChats(limit = 10, offset = 0, groupOnly = false, search = null)
        assertEquals(listOf("group-1", "direct-1"), nonSecret.map { it.id })

        assertEquals("missing", repo.dissolveGroupChat("missing-chat").first)
        assertEquals("forbidden", repo.dissolveGroupChat("direct-1").first)
        assertEquals("forbidden", repo.dissolveGroupChat("secret-1").first)

        val dissolved = repo.dissolveGroupChat("group-1")
        assertEquals("ok", dissolved.first)
        assertEquals("group-1.jpg", dissolved.third)
        assertEquals(0L, transaction { Chats.selectAll().where { Chats.id eq "group-1" }.count() })
    }

    @Test
    fun `systemOverviewStats and opsSnapshot include risk events polls and votes`() = runBlocking {
        seedUser("u1")
        transaction {
            RiskEvents.insert {
                it[id] = "r1"
                it[userId] = "u1"
                it[sourceValue] = "post"
                it[action] = "FLAG"
                it[needsReview] = true
                it[createdAt] = 1L
            }
            RiskEvents.insert {
                it[id] = "r2"
                it[userId] = "u1"
                it[sourceValue] = "post"
                it[action] = "LOG"
                it[needsReview] = false
                it[createdAt] = 2L
            }
            BotApps.insert {
                it[id] = "bot-1"
                it[ownerUserId] = "u1"
                it[name] = "Bot"
                it[username] = "bot1"
                it[tokenHash] = "hash-bot-1"
                it[tokenPrefix] = "tok_bot1"
                it[enabled] = true
                it[webhookUrl] = "https://example.invalid/hook"
                it[createdAt] = 1L
                it[updatedAt] = 1L
            }
            GroupPolls.insert {
                it[id] = "poll-open"
                it[chatId] = "group-1"
                it[creatorId] = "u1"
                it[question] = "Open?"
                it[optionsJson] = "[\"A\",\"B\"]"
                it[closed] = false
                it[createdAt] = 1L
            }
            GroupPolls.insert {
                it[id] = "poll-closed"
                it[chatId] = "group-1"
                it[creatorId] = "u1"
                it[question] = "Closed?"
                it[optionsJson] = "[\"A\",\"B\"]"
                it[closed] = true
                it[createdAt] = 2L
            }
            GroupPollVotes.insert {
                it[pollId] = "poll-open"
                it[userId] = "u1"
                it[optionIndex] = 0
                it[votedAt] = 3L
            }
        }

        assertEquals(1L to 1L, repo.systemOverviewStats())
        val snapshot = repo.opsSnapshot(generatedAt = 555L)
        assertEquals(2L, snapshot.pollsTotal)
        assertEquals(1L, snapshot.pollsOpen)
        assertEquals(1L, snapshot.pollVotes)
        assertEquals(1L, snapshot.botsWithWebhook)
        assertEquals(555L, snapshot.generatedAt)
    }

    @Test
    fun `listUsers getUserAdmin and getUserDetail cover status filters tombstones wildcards and counts`() = runBlocking {
        val now = System.currentTimeMillis()
        seedUser("active-user", name = "Active_100%", email = "active@example.com", isOnline = true, lastSeen = 400L)
        seedUser("banned-user", name = "Banned", email = "banned@example.com", suspendedUntil = now + 60_000L, lastSeen = 300L)
        seedUser("deleted-user", name = "Deleted", email = "deleted_1@example.com", deletedAt = now - 10_000L, lastSeen = 500L)
        seedChat("c1", isGroup = true, chatType = ChatType.GROUP, groupName = "G")
        transaction {
            ChatParticipants.insert {
                it[chatId] = "c1"
                it[userId] = "active-user"
                it[role] = "OWNER"
                it[joinedAt] = 1L
            }
            Posts.insert {
                it[id] = "p1"
                it[authorId] = "active-user"
                it[content] = "hi"
                it[createdAt] = 1L
            }
            PostComments.insert {
                it[id] = "cm1"
                it[postId] = "p1"
                it[authorId] = "active-user"
                it[content] = "yo"
                it[createdAt] = 2L
            }
            PushTokens.insert {
                it[token] = "tok-active"
                it[userId] = "active-user"
                it[deviceId] = "dev-1"
                it[platform] = "android"
                it[updatedAt] = 3L
            }
            Reports.insert {
                it[id] = "rep-1"
                it[reporterId] = "active-user"
                it[targetType] = "USER"
                it[targetId] = "banned-user"
                it[reason] = "spam"
                it[createdAt] = 4L
            }
        }
        seedMessage("m1", "c1", "active-user", "DATA", 5L, MessagingV2RecordClass.MESSAGE)
        seedMessage("e1", "c1", "active-user", "EVENT", 6L, MessagingV2RecordClass.EVENT)

        assertEquals(listOf("active-user", "banned-user"), repo.listUsers(10, 0, search = null, status = null).map { it.id })
        assertEquals(listOf("active-user"), repo.listUsers(10, 0, search = null, status = "active").map { it.id })
        assertEquals(listOf("banned-user"), repo.listUsers(10, 0, search = null, status = "banned").map { it.id })
        assertEquals(listOf("deleted-user"), repo.listUsers(10, 0, search = null, status = "deleted").map { it.id })
        assertEquals(listOf("active-user"), repo.listUsers(10, 0, search = null, status = "online").map { it.id })
        assertEquals(listOf("deleted-user"), repo.listUsers(10, 0, search = "deleted_", status = null).map { it.id })
        assertEquals(listOf("active-user"), repo.listUsers(10, 0, search = "_100%", status = null).map { it.id })

        assertNull(repo.getUserAdmin("missing-user"))
        assertEquals("active-user", repo.getUserAdmin("active-user")?.id)
        assertNull(repo.getUserDetail("missing-user"))
        val detail = repo.getUserDetail("active-user")
        assertNotNull(detail)
        assertEquals(1L, detail.messageCount)
        assertEquals(1L, detail.postCount)
        assertEquals(1L, detail.commentCount)
        assertEquals(1L, detail.chatCount)
        assertEquals(1L, detail.pushTokenCount)
        assertEquals(1L, detail.reportCount)
    }

    private fun seedUser(
        id: String,
        name: String = "user-$id",
        email: String = "$id@example.com",
        isOnline: Boolean = false,
        suspendedUntil: Long = 0L,
        deletedAt: Long? = null,
        lastSeen: Long = 100L,
    ) {
        transaction {
            Users.insert {
                it[Users.id] = id
                it[Users.name] = name
                it[Users.email] = email
                it[Users.passwordHash] = "x"
                it[Users.isOnline] = isOnline
                it[Users.suspendedUntil] = suspendedUntil
                it[Users.deletedAt] = deletedAt
                it[Users.lastSeen] = lastSeen
            }
        }
    }

    private fun seedChat(
        id: String,
        isGroup: Boolean,
        chatType: String,
        groupName: String?,
        groupAvatar: String? = null,
        memberRevision: Long = 0L,
    ) {
        transaction {
            Chats.insert {
                it[Chats.id] = id
                it[Chats.isGroup] = isGroup
                it[Chats.chatType] = chatType
                it[Chats.groupName] = groupName
                it[Chats.groupAvatar] = groupAvatar
                it[Chats.memberRevision] = memberRevision
            }
        }
    }

    private fun seedMessage(
        id: String,
        chatId: String,
        senderId: String,
        kind: String,
        serverTimestamp: Long,
        recordClass: String,
    ) {
        transaction {
            MessagingV2Messages.insert {
                it[MessagingV2Messages.id] = id
                it[MessagingV2Messages.conversationId] = chatId
                it[MessagingV2Messages.senderUserId] = senderId
                it[MessagingV2Messages.senderDeviceId] = 1
                it[MessagingV2Messages.kind] = kind
                it[MessagingV2Messages.clientTimestamp] = 1L
                it[MessagingV2Messages.serverTimestamp] = serverTimestamp
                it[MessagingV2Messages.recordClass] = recordClass
                it[MessagingV2Messages.requestDigest] = id.padEnd(64, 'd').take(64)
            }
        }
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
