package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.GroupAuditLogs
import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.BOT_CHAT_PROFILE_WRITE_TABLE
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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

class GroupProfileBehaviorTest {

    private var database: Database? = null
    private val dbCounter = AtomicInteger()

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:group-profile-behavior-${kotlin.random.Random.nextInt(1_000_000)}-${dbCounter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        val now = System.currentTimeMillis()
        transaction {
            listOf("owner", "admin-1", "admin-2", "member-1", "outsider").forEach { userId ->
                Users.insert {
                    it[Users.id] = userId
                    it[Users.name] = userId
                    it[Users.email] = "$userId@test.local"
                    it[Users.passwordHash] = "x"
                }
            }
            Chats.insert {
                it[Chats.id] = GROUP_ID
                it[Chats.isGroup] = true
                it[Chats.chatType] = "GROUP"
                it[Chats.groupName] = "Initial Group"
                it[Chats.groupAnnouncement] = "Initial Announcement"
                it[Chats.groupAvatar] = "/group-avatars/initial.webp"
                it[Chats.memberLimit] = 50
                it[Chats.memberRevision] = 10L
                it[Chats.lastMessageType] = "TEXT"
                it[Chats.lastMessageTime] = now
            }
            Chats.insert {
                it[Chats.id] = DM_ID
                it[Chats.isGroup] = false
                it[Chats.chatType] = "PRIVATE"
                it[Chats.lastMessageType] = "TEXT"
                it[Chats.lastMessageTime] = now
            }
            insertParticipant(GROUP_ID, "owner", "OWNER", now)
            insertParticipant(GROUP_ID, "admin-1", "ADMIN", now)
            insertParticipant(GROUP_ID, "admin-2", "ADMIN", now)
            insertParticipant(GROUP_ID, "member-1", "MEMBER", now)
            insertParticipant(DM_ID, "owner", "MEMBER", now)
            insertParticipant(DM_ID, "member-1", "MEMBER", now)
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { db -> TransactionManager.closeAndUnregister(db) }
        database = null
    }

    @Test
    fun `admin field updates persist values revisions audits sync events and error codes`() = runBlocking {
        setupDb()
        val repo = GroupProfileRepository()

        assertEquals(GroupMemberMutationResult.CHAT_NOT_FOUND, repo.updateName("missing", "owner", "X"))
        assertEquals(GroupMemberMutationResult.NOT_GROUP, repo.updateName(DM_ID, "owner", "X"))
        assertEquals(GroupMemberMutationResult.ACTOR_NOT_PARTICIPANT, repo.updateAnnouncement(GROUP_ID, "outsider", "X"))
        assertEquals(GroupMemberMutationResult.FORBIDDEN, repo.updateMemberLimit(GROUP_ID, "member-1", 100))

        assertEquals(GroupMemberMutationResult.UPDATED, repo.updateName(GROUP_ID, "admin-1", "Renamed"))
        assertEquals(GroupMemberMutationResult.UPDATED, repo.updateAnnouncement(GROUP_ID, "owner", "Updated notice"))
        assertEquals(GroupMemberMutationResult.UPDATED, repo.updateAnnouncement(GROUP_ID, "owner", null))
        assertEquals(GroupMemberMutationResult.UPDATED, repo.updateMemberLimit(GROUP_ID, "admin-1", 120))

        transaction {
            val chat = Chats.selectAll().where { Chats.id eq GROUP_ID }.single()
            assertEquals("Renamed", chat[Chats.groupName])
            assertNull(chat[Chats.groupAnnouncement])
            assertEquals(120, chat[Chats.memberLimit])
            assertEquals(14L, chat[Chats.memberRevision])

            val audits = GroupAuditLogs.selectAll()
                .where { GroupAuditLogs.chatId eq GROUP_ID }
                .orderBy(GroupAuditLogs.createdAt)
                .map { it[GroupAuditLogs.action] }
            assertEquals(
                listOf("GROUP_RENAMED", "ANNOUNCEMENT_UPDATED", "ANNOUNCEMENT_UPDATED", "MEMBER_LIMIT_UPDATED"),
                audits,
            )
            assertMetadataSyncEvents(expectedCount = 4)
        }
    }

    @Test
    fun `avatar update and clear return previous urls and respect access errors`() = runBlocking {
        setupDb()
        val repo = GroupProfileRepository()

        val missing = repo.updateAvatar("missing", "owner", "/group-avatars/new.webp")
        assertEquals(GroupAvatarMutationResult(GroupMemberMutationResult.CHAT_NOT_FOUND, null), missing)
        val nonGroup = repo.clearAvatar(DM_ID, "owner")
        assertEquals(GroupAvatarMutationResult(GroupMemberMutationResult.NOT_GROUP, null), nonGroup)
        val forbidden = repo.clearAvatar(GROUP_ID, "member-1")
        assertEquals(GroupAvatarMutationResult(GroupMemberMutationResult.FORBIDDEN, null), forbidden)

        val updated = repo.updateAvatar(GROUP_ID, "admin-1", "/group-avatars/next.webp")
        assertEquals(GroupAvatarMutationResult(GroupMemberMutationResult.UPDATED, "/group-avatars/initial.webp"), updated)

        val cleared = repo.clearAvatar(GROUP_ID, "owner")
        assertEquals(GroupAvatarMutationResult(GroupMemberMutationResult.UPDATED, "/group-avatars/next.webp"), cleared)

        transaction {
            val chat = Chats.selectAll().where { Chats.id eq GROUP_ID }.single()
            assertNull(chat[Chats.groupAvatar])
            assertEquals(12L, chat[Chats.memberRevision])

            val actions = GroupAuditLogs.selectAll()
                .where { GroupAuditLogs.chatId eq GROUP_ID }
                .map { it[GroupAuditLogs.action] }
            assertEquals(listOf("AVATAR_UPDATED", "AVATAR_CLEARED"), actions)
            assertMetadataSyncEvents(expectedCount = 2)
        }
    }

    @Test
    fun `member title and own nickname enforce role matrix and record target audits`() = runBlocking {
        setupDb()
        val repo = GroupProfileRepository()

        assertEquals(GroupMemberMutationResult.CHAT_NOT_FOUND, repo.updateMemberTitle("missing", "owner", "member-1", "VIP"))
        assertEquals(GroupMemberMutationResult.NOT_GROUP, repo.updateMemberTitle(DM_ID, "owner", "member-1", "VIP"))
        assertEquals(GroupMemberMutationResult.ACTOR_NOT_PARTICIPANT, repo.updateMemberTitle(GROUP_ID, "outsider", "member-1", "VIP"))
        assertEquals(GroupMemberMutationResult.FORBIDDEN, repo.updateMemberTitle(GROUP_ID, "member-1", "admin-1", "Nope"))
        assertEquals(GroupMemberMutationResult.TARGET_NOT_PARTICIPANT, repo.updateMemberTitle(GROUP_ID, "owner", "outsider", "VIP"))
        assertEquals(GroupMemberMutationResult.SELF_NOT_ALLOWED, repo.updateMemberTitle(GROUP_ID, "admin-1", "admin-1", "Self"))
        assertEquals(GroupMemberMutationResult.OWNER_PROTECTED, repo.updateMemberTitle(GROUP_ID, "admin-1", "owner", "Nope"))
        assertEquals(GroupMemberMutationResult.PEER_ADMIN_PROTECTED, repo.updateMemberTitle(GROUP_ID, "admin-1", "admin-2", "Nope"))

        assertEquals(GroupMemberMutationResult.UPDATED, repo.updateMemberTitle(GROUP_ID, "admin-1", "member-1", "Helper"))
        assertEquals(GroupMemberMutationResult.UPDATED, repo.updateMemberTitle(GROUP_ID, "owner", "admin-1", "Mod"))
        assertEquals(GroupMemberMutationResult.UPDATED, repo.updateMemberTitle(GROUP_ID, "owner", "member-1", null))

        assertEquals(GroupMemberMutationResult.CHAT_NOT_FOUND, repo.updateOwnNickname("missing", "member-1", "Nick"))
        assertEquals(GroupMemberMutationResult.NOT_GROUP, repo.updateOwnNickname(DM_ID, "member-1", "Nick"))
        assertEquals(GroupMemberMutationResult.ACTOR_NOT_PARTICIPANT, repo.updateOwnNickname(GROUP_ID, "outsider", "Nick"))
        assertEquals(GroupMemberMutationResult.UPDATED, repo.updateOwnNickname(GROUP_ID, "member-1", "Captain"))
        assertEquals(GroupMemberMutationResult.UPDATED, repo.updateOwnNickname(GROUP_ID, "member-1", null))

        transaction {
            val chat = Chats.selectAll().where { Chats.id eq GROUP_ID }.single()
            assertEquals(15L, chat[Chats.memberRevision])

            val memberRow = ChatParticipants.selectAll()
                .where { (ChatParticipants.chatId eq GROUP_ID) and (ChatParticipants.userId eq "member-1") }
                .single()
            assertNull(memberRow[ChatParticipants.title])
            assertNull(memberRow[ChatParticipants.groupNickname])

            val adminRow = ChatParticipants.selectAll()
                .where { (ChatParticipants.chatId eq GROUP_ID) and (ChatParticipants.userId eq "admin-1") }
                .single()
            assertEquals("Mod", adminRow[ChatParticipants.title])

            val audits = GroupAuditLogs.selectAll()
                .where { GroupAuditLogs.chatId eq GROUP_ID }
                .map { Triple(it[GroupAuditLogs.actorId], it[GroupAuditLogs.action], it[GroupAuditLogs.targetUserId]) }
            assertEquals(
                listOf(
                    Triple("admin-1", "TITLE_UPDATED", "member-1"),
                    Triple("owner", "TITLE_UPDATED", "admin-1"),
                    Triple("owner", "TITLE_UPDATED", "member-1"),
                    Triple("member-1", "NICKNAME_UPDATED", "member-1"),
                    Triple("member-1", "NICKNAME_UPDATED", "member-1"),
                ),
                audits,
            )
            assertMetadataSyncEvents(expectedCount = 5)
        }
    }

    @Test
    fun `bot profile writes and table callbacks enforce deliverability inside serverTransaction`() = runBlocking {
        setupDb()
        val created = BotRepository.create("owner", "Profile Bot", "profile_bot", "desc")
        assertIs<BotCreateResult.Success>(created)
        val botId = created.bot.id
        val now = System.currentTimeMillis()
        transaction {
            insertParticipant(GROUP_ID, botId, "ADMIN", now)
        }

        val repo = GroupProfileRepository()
        val titleSpec = assertNotNull(BOT_CHAT_PROFILE_WRITE_TABLE.find { it.path == "/api/bot/setChatTitle" })
        val descriptionSpec = assertNotNull(BOT_CHAT_PROFILE_WRITE_TABLE.find { it.path == "/api/bot/setChatDescription" })

        assertEquals(GroupMemberMutationResult.UPDATED, titleSpec.apply(repo, GROUP_ID, botId, "Bot Title"))
        assertEquals(GroupMemberMutationResult.UPDATED, descriptionSpec.apply(repo, GROUP_ID, botId, "Bot Desc"))
        assertEquals(GroupMemberMutationResult.UPDATED, descriptionSpec.apply(repo, GROUP_ID, botId, "   "))
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            repo.updateMemberLimit(GROUP_ID, botId, 80, requireBotDeliverable = true),
        )
        assertEquals(
            GroupAvatarMutationResult(GroupMemberMutationResult.UPDATED, "/group-avatars/initial.webp"),
            repo.updateAvatar(GROUP_ID, botId, "/group-avatars/bot.webp", requireBotDeliverable = true),
        )
        assertEquals(
            GroupAvatarMutationResult(GroupMemberMutationResult.UPDATED, "/group-avatars/bot.webp"),
            repo.clearAvatar(GROUP_ID, botId, requireBotDeliverable = true),
        )

        transaction {
            Users.update({ Users.id eq "owner" }) {
                it[Users.suspendedUntil] = System.currentTimeMillis() + 60_000L
            }
        }

        assertEquals(GroupMemberMutationResult.FORBIDDEN, titleSpec.apply(repo, GROUP_ID, botId, "Blocked Title"))
        assertEquals(GroupMemberMutationResult.FORBIDDEN, descriptionSpec.apply(repo, GROUP_ID, botId, "Blocked Desc"))
        assertEquals(
            GroupMemberMutationResult.FORBIDDEN,
            repo.updateMemberLimit(GROUP_ID, botId, 10, requireBotDeliverable = true),
        )
        assertEquals(
            GroupAvatarMutationResult(GroupMemberMutationResult.FORBIDDEN, null),
            repo.updateAvatar(GROUP_ID, botId, "/group-avatars/blocked.webp", requireBotDeliverable = true),
        )
        assertEquals(
            GroupAvatarMutationResult(GroupMemberMutationResult.FORBIDDEN, null),
            repo.clearAvatar(GROUP_ID, botId, requireBotDeliverable = true),
        )

        transaction {
            val chat = Chats.selectAll().where { Chats.id eq GROUP_ID }.single()
            assertEquals("Bot Title", chat[Chats.groupName])
            assertNull(chat[Chats.groupAnnouncement])
            assertEquals(80, chat[Chats.memberLimit])
            assertNull(chat[Chats.groupAvatar])
            assertEquals(16L, chat[Chats.memberRevision])
            assertEquals(6L, GroupAuditLogs.selectAll().where { GroupAuditLogs.chatId eq GROUP_ID }.count())
            assertMetadataSyncEvents(expectedCount = 6)
        }
    }

    private fun assertMetadataSyncEvents(expectedCount: Int) {
        val events = UserEvents.selectAll()
            .where { UserEvents.conversationId eq GROUP_ID }
            .toList()
        assertEquals(expectedCount, events.size)
        events.forEach { event ->
            assertEquals(GROUP_EVENT_SCOPE_USER_ID, event[UserEvents.userId])
            assertEquals(UserEventKind.CONVERSATION, event[UserEvents.kind])
            assertEquals(UserEventPayloadRef.METADATA_CHANGED, event[UserEvents.payloadRef])
        }
    }

    private fun insertParticipant(chatId: String, userId: String, role: String, joinedAt: Long) {
        ChatParticipants.insert {
            it[ChatParticipants.chatId] = chatId
            it[ChatParticipants.userId] = userId
            it[ChatParticipants.role] = role
            it[ChatParticipants.joinedAt] = joinedAt
        }
    }

    private companion object {
        const val GROUP_ID = "group-profile-1"
        const val DM_ID = "dm-profile-1"
    }
}
