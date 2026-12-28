package com.maodouchat.server.repository

import com.maodouchat.server.db.ChannelMessageViews
import com.maodouchat.server.db.ChannelPostComments
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChatType
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ChannelStatisticsRepositoryTest {
    private var database: Database? = null

    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun setupDb() {
        database = Database.connect(
            "jdbc:h2:mem:channel-statistics-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
        initDatabase()
        transaction {
            listOf("u1", "u2", "u3").forEach { userId ->
                Users.insert {
                    it[id] = userId
                    it[name] = userId
                    it[email] = "$userId@test.local"
                    it[passwordHash] = "x"
                }
            }
            Chats.insert {
                it[id] = "ch_stats"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Stats"
            }
            ChatParticipants.insert {
                it[chatId] = "ch_stats"
                it[userId] = "u1"
                it[joinedAt] = 1L
                it[role] = "OWNER"
            }
            ChatParticipants.insert {
                it[chatId] = "ch_stats"
                it[userId] = "u2"
                it[joinedAt] = 1L
                it[role] = "MEMBER"
            }
            Chats.insert {
                it[id] = "g_plain"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "Plain"
            }
            ChatParticipants.insert {
                it[chatId] = "g_plain"
                it[userId] = "u1"
                it[joinedAt] = 1L
                it[role] = "OWNER"
            }
            insertPost("m1", now - day)
            insertPost("m2", now - 8 * day)
            insertPost("m3", now - 20 * day)
            insertPost("m4", now - 40 * day)
            insertPost("m_event", now - day, recordClass = MessagingV2RecordClass.EVENT)
            insertPost("m_service", now - day, kind = "SERVICE")
            listOf("v1", "v2").forEach { viewer ->
                insertView("m1", viewer)
            }
            insertView("m2", "v1")
            insertView("m4", "v1")
            insertComment("c1", "m1", deletedAt = null)
            insertComment("c2", "m1", deletedAt = null)
            insertComment("c3", "m2", deletedAt = null)
            insertComment("c4", "m4", deletedAt = null)
            insertComment("c_deleted", "m1", deletedAt = now)
        }
    }

    private fun insertPost(
        id: String,
        timestamp: Long,
        kind: String = "DATA",
        recordClass: String = MessagingV2RecordClass.MESSAGE,
    ) {
        MessagingV2Messages.insert {
            it[MessagingV2Messages.id] = id
            it[conversationId] = "ch_stats"
            it[senderUserId] = "u1"
            it[senderDeviceId] = 1
            it[MessagingV2Messages.kind] = kind
            it[MessagingV2Messages.recordClass] = recordClass
            it[clientTimestamp] = timestamp
            it[serverTimestamp] = timestamp
            it[requestDigest] = id.padEnd(64, '0').take(64)
        }
    }

    private fun insertView(messageId: String, viewerId: String) {
        ChannelMessageViews.insert {
            it[chatId] = "ch_stats"
            it[ChannelMessageViews.messageId] = messageId
            it[ChannelMessageViews.viewerId] = viewerId
            it[viewedAt] = now
        }
    }

    private fun insertComment(id: String, postId: String, deletedAt: Long?) {
        ChannelPostComments.insert {
            it[ChannelPostComments.id] = id
            it[channelId] = "ch_stats"
            it[ChannelPostComments.postId] = postId
            it[authorId] = "u1"
            it[content] = "comment $id"
            it[createdAt] = now
            it[ChannelPostComments.deletedAt] = deletedAt
            it[editedAt] = null
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let(TransactionManager::closeAndUnregister)
        database = null
    }

    @Test
    fun `aggregates transport posts views comments and latest per-post counts`() = runBlocking {
        setupDb()
        val result = ChannelStatisticsRepository().get("ch_stats", "u1", nowMs = now, latestPostLimit = 2)
        val stats = assertIs<ChannelStatisticsGetResult.Ok>(result).statistics

        assertEquals("ch_stats", stats.channelId)
        assertEquals(4, stats.totalPosts)
        assertEquals(1, stats.postsLast7Days)
        assertEquals(1, stats.postsPrevious7Days)
        assertEquals(3, stats.postsLast30Days)
        assertEquals(4L, stats.totalViews)
        assertEquals(3, stats.postsWithViews)
        assertEquals(1L, stats.averageViewsPerPost)
        assertEquals(2L, stats.maxViews)
        assertEquals(4, stats.totalComments)
        assertEquals(2, stats.subscriberCount)
        assertEquals(mapOf("m1" to 2L, "m2" to 1L), stats.viewCountsByMessageId)
        assertEquals(mapOf("m1" to 2, "m2" to 1), stats.commentCountsByMessageId)
        assertEquals(now, stats.generatedAtMs)
    }

    @Test
    fun `permissions and channel type are checked without leaking channel metadata`() = runBlocking {
        setupDb()
        val repo = ChannelStatisticsRepository()

        assertEquals(ChannelStatisticsGetResult.ChannelNotFound, repo.get("missing", "u1", nowMs = now))
        assertEquals(ChannelStatisticsGetResult.NotMember, repo.get("ch_stats", "u3", nowMs = now))
        assertEquals(ChannelStatisticsGetResult.NotAChannel, repo.get("g_plain", "u1", nowMs = now))
        assertNull(ChannelStatisticsGetResult.NotMember.statisticsOrNull())
    }

    private fun ChannelStatisticsGetResult.statisticsOrNull() =
        (this as? ChannelStatisticsGetResult.Ok)?.statistics

    private companion object {
        val counter = AtomicInteger()
    }
}
