package com.maodouchat.server.repository

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatTopicReadStates
import com.maodouchat.server.db.ChatUserSettings
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.DirectChatPairs
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.GroupAuditLogs
import com.maodouchat.server.db.SecretChatPairs
import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.service.ConversationCommandService
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteAll
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach

class ConversationLifecycleBehaviorTest {

    private val databases = mutableListOf<Database>()
    private val counter = AtomicInteger()

    private fun setupDb(userIds: List<String> = listOf("owner", "member", "outsider", "bot1")): Database {
        val url =
            "jdbc:h2:mem:conv-lifecycle-behavior-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        val db = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        databases += db
        initDatabase()
        transaction(db) {
            userIds.forEach { userId ->
                Users.insert {
                    it[id] = userId
                    it[name] = userId
                    it[email] = "$userId@test.local"
                    it[passwordHash] = "x"
                }
            }
        }
        return db
    }

    @AfterEach
    fun tearDownDb() {
        databases.forEach(TransactionManager::closeAndUnregister)
        databases.clear()
    }

    @Test
    fun `leave enforces missing chat non-member bot deliverability and owner transfer guard`() = runBlocking {
        setupDb()
        val creation = ConversationCreationRepository()
        val lifecycle = ConversationLifecycleRepository()
        val commandService = ConversationCommandService(lifecycleRepository = lifecycle)
        val group = creation.create(
            participantIds = listOf("owner", "member", "bot1"),
            isGroup = true,
            groupName = "Guarded group",
            creatorId = "owner",
        )
        val now = System.currentTimeMillis()
        transaction {
            UserEvents.deleteAll()
            BotApps.insert {
                it[id] = "bot1"
                it[ownerUserId] = "owner"
                it[name] = "Bot One"
                it[username] = "bot_one"
                it[tokenHash] = "hash"
                it[tokenPrefix] = "mdc_1"
                it[enabled] = false
                it[createdAt] = now
                it[updatedAt] = now
            }
            ChatUserSettings.insert {
                it[chatId] = group.id
                it[userId] = "owner"
                it[pinnedAt] = 10L
                it[notificationsMuted] = true
                it[archived] = false
                it[markedUnread] = false
                it[updatedAt] = now
            }
        }

        assertEquals(LeaveConversationResult.NOT_PARTICIPANT, lifecycle.leave("missing", "owner").result)
        assertEquals(LeaveConversationResult.NOT_PARTICIPANT, lifecycle.leave(group.id, "outsider").result)
        assertEquals(
            LeaveConversationResult.NOT_PARTICIPANT,
            commandService.leave(group.id, "bot1", requireBotDeliverable = true).result,
        )

        val ownerAttempt = lifecycle.leave(group.id, "owner")
        assertEquals(LeaveConversationResult.OWNER_TRANSFER_REQUIRED, ownerAttempt.result)
        assertTrue(ownerAttempt.wasGroup)
        assertEquals(1L, ownerAttempt.memberRevisionAfter)
        assertEquals(setOf("owner", "member", "bot1"), ownerAttempt.recipientsBefore.toSet())

        transaction {
            assertEquals(3L, ChatParticipants.selectAll().where { ChatParticipants.chatId eq group.id }.count())
            assertEquals(1L, ChatUserSettings.selectAll().where { ChatUserSettings.chatId eq group.id }.count())
            assertEquals(0L, GroupAuditLogs.selectAll().where { GroupAuditLogs.chatId eq group.id }.count())
            assertEquals(0L, UserEvents.selectAll().where { UserEvents.conversationId eq group.id }.count())
        }

        transaction {
            BotApps.update({ BotApps.id eq "bot1" }) { it[enabled] = true }
        }
        val botLeave = commandService.leave(group.id, "bot1", requireBotDeliverable = true)
        assertEquals(LeaveConversationResult.LEFT, botLeave.result)
        assertFalse(botLeave.conversationDeleted)
        assertEquals(2L, botLeave.memberRevisionAfter)
    }

