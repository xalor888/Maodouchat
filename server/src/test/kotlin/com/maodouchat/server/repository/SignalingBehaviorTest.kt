package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.SignalingMessages
import com.maodouchat.server.db.SignalingWatermarks
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.SendSignalRequest
import com.maodouchat.server.service.CallInviteRateLimiter
import com.maodouchat.server.service.CallSignalingService
import com.maodouchat.server.service.Cursor
import com.maodouchat.server.service.Rejected
import com.maodouchat.server.service.Stored
import com.maodouchat.server.service.TurnCredentialService
import com.maodouchat.server.service.hangUp
import com.maodouchat.server.service.pending
import com.maodouchat.server.service.send
import io.ktor.http.HttpStatusCode
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach

class SignalingBehaviorTest {

    private val databases = mutableListOf<Database>()
    private val repo = SignalingRepository()

    @AfterEach
    fun tearDown() {
        lastPurgeAt.set(0L)
        databases.asReversed().forEach { db -> TransactionManager.closeAndUnregister(db) }
        databases.clear()
    }

    @Test
    fun `storeMonotonic enforces per-target watermarks and skips legacy zero cursors`() = runBlocking {
        val db = connectDb("signaling-monotonic")
        lastPurgeAt.set(System.currentTimeMillis())
        seedUsersAndDirectChat(db, "alice", "bob", "carol")

        assertNull(repo.latestCursor("", "alice", "bob"))
        assertNull(repo.latestCursor("call-1", "", "bob"))
        assertNull(repo.latestCursor("call-1", "alice", ""))
        assertNull(repo.latestCursor("call-1", "alice", "bob"))

        val first = repo.storeMonotonic("alice", "bob", "offer", "sdp-1", "call-1", epoch = 1, sequence = 1)
        assertIs<SignalingStoreOutcome.Stored>(first)
        assertEquals(Cursor(1, 1), repo.latestCursor("call-1", "alice", "bob"))

        val replay = repo.storeMonotonic("alice", "bob", "ice-candidate", "cand-1", "call-1", epoch = 1, sequence = 1)
        assertIs<SignalingStoreOutcome.Stored>(replay)

        val olderSeq = repo.storeMonotonic("alice", "bob", "ice-candidate", "cand-old", "call-1", epoch = 1, sequence = 0)
        assertIs<SignalingStoreOutcome.Stale>(olderSeq)

        val advancedEpoch = repo.storeMonotonic("alice", "bob", "offer", "sdp-2", "call-1", epoch = 2, sequence = 0)
        assertIs<SignalingStoreOutcome.Stored>(advancedEpoch)
        assertEquals(Cursor(2, 0), repo.latestCursor("call-1", "alice", "bob"))

        val olderEpoch = repo.storeMonotonic("alice", "bob", "ice-candidate", "cand-e1", "call-1", epoch = 1, sequence = 99)
        assertIs<SignalingStoreOutcome.Stale>(olderEpoch)
        assertEquals(Cursor(2, 0), repo.latestCursor("call-1", "alice", "bob"))

        val otherTarget = repo.storeMonotonic("alice", "carol", "offer", "sdp-c", "call-1", epoch = 1, sequence = 1)
        assertIs<SignalingStoreOutcome.Stored>(otherTarget)
        assertEquals(Cursor(1, 1), repo.latestCursor("call-1", "alice", "carol"))
        assertEquals(Cursor(2, 0), repo.latestCursor("call-1", "alice", "bob"))

        val legacy = repo.storeMonotonic("alice", "bob", "offer", "legacy", "call-legacy", epoch = 0, sequence = 0)
        assertIs<SignalingStoreOutcome.Stored>(legacy)
        assertNull(repo.latestCursor("call-legacy", "alice", "bob"))

        val blankCall = repo.storeMonotonic("alice", "bob", "offer", "no-call", "", epoch = 3, sequence = 4)
        assertIs<SignalingStoreOutcome.Stored>(blankCall)
        assertEquals(2L, transaction(db) { SignalingWatermarks.selectAll().count() })
    }

