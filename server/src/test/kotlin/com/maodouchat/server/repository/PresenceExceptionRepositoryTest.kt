package com.maodouchat.server.repository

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
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresenceExceptionRepositoryTest {

    private var database: Database? = null
    private val exceptionRepo = PresenceExceptionRepository()
    private val userRepo = UserRepository()

    @BeforeTest
    fun setUp() {
        val url =
            "jdbc:h2:mem:presence-exceptions-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("owner", "friend", "stranger", "friendDenied", "strangerAllowed", "deletedUser").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@test.local"
                    it[Users.passwordHash] = "x"
                    it[Users.isOnline] = true
                    it[Users.lastSeen] = 1_700_000_000_000L
                    it[Users.deletedAt] = if (id == "deletedUser") 123L else null
                }
            }
            addFriendship("owner", "friend")
            addFriendship("owner", "friendDenied")
            addDirectChat("owner", "friend")
            addDirectChat("owner", "stranger")
            addDirectChat("owner", "friendDenied")
            addDirectChat("owner", "strangerAllowed")
        }
    }

    @AfterTest
    fun tearDown() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `resolvePresenceVisibility pure matrix covers all modes and overrides`() {
        // showOnline=false always hides, even with ALLOW
        for (vis in listOf("everyone", "contacts", "nobody")) {
            for (friend in listOf(true, false)) {
                for (exc in PresenceExceptionKind.entries) {
                    assertFalse(
                        UserRepository.resolvePresenceVisibility(
                            showOnline = false,
                            visibility = vis,
                            isFriend = friend,
                            exception = exc,
                        ),
                        "showOnline=false 必须全隐藏: vis=$vis friend=$friend exc=$exc",
                    )
                }
            }
        }

        // showOnline=true + DENY always hides
        for (vis in listOf("everyone", "contacts", "nobody")) {
            for (friend in listOf(true, false)) {
                assertFalse(
                    UserRepository.resolvePresenceVisibility(true, vis, friend, PresenceExceptionKind.DENY),
                    "DENY 必须覆盖 $vis (friend=$friend)",
                )
            }
        }

        // showOnline=true + ALLOW always shows (overrides contacts/nobody)
        for (vis in listOf("everyone", "contacts", "nobody")) {
            for (friend in listOf(true, false)) {
                assertTrue(
                    UserRepository.resolvePresenceVisibility(true, vis, friend, PresenceExceptionKind.ALLOW),
                    "ALLOW 必须覆盖 $vis (friend=$friend)",
                )
            }
        }

        // showOnline=true + NONE follows base visibility
        assertTrue(UserRepository.resolvePresenceVisibility(true, "everyone", false, PresenceExceptionKind.NONE))
        assertTrue(UserRepository.resolvePresenceVisibility(true, "contacts", true, PresenceExceptionKind.NONE))
        assertFalse(UserRepository.resolvePresenceVisibility(true, "contacts", false, PresenceExceptionKind.NONE))
        assertFalse(UserRepository.resolvePresenceVisibility(true, "nobody", true, PresenceExceptionKind.NONE))
    }

    @Test
    fun `defaults to empty and replace normalizes dedup self missing deleted and DENY wins`() = runBlocking {
        val initial = exceptionRepo.getExceptions("owner")
        assertTrue(initial.ok)
        assertEquals(emptyList(), initial.allow)
        assertEquals(emptyList(), initial.deny)

        val result = exceptionRepo.replaceExceptions(
            ownerId = "owner",
            allow = listOf(" strangerAllowed ", "strangerAllowed", "owner", "missing", "deletedUser", "friendDenied", ""),
            deny = listOf("friendDenied", "friendDenied", "owner", "missing", "deletedUser"),
        )
        val updated = assertIs<ReplacePresenceExceptionsResult.Updated>(result).response
        assertEquals(listOf("strangerAllowed"), updated.allow, "冲突项 friendDenied 应被 DENY 优先移除")
        assertEquals(listOf("friendDenied"), updated.deny)
        assertEquals(updated, exceptionRepo.getExceptions("owner"))

        // 全量替换：空列表清空全部例外
        val cleared = assertIs<ReplacePresenceExceptionsResult.Updated>(
            exceptionRepo.replaceExceptions("owner", emptyList(), emptyList()),
        ).response
        assertEquals(emptyList(), cleared.allow)
        assertEquals(emptyList(), cleared.deny)
        assertEquals(cleared, exceptionRepo.getExceptions("owner"))
    }

    @Test
    fun `replaceExceptions rejects lists exceeding 200 distinct entries`() = runBlocking {
        val tooMany = (1..201).map { "u_$it" }
        assertIs<ReplacePresenceExceptionsResult.TooMany>(
            exceptionRepo.replaceExceptions("owner", allow = tooMany, deny = emptyList()),
        )
        assertIs<ReplacePresenceExceptionsResult.TooMany>(
            exceptionRepo.replaceExceptions("owner", allow = emptyList(), deny = tooMany),
        )
        assertIs<ReplacePresenceExceptionsResult.OwnerNotFound>(
            exceptionRepo.replaceExceptions("nonexistent", allow = emptyList(), deny = emptyList()),
        )
    }

    @Test
    fun `DENY overrides everyone and ALLOW overrides contacts and nobody while showOnline false hides all`() = runBlocking {
        exceptionRepo.replaceExceptions(
            ownerId = "owner",
            allow = listOf("strangerAllowed"),
            deny = listOf("friendDenied"),
        )
        val viewers = listOf("owner", "friend", "stranger", "friendDenied", "strangerAllowed")

        // everyone + DENY
        setVisibility("owner", showOnline = true, visibility = "everyone")
        assertFalse(userRepo.shouldShowOnlineTo("owner", "friendDenied"))
        assertTrue(userRepo.shouldShowOnlineTo("owner", "stranger"))
        assertTrue(userRepo.shouldShowOnlineTo("owner", "strangerAllowed"))
        assertBatchMatchesSingle("owner", viewers)

        // contacts + ALLOW + DENY
        setVisibility("owner", showOnline = true, visibility = "contacts")
        assertTrue(userRepo.shouldShowOnlineTo("owner", "friend"))
        assertFalse(userRepo.shouldShowOnlineTo("owner", "stranger"))
        assertFalse(userRepo.shouldShowOnlineTo("owner", "friendDenied"))
        assertTrue(userRepo.shouldShowOnlineTo("owner", "strangerAllowed"))
        assertBatchMatchesSingle("owner", viewers)
        assertEquals(setOf("friend", "strangerAllowed"), userRepo.onlineVisibleViewerIds("owner", viewers))

        // nobody (with showOnline=true) + ALLOW
        setVisibility("owner", showOnline = true, visibility = "nobody")
        assertFalse(userRepo.shouldShowOnlineTo("owner", "friend"))
        assertFalse(userRepo.shouldShowOnlineTo("owner", "friendDenied"))
        assertTrue(userRepo.shouldShowOnlineTo("owner", "strangerAllowed"))
        assertTrue(userRepo.shouldBroadcastOnline("owner"), "nobody + ALLOW 且 showOnline=true 时应允许进入广播过滤")
        assertBatchMatchesSingle("owner", viewers)
        assertEquals(setOf("strangerAllowed"), userRepo.onlineVisibleViewerIds("owner", viewers))

        // showOnline=false still hides even ALLOW
        setVisibility("owner", showOnline = false, visibility = "everyone")
        assertFalse(userRepo.shouldShowOnlineTo("owner", "strangerAllowed"))
        assertFalse(userRepo.shouldShowOnlineTo("owner", "friend"))
        assertFalse(userRepo.shouldBroadcastOnline("owner"))
        assertBatchMatchesSingle("owner", viewers)
        assertEquals(emptySet(), userRepo.onlineVisibleViewerIds("owner", viewers))
    }

    @Test
    fun `getPublicById lastSeen respects target DENY and ALLOW exceptions`() = runBlocking {
        exceptionRepo.replaceExceptions(
            ownerId = "owner",
            allow = listOf("strangerAllowed"),
            deny = listOf("friendDenied"),
        )

        // everyone + DENY → lastSeen & lastSeenBucket both hidden
        setVisibility("owner", showOnline = true, visibility = "everyone")
        val deniedView = assertNotNull(userRepo.getPublicById("owner", viewerId = "friendDenied"))
        assertEquals(0L, deniedView.lastSeen)
        assertNull(deniedView.lastSeenBucket)

        val friendView = assertNotNull(userRepo.getPublicById("owner", viewerId = "friend"))
        assertEquals(1_700_000_000_000L, friendView.lastSeen)
        assertNotNull(friendView.lastSeenBucket)

        // contacts + ALLOW → strangerAllowed sees lastSeen even without friendship
        setVisibility("owner", showOnline = true, visibility = "contacts")
        val allowedView = assertNotNull(userRepo.getPublicById("owner", viewerId = "strangerAllowed"))
        assertEquals(1_700_000_000_000L, allowedView.lastSeen)
        assertNotNull(allowedView.lastSeenBucket)

        val strangerView = assertNotNull(userRepo.getPublicById("owner", viewerId = "stranger"))
        assertEquals(0L, strangerView.lastSeen)
        assertNull(strangerView.lastSeenBucket)

        // showOnline=false → ALLOW still hidden
        setVisibility("owner", showOnline = false, visibility = "everyone")
        val globalHiddenView = assertNotNull(userRepo.getPublicById("owner", viewerId = "strangerAllowed"))
        assertEquals(0L, globalHiddenView.lastSeen)
        assertNull(globalHiddenView.lastSeenBucket)
    }

    private suspend fun assertBatchMatchesSingle(targetId: String, viewers: List<String>) {
        val batch = userRepo.onlineVisibleViewerIds(targetId, viewers)
        assertFalse(targetId in batch)
        viewers.filter { it != targetId }.forEach { viewerId ->
            assertEquals(
                userRepo.shouldShowOnlineTo(targetId, viewerId),
                viewerId in batch,
                "target=$targetId viewer=$viewerId 批量与单查结果不一致",
            )
        }
    }

    private fun setVisibility(userId: String, showOnline: Boolean, visibility: String) {
        transaction {
            Users.update({ Users.id eq userId }) {
                it[Users.showOnline] = showOnline
                it[Users.onlineVisibility] = visibility
            }
        }
    }

    private fun addFriendship(a: String, b: String) {
        val (low, high) = if (a <= b) a to b else b to a
        Friendships.insert {
            it[userLowId] = low
            it[userHighId] = high
            it[createdAt] = 1L
        }
    }

    private fun addDirectChat(a: String, b: String) {
        val pairKey = if (a <= b) "$a:$b" else "$b:$a"
        val cid = "chat_$pairKey"
        Chats.insert {
            it[Chats.id] = cid
            it[Chats.chatType] = "DIRECT"
        }
        DirectChatPairs.insert {
            it[DirectChatPairs.pairKey] = pairKey
            it[DirectChatPairs.chatId] = cid
            it[DirectChatPairs.createdAt] = 1L
        }
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
