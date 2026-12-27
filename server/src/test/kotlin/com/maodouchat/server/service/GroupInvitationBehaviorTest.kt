package com.maodouchat.server.service

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.GroupInvitations
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.GroupInvitationRepository
import com.maodouchat.server.repository.GroupInviteAcceptResult
import com.maodouchat.server.repository.GroupMemberMutationResult
import com.maodouchat.server.repository.create
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class GroupInvitationBehaviorTest {
    private var database: Database? = null

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:group-invitation-behavior-${COUNTER.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("owner", "admin", "member", "invitee", "other", "blocked", "deactivated").forEach { uid ->
                Users.insert {
                    it[id] = uid
                    it[name] = uid
                    it[email] = "$uid@test.local"
                    it[passwordHash] = "x"
                    if (uid == "deactivated") {
                        it[deletedAt] = 1_000L
                    }
                }
            }
            BlockedUsers.insert {
                it[blockerId] = "owner"
                it[blockedId] = "blocked"
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let(TransactionManager::closeAndUnregister)
        database = null
    }

    @Test
    fun `invitation lifecycle enforces guards cancel permissions and accept outcomes`() = runBlocking {
        setupDb()
        val service = GroupInvitationService(GroupInvitationRepository())
        val creationRepo = ConversationCreationRepository()
        val group = creationRepo.create(
            participantIds = listOf("owner", "member"),
            isGroup = true,
            groupName = "Invite Group",
            creatorId = "owner",
        )
        val channel = creationRepo.create(
            participantIds = listOf("owner"),
            isGroup = true,
            groupName = "Channel",
            creatorId = "owner",
            chatType = ChatType.CHANNEL,
        )
        transaction {
            ChatParticipants.insert {
                it[chatId] = group.id
                it[userId] = "admin"
                it[role] = "ADMIN"
                it[joinedAt] = 1L
            }
        }

        assertEquals(
            GroupMemberMutationResult.FORBIDDEN,
            service.inviteMembers(group.id, "member", listOf("invitee"), maxMembers = 10).result,
        )
        assertEquals(
            GroupMemberMutationResult.NOT_GROUP,
            service.inviteMembers(channel.id, "owner", listOf("invitee"), maxMembers = 10).result,
        )
        assertEquals(
            GroupMemberMutationResult.BLOCKED,
            service.inviteMembers(group.id, "owner", listOf("blocked"), maxMembers = 10).result,
        )
        val missingInvite = service.inviteMembers(group.id, "owner", listOf("ghost"), maxMembers = 10)
        assertEquals(GroupMemberMutationResult.USER_NOT_FOUND, missingInvite.result)
        assertEquals("ghost", missingInvite.missingUserId)

        val invited = service.inviteMembers(group.id, "owner", listOf("invitee", "invitee", "member"), maxMembers = 10)
        assertEquals(GroupMemberMutationResult.UPDATED, invited.result)
        assertEquals(listOf("invitee"), invited.invitedUserIds)
        assertEquals(listOf("member"), invited.skippedMemberIds)

        val incoming = service.listIncoming("invitee")
        assertEquals(1, incoming.size)
        val inviteId = incoming.single().id
        assertEquals(3, incoming.single().memberCount)
        assertEquals(inviteId, service.listForChat(group.id).single().id)
        assertEquals("Invite Group", service.get(inviteId)?.chatName)
        assertNull(service.get("missing-invite"))

        assertFalse(service.cancel(inviteId, "member"))
        assertFalse(service.decline(inviteId, "other"))
        assertEquals(GroupInviteAcceptResult.NOT_FOUND, service.accept("missing-invite", "invitee", maxMembers = 10).result)
        assertEquals(GroupInviteAcceptResult.NOT_INVITEE, service.accept(inviteId, "other", maxMembers = 10).result)

        assertTrue(service.cancel(inviteId, "admin"))
        assertTrue(service.cancel(inviteId, "admin"))
        assertEquals(GroupInviteAcceptResult.NOT_PENDING, service.accept(inviteId, "invitee", maxMembers = 10).result)
        assertTrue(service.listIncoming("invitee").isEmpty())

        val reopened = service.inviteMembers(group.id, "admin", listOf("invitee"), maxMembers = 10)
        assertEquals(GroupMemberMutationResult.UPDATED, reopened.result)
        assertEquals(listOf("invitee"), reopened.invitedUserIds)

        val accepted = service.accept(inviteId, "invitee", maxMembers = 10)
        assertEquals(GroupInviteAcceptResult.ACCEPTED, accepted.result)
        assertEquals(2L, accepted.memberRevisionAfter)
        assertEquals(setOf("owner", "admin", "member", "invitee"), accepted.recipientsAfter.toSet())

        transaction {
            GroupInvitations.insert {
                it[id] = "gi_already_member"
                it[chatId] = group.id
                it[userId] = "member"
                it[inviterId] = "owner"
                it[status] = "PENDING"
                it[createdAt] = 1L
                it[updatedAt] = 1L
            }
            GroupInvitations.insert {
                it[id] = "gi_deactivated"
                it[chatId] = group.id
                it[userId] = "deactivated"
                it[inviterId] = "owner"
                it[status] = "PENDING"
                it[createdAt] = 1L
                it[updatedAt] = 1L
            }
        }
        val alreadyMember = service.accept("gi_already_member", "member", maxMembers = 10)
        assertEquals(GroupInviteAcceptResult.ALREADY_MEMBER, alreadyMember.result)
        assertEquals(2L, alreadyMember.memberRevisionAfter)
        assertEquals(
            GroupInviteAcceptResult.USER_DEACTIVATED,
            service.accept("gi_deactivated", "deactivated", maxMembers = 10).result,
        )
    }

    @Test
    fun `invite token configure consume revoke and admin revoke preserve state transitions`() = runBlocking {
        setupDb()
        val service = GroupInvitationService(GroupInvitationRepository())
        val creationRepo = ConversationCreationRepository()
        val groupOne = creationRepo.create(
            participantIds = listOf("owner"),
            isGroup = true,
            groupName = "Token One",
            creatorId = "owner",
        )
        val groupTwo = creationRepo.create(
            participantIds = listOf("owner"),
            isGroup = true,
            groupName = "Token Two",
            creatorId = "owner",
        )
        val channel = creationRepo.create(
            participantIds = listOf("owner"),
            isGroup = true,
            groupName = "Token Channel",
            creatorId = "owner",
            chatType = ChatType.CHANNEL,
        )
        val expiresAt = System.currentTimeMillis() + 60_000L

        assertEquals(
            GroupMemberMutationResult.FORBIDDEN,
            service.configureToken(groupOne.id, "owner", rotate = true, expiresAt = expiresAt, maxUses = 2, requireBotDeliverable = true).result,
        )
        assertEquals(
            GroupMemberMutationResult.FORBIDDEN,
            service.revokeToken(groupOne.id, "owner", requireBotDeliverable = true),
        )

        val initial = service.configureToken(groupOne.id, "owner", rotate = true, expiresAt = expiresAt, maxUses = 1)
        val initialState = assertNotNull(initial.invite)
        assertTrue(initialState.changed)
        assertEquals(0, initialState.usedCount)

        val unchanged = service.configureToken(groupOne.id, "owner", rotate = false, expiresAt = expiresAt, maxUses = 1)
        assertEquals(initialState.token, unchanged.invite?.token)
        assertFalse(assertNotNull(unchanged.invite).changed)

        val updatedLimit = service.configureToken(groupOne.id, "owner", rotate = false, expiresAt = expiresAt, maxUses = 2)
        assertEquals(initialState.token, updatedLimit.invite?.token)
        assertTrue(assertNotNull(updatedLimit.invite).changed)

        assertNull(service.consumeToken("short", "invitee", maxMembers = 10))
        assertNull(service.consumeToken(initialState.token, "deactivated", maxMembers = 10))
        val blockedJoin = assertNotNull(service.consumeToken(initialState.token, "blocked", maxMembers = 10))
        assertFalse(blockedJoin.newlyJoined)
        assertTrue(blockedJoin.blocked)

        val limitJoin = assertNotNull(service.consumeToken(initialState.token, "invitee", maxMembers = 1))
        assertFalse(limitJoin.newlyJoined)
        assertTrue(limitJoin.limitExceeded)

        val joined = assertNotNull(service.consumeToken(initialState.token, "invitee", maxMembers = 10))
        assertTrue(joined.newlyJoined)
        assertEquals(2L, joined.memberRevisionAfter)

        val alreadyJoined = assertNotNull(service.consumeToken(initialState.token, "invitee", maxMembers = 10))
        assertFalse(alreadyJoined.newlyJoined)
        transaction {
            val chat = Chats.selectAll().where { Chats.id eq groupOne.id }.single()
            assertEquals(1, chat[Chats.groupInviteUseCount])
        }

        val rotated = assertNotNull(
            service.configureToken(groupOne.id, "owner", rotate = true, expiresAt = expiresAt, maxUses = 1).invite,
        )
        assertNotEquals(initialState.token, rotated.token)
        assertEquals(0, rotated.usedCount)

        val secondGroupToken = assertNotNull(
            service.configureToken(groupTwo.id, "owner", rotate = true, expiresAt = expiresAt, maxUses = 2).invite,
        ).token
        val channelToken = "channel-token-00000000000000000000000000"
        transaction {
            Chats.update({ Chats.id eq channel.id }) {
                it[groupInviteToken] = channelToken
                it[groupInviteExpiresAt] = expiresAt
                it[groupInviteMaxUses] = 5
            }
        }
        assertTrue(assertNotNull(service.consumeToken(channelToken, "other", maxMembers = 10)).channelRejected)

        assertEquals(GroupMemberMutationResult.UPDATED, service.revokeToken(groupOne.id, "owner"))
        assertNull(service.consumeToken(rotated.token, "other", maxMembers = 10))
        transaction {
            assertEquals(3L, Chats.selectAll().where { Chats.id eq groupOne.id }.single()[Chats.memberRevision])
        }

        val adminRevoked = service.adminRevokeTokens(listOf(groupTwo.id, "missing-chat"))
        assertEquals(listOf(groupTwo.id), adminRevoked)
        assertNull(service.consumeToken(secondGroupToken, "other", maxMembers = 10))
        transaction {
            assertEquals(1L, Chats.selectAll().where { Chats.id eq groupTwo.id }.single()[Chats.memberRevision])
        }
    }

    @Test
    fun `conversation creation uses inviteMembersInTx atomically and rolls back on failure`() = runBlocking {
        setupDb()
        val service = ConversationCreationService(
            ConversationCreationRepository(),
            GroupInvitationService(GroupInvitationRepository()),
        )

        val created = service.create(
            actorId = "owner",
            command = CreateConversationCommand(
                participantIds = listOf("invitee"),
                isGroup = true,
                groupName = "Atomic Invite Group",
                chatType = ChatType.GROUP,
            ),
            maxGroupMembers = 10,
            maxChannelMembers = 10,
        )
        assertEquals(CreateConversationResult.CREATED, created.result)
        assertEquals(listOf("invitee"), created.invitedUserIds)
        val chatId = assertNotNull(created.conversationId)
        transaction {
            assertEquals(
                1L,
                GroupInvitations.selectAll().where {
                    (GroupInvitations.chatId eq chatId) and (GroupInvitations.userId eq "invitee")
                }.count(),
            )
        }

        val aborted = transaction {
            try {
                service.createGroup(
                    actorId = "owner",
                    command = NormalizedCommand.Valid(
                        chatType = ChatType.GROUP,
                        groupName = "Rolled Back Group",
                        allParticipantIds = listOf("owner", "invitee"),
                        inviteeIds = listOf("invitee"),
                    ),
                    maxGroupMembers = 1,
                )
                fail("Expected CreationAbort when inviteMembersInTx rejects member limit")
            } catch (abort: CreationAbort) {
                rollback()
                abort.outcome
            }
        }
        assertEquals(CreateConversationResult.MEMBER_LIMIT_EXCEEDED, aborted.result)
        transaction {
            assertEquals(1L, Chats.selectAll().count())
            assertEquals(1L, GroupInvitations.selectAll().count())
        }
    }

    private companion object {
        val COUNTER = AtomicInteger()
    }
}