    @Test
    fun `idempotency key is scoped per sender call and recipient`() = runBlocking {
        val db = connectDb("signaling-idempotency")
        lastPurgeAt.set(System.currentTimeMillis())
        seedUsersAndDirectChat(db, "alice", "bob", "carol")

        val firstBob = assertIs<SignalingStoreOutcome.Stored>(
            repo.storeMonotonic(
                "alice", "bob", "offer", "sdp-1", "call-idem",
                epoch = 1, sequence = 1, idempotencyKey = "idem-1",
            )
        )
        val duplicateBob = assertIs<SignalingStoreOutcome.Stored>(
            repo.storeMonotonic(
                "alice", "bob", "offer", "sdp-1-retry", "call-idem",
                epoch = 1, sequence = 1, idempotencyKey = "idem-1",
            )
        )
        val carol = assertIs<SignalingStoreOutcome.Stored>(
            repo.storeMonotonic(
                "alice", "carol", "offer", "sdp-c", "call-idem",
                epoch = 1, sequence = 1, idempotencyKey = "idem-1",
            )
        )

        assertEquals(firstBob.id, duplicateBob.id)
        assertNotEquals(firstBob.id, carol.id)
        assertEquals(2L, transaction(db) { SignalingMessages.selectAll().count() })
    }

    @Test
    fun `terminal signal normalizes type clears both directions and preserves watermark after consume`(): Unit = runBlocking {
        val db = connectDb("signaling-terminal")
        lastPurgeAt.set(System.currentTimeMillis())
        seedUsersAndDirectChat(db, "alice", "bob", "carol")

        assertIs<SignalingStoreOutcome.Stored>(
            repo.storeMonotonic("alice", "bob", "offer", "sdp", "call-term", epoch = 1, sequence = 1)
        )
        assertIs<SignalingStoreOutcome.Stored>(
            repo.storeMonotonic("bob", "alice", "answer", "sdp-a", "call-term", epoch = 1, sequence = 1)
        )
        assertIs<SignalingStoreOutcome.Stored>(
            repo.storeMonotonic("alice", "bob", "offer", "sdp-other", "call-other", epoch = 1, sequence = 1)
        )

        val staleInvalid = repo.storeMonotonic(
            "alice", "bob", "offer", "", "call-term", epoch = 1, sequence = 0, terminal = true,
        )
        assertIs<SignalingStoreOutcome.Stale>(staleInvalid)

        assertFailsWith<IllegalArgumentException> {
            repo.storeMonotonic(
                "alice", "bob", "offer", "", "call-term", epoch = 2, sequence = 1, terminal = true,
            )
        }
        assertEquals(Cursor(1, 1), repo.latestCursor("call-term", "alice", "bob"))

        val hangup = assertIs<SignalingStoreOutcome.Stored>(
            repo.storeMonotonic(
                "alice", "bob", "HANG-UP", "", "call-term", epoch = 1, sequence = 2, terminal = true,
            )
        )

        val aliceRemaining = repo.consumeForUser("alice")
        assertTrue(aliceRemaining.isEmpty())

        val bobRemaining = repo.consumeForUser("bob")
        assertEquals(listOf("call-other", "call-term"), bobRemaining.map { it.callId }.sorted())
        val terminalMsg = bobRemaining.single { it.id == hangup.id }
        assertEquals("hang-up", terminalMsg.type)

        assertEquals(Cursor(1, 2), repo.latestCursor("call-term", "alice", "bob"))
        val lateRetry = repo.storeMonotonic("alice", "bob", "offer", "late", "call-term", epoch = 1, sequence = 1)
        assertIs<SignalingStoreOutcome.Stale>(lateRetry)
    }

    @Test
    fun `consumeForUser orders messages handles offersOnly and ignores blank userId`() = runBlocking {
        val db = connectDb("signaling-consume")
        lastPurgeAt.set(System.currentTimeMillis())
        seedUsersAndDirectChat(db, "alice", "bob", "carol")

        insertRawMessage(db, "m-noninvite", "alice", "bob", "call-g", "group-1", "alice,bob", false, "offer", "p", 1, 1, 100L)
        insertRawMessage(db, "m-answer", "alice", "bob", "call-1", "", "", false, "answer", "p", 1, 2, 101L)
        insertRawMessage(db, "m-group-invite", "alice", "bob", "call-g2", "group-1", "alice,bob", true, "offer", "p", 1, 3, 102L)
        insertRawMessage(db, "m-direct-offer", "alice", "bob", "call-1", "", "", false, "offer", "p", 1, 4, 103L)
        insertRawMessage(db, "m-ice", "alice", "bob", "call-1", "", "", false, "ice-candidate", "p", 1, 5, 104L)
        insertRawMessage(db, "m-legacy-ice", "alice", "bob", "call-1", "", "", false, "ice", "p", 1, 6, 105L)
        insertRawMessage(db, "m-reject", "alice", "bob", "call-2", "", "", false, "reject", "", 2, 1, 106L)
        insertRawMessage(db, "m-carol", "alice", "carol", "call-3", "", "", false, "offer", "p", 1, 1, 107L)

        assertTrue(repo.consumeForUser(" ").isEmpty())
        assertEquals(8L, transaction(db) { SignalingMessages.selectAll().count() })

        val wakeBatch = repo.consumeForUser("bob", offersOnly = true)
        assertEquals(
            listOf("m-group-invite", "m-direct-offer", "m-ice", "m-legacy-ice", "m-reject"),
            wakeBatch.map { it.id },
        )
        assertEquals(listOf("alice", "bob"), wakeBatch.first().groupMemberIds)

        val fullBatch = repo.consumeForUser("bob", offersOnly = false)
        assertEquals(listOf("m-noninvite", "m-answer"), fullBatch.map { it.id })

        assertTrue(repo.consumeForUser("bob").isEmpty())
        assertEquals(listOf("m-carol"), repo.consumeForUser("carol").map { it.id })
    }

