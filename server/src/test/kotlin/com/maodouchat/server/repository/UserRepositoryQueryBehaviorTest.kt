package com.maodouchat.server.repository

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.DirectChatPairs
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
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [UserRepository.getById]/[getPublicMe]/[getPublicById]/[shouldShowOnlineTo] 切到
 * `serverTransaction` 后的行为安全网：返回值语义与隐私口径必须逐字保持。
 */
class UserRepositoryQueryBehaviorTest {

    private var database: Database? = null
    private val repo = UserRepository()

    @BeforeTest
    fun setUp() {
        val url = "jdbc:h2:mem:user-query-${Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        database = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("target", "viewer", "friend", "stranger", "deleted").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@test.local"
                    it[Users.passwordHash] = "x"
                    it[lastSeen] = 123_456L
                }
            }
            Friendships.insert {
                it[userLowId] = "friend"
                it[userHighId] = "target"
                it[createdAt] = System.currentTimeMillis()
            }
            Users.update({ Users.id eq "deleted" }) { it[deletedAt] = System.currentTimeMillis() }
        }
    }

    @AfterTest
    fun tearDown() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `getById returns private profile and hides deleted or missing users`() = runBlocking {
        val target = repo.getById("target")
        assertNotNull(target)
        assertEquals("target@test.local", target.email, "/api/users/me 是本人视图，必须保留 email")
        assertEquals(123_456L, target.lastSeen)
        assertNull(repo.getById("deleted"), "已注销用户不得被读出来")
        assertNull(repo.getById("missing"))
    }

    @Test
    fun `getPublicMe strips email but keeps exact lastSeen`() = runBlocking {
        val me = repo.getPublicMe("target")
        assertNotNull(me)
        assertEquals("", me.email, "/api/users/me/public 不得带 email")
        assertEquals(123_456L, me.lastSeen, "本人公开形态保留精确 lastSeen")
        assertNull(repo.getPublicMe("deleted"))
    }

    @Test
    fun `getPublicById hides blocked viewers and only reveals lastSeen to direct chat peers`() = runBlocking {
        // 无 1:1 会话时，公开资料不返回精确 lastSeen。
        val strangerView = repo.getPublicById("target", viewerId = "stranger")
        assertNotNull(strangerView)
        assertEquals("", strangerView.email)
        assertEquals(0L, strangerView.lastSeen)

        // 建立 1:1 会话后 lastSeen 可见。
        transaction {
            Chats.insert {
                it[Chats.id] = "chat-target-viewer"
                it[Chats.isGroup] = false
                it[Chats.chatType] = "DIRECT"
            }
            DirectChatPairs.insert {
                it[DirectChatPairs.pairKey] = "target:viewer"
                it[DirectChatPairs.chatId] = "chat-target-viewer"
                it[DirectChatPairs.createdAt] = System.currentTimeMillis()
            }
        }
        val peerView = repo.getPublicById("target", viewerId = "viewer")
        assertNotNull(peerView)
        assertEquals(123_456L, peerView.lastSeen, "存在 1:1 会话时应返回精确 lastSeen")

        // 双向拉黑：target 拉黑 stranger 后，stranger 看到 404（null）。
        transaction {
            BlockedUsers.insert {
                it[blockerId] = "target"
                it[blockedId] = "stranger"
            }
        }
        assertNull(repo.getPublicById("target", viewerId = "stranger"), "被 target 拉黑的 viewer 必须 404")
        assertNotNull(repo.getPublicById("target", viewerId = "viewer"), "未被拉黑的 viewer 仍可读取")
        // 既有契约：公开资料页对已注销用户返回墓碑资料（不是 404），切换事务方式不得改变它。
        assertEquals("已注销用户", repo.getPublicById("deleted", viewerId = "viewer")?.name)
    }

    @Test
    fun `getPublicById enforces reciprocity and populates lastSeenBucket`() = runBlocking {
        val recentTs = System.currentTimeMillis() - 60_000L
        transaction {
            Users.update({ Users.id eq "target" }) { it[lastSeen] = recentTs }
            Chats.insert {
                it[Chats.id] = "chat-target-viewer-reciprocity"
                it[Chats.isGroup] = false
                it[Chats.chatType] = "DIRECT"
            }
            DirectChatPairs.insert {
                it[DirectChatPairs.pairKey] = "target:viewer"
                it[DirectChatPairs.chatId] = "chat-target-viewer-reciprocity"
                it[DirectChatPairs.createdAt] = System.currentTimeMillis()
            }
        }

        // 无 1:1 会话：lastSeen = 0 且 lastSeenBucket = null
        val strangerView = repo.getPublicById("target", viewerId = "stranger")
        assertNotNull(strangerView)
        assertEquals(0L, strangerView.lastSeen)
        assertNull(strangerView.lastSeenBucket)

        // 有 1:1 会话且 viewer 未隐藏在线状态：返回精确 lastSeen 与档位
        setVisibility("viewer", showOnline = true, visibility = "everyone")
        val openPeerView = repo.getPublicById("target", viewerId = "viewer")
        assertNotNull(openPeerView)
        assertEquals(recentTs, openPeerView.lastSeen)
        assertEquals("RECENTLY", openPeerView.lastSeenBucket)

        // 互惠规则：viewer 设为 nobody（即使 showOnline 仍为 true），不能看到精确 lastSeen，降级为档位
        setVisibility("viewer", showOnline = true, visibility = "nobody")
        val hiddenPeerView = repo.getPublicById("target", viewerId = "viewer")
        assertNotNull(hiddenPeerView)
        assertEquals(0L, hiddenPeerView.lastSeen, "viewer 设 nobody 后不得看到对方精确 lastSeen")
        assertEquals("RECENTLY", hiddenPeerView.lastSeenBucket, "viewer 设 nobody 后应降级返回模糊档位")

        // 互惠规则：viewer 仅把 showOnline 设为 false 时同样降级
        setVisibility("viewer", showOnline = false, visibility = "everyone")
        val showOnlineOffView = repo.getPublicById("target", viewerId = "viewer")
        assertNotNull(showOnlineOffView)
        assertEquals(0L, showOnlineOffView.lastSeen)
        assertEquals("RECENTLY", showOnlineOffView.lastSeenBucket)

        // target 自己隐藏在线状态（nobody / showOnline=false）时，即使有 1:1 会话且 viewer 公开，
        // 也不得泄露精确 lastSeen 或模糊档位。
        setVisibility("viewer", showOnline = true, visibility = "everyone")
        setVisibility("target", showOnline = true, visibility = "nobody")
        val targetNobodyView = repo.getPublicById("target", viewerId = "viewer")
        assertNotNull(targetNobodyView)
        assertEquals(0L, targetNobodyView.lastSeen, "target 设 nobody 后不得泄露精确 lastSeen")
        assertNull(targetNobodyView.lastSeenBucket, "target 设 nobody 后不得泄露档位")

        setVisibility("target", showOnline = false, visibility = "everyone")
        val targetShowOffView = repo.getPublicById("target", viewerId = "viewer")
        assertNotNull(targetShowOffView)
        assertEquals(0L, targetShowOffView.lastSeen)
        assertNull(targetShowOffView.lastSeenBucket)

        // 恢复 target 默认可见，供后续本人资料断言使用
        setVisibility("target", showOnline = true, visibility = "everyone")

        // 本人查看自己公开资料仍保留精确 lastSeen 与档位，不受自己 nobody 影响
        val mePublic = repo.getPublicMe("viewer")
        assertNotNull(mePublic)
        assertEquals(123_456L, mePublic.lastSeen)
        assertEquals("LONG_AGO", mePublic.lastSeenBucket)
    }

    @Test
    fun `shouldShowOnlineTo keeps every visibility mode`() = runBlocking {
        assertFalse(repo.shouldShowOnlineTo("target", null), "匿名不可见")
        assertTrue(repo.shouldShowOnlineTo("target", "target"), "本人永远可见")

        // everyone：任意登录用户可见。
        setVisibility("target", showOnline = true, visibility = "everyone")
        assertTrue(repo.shouldShowOnlineTo("target", "stranger"))

        // contacts：仅好友可见。
        setVisibility("target", showOnline = true, visibility = "contacts")
        assertTrue(repo.shouldShowOnlineTo("target", "friend"))
        assertFalse(repo.shouldShowOnlineTo("target", "stranger"))

        // nobody / showOnline=false：都不可见。
        setVisibility("target", showOnline = true, visibility = "nobody")
        assertFalse(repo.shouldShowOnlineTo("target", "friend"))
        setVisibility("target", showOnline = false, visibility = "everyone")
        assertFalse(repo.shouldShowOnlineTo("target", "friend"))

        assertFalse(repo.shouldShowOnlineTo("missing", "viewer"), "不存在的 target 返回 false")
    }

    @Test
    fun `directory search and email lookup keep public-private split`() = runBlocking {
        val directory = repo.getAll(limit = 10, viewerId = "viewer")
        assertTrue(directory.isNotEmpty())
        directory.forEach { assertTrue(it.email.isEmpty(), "目录不得泄露 email：$it") }

        val hits = repo.searchUsers("target", excludeUserId = "viewer", viewerId = "viewer")
        assertEquals(listOf("target"), hits.map { it.id }, "搜索应命中 target 且排除 viewer")
        hits.forEach { assertTrue(it.email.isEmpty(), "搜索不得泄露 email") }

        val byEmail = repo.getByEmail("TARGET@test.local")
        assertNotNull(byEmail)
        assertEquals("target", byEmail.id)
        assertEquals("target@test.local", byEmail.email, "按邮箱查是登录路径，必须返回私有资料")
        assertNull(repo.getByEmail("missing@test.local"))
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
