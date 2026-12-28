package com.maodouchat.server.repository

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatUserSettings
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.DirectChatPairs
import com.maodouchat.server.db.SecretChatPairs
import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.model.UpdateChatSettingsRequest
import com.maodouchat.server.service.ConversationCommandService
import com.maodouchat.server.service.ConversationCreationService
import com.maodouchat.server.service.CreateConversationCommand
import com.maodouchat.server.service.CreateConversationResult
import com.maodouchat.server.service.DisappearingMessagePolicy
import com.maodouchat.server.service.GroupInvitationService
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteAll
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach

class ConversationSettingsAndPairsBehaviorTest {

    private var database: Database? = null
    private val databases = mutableListOf<Database>()
    private val counter = AtomicInteger()

    private fun setupDb(userIds: List<String> = listOf("u1", "u2", "u3", "outsider")): Database {
        val url =
            "jdbc:h2:mem:conv-settings-pairs-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        val db = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        database = db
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
        database = null
    }

    @Test
    fun `settings repository handles missing chat mute queries pin clearing and no-op events`() = runBlocking {
        setupDb()
        val creation = ConversationCreationRepository()
        val settings = ConversationSettingsRepository()
        val chatId = creation.getOrCreateDirect("u1", "u2").id
        transaction { UserEvents.deleteAll() }

        assertEquals(
            ConversationSettingsMutationResult.CHAT_NOT_FOUND,
            settings.updateUserSettings("missing", "u1", UpdateChatSettingsRequest(pinned = true)).result,
        )
        assertEquals(
            ConversationSettingsMutationResult.CHAT_NOT_FOUND,
            settings.setDisappearingMessages("missing", "u1", 60).result,
        )
        assertEquals(
            ConversationSettingsMutationResult.NOT_PARTICIPANT,
            settings.setDisappearingMessages(chatId, "outsider", 60).result,
        )
        assertFalse(settings.areNotificationsMuted(chatId, "u1"))
        assertEquals(emptySet(), settings.mutedUserIds(chatId, emptyList()))

        val firstPin = settings.updateUserSettings(chatId, "u1", UpdateChatSettingsRequest(pinned = true, notificationsMuted = true))
        assertEquals(ConversationSettingsMutationResult.UPDATED, firstPin.result)
        val pinnedAt = firstPin.settings!!.pinnedAt
        assertTrue(pinnedAt > 0L)
        assertTrue(settings.areNotificationsMuted(chatId, "u1"))
        assertFalse(settings.areNotificationsMuted(chatId, "u2"))
        assertEquals(setOf("u1"), settings.mutedUserIds(chatId, listOf("u1", "u1", "u2", "outsider")))

        val rePinned = settings.updateUserSettings(chatId, "u1", UpdateChatSettingsRequest(pinned = true))
        assertEquals(pinnedAt, rePinned.settings!!.pinnedAt)

        val unpinned = settings.updateUserSettings(chatId, "u1", UpdateChatSettingsRequest(pinned = false, notificationsMuted = false))
        assertEquals(0L, unpinned.settings!!.pinnedAt)
        assertFalse(settings.areNotificationsMuted(chatId, "u1"))
        assertEquals(emptySet(), settings.mutedUserIds(chatId, listOf("u1", "u2")))

        transaction {
            assertEquals(2L, UserEvents.selectAll().where { UserEvents.conversationId eq chatId }.count())
        }
    }

    @Test
    fun `direct and secret pairs enforce self check deleted users stale mapping repair and concurrency`() = runBlocking {
        setupDb()
        val creation = ConversationCreationRepository()

        assertNull(creation.findDirect("u1", "u1"))
        assertNull(creation.findSecret("u1", "u1"))
        assertNull(creation.findDirect("u1", "u2"))
        assertNull(creation.findSecret("u1", "u2"))
        assertEquals(
            ConversationCreationFailure.DIRECT_SELF,
            assertFailsWith<ConversationCreationRejected> { creation.getOrCreateDirect("u1", "u1") }.failure,
        )
        assertEquals(
            ConversationCreationFailure.DIRECT_SELF,
            assertFailsWith<ConversationCreationRejected> { creation.getOrCreateSecret("u1", "u1") }.failure,
        )

        val secretIds = (1..6).map {
            async(Dispatchers.IO) {
                creation.getOrCreateSecret("u1", "u2").id
            }
        }.awaitAll()
        assertEquals(1, secretIds.toSet().size)
        val secretId = secretIds.first()
        assertTrue(secretId.startsWith("s_"))
        assertEquals(secretId, creation.findSecret("u2", "u1")?.id)
        transaction {
            val chat = Chats.selectAll().where { Chats.id eq secretId }.single()
            assertEquals(ChatType.SECRET, chat[Chats.chatType])
            assertEquals(DisappearingMessagePolicy.SECRET_DEFAULT_SECONDS, chat[Chats.disappearingMessageSeconds])
        }

        val directForU1U3 = creation.getOrCreateDirect("u1", "u3")
        transaction {
            DirectChatPairs.insert {
                it[pairKey] = "u1:u2"
                it[chatId] = secretId
                it[createdAt] = System.currentTimeMillis()
            }
            SecretChatPairs.insert {
                it[pairKey] = "u1:u3"
                it[chatId] = directForU1U3.id
                it[createdAt] = System.currentTimeMillis()
            }
        }
        assertNull(creation.findDirect("u1", "u2"))
        assertNull(creation.findSecret("u1", "u3"))
        transaction {
            assertEquals(0L, DirectChatPairs.selectAll().where { DirectChatPairs.pairKey eq "u1:u2" }.count())
            assertEquals(0L, SecretChatPairs.selectAll().where { SecretChatPairs.pairKey eq "u1:u3" }.count())
        }

        val repairedDirect = creation.getOrCreateDirect("u1", "u2")
        assertTrue(repairedDirect.id.startsWith("c_"))
        assertNotEquals(secretId, repairedDirect.id)
        assertEquals(repairedDirect.id, creation.findDirect("u2", "u1")?.id)

        transaction {
            Users.update({ Users.id eq "u2" }) {
                it[deletedAt] = System.currentTimeMillis()
            }
        }
        assertNull(creation.findDirect("u1", "u2"))
        assertNull(creation.findSecret("u1", "u2"))
    }

