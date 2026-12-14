package com.maodouchat.server

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.GroupInvitations
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.DeviceTarget
import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.messaging.v2.OutboundEnvelope
import com.maodouchat.server.messaging.v2.SendMessageV2Command
import com.maodouchat.server.repository.GroupInvitationRepository
import com.maodouchat.server.repository.GroupProfileRepository
import com.maodouchat.server.repository.StarMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.accept
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.repository.dissolveGroup
import com.maodouchat.server.repository.inviteMembers
import com.maodouchat.server.service.UploadSessionService
import com.maodouchat.server.service.createUploadSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.SQLException
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import kotlin.test.assertTrue

/**
 * P1-SRV-06（S5 C-09）：服务端事务锁序并发对压测试。
 *
 * 为什么需要：三处跨表 AB-BA 锁反转（Upload↔MessageAdmission、Star↔删会话、
 * 接受邀请↔发起邀请）此前只在静态通读中确认，没有真实 PostgreSQL 并发证据。
 * H2 的锁行为与 PG 不同（READ COMMITTED 重取语义、死锁检测时序），不能替代。
 *
 * 每条用例都在隔离 schema 上跑，先断言确实连的是 PostgreSQL，
 * 再用 CyclicBarrier 让两个事务同时进入相反入口交叉持锁：
 * - 修复前：两事务各持一把锁再等对方的锁，PG 检测到循环等待抛 40P01；
 * - 修复后：两事务按同一全局锁序加锁，先到者阻塞后到者，无死锁。
 *
 * 另设一条对照用例，用裸事务按**反转**锁序交叉持锁，断言 PG 确实抛 40P01——
 * 证明本测试环境的死锁检测有效，主用例的「无死锁」不是假绿。
 */
@Tag("postgres")
class PostgresLockOrderConcurrencyTest {

    private fun postgresBaseUrl(): String {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        return baseUrl
    }

    private fun assertReallyOnPostgres() {
        val product = transaction {
            exec("SELECT version()") { rs -> if (rs.next()) rs.getString(1) else "" } ?: ""
        }
        assertTrue(product.contains("PostgreSQL"), "这条并发用例必须跑在 PostgreSQL 上，实际是：$product")
    }