    @Test
    fun `member leave clears own settings and participant state while recording audit and sync event`() = runBlocking {
        setupDb()
        val creation = ConversationCreationRepository()
        val lifecycle = ConversationLifecycleRepository()
        val group = creation.create(
            participantIds = listOf("owner", "member"),
            isGroup = true,
            groupName = "Member leave group",
            creatorId = "owner",
        )
        val now = System.currentTimeMillis()
        transaction {
            UserEvents.deleteAll()
            listOf("owner", "member").forEach { userId ->
                ChatUserSettings.insert {
                    it[chatId] = group.id
                    it[ChatUserSettings.userId] = userId
                    it[pinnedAt] = 5L
                    it[notificationsMuted] = true
                    it[archived] = false
                    it[markedUnread] = false
                    it[updatedAt] = now
                }
                ChatTopicReadStates.insert {
                    it[chatId] = group.id
                    it[topicId] = "general"
                    it[ChatTopicReadStates.userId] = userId
                    it[lastReadMessageId] = "m1"
                    it[lastReadTimestamp] = now
                    it[markedUnread] = false
                    it[updatedAt] = now
                }
            }
        }

        val outcome = lifecycle.leave(group.id, "member")

        assertEquals(LeaveConversationResult.LEFT, outcome.result)
        assertTrue(outcome.wasGroup)
        assertFalse(outcome.conversationDeleted)
        assertEquals(2L, outcome.memberRevisionAfter)
        assertEquals(setOf("owner", "member"), outcome.recipientsBefore.toSet())

        transaction {
            assertEquals(2L, Chats.selectAll().where { Chats.id eq group.id }.single()[Chats.memberRevision])
            assertEquals(0L, ChatUserSettings.selectAll().where { (ChatUserSettings.chatId eq group.id) and (ChatUserSettings.userId eq "member") }.count())
            assertEquals(1L, ChatUserSettings.selectAll().where { (ChatUserSettings.chatId eq group.id) and (ChatUserSettings.userId eq "owner") }.count())
            assertEquals(0L, ChatTopicReadStates.selectAll().where { (ChatTopicReadStates.chatId eq group.id) and (ChatTopicReadStates.userId eq "member") }.count())
            assertEquals(1L, ChatTopicReadStates.selectAll().where { (ChatTopicReadStates.chatId eq group.id) and (ChatTopicReadStates.userId eq "owner") }.count())
            val audit = GroupAuditLogs.selectAll().where { GroupAuditLogs.chatId eq group.id }.single()
            assertEquals("MEMBER_LEFT", audit[GroupAuditLogs.action])
            assertEquals("member", audit[GroupAuditLogs.actorId])
            assertEquals("member", audit[GroupAuditLogs.targetUserId])
            val syncEvent = UserEvents.selectAll().where { UserEvents.conversationId eq group.id }.single()
            assertEquals(GROUP_EVENT_SCOPE_USER_ID, syncEvent[UserEvents.userId])
            assertEquals(UserEventKind.CONVERSATION, syncEvent[UserEvents.kind])
            assertEquals(UserEventPayloadRef.MEMBERSHIP_CHANGED, syncEvent[UserEvents.payloadRef])
        }
    }

