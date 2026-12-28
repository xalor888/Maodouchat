package com.maodouchat.server

import com.maodouchat.server.db.ChannelDiscussionLinks
import com.maodouchat.server.db.ChannelMessageViews
import com.maodouchat.server.db.ChannelPostComments
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.ServiceMessageReactions
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.StarMessages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.repository.ChannelStatisticsRepository
import com.maodouchat.server.repository.ChannelStatisticsResult
import com.maodouchat.server.repository.ChannelStatsTopPostResponse
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.DatabaseConfig
import org.jetbrains.exposed.sql.SqlLogger
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.statements.StatementContext
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import java.sql.DriverManager
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("postgres")
class PostgresChannelStatisticsAggregationTest {

    private class SqlCapture : SqlLogger {
        val statements = mutableListOf<String>()
        override fun log(context: StatementContext, transaction: Transaction) {
            statements += context.sql(transaction)
        }
    }

    private fun withScopedSchema(block: (SqlCapture) -> Unit) {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        val schema = "maodou_ch_stats_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE SCHEMA \"$schema\"")
            }
        }
        try {
            val scopedUrl = baseUrl + (if ('?' in baseUrl) "&" else "?") + "currentSchema=$schema"
            val capture = SqlCapture()
            Database.connect(
                scopedUrl,
                driver = "org.postgresql.Driver",
                databaseConfig = DatabaseConfig { sqlLogger = capture },
            )
            initDatabase()
            block(capture)
        } finally {
            DriverManager.getConnection(baseUrl).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE")
                }
            }
        }
    }

    private fun insertV2Message(
        messageId: String,
        chatId: String,
        senderId: String,
        kind: String,
        recordClass: String,
        timestamp: Long,
    ) {
        MessagingV2Messages.insert {
            it[id] = messageId
            it[conversationId] = chatId
            it[senderUserId] = senderId
            it[senderDeviceId] = 1
            it[MessagingV2Messages.kind] = kind
            it[MessagingV2Messages.recordClass] = recordClass
            it[clientTimestamp] = timestamp
            it[serverTimestamp] = timestamp
            it[requestDigest] = messageId.padEnd(64, 'c').take(64)
        }
    }

    @Test
    fun `postgres executes SQL aggregations with COLLATE C tie-breaking and bounded queries`() = withScopedSchema { capture ->
        val dayMs = 86_400_000L
        val nowMs = Instant.parse("2026-11-02T05:30:00Z").toEpochMilli()
        transaction {
            listOf("u1", "u2", "u3", "u4").forEach { userId ->
                Users.insert {
                    it[id] = userId
                    it[name] = userId
                    it[email] = "$userId@test.local"
                    it[passwordHash] = "hash"
                }
            }
            Chats.insert {
                it[id] = "ch_pg_main"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "PG Main"
            }
            Chats.insert {
                it[id] = "ch_pg_empty"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "PG Empty"
            }
            Chats.insert {
                it[id] = "ch_pg_zero"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "PG Zero"
            }
            Chats.insert {
                it[id] = "ch_pg_grp"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "PG Group"
            }
            ChatParticipants.insert {
                it[chatId] = "ch_pg_main"
                it[userId] = "u1"
                it[role] = "OWNER"
                it[joinedAt] = nowMs
            }
            ChatParticipants.insert {
                it[chatId] = "ch_pg_main"
                it[userId] = "u2"
                it[role] = "ADMIN"
                it[joinedAt] = nowMs
            }
            ChatParticipants.insert {
                it[chatId] = "ch_pg_main"
                it[userId] = "u3"
                it[role] = "MEMBER"
                it[joinedAt] = nowMs
            }
            ChatParticipants.insert {
                it[chatId] = "ch_pg_empty"
                it[userId] = "u1"
                it[role] = "OWNER"
                it[joinedAt] = nowMs
            }
            ChatParticipants.insert {
                it[chatId] = "ch_pg_zero"
                it[userId] = "u1"
                it[role] = "OWNER"
                it[joinedAt] = nowMs
            }
            ChannelDiscussionLinks.insert {
                it[channelId] = "ch_pg_main"
                it[groupId] = "ch_pg_grp"
                it[boundBy] = "u1"
                it[boundAt] = nowMs
            }

            val tieTs = nowMs - 1_000L
            insertV2Message("post_a", "ch_pg_main", "u1", "DATA", "MESSAGE", tieTs)
            insertV2Message("post_B", "ch_pg_main", "u1", "DATA", "MESSAGE", tieTs)
            insertV2Message("post-z", "ch_pg_main", "u1", "DATA", "MESSAGE", tieTs)
            insertV2Message("post_old_dual", "ch_pg_main", "u1", "SERVICE", "MESSAGE", nowMs - 9 * dayMs)
            ServiceMessages.insert {
                it[id] = "post_old_dual"
                it[chatId] = "ch_pg_main"
                it[senderId] = "u1"
                it[content] = "PG_PLAIN_SECRET"
                it[type] = "TEXT"
                it[timestamp] = nowMs - 2 * dayMs
            }
            ServiceMessages.insert {
                it[id] = "post_legacy"
                it[chatId] = "ch_pg_main"
                it[senderId] = "u1"
                it[content] = "PG_LEGACY_SECRET"
                it[type] = "TEXT"
                it[timestamp] = nowMs - 20 * dayMs
            }
            insertV2Message("post_event_shadow", "ch_pg_main", "u1", "SERVICE", "EVENT", nowMs - 25 * dayMs)
            ServiceMessages.insert {
                it[id] = "post_event_shadow"
                it[chatId] = "ch_pg_main"
                it[senderId] = "u1"
                it[content] = "PG_SHADOW"
                it[type] = "TEXT"
                it[timestamp] = nowMs - 3 * dayMs
            }
            insertV2Message("post_deleted", "ch_pg_main", "u1", "SERVICE", "MESSAGE", nowMs - 500L)
            ServiceMessages.insert {
                it[id] = "post_deleted"
                it[chatId] = "ch_pg_main"
                it[senderId] = "u1"
                it[content] = "PG_DELETED"
                it[type] = "TEXT"
                it[timestamp] = nowMs - 50 * dayMs
                it[deletedAt] = nowMs - 49 * dayMs
            }
            insertV2Message("post_sk_dist", "ch_pg_main", "u1", "SERVICE", "MESSAGE", nowMs - 500L)
            ServiceMessages.insert {
                it[id] = "post_sk_dist"
                it[chatId] = "ch_pg_main"
                it[senderId] = "u1"
                it[content] = "PG_SK_DIST"
                it[type] = "\tsk_dist\r\n"
                it[timestamp] = nowMs - 500L
            }
            insertV2Message("   ", "ch_pg_main", "u1", "DATA", "MESSAGE", nowMs)
            MessagingV2Envelopes.insert {
                it[id] = "pg_env"
                it[messageId] = "post_a"
                it[recipientUserId] = "u2"
                it[recipientDeviceId] = 1
                it[ciphertextType] = "SENDER_KEY"
                it[ciphertext] = "PG_CIPHERTEXT_SECRET"
                it[serverTimestamp] = tieTs
            }
            StarMessages.insert {
                it[userId] = "u1"
                it[messageId] = "post_a"
                it[starredAt] = nowMs
            }
            ServiceMessageReactions.insert {
                it[messageId] = "post_old_dual"
                it[botUserId] = "u1"
                it[emoji] = "🔥"
                it[reactedAt] = nowMs
            }
            ChannelPostComments.insert {
                it[id] = "pg_cmt"
                it[channelId] = "ch_pg_main"
                it[postId] = "post_a"
                it[authorId] = "u1"
                it[content] = "PG_COMMENT_SECRET"
                it[createdAt] = nowMs
            }

            listOf("post_a", "post_B", "post-z").forEach { messageId ->
                ChannelMessageViews.insert {
                    it[chatId] = "ch_pg_main"
                    it[ChannelMessageViews.messageId] = messageId
                    it[viewerId] = "u1"
                    it[viewedAt] = nowMs
                }
            }
            ChannelMessageViews.insert {
                it[chatId] = "ch_pg_main"
                it[messageId] = "post_deleted"
                it[viewerId] = "u1"
                it[viewedAt] = nowMs
            }
            insertV2Message("zero_1", "ch_pg_zero", "u1", "DATA", "MESSAGE", tieTs)
            insertV2Message("zero_2", "ch_pg_zero", "u1", "DATA", "MESSAGE", tieTs - 1_000L)
            ChannelMessageViews.insert {
                it[chatId] = "ch_pg_zero"
                it[messageId] = "zero_orphan"
                it[viewerId] = "u1"
                it[viewedAt] = nowMs
            }
        }

        val repo = ChannelStatisticsRepository()
        val nyZone = ZoneId.of("America/New_York")
        capture.statements.clear()
        val stats = runBlocking {
            (repo.getStats("ch_pg_main", "u3", nyZone, nowMs) as ChannelStatisticsResult.Ok).stats
        }
        assertEquals(3, stats.subscriberCount)
        assertEquals(2, stats.adminCount)
        assertTrue(stats.discussionBound)
        assertEquals(6, stats.totalPosts)
        assertEquals(4, stats.postsLast7Days)
        assertEquals(1, stats.postsPrevious7Days)
        assertEquals(6, stats.postsLast30Days)
        assertEquals(300, stats.postTrendPercent)
        assertEquals(3L, stats.totalViews)
        assertEquals(1L, stats.maxViews)
        assertEquals(
            listOf(
                ChannelStatsTopPostResponse("post_a", nowMs - 1_000L, 1L),
                ChannelStatsTopPostResponse("post_B", nowMs - 1_000L, 1L),
                ChannelStatsTopPostResponse("post-z", nowMs - 1_000L, 1L),
                ChannelStatsTopPostResponse("post_event_shadow", nowMs - 3 * dayMs, 0L),
                ChannelStatsTopPostResponse("post_old_dual", nowMs - 9 * dayMs, 0L),
            ),
            stats.topPosts,
        )
        assertEquals(8, capture.statements.size, "partial-view PG statements=${capture.statements}")
        assertTrue(capture.statements.any { it.contains("COLLATE \"C\" DESC") })
        assertTrue(capture.statements.none { it.contains("messaging_v2_envelopes", ignoreCase = true) })
        assertTrue(capture.statements.none { it.contains("content", ignoreCase = true) })
        assertTrue(capture.statements.none { it.contains("star_messages", ignoreCase = true) })
        assertTrue(capture.statements.none { it.contains("service_message_reactions", ignoreCase = true) })
        assertTrue(capture.statements.none { it.contains("channel_post_comments", ignoreCase = true) })

        capture.statements.clear()
        val zeroStats = runBlocking {
            (repo.getStats("ch_pg_zero", "u1", nyZone, nowMs) as ChannelStatisticsResult.Ok).stats
        }
        assertEquals(2, zeroStats.totalPosts)
        assertEquals(0L, zeroStats.totalViews)
        assertEquals(0L, zeroStats.maxViews)
        assertEquals(0L, zeroStats.averageViewsPerPost)
        assertEquals(0.0, zeroStats.reachPercent)
        assertFalse(capture.statements.last().contains("channel_message_views", ignoreCase = true))
        assertEquals(7, capture.statements.size)

        capture.statements.clear()
        val emptyStats = runBlocking {
            (repo.getStats("ch_pg_empty", "u1", nyZone, nowMs) as ChannelStatisticsResult.Ok).stats
        }
        assertEquals(0, emptyStats.totalPosts)
        assertNull(emptyStats.maxViews)
        assertEquals(5, capture.statements.size)
        assertTrue(capture.statements.none { it.contains("channel_message_views", ignoreCase = true) })
    }
}
