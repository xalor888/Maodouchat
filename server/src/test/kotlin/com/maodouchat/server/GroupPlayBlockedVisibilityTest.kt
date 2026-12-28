package com.maodouchat.server

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.GroupChainEntries
import com.maodouchat.server.db.GroupChains
import com.maodouchat.server.db.GroupCheckins
import com.maodouchat.server.db.GroupAuditLogs
import com.maodouchat.server.db.GroupPkRounds
import com.maodouchat.server.db.GroupPkVotes
import com.maodouchat.server.db.GroupPollVotes
import com.maodouchat.server.db.GroupPolls
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.StarMessages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.GroupAuditRepository
import com.maodouchat.server.repository.ConversationLifecycleRepository
import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.LeaveConversationResult
import com.maodouchat.server.repository.GroupCheckinRepository
import com.maodouchat.server.repository.GroupInvitationRepository
import com.maodouchat.server.repository.PollRepository
import com.maodouchat.server.repository.checkinForViewer
import com.maodouchat.server.repository.checkinRanking
import com.maodouchat.server.repository.closePk
import com.maodouchat.server.repository.consumeToken
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.createChain
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.getChain
import com.maodouchat.server.repository.getPk
import com.maodouchat.server.repository.getPoll
import com.maodouchat.server.repository.joinChain
import com.maodouchat.server.repository.listChains
import com.maodouchat.server.repository.listChatPks
import com.maodouchat.server.repository.listChatPollSnapshots
import com.maodouchat.server.repository.listChatPolls
import com.maodouchat.server.repository.listForUser
import kotlinx.coroutines.runBlocking
import com.maodouchat.server.repository.myCheckin
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupPlayBlockedVisibilityTest {

    @Test
    fun `blocked creators entries and votes are hidden from group play lists`() {
        val dbUrl =
            "jdbc:h2:mem:group-play-block-test-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()

        val now = System.currentTimeMillis()
        transaction {
            listOf("u1", "u2", "u3").forEach { id ->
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
                it[Chats.groupInviteToken] = "invite-token-00000000000000000000000000"
                it[Chats.groupInviteExpiresAt] = now + 60_000L
                it[Chats.groupInviteMaxUses] = 1
            }
            listOf("u1", "u2", "u3").forEach { id ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = "g1"
                    it[ChatParticipants.userId] = id
                    it[ChatParticipants.role] = "MEMBER"
                    it[ChatParticipants.joinedAt] = now
                }
            }
            BlockedUsers.insert {
                it[BlockedUsers.blockerId] = "u1"
                it[BlockedUsers.blockedId] = "u2"
            }

            GroupChains.insert {
                it[GroupChains.id] = "chain_1"
                it[GroupChains.chatId] = "g1"
                it[GroupChains.creatorId] = "u3"
                it[GroupChains.title] = "Visible"
                it[GroupChains.topic] = "Topic"
                it[GroupChains.maxEntries] = 200
                it[GroupChains.active] = true
                it[GroupChains.createdAt] = now
            }
            GroupChains.insert {
                it[GroupChains.id] = "chain_2"
                it[GroupChains.chatId] = "g1"
                it[GroupChains.creatorId] = "u2"
                it[GroupChains.title] = "Blocked"
                it[GroupChains.topic] = "Topic"
                it[GroupChains.maxEntries] = 200
                it[GroupChains.active] = true
                it[GroupChains.createdAt] = now
            }
            GroupChainEntries.insert {
                it[GroupChainEntries.id] = "ce_1"
                it[GroupChainEntries.chainId] = "chain_1"
                it[GroupChainEntries.userId] = "u2"
                it[GroupChainEntries.sequence] = 1
                it[GroupChainEntries.content] = "blocked entry"
                it[GroupChainEntries.createdAt] = now
            }
            GroupChainEntries.insert {
                it[GroupChainEntries.id] = "ce_2"
                it[GroupChainEntries.chainId] = "chain_1"
                it[GroupChainEntries.userId] = "u3"
                it[GroupChainEntries.sequence] = 2
                it[GroupChainEntries.content] = "visible entry"
                it[GroupChainEntries.createdAt] = now
            }

            GroupPkRounds.insert {
                it[GroupPkRounds.id] = "pk_1"
                it[GroupPkRounds.chatId] = "g1"
                it[GroupPkRounds.creatorId] = "u3"
                it[GroupPkRounds.leftTitle] = "Left"
                it[GroupPkRounds.rightTitle] = "Right"
                it[GroupPkRounds.active] = true
                it[GroupPkRounds.createdAt] = now
            }
            GroupPkRounds.insert {
                it[GroupPkRounds.id] = "pk_2"
                it[GroupPkRounds.chatId] = "g1"
                it[GroupPkRounds.creatorId] = "u2"
                it[GroupPkRounds.leftTitle] = "Left"
                it[GroupPkRounds.rightTitle] = "Right"
                it[GroupPkRounds.active] = true
                it[GroupPkRounds.createdAt] = now
            }
            GroupPkVotes.insert {
                it[GroupPkVotes.pkId] = "pk_1"
                it[GroupPkVotes.userId] = "u2"
                it[GroupPkVotes.choice] = "left"
                it[GroupPkVotes.votedAt] = now
            }
            GroupPkVotes.insert {
                it[GroupPkVotes.pkId] = "pk_1"
                it[GroupPkVotes.userId] = "u3"
                it[GroupPkVotes.choice] = "right"
                it[GroupPkVotes.votedAt] = now
            }

            GroupPolls.insert {
                it[GroupPolls.id] = "poll_1"
                it[GroupPolls.chatId] = "g1"
                it[GroupPolls.creatorId] = "u3"
                it[GroupPolls.question] = "Question"
                it[GroupPolls.optionsJson] = """["A","B"]"""
                it[GroupPolls.multi] = false
                it[GroupPolls.anonymous] = false
                it[GroupPolls.closed] = false
                it[GroupPolls.createdAt] = now
            }
            GroupPolls.insert {
                it[GroupPolls.id] = "poll_2"
                it[GroupPolls.chatId] = "g1"
                it[GroupPolls.creatorId] = "u2"
                it[GroupPolls.question] = "Blocked"
                it[GroupPolls.optionsJson] = """["A","B"]"""
                it[GroupPolls.multi] = false
                it[GroupPolls.anonymous] = false
                it[GroupPolls.closed] = false
                it[GroupPolls.createdAt] = now
            }
            GroupPollVotes.insert {
                it[GroupPollVotes.pollId] = "poll_1"
                it[GroupPollVotes.userId] = "u2"
                it[GroupPollVotes.optionIndex] = 0
                it[GroupPollVotes.votedAt] = now
            }
            GroupPollVotes.insert {
                it[GroupPollVotes.pollId] = "poll_1"
                it[GroupPollVotes.userId] = "u3"
                it[GroupPollVotes.optionIndex] = 1
                it[GroupPollVotes.votedAt] = now
            }
            GroupCheckins.insert {
                it[GroupCheckins.chatId] = "g1"
                it[GroupCheckins.userId] = "u1"
                it[GroupCheckins.checkinDate] = LocalDate.now().toString()
                it[GroupCheckins.streak] = 1
                it[GroupCheckins.totalCount] = 1
                it[GroupCheckins.checkedAt] = now - 2_000L
            }
            GroupCheckins.insert {
                it[GroupCheckins.chatId] = "g1"
                it[GroupCheckins.userId] = "u2"
                it[GroupCheckins.checkinDate] = LocalDate.now().toString()
                it[GroupCheckins.streak] = 5
                it[GroupCheckins.totalCount] = 10
                it[GroupCheckins.checkedAt] = now - 1_000L
            }
            GroupCheckins.insert {
                it[GroupCheckins.chatId] = "g1"
                it[GroupCheckins.userId] = "u3"
                it[GroupCheckins.checkinDate] = LocalDate.now().toString()
                it[GroupCheckins.streak] = 2
                it[GroupCheckins.totalCount] = 3
                it[GroupCheckins.checkedAt] = now
            }
            GroupAuditLogs.insert {
                it[GroupAuditLogs.id] = "gal_1"
                it[GroupAuditLogs.chatId] = "g1"
                it[GroupAuditLogs.actorId] = "u2"
                it[GroupAuditLogs.action] = "MEMBER_ADDED"
                it[GroupAuditLogs.createdAt] = now
            }
            GroupAuditLogs.insert {
                it[GroupAuditLogs.id] = "gal_2"
                it[GroupAuditLogs.chatId] = "g1"
                it[GroupAuditLogs.actorId] = "u3"
                it[GroupAuditLogs.action] = "MEMBER_ADDED"
                it[GroupAuditLogs.createdAt] = now
            }
        }

        runBlocking {
            val chains = GroupCheckinRepository.listChains("g1", "u1", 100)
            assertEquals(listOf("chain_1"), chains.map { it.id })
            assertEquals(listOf("u3"), chains.single().entries.map { it.userId })
            assertNull(GroupCheckinRepository.getChain("chain_2", "u1"))
            assertEquals(
                listOf("u2", "u3"),
                GroupCheckinRepository.getChain("chain_1", "u3")!!.entries.map { it.userId }
            )

            val pks = GroupCheckinRepository.listChatPks("g1", "u1", 100)
            assertEquals(listOf("pk_1"), pks.map { it.id })
            assertEquals(0, pks.single().leftCount)
            assertEquals(1, pks.single().rightCount)
            assertEquals(1, pks.single().totalVoters)
            assertNull(GroupCheckinRepository.getPk("pk_2", "u1"))
            val pkForU3 = GroupCheckinRepository.getPk("pk_1", "u3")!!
            assertEquals(1, pkForU3.leftCount)
            assertEquals(1, pkForU3.rightCount)
            assertEquals(2, pkForU3.totalVoters)
            val pkForU1 = GroupCheckinRepository.getPk("pk_1", "u1")!!
            assertEquals(0, pkForU1.leftCount)
            assertEquals(1, pkForU1.rightCount)
            assertEquals(1, pkForU1.totalVoters)
        }

        runBlocking {
            val polls = PollRepository.listChatPolls("g1", "u1", 100)
            assertEquals(listOf("poll_1"), polls.map { it.id })
            assertEquals(listOf(0, 1), polls.single().counts)
            assertEquals(1, polls.single().totalVoters)
            assertNull(PollRepository.getPoll("poll_2", "u1"))

            val snapshots = PollRepository.listChatPollSnapshots("g1", 100, viewerId = "u1")
            assertEquals(listOf("poll_1"), snapshots.map { it.id })
            assertEquals(listOf(0, 1), snapshots.single().counts)
            assertEquals(1, snapshots.single().totalVoters)
        }

        runBlocking {
            val ranking = GroupCheckinRepository.checkinRanking("g1", 100, viewerId = "u1")
            assertEquals(listOf("u3", "u1"), ranking.map { it.userId })

            val mine = GroupCheckinRepository.myCheckin("g1", "u1")!!
            assertEquals(2, mine.todayCount)
            assertEquals(1, mine.todayRank)
            val u2ForU3 = GroupCheckinRepository.checkinForViewer("g1", "u2", "u3")!!
            assertEquals(3, u2ForU3.todayCount)
            assertNull(GroupCheckinRepository.checkinForViewer("g1", "u2", "u1"))
        }

        val members = runBlocking { ConversationParticipantRepository().groupMembers("g1", viewerId = "u1") }
        assertEquals(setOf("u1", "u3"), members.map { it.userId }.toSet())

        val audit = runBlocking { GroupAuditRepository().list("g1", 100, 0, viewerId = "u1") }
        assertEquals(listOf("gal_2"), audit.map { it.id })
        val auditFirstPage = runBlocking { GroupAuditRepository().list("g1", 1, 0, viewerId = "u1") }
        assertEquals(listOf("gal_2"), auditFirstPage.map { it.id })

        val chat = runBlocking { ConversationQueryRepository().getById("g1", viewerId = "u1") }!!
        assertEquals(setOf("u1", "u3"), chat.participants.map { it.id }.toSet())
        val chatList = runBlocking { ConversationQueryRepository().listForUser("u1") }
        assertEquals(setOf("u1", "u3"), chatList.single().participants.map { it.id }.toSet())

        assertFailsWith<IllegalArgumentException> {
            runBlocking {
                ConversationCreationRepository().create(
                    participantIds = listOf("u1", "u2", "u3"),
                    isGroup = true,
                    groupName = "Blocked creation",
                    creatorId = "u1",
                )
            }
        }

        transaction {
            insertMessagingV2MessageFixture("m_blocked", "g1", "u1", now + 100L)
            listOf("u2", "u3").forEach { recipientId ->
                MessagingV2Envelopes.insert {
                    it[id] = "env_m_blocked_$recipientId"
                    it[messageId] = "m_blocked"
                    it[recipientUserId] = recipientId
                    it[recipientDeviceId] = 1
                    it[ciphertextType] = "PREKEY"
                    it[ciphertext] = "cipher-$recipientId"
                    it[serverTimestamp] = now + 100L
                    it[acknowledgedAt] = null
                }
            }
            StarMessages.insert {
                it[StarMessages.userId] = "u2"
                it[StarMessages.messageId] = "m_blocked"
                it[StarMessages.starredAt] = now + 100L
            }
        }
        val inviteJoin = requireNotNull(
            runBlocking {
                GroupInvitationRepository().consumeToken("invite-token-00000000000000000000000000", "u2", maxMembers = 100)
            }
        ) { "join should succeed" }
        val inviteChat = requireNotNull(
            runBlocking { ConversationQueryRepository().getById(inviteJoin.chatId, viewerId = "u2") }
        )
        assertEquals("", inviteChat.lastMessage)
        assertEquals(setOf("u2", "u3"), inviteChat.participants.map { it.id }.toSet())

        val seqChain = runBlocking {
            val created = GroupCheckinRepository.createChain("g1", "u1", "Sequence", "", 3)!!
            GroupCheckinRepository.joinChain(created.id, "u2", "first")
            GroupCheckinRepository.joinChain(created.id, "u3", "middle")
            GroupCheckinRepository.joinChain(created.id, "u1", "last")
            created
        }
        transaction {
            GroupChainEntries.deleteWhere {
                (GroupChainEntries.chainId eq seqChain.id) and (GroupChainEntries.userId eq "u3")
            }
            GroupChainEntries.deleteWhere {
                (GroupChainEntries.chainId eq seqChain.id) and (GroupChainEntries.userId eq "u2")
            }
        }
        runBlocking {
            GroupCheckinRepository.joinChain(seqChain.id, "u2", "again")
            assertEquals(
                listOf(3, 4),
                GroupCheckinRepository.getChain(seqChain.id, "u3")!!.entries.map { it.sequence }
            )
        }

        assertEquals(
            LeaveConversationResult.LEFT,
            runBlocking { ConversationLifecycleRepository().leave("g1", "u2").result },
        )
        transaction {
            assertTrue(
                GroupCheckins.selectAll().where {
                    (GroupCheckins.chatId eq "g1") and (GroupCheckins.userId eq "u2")
                }.empty()
            )
            assertTrue(
                GroupChainEntries.selectAll().where {
                    (GroupChainEntries.userId eq "u2") and
                        (GroupChainEntries.chainId inList listOf("chain_1", "chain_2", seqChain.id))
                }.empty()
            )
            assertTrue(
                GroupPkVotes.selectAll().where {
                    (GroupPkVotes.userId eq "u2") and (GroupPkVotes.pkId inList listOf("pk_1", "pk_2"))
                }.empty()
            )
            assertTrue(
                GroupPollVotes.selectAll().where {
                    (GroupPollVotes.userId eq "u2") and (GroupPollVotes.pollId inList listOf("poll_1", "poll_2"))
                }.empty()
            )
            assertTrue(
                StarMessages.selectAll().where {
                    (StarMessages.messageId eq "m_blocked") and (StarMessages.userId eq "u2")
                }.empty()
            )
            assertTrue(
                MessagingV2Envelopes.selectAll().where {
                    (MessagingV2Envelopes.messageId eq "m_blocked") and
                        (MessagingV2Envelopes.recipientUserId eq "u2")
                }.empty()
            )
            assertTrue(
                MessagingV2Envelopes.selectAll().where {
                    (MessagingV2Envelopes.messageId eq "m_blocked") and
                        (MessagingV2Envelopes.recipientUserId eq "u3")
                }.any()
            )
        }

        assertEquals(
            LeaveConversationResult.LEFT,
            runBlocking { ConversationLifecycleRepository().leave("g1", "u3").result },
        )
        assertNull(runBlocking { GroupCheckinRepository.closePk("pk_1", "u3") })
    }
}