    private fun runInIsolation(body: suspend (String) -> Unit) = runBlocking {
        val schema = "maodou_it_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_it_[a-f0-9]{12}$")))
        DriverManager.getConnection(postgresBaseUrl()).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = postgresBaseUrl() + if ('?' in postgresBaseUrl()) "&currentSchema=$schema" else "?currentSchema=$schema"
        try {
            Database.connect(scopedUrl, driver = "org.postgresql.Driver")
            initDatabase()
            body(scopedUrl)
        } finally {
            DriverManager.getConnection(postgresBaseUrl()).use { connection ->
                connection.createStatement().use { it.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE") }
            }
        }
    }

    /** 种子：u1/u2 各一台已确认设备，群聊含 u1(OWNER)+u2(MEMBER)，memberRevision=7。 */
    private fun seedGroupWithDevices(chatId: String) {
        UserRepository().createDefaultUsers()
        transaction {
            listOf("u1" to 1, "u2" to 1).forEach { (userId, deviceId) ->
                SignalDevices.insert {
                    it[SignalDevices.userId] = userId
                    it[SignalDevices.deviceId] = deviceId
                    it[deviceName] = "$userId-$deviceId"
                    it[status] = "CONFIRMED"
                    it[confirmedAt] = 1L
                    it[confirmedByDeviceId] = deviceId
                    it[createdAt] = 1L
                    it[lastSeenAt] = 1L
                }
                listOf("identity_key", "registration_id", "signed_pre_key", "signed_pre_key_signature")
                    .forEach { keyType ->
                        SignalKeys.insert {
                            it[SignalKeys.id] = "$userId-$deviceId-$keyType"
                            it[SignalKeys.userId] = userId
                            it[SignalKeys.deviceId] = deviceId
                            it[SignalKeys.keyType] = keyType
                            it[keyData] = "x"
                            it[createdAt] = 1L
                        }
                    }
            }
            Chats.insert {
                it[Chats.id] = chatId
                it[isGroup] = true
                it[chatType] = "GROUP"
                it[groupName] = "Lock order test"
                it[memberRevision] = 7L
            }
            listOf("u1" to "OWNER", "u2" to "MEMBER").forEach { (userId, role) ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = userId
                    it[ChatParticipants.role] = role
                    it[ChatParticipants.joinedAt] = 1L
                }
            }
        }
    }

    /** 构造一条群消息命令：发件人 u1/d1，信封恰好覆盖 u2/d1（策略要求精确匹配）。 */
    private fun groupCommand(chatId: String, messageId: String) = SendMessageV2Command(
        id = messageId,
        conversationId = chatId,
        senderUserId = "u1",
        senderDeviceId = 1,
        kind = "DATA",
        clientTimestamp = 9_000L,
        groupRevision = 7L,
        envelopes = listOf(
            OutboundEnvelope(DeviceTarget("u2", 1), "TEXT", "cipher-for-u2d1"),
        ),
    )

    /**
     * 热点 1：上传会话创建（Users→Chats→Participants）vs 消息准入（修复后 Users→Chats→Participants→Messages）。
     * 修复前消息准入先锁 Chats 再锁 Users，与上传的 Users→Chats 形成 AB-BA。
     */
    @Test
    fun `upload session creation and message admission do not deadlock on crossed entry`() =
        runInIsolation { _ ->
            assertReallyOnPostgres()
            val chatId = "it-lock-upload"
            seedGroupWithDevices(chatId)
            val uploadService = UploadSessionService()
            val repository = MessagingV2Repository()
            val barrier = CyclicBarrier(2)

            val results = withContext(Dispatchers.IO) {
                listOf(
                    async(Dispatchers.IO) {
                        barrier.await()
                        uploadService.createUploadSession(
                            id = "att-1",
                            chatId = chatId,
                            uploaderId = "u1",
                            pendingMessageId = "pending-msg-1",
                            sha256 = "a".repeat(64),
                            cipherSize = 1024L,
                            expiresAt = System.currentTimeMillis() + 60_000,
                            maxUserBytes = 10_000_000L,
                        )
                    },
                    async(Dispatchers.IO) {
                        barrier.await()
                        repository.send(groupCommand(chatId, "msg-1"))
                    },
                ).awaitAll()
            }

            // 两条入口都必须完成（返回结果或抛业务异常），不得抛串行化失败。
            assertTrue(results[0] != null, "createUploadSession 必须返回会话")
            val sendResult = results[1] as com.maodouchat.server.messaging.v2.SendMessageV2Result
            assertTrue(sendResult.messageId == "msg-1", "send 必须返回消息结果")
        }

    /**
     * 热点 2：收藏切换（修复后 Chats→Messages）vs 删会话（Chats→Messages）。
     * 修复前 toggleStar 先锁 Messages 再锁 Chats，与删会话的 Chats→Messages 形成 AB-BA。
     */
    @Test
    fun `star toggle and conversation deletion do not deadlock on crossed entry`() =
        runInIsolation { _ ->
            assertReallyOnPostgres()
            val chatId = "it-lock-star"
            seedGroupWithDevices(chatId)
            transaction {
                MessagingV2Messages.insert {
                    it[MessagingV2Messages.id] = "msg-star-1"
                    it[conversationId] = chatId
                    it[senderUserId] = "u1"
                    it[senderDeviceId] = 1
                    it[kind] = "DATA"
                    it[recordClass] = "MESSAGE"
                    it[groupRevision] = 7L
                    it[clientTimestamp] = 9_000L
                    it[serverTimestamp] = 9_000L
                    it[requestDigest] = "digest"
                }
            }
            val starRepo = StarMessageRepository()
            val profileRepo = GroupProfileRepository()
            val barrier = CyclicBarrier(2)

            val results = withContext(Dispatchers.IO) {
                listOf(
                    async(Dispatchers.IO) {
                        barrier.await()
                        starRepo.toggleStar("u1", "msg-star-1")
                    },
                    async(Dispatchers.IO) {
                        barrier.await()
                        profileRepo.dissolveGroup(chatId, "u1")
                    },
                ).awaitAll()
            }

            // toggleStar 返回 true/false/null 均可（业务结果），不得抛串行化失败。
            assertTrue(results[0] == null || results[0] is Boolean, "toggleStar 必须正常返回")
            assertTrue(results[1] != null, "dissolveGroup 必须返回结果")
        }

    /**
     * 热点 3：接受邀请（修复后 Users→Chats→Invitations）vs 发起邀请（Users→Chats→Invitations）。
     * 修复前 accept 先锁 Invitations 再锁 Users，与 inviteMembers 的 Users→Chats→Invitations 形成 AB-BA。
     */
    @Test
    fun `invite accept and invite issuing do not deadlock on crossed entry`() =
        runInIsolation { _ ->
            assertReallyOnPostgres()
            val chatId = "it-lock-invite"
            seedGroupWithDevices(chatId)
            val inviteId = "gi-test-1"
            transaction {
                GroupInvitations.insert {
                    it[GroupInvitations.id] = inviteId
                    it[GroupInvitations.chatId] = chatId
                    it[GroupInvitations.userId] = "u1"
                    it[inviterId] = "u2"
                    it[status] = "PENDING"
                    it[createdAt] = 1L
                    it[updatedAt] = 1L
                }
            }
            val invitationRepo = GroupInvitationRepository()
            val barrier = CyclicBarrier(2)

            val results = withContext(Dispatchers.IO) {
                listOf(
                    async(Dispatchers.IO) {
                        barrier.await()
                        invitationRepo.accept(inviteId, "u1", 500)
                    },
                    async(Dispatchers.IO) {
                        barrier.await()
                        invitationRepo.inviteMembers(chatId, "u2", listOf("u1"), 500)
                    },
                ).awaitAll()
            }

            // 两条入口都必须完成（返回结果或抛业务异常），不得抛串行化失败。
            assertTrue(results[0] != null, "accept 必须返回结果")
            assertTrue(results[1] != null, "inviteMembers 必须返回结果")
        }

    /**
     * 对照用例：用裸事务按**反转**锁序交叉持锁，断言 PG 确实抛 40P01。
     * 证明本测试环境的死锁检测有效——主用例的「无死锁」不是假绿。
     */
    @Test
    fun `reversed lock order produces deadlock on postgresql`() =
        runInIsolation { scopedUrl ->
            assertReallyOnPostgres()
            transaction {
                Users.insert {
                    it[Users.id] = "u1"
                    it[name] = "test"
                    it[email] = "t@example.com"
                    it[passwordHash] = "x"
                }
                Chats.insert {
                    it[Chats.id] = "chat-rev"
                    it[isGroup] = true
                    it[chatType] = "GROUP"
                    it[groupName] = "rev"
                    it[memberRevision] = 1L
                }
            }
            // 用原生 JDBC 而非 Exposed transaction：Exposed 会把 PG 的
            // PSQLException 包装成 ExposedSQLException 并在事务管理器内部吞掉，
            // 原生 JDBC 的 SELECT ... FOR UPDATE 在死锁时直接抛 SQLException(40P01)。
            val jdbcUrl = scopedUrl
            val barrier = CyclicBarrier(2)
            val errors = java.util.concurrent.ConcurrentHashMap.newKeySet<Throwable>()
            val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
            try {
                val future1 = executor.submit {
                    try {
                        barrier.await()
                        DriverManager.getConnection(jdbcUrl).use { conn ->
                            conn.autoCommit = false
                            conn.createStatement().use { stmt ->
                                stmt.executeQuery("SELECT id FROM users WHERE id = 'u1' FOR UPDATE")
                                Thread.sleep(300)
                                stmt.executeQuery("SELECT id FROM chats WHERE id = 'chat-rev' FOR UPDATE")
                            }
                            conn.commit()
                        }
                    } catch (e: Throwable) {
                        errors.add(e)
                    }
                }
                val future2 = executor.submit {
                    try {
                        barrier.await()
                        DriverManager.getConnection(jdbcUrl).use { conn ->
                            conn.autoCommit = false
                            conn.createStatement().use { stmt ->
                                stmt.executeQuery("SELECT id FROM chats WHERE id = 'chat-rev' FOR UPDATE")
                                Thread.sleep(300)
                                stmt.executeQuery("SELECT id FROM users WHERE id = 'u1' FOR UPDATE")
                            }
                            conn.commit()
                        }
                    } catch (e: Throwable) {
                        errors.add(e)
                    }
                }
                future1.get(30, java.util.concurrent.TimeUnit.SECONDS)
                future2.get(30, java.util.concurrent.TimeUnit.SECONDS)
            } finally {
                executor.shutdownNow()
            }

            // 反转锁序必须产生死锁：至少一个事务抛 SQLException 且 sqlState 为 40P01。
            val deadlock = errors.filterIsInstance<SQLException>().firstOrNull { it.sqlState == "40P01" }
                ?: errors.firstOrNull { it.message?.contains("deadlock", ignoreCase = true) == true }
            assertTrue(deadlock != null, "反转锁序必须触发 PG 死锁（40P01），实际错误：$errors")
        }
}
