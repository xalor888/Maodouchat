package com.maodouchat.server

import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.service.OperationsQueryService
import com.maodouchat.server.service.storage
import java.sql.DriverManager
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.DatabaseConfig
import org.jetbrains.exposed.sql.SqlLogger
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.statements.StatementContext
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 管理存储统计必须在 SQL 层聚合，不能把附件整表读进内存。 */
@Tag("postgres")
class PostgresStorageAggregationTest {

    private class SqlCapture : SqlLogger {
        val statements = mutableListOf<String>()
        override fun log(context: StatementContext, transaction: Transaction) {
            statements += context.sql(transaction)
        }
    }

    private fun scopedDatabaseUrl(): String {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        val schema = "maodou_storage_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        return baseUrl + (if ('?' in baseUrl) "&" else "?") + "currentSchema=$schema"
    }

    @Test
    fun `storage uses SQL aggregates instead of loading attachment rows`() {
        val capture = SqlCapture()
        Database.connect(
            scopedDatabaseUrl(),
            driver = "org.postgresql.Driver",
            databaseConfig = DatabaseConfig { sqlLogger = capture },
        )
        initDatabase()
        transaction {
            listOf("u1", "u2").forEach { userId ->
                Users.insert {
                    it[id] = userId
                    it[name] = userId
                    it[email] = "$userId@test.local"
                    it[passwordHash] = "x"
                }
            }
            Chats.insert {
                it[id] = "c1"
                it[chatType] = "DIRECT"
            }
            fun attachment(id: String, uploader: String, size: Long, messageId: String?) {
                EncryptedAttachments.insert {
                    it[EncryptedAttachments.id] = id
                    it[chatId] = "c1"
                    it[uploaderId] = uploader
                    it[EncryptedAttachments.messageId] = messageId
                    it[cipherSha256] = "sha-$id"
                    it[cipherSize] = size
                    it[createdAt] = 1L
                    it[status] = "COMMITTED"
                }
            }
            attachment("a1", "u1", 60, "m1")
            attachment("a2", "u1", 30, null)
            attachment("a3", "u2", 50, "m2")
        }

        capture.statements.clear()
        val storage = runBlocking { OperationsQueryService.storage(quotaBytes = 100) }

        assertEquals(140L, storage.totalBytes)
        assertEquals(3L, storage.totalFiles)
        assertEquals(1L, storage.usersNearQuota)
        assertEquals(3, capture.statements.size, "应为 encrypted/orphan/per-user 三次聚合查询")
        assertTrue(
            capture.statements.all { sql -> sql.contains("SUM(", ignoreCase = true) || sql.contains("COUNT(", ignoreCase = true) },
            "不得回退成整表 SELECT：${capture.statements}",
        )
        assertTrue(
            capture.statements.any { it.contains("GROUP BY", ignoreCase = true) },
            "per-user 聚合必须走 GROUP BY：${capture.statements}",
        )
        assertTrue(
            capture.statements.none { it.contains("SELECT \"encrypted_attachments\".\"id\"", ignoreCase = true) },
            "不得把附件行整表取回内存：${capture.statements}",
        )
    }
}