    @Test
    fun `purgeStaleInTx respects throttle window and clears expired messages and watermarks`() = runBlocking {
        val db = connectDb("signaling-purge")
        seedUsersAndDirectChat(db, "alice", "bob")
        val now = System.currentTimeMillis()
        val expiredMsgTs = now - SignalingRepository.SIGNALING_TTL_MS - 5_000L
        val expiredWatermarkTs = now - SignalingRepository.WATERMARK_TTL_MS - 5_000L

        insertRawMessage(db, "m-expired", "alice", "bob", "call-old", "", "", false, "offer", "old", 1, 1, expiredMsgTs)
        insertRawMessage(db, "m-fresh", "alice", "bob", "call-new", "", "", false, "offer", "new", 1, 1, now)
        transaction(db) {
            SignalingWatermarks.insert {
                it[fromUserId] = "alice"
                it[callId] = "call-old"
                it[toUserId] = "bob"
                it[maxEpoch] = 5
                it[maxSequence] = 5
                it[updatedAt] = expiredWatermarkTs
            }
            SignalingWatermarks.insert {
                it[fromUserId] = "alice"
                it[callId] = "call-new"
                it[toUserId] = "bob"
                it[maxEpoch] = 2
                it[maxSequence] = 3
                it[updatedAt] = now
            }
        }

        lastPurgeAt.set(0L)
        assertEquals(listOf("m-fresh"), repo.consumeForUser("bob").map { it.id })
        assertNull(repo.latestCursor("call-old", "alice", "bob"))
        assertEquals(Cursor(2, 3), repo.latestCursor("call-new", "alice", "bob"))

        insertRawMessage(db, "m-throttled", "alice", "bob", "call-throttled", "", "", false, "offer", "old", 1, 1, expiredMsgTs)
        assertIs<SignalingStoreOutcome.Stored>(
            repo.storeMonotonic("alice", "bob", "answer", "sdp", "call-new", epoch = 2, sequence = 4)
        )
        val remainingIds = transaction(db) { SignalingMessages.selectAll().map { it[SignalingMessages.id] } }
        assertTrue("m-throttled" in remainingIds)
    }

    @Test
    fun `concurrent first writes to same watermark settle consistently without crashing`(): Unit = runBlocking {
        val db = connectDb("signaling-concurrent")
        lastPurgeAt.set(System.currentTimeMillis())
        seedUsersAndDirectChat(db, "alice", "bob")

        repeat(64) { round ->
            val callId = "call-race-$round"
            val outcomes = listOf(
                async(Dispatchers.IO) {
                    repo.storeMonotonic("alice", "bob", "offer", "s1", callId, epoch = 1, sequence = 1)
                },
                async(Dispatchers.IO) {
                    repo.storeMonotonic("alice", "bob", "ice-candidate", "s2", callId, epoch = 1, sequence = 2)
                },
            ).awaitAll()

            assertIs<SignalingStoreOutcome.Stored>(
                outcomes[1],
                "round=$round outcomes=$outcomes cursor=${repo.latestCursor(callId, "alice", "bob")}",
            )
            assertEquals(Cursor(1, 2), repo.latestCursor(callId, "alice", "bob"))
        }
    }

