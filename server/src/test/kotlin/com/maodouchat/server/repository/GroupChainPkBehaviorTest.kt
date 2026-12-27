package com.maodouchat.server.repository

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.GroupChainEntries
import com.maodouchat.server.db.GroupChains
import com.maodouchat.server.db.GroupPkVotes
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach

class GroupChainPkBehaviorTest {

    private var database: Database? = null
    private val dbCounter = AtomicInteger()

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:group-chain-pk-behavior-${kotlin.random.Random.nextInt(1_000_000)}-${dbCounter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        val now = System.currentTimeMillis()
        transaction {
            listOf("u1", "u2", "u3", "outsider").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@test.local"
                    it[Users.passwordHash] = "x"
                }
            }
            Chats.insert {
                it[Chats.id] = "g1"
                it[Chats.isGroup] = true
                it[Chats.chatType] = "GROUP"
                it[Chats.groupName] = "Group"
                it[Chats.lastMessageType] = "TEXT"
                it[Chats.lastMessageTime] = now
            }
            Chats.insert {
                it[Chats.id] = "dm1"
                it[Chats.isGroup] = false
                it[Chats.chatType] = "PRIVATE"
                it[Chats.lastMessageType] = "TEXT"
                it[Chats.lastMessageTime] = now
            }
            listOf("u1", "u2", "u3").forEach { id ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = "g1"
                    it[ChatParticipants.userId] = id
                    it[ChatParticipants.role] = if (id == "u1") "OWNER" else "MEMBER"
                    it[ChatParticipants.joinedAt] = now
                }
            }
            listOf("u1", "u2").forEach { id ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = "dm1"
                    it[ChatParticipants.userId] = id
                    it[ChatParticipants.role] = "MEMBER"
                    it[ChatParticipants.joinedAt] = now
                }
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { db -> TransactionManager.closeAndUnregister(db) }
        database = null
    }

    @Test
    fun `chain lifecycle preserves validation capacity idempotency and monotonic sequence`() = runBlocking {
        setupDb()
        val repo = GroupChainRepository()

        assertNull(repo.createChain("g1", "u1", "   ", "topic", 5))
        assertNull(repo.createChain("g1", "u1", "Title", "x".repeat(MAX_CHAIN_TOPIC_LENGTH + 1), 5))
        assertNull(repo.createChain("g1", "outsider", "Title", "topic", 5))
        assertNull(repo.createChain("dm1", "u1", "Title", "topic", 5))
        assertNull(repo.createChain("bad id", "u1", "Title", "topic", 5))

        val clampedLow = assertNotNull(repo.createChain("g1", "u1", "  Low  ", "  topic  ", 1))
        assertEquals("Low", clampedLow.title)
        assertEquals("topic", clampedLow.topic)
        assertEquals(MIN_CHAIN_ENTRIES, clampedLow.maxEntries)
        assertTrue(clampedLow.active)
        assertFalse(clampedLow.myJoined)

        val clampedHigh = assertNotNull(repo.createChain("g1", "u1", "High", "", 9999))
        assertEquals(MAX_CHAIN_ENTRIES, clampedHigh.maxEntries)

        val firstJoin = assertNotNull(repo.joinChain(clampedLow.id, "u2", "  entry 1  "))
        assertEquals(1, firstJoin.entryCount)
        assertTrue(firstJoin.myJoined)
        assertEquals("entry 1", firstJoin.entries.single().content)
        assertEquals(1, firstJoin.entries.single().sequence)

        val duplicateJoin = assertNotNull(repo.joinChain(clampedLow.id, "u2", "ignored"))
        assertEquals(1, duplicateJoin.entryCount)
        assertEquals("entry 1", duplicateJoin.entries.single().content)

        assertNull(repo.joinChain(clampedLow.id, "outsider", "no"))
        assertNull(repo.joinChain(clampedLow.id, "u3", "   "))

        val secondJoin = assertNotNull(repo.joinChain(clampedLow.id, "u1", "entry 2"))
        assertEquals(listOf(1, 2), secondJoin.entries.map { it.sequence })
        assertNull(repo.joinChain(clampedLow.id, "u3", "overflow"))

        transaction {
            GroupChainEntries.deleteWhere {
                (GroupChainEntries.chainId eq clampedLow.id) and (GroupChainEntries.userId eq "u2")
            }
        }
        val rejoined = assertNotNull(repo.joinChain(clampedLow.id, "u2", "rejoined"))
        assertEquals(listOf(2, 3), rejoined.entries.map { it.sequence })

        transaction {
            GroupChains.update({ GroupChains.id eq clampedLow.id }) {
                it[active] = false
                it[closedAt] = System.currentTimeMillis()
            }
        }
        assertNull(repo.joinChain(clampedLow.id, "u3", "after close"))
        assertTrue(repo.listChains("g1", "outsider").isEmpty())
        assertTrue(repo.listChains("dm1", "u1").isEmpty())
        assertNull(repo.getChain(clampedLow.id, "outsider"))
    }

    @Test
    fun `pk lifecycle preserves validation privacy close guard and delegate parity`() = runBlocking {
        setupDb()
        val repo = GroupPkRepository()

        assertNull(repo.createPk("g1", "u1", "  ", "right"))
        assertNull(repo.createPk("g1", "u1", "left", "x".repeat(MAX_PK_TITLE_LENGTH + 1)))
        assertNull(repo.createPk("g1", "outsider", "left", "right"))
        assertNull(repo.createPk("dm1", "u1", "left", "right"))
        assertNull(repo.createPk("bad/id", "u1", "left", "right"))

        val pk = assertNotNull(GroupCheckinRepository.createPk("g1", "u1", "  Left  ", "  Right  "))
        assertEquals("Left", pk.leftTitle)
        assertEquals("Right", pk.rightTitle)
        assertTrue(pk.active)
        assertNull(pk.closedAt)

        assertNull(repo.votePk(pk.id, "u2", "middle"))
        assertNull(repo.votePk(pk.id, "outsider", "left"))

        val firstVote = assertNotNull(GroupCheckinRepository.votePk(pk.id, "u2", "  LEFT "))
        assertEquals("left", firstVote.myChoice)
        assertEquals(1, firstVote.leftCount)
        assertEquals(0, firstVote.rightCount)

        val u3View = assertNotNull(GroupCheckinRepository.getPk(pk.id, "u3"))
        assertNull(u3View.myChoice)
        assertEquals(1, u3View.leftCount)

        val switched = assertNotNull(repo.votePk(pk.id, "u2", "RIGHT"))
        assertEquals("right", switched.myChoice)
        assertEquals(0, switched.leftCount)
        assertEquals(1, switched.rightCount)
        assertEquals(1, switched.totalVoters)

        assertNull(GroupCheckinRepository.closePk(pk.id, "u2"))
        assertNull(GroupCheckinRepository.closePk(pk.id, "outsider"))

        val closed = assertNotNull(GroupCheckinRepository.closePk(pk.id, "u1"))
        assertFalse(closed.active)
        assertNotNull(closed.closedAt)
        assertNull(repo.votePk(pk.id, "u3", "left"))

        val listed = GroupCheckinRepository.listChatPks("g1", "u1")
        assertEquals(listOf(pk.id), listed.map { it.id })
        assertTrue(GroupCheckinRepository.listChatPks("g1", "outsider").isEmpty())
        assertTrue(GroupCheckinRepository.listChatPks("dm1", "u1").isEmpty())

        val creatorLeftPk = assertNotNull(repo.createPk("g1", "u2", "A", "B"))
        transaction {
            ChatParticipants.deleteWhere {
                (ChatParticipants.chatId eq "g1") and (ChatParticipants.userId eq "u2")
            }
        }
        assertNull(repo.closePk(creatorLeftPk.id, "u2"))
    }

    @Test
    fun `block filtering and concurrent votePk preserve single vote row`() = runBlocking {
        setupDb()
        val chainRepo = GroupChainRepository()
        val pkRepo = GroupPkRepository()

        val chain = assertNotNull(chainRepo.createChain("g1", "u1", "Visible", "", 5))
        assertNotNull(chainRepo.joinChain(chain.id, "u2", "from u2"))
        assertNotNull(chainRepo.joinChain(chain.id, "u3", "from u3"))

        val pk = assertNotNull(pkRepo.createPk("g1", "u1", "L", "R"))
        assertNotNull(pkRepo.votePk(pk.id, "u2", "left"))
        assertNotNull(pkRepo.votePk(pk.id, "u3", "right"))

        val blockedCreatorChain = assertNotNull(chainRepo.createChain("g1", "u2", "Hidden Chain", "", 5))
        val blockedCreatorPk = assertNotNull(pkRepo.createPk("g1", "u2", "H1", "H2"))

        transaction {
            BlockedUsers.insert {
                it[BlockedUsers.blockerId] = "u1"
                it[BlockedUsers.blockedId] = "u2"
            }
        }

        assertEquals(listOf(chain.id), chainRepo.listChains("g1", "u1").map { it.id })
        assertEquals(listOf("u3"), chainRepo.getChain(chain.id, "u1")!!.entries.map { it.userId })
        assertNull(chainRepo.getChain(blockedCreatorChain.id, "u1"))

        assertEquals(listOf(pk.id), pkRepo.listChatPks("g1", "u1").map { it.id })
        val filteredPk = assertNotNull(pkRepo.getPk(pk.id, "u1"))
        assertEquals(0, filteredPk.leftCount)
        assertEquals(1, filteredPk.rightCount)
        assertEquals(1, filteredPk.totalVoters)
        assertNull(pkRepo.getPk(blockedCreatorPk.id, "u1"))

        val racePk = assertNotNull(pkRepo.createPk("g1", "u1", "One", "Two"))
        val results = coroutineScope {
            (1..8).map { index ->
                async(Dispatchers.IO) {
                    val choice = if (index % 2 == 0) "left" else "right"
                    pkRepo.votePk(racePk.id, "u3", choice)
                }
            }.awaitAll()
        }
        assertTrue(results.all { it != null })
        val finalVoteCount = transaction {
            GroupPkVotes.selectAll().where {
                (GroupPkVotes.pkId eq racePk.id) and (GroupPkVotes.userId eq "u3")
            }.count()
        }
        assertEquals(1L, finalVoteCount)
    }
}