    @Test
    fun `creation service routes paired chats through single-tx pair APIs and preserves error mapping`() = runBlocking {
        setupDb()
        val creationService = ConversationCreationService(
            ConversationCreationRepository(),
            GroupInvitationService(GroupInvitationRepository()),
        )
        val commandService = ConversationCommandService(creationService = creationService)

        val missing = commandService.create(
            actorId = "u1",
            command = CreateConversationCommand(listOf("ghost"), false, null, ChatType.DIRECT),
            maxGroupMembers = 20,
            maxChannelMembers = 100,
        )
        assertEquals(CreateConversationResult.PARTICIPANT_NOT_FOUND, missing.result)
        assertEquals("ghost", missing.missingUserId)

        transaction {
            BlockedUsers.insert {
                it[blockerId] = "u3"
                it[blockedId] = "u1"
            }
        }
        val blocked = commandService.create(
            actorId = "u1",
            command = CreateConversationCommand(listOf("u3"), false, null, ChatType.SECRET),
            maxGroupMembers = 20,
            maxChannelMembers = 100,
        )
        assertEquals(CreateConversationResult.PARTICIPANT_BLOCKED, blocked.result)

        val first = commandService.create(
            actorId = "u1",
            command = CreateConversationCommand(listOf("u2"), false, null, ChatType.DIRECT),
            maxGroupMembers = 20,
            maxChannelMembers = 100,
        )
        val second = commandService.create(
            actorId = "u2",
            command = CreateConversationCommand(listOf("u1"), false, null, ChatType.DIRECT),
            maxGroupMembers = 20,
            maxChannelMembers = 100,
        )
        assertEquals(CreateConversationResult.CREATED, first.result)
        assertEquals(first.conversationId, second.conversationId)

        val secret = commandService.create(
            actorId = "u1",
            command = CreateConversationCommand(listOf("u2"), false, null, ChatType.SECRET),
            maxGroupMembers = 20,
            maxChannelMembers = 100,
        )
        assertEquals(CreateConversationResult.CREATED, secret.result)
        assertNotEquals(first.conversationId, secret.conversationId)
    }

    @Test
    fun `settings and pairs follow newly connected database across serverTransaction calls`() = runBlocking {
        val creation = ConversationCreationRepository()
        val settings = ConversationSettingsRepository()

        setupDb(listOf("u1", "u2"))
        val firstDirect = creation.getOrCreateDirect("u1", "u2")
        val firstSecret = creation.getOrCreateSecret("u1", "u2")
        settings.updateUserSettings(firstDirect.id, "u1", UpdateChatSettingsRequest(notificationsMuted = true))
        assertTrue(settings.areNotificationsMuted(firstDirect.id, "u1"))
        assertEquals(firstSecret.id, creation.findSecret("u1", "u2")?.id)

        setupDb(listOf("u1", "u2"))
        assertNull(creation.findDirect("u1", "u2"))
        assertNull(creation.findSecret("u1", "u2"))
        assertFalse(settings.areNotificationsMuted(firstDirect.id, "u1"))
        assertEquals(emptySet(), settings.mutedUserIds(firstDirect.id, listOf("u1", "u2")))
        val secondDirect = creation.getOrCreateDirect("u1", "u2")
        assertNotEquals(firstDirect.id, secondDirect.id)
        transaction {
            assertEquals(1L, Chats.selectAll().count())
            assertEquals(2L, ChatParticipants.selectAll().count())
            assertEquals(0L, ChatUserSettings.selectAll().count())
        }
    }
}