    @Test
    fun `call signaling service prechecks staleness before rate limit and hangUp revokes TURN`() = runBlocking {
        val db = connectDb("signaling-service")
        lastPurgeAt.set(System.currentTimeMillis())
        seedUsersAndDirectChat(db, "alice", "bob")
        val turn = TurnCredentialService(
            turnUrls = listOf("turn:example.com:3478"),
            sharedSecret = "0123456789abcdef0123456789abcdef",
        )
        val service = CallSignalingService(
            signalingRepository = repo,
            userRepository = UserRepository(),
            conversationQueryRepository = ConversationQueryRepository(),
            callInviteRateLimiter = CallInviteRateLimiter(maxPerMinute = 1, maxPerTenMinutes = 1),
            turnCredentialService = turn,
        )

        assertIs<SignalingStoreOutcome.Stored>(
            repo.storeMonotonic("alice", "bob", "offer", "sdp", "call-stale", epoch = 2, sequence = 2)
        )
        val staleOutcome = service.send(
            SendSignalRequest("bob", "offer", "sdp-old", "call-stale", epoch = 1, sequence = 9),
            fromUserId = "alice",
        )
        val staleRejected = assertIs<Rejected>(staleOutcome)
        assertEquals(HttpStatusCode.Conflict, staleRejected.status)
        assertEquals("CALL_SIGNAL_STALE", staleRejected.code)
        assertTrue(turn.issue("alice", "call-stale").turnEnabled)

        val freshOutcome = service.send(
            SendSignalRequest("bob", "offer", "sdp-fresh", "call-fresh", epoch = 1, sequence = 1),
            fromUserId = "alice",
        )
        assertIs<Stored>(freshOutcome)
        assertTrue(turn.issue("alice", "call-fresh").turnEnabled)

        val limitedOutcome = service.send(
            SendSignalRequest("bob", "offer", "sdp-over", "call-over", epoch = 1, sequence = 1),
            fromUserId = "alice",
        )
        val limitedRejected = assertIs<Rejected>(limitedOutcome)
        assertEquals(HttpStatusCode.TooManyRequests, limitedRejected.status)
        assertEquals("CALL_INVITE_RATE_LIMITED", limitedRejected.code)

        val invalidHangup = service.hangUp(
            SendSignalRequest("bob", "bad-type", "", "call-fresh", epoch = 1, sequence = 2),
            userId = "alice",
        )
        assertEquals(HttpStatusCode.BadRequest, assertIs<Rejected>(invalidHangup).status)

        val hangupOutcome = service.hangUp(
            SendSignalRequest("bob", "offer", "sdp-ignored", "call-fresh", epoch = 1, sequence = 2),
            userId = "alice",
        )
        assertEquals("hang-up", assertIs<Stored>(hangupOutcome).request.type)
        assertFalse(turn.issue("alice", "call-fresh").turnEnabled)
        assertFalse(turn.issue("bob", "call-fresh").turnEnabled)

        val pending = service.pending("bob", offersOnly = false)
        assertEquals(listOf("call-fresh", "call-stale"), pending.map { it.callId }.sorted())
        assertEquals("hang-up", pending.single { it.callId == "call-fresh" }.type)
    }

    private fun connectDb(prefix: String): Database {
        val db = Database.connect(
            url = "jdbc:h2:mem:$prefix-${counter.incrementAndGet()}-${UUID.randomUUID()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
        )
        TransactionManager.defaultDatabase = db
        initDatabase()
        databases += db
        return db
    }

    private fun seedUsersAndDirectChat(db: Database, vararg userIds: String) {
        transaction(db) {
            val now = System.currentTimeMillis()
            userIds.forEach { userId ->
                Users.insert {
                    it[id] = userId
                    it[name] = userId
                    it[email] = "$userId@example.com"
                    it[passwordHash] = "hash"
                }
            }
            if (userIds.size >= 2) {
                val chatId = "chat-${userIds[0]}-${userIds[1]}"
                Chats.insert {
                    it[id] = chatId
                    it[isGroup] = false
                }
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[userId] = userIds[0]
                    it[joinedAt] = now
                }
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[userId] = userIds[1]
                    it[joinedAt] = now
                }
            }
        }
    }

    private fun insertRawMessage(
        db: Database,
        id: String,
        fromUserId: String,
        toUserId: String,
        callId: String,
        groupId: String,
        groupMemberIds: String,
        groupInvite: Boolean,
        type: String,
        payload: String,
        epoch: Long,
        sequence: Long,
        timestamp: Long,
    ) {
        transaction(db) {
            SignalingMessages.insert {
                it[SignalingMessages.id] = id
                it[SignalingMessages.fromUserId] = fromUserId
                it[SignalingMessages.toUserId] = toUserId
                it[SignalingMessages.callId] = callId
                it[SignalingMessages.groupId] = groupId
                it[SignalingMessages.groupMemberIds] = groupMemberIds
                it[SignalingMessages.groupInvite] = groupInvite
                it[SignalingMessages.type] = type
                it[SignalingMessages.payload] = payload
                it[SignalingMessages.epoch] = epoch
                it[SignalingMessages.sequence] = sequence
                it[SignalingMessages.idempotencyKey] = ""
                it[SignalingMessages.timestamp] = timestamp
            }
        }
    }

    private companion object {
        val counter = AtomicInteger(0)
    }
}