    @Test
    fun `channel owner last group member and direct leave return teardown snapshots and clean dependent rows`() = runBlocking {
        setupDb()
        val creation = ConversationCreationRepository()
        val lifecycle = ConversationLifecycleRepository()
        val now = System.currentTimeMillis()

        val channel = creation.create(
            participantIds = listOf("owner", "member"),
            isGroup = true,
            groupName = "Channel teardown",
            creatorId = "owner",
            chatType = ChatType.CHANNEL,
        )
        val soloGroup = creation.create(
            participantIds = listOf("owner"),
            isGroup = true,
            groupName = "Solo teardown",
            creatorId = "owner",
        )
        val direct = creation.getOrCreateDirect("owner", "member")
        val secret = creation.getOrCreateSecret("owner", "member")

        transaction {
            Chats.update({ Chats.id eq channel.id }) { it[groupAvatar] = "/uploads/channel-avatar.png" }
            Chats.update({ Chats.id eq soloGroup.id }) { it[groupAvatar] = "/uploads/group-avatar.png" }
            Chats.update({ Chats.id eq direct.id }) { it[groupAvatar] = "/uploads/ignored-direct-avatar.png" }
            listOf(channel.id to "att_ch", soloGroup.id to "att_grp", direct.id to "att_dir").forEach { (chatId, attId) ->
                EncryptedAttachments.insert {
                    it[id] = attId
                    it[EncryptedAttachments.chatId] = chatId
                    it[uploaderId] = "owner"
                    it[cipherSha256] = "a".repeat(64)
                    it[cipherSize] = 128L
                    it[createdAt] = now
                }
            }
            ChatUserSettings.insert {
                it[chatId] = channel.id
                it[userId] = "owner"
                it[pinnedAt] = 1L
                it[notificationsMuted] = false
                it[archived] = false
                it[markedUnread] = false
                it[updatedAt] = now
            }
        }

        val channelOutcome = lifecycle.leave(channel.id, "owner")
        assertEquals(LeaveConversationResult.LEFT, channelOutcome.result)
        assertTrue(channelOutcome.wasGroup)
        assertTrue(channelOutcome.conversationDeleted)
        assertEquals(2L, channelOutcome.memberRevisionAfter)
        assertEquals(setOf("owner", "member"), channelOutcome.recipientsBefore.toSet())
        assertEquals(listOf("att_ch"), channelOutcome.deletedAttachmentIds)
        assertEquals("/uploads/channel-avatar.png", channelOutcome.deletedGroupAvatarUrl)

        val soloOutcome = lifecycle.leave(soloGroup.id, "owner")
        assertEquals(LeaveConversationResult.LEFT, soloOutcome.result)
        assertTrue(soloOutcome.wasGroup)
        assertTrue(soloOutcome.conversationDeleted)
        assertEquals(2L, soloOutcome.memberRevisionAfter)
        assertEquals(listOf("att_grp"), soloOutcome.deletedAttachmentIds)
        assertEquals("/uploads/group-avatar.png", soloOutcome.deletedGroupAvatarUrl)

        val directOutcome = lifecycle.leave(direct.id, "owner")
        assertEquals(LeaveConversationResult.LEFT, directOutcome.result)
        assertFalse(directOutcome.wasGroup)
        assertTrue(directOutcome.conversationDeleted)
        assertNull(directOutcome.memberRevisionAfter)
        assertEquals(listOf("att_dir"), directOutcome.deletedAttachmentIds)
        assertNull(directOutcome.deletedGroupAvatarUrl)

        val secretOutcome = lifecycle.leave(secret.id, "member")
        assertEquals(LeaveConversationResult.LEFT, secretOutcome.result)
        assertFalse(secretOutcome.wasGroup)
        assertTrue(secretOutcome.conversationDeleted)

        transaction {
            assertEquals(0L, Chats.selectAll().count())
            assertEquals(0L, ChatParticipants.selectAll().count())
            assertEquals(0L, ChatUserSettings.selectAll().count())
            assertEquals(0L, EncryptedAttachments.selectAll().count())
            assertEquals(0L, DirectChatPairs.selectAll().count())
            assertEquals(0L, SecretChatPairs.selectAll().count())
            assertEquals(0L, GroupAuditLogs.selectAll().count())
        }
    }

    @Test
    fun `create rejects invalid inputs and both lifecycle APIs follow newly connected database`() = runBlocking {
        val creation = ConversationCreationRepository()
        val lifecycle = ConversationLifecycleRepository()

        setupDb(listOf("owner", "member"))
        assertFailsWith<ConversationCreationRejected> {
            creation.create(participantIds = emptyList(), isGroup = true, groupName = "Empty")
        }
        assertFailsWith<ConversationCreationRejected> {
            creation.create(participantIds = listOf("member"), isGroup = true, groupName = "No creator", creatorId = "owner")
        }
        val firstGroup = creation.create(
            participantIds = listOf("owner", "member"),
            isGroup = true,
            groupName = "DB1",
            creatorId = "owner",
        )
        transaction {
            assertEquals(1L, Chats.selectAll().count())
            assertEquals(1L, UserEvents.selectAll().where { UserEvents.conversationId eq firstGroup.id }.count())
        }

        setupDb(listOf("owner", "member"))
        assertEquals(LeaveConversationResult.NOT_PARTICIPANT, lifecycle.leave(firstGroup.id, "member").result)
        val secondGroup = creation.create(
            participantIds = listOf("owner", "member"),
            isGroup = true,
            groupName = "DB2",
            creatorId = "owner",
        )
        assertEquals(LeaveConversationResult.LEFT, lifecycle.leave(secondGroup.id, "member").result)
        transaction {
            assertEquals(1L, Chats.selectAll().count())
            assertEquals(secondGroup.id, Chats.selectAll().single()[Chats.id])
            assertEquals(1L, ChatParticipants.selectAll().count())
        }
    }
}
