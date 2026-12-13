package com.maodouchat.server

import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.listForUser
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 冻结「服务端不得为人类消息派生 preview / unread」这条不变量。
 *
 * 背景：`/api/chats` 恒返回 `lastMessage=""`、`unreadCount=0`，曾被当成 bug 立项
 * （md-server-loop 第 1 轮起点）。实际是 E2EE 的**设计结果**，不是缺陷：
 *
 * - 人类 V2 正文只以每设备密文落在 `messaging_v2_envelopes.ciphertext`，服务端**解不开**，
 *   因此没有任何「预览文本」可填；任何填入都只能是明文副本，直接违反
 *   `ServerPlaintextSweepTest#human v2 payload stays inside its own envelope` 守住的不变量。
 * - 「已读」在服务端没有持久水位：读回执是加密 EVENT（`READ_RECEIPT`），
 *   且仅在打开会话时发送；服务端无法据此算出可信的 per-user 未读数。
 *
 * 所以 preview / unread 由**客户端本地时间线**派生（见 `docs/messaging-v2-architecture.md`
 * 的 Retired Surfaces）。本用例把这条结论变成会失败的东西，防止后人再把「恒为空」
 * 当 bug 去「修」成明文预览或伪造未读。
 *
 * 非空洞证明：`lastMessageTime` 必须反映最新人类消息时间——说明查询确实看得到这些行，
 * `lastMessage`/`unreadCount` 的空零是**刻意**的，而不是「查不到数据」。
 */
class ChatListServerDerivedPreviewInvariantTest {

    private var database: Database? = null

    private val dbUrl =
        "jdbc:h2:mem:chatlist-preview-invariant-${kotlin.random.Random.nextInt(1_000_000)}-" +
            "${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    private fun setupDb() {
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("u1", "u2").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@test.local"
                    it[Users.passwordHash] = "x"
                }
            }
        }
    }

    @Test
    fun `server must not synthesize preview or unread for human messages`() {
        setupDb()
        val chatId = ConversationCreationRepository().create(participantIds = listOf("u1", "u2")).id
        val base = System.currentTimeMillis() - 30_000L
        val newest = base + 2_000L
        transaction {
            listOf(base, base + 1_000L, newest).forEachIndexed { index, ts ->
                insertMessagingV2MessageFixture(
                    messageId = "m_human_$index",
                    conversationId = chatId,
                    senderUserId = "u2",
                    timestamp = ts,
                )
            }
            insertMessagingV2MessageFixture(
                messageId = "m_sk_internal",
                conversationId = chatId,
                senderUserId = "u2",
                timestamp = newest + 5_000L,
                kind = "INTERNAL",
                recordClass = MessagingV2RecordClass.INTERNAL,
            )
        }

        val listed = runBlocking { ConversationQueryRepository().listForUser("u1") }.single()
        // 非空洞：查询确实看到了人类消息行（否则下面两条断言毫无意义）。
        assertEquals(newest, listed.lastMessageTime, "会话尾部时间必须反映最新人类消息")
        assertEquals("", listed.lastMessage, "服务端解不开人类密文，不得为人类消息填任何预览")
        assertEquals("TEXT", listed.lastMessageType)
        assertEquals(0, listed.unreadCount, "服务端没有可信已读水位，不得伪造未读数")

        val byId = runBlocking { ConversationQueryRepository().getById(chatId, viewerId = "u1") }!!
        assertEquals(newest, byId.lastMessageTime)
        assertEquals("", byId.lastMessage)
        assertEquals(0, byId.unreadCount)
    }
}
