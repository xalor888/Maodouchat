package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.model.UpdateChatSettingsRequest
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Phase 4 集成测试：验证真实群成员/群元数据/会话设置仓储变更在同一事务内产生
 * `CONVERSATION` 同步事件，且读取可见性符合方案 (a) 群哨兵语义。
 */
class ConversationSyncEventIntegrationTest {

    private var database: Database? = null

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:conv-sync-events-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("u1", "u2", "u3", "u4").forEach { uid ->
                Users.insert {
                    it[id] = uid
                    it[name] = uid
                    it[username] = uid
                    it[email] = "$uid@test.local"
                    it[passwordHash] = "hash"
                }
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `membership and group metadata mutations emit single group-scoped CONVERSATION events`() = runBlocking {
        setupDb()
        val creation = ConversationCreationRepository()
        val membership = GroupMembershipRepository()
        val profile = GroupProfileRepository()
        val moderation = GroupModerationRepository()
        val lifecycle = ConversationLifecycleRepository()
        val syncRepo = UserSyncRepository()

        val group = creation.create(
            participantIds = listOf("u1"),
            isGroup = true,
            groupName = "phase4-group",
            creatorId = "u1",
        )
        // 建会话本身现在会写 1 条 payloadRef=created 事件（由 ConversationCreatedSyncEventTest 专门覆盖），
        // 这里清空基线，保持本类「某次变更恰好产生几条事件」的断言强度。
        transaction { UserEvents.deleteAll() }

        // 1. addMembers (u2, u3) -> 单条群哨兵 membership_changed
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            membership.addMembers(group.id, "u1", listOf("u2", "u3"), maxMembers = 100).result,
        )
        assertGroupEventRows(group.id, listOf(UserEventPayloadRef.MEMBERSHIP_CHANGED))

        // 成员（含新加入的 u2/u3）可见，非成员 u4 不可见
        assertEquals(
            listOf(UserEventPayloadRef.MEMBERSHIP_CHANGED),
            syncRepo.eventsSince("u1", deviceId = 1, sincePts = 0L).events.map { it.payloadRef },
        )
        assertEquals(
            listOf(UserEventPayloadRef.MEMBERSHIP_CHANGED),
            syncRepo.eventsSince("u2", deviceId = 1, sincePts = 0L).events.map { it.payloadRef },
        )
        assertTrue(syncRepo.eventsSince("u4", deviceId = 1, sincePts = 0L).events.isEmpty())

        // 2. updateRole -> membership_changed
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            membership.updateRole(group.id, "u1", "u2", "ADMIN"),
        )
        // 3. updateName -> metadata_changed
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            profile.updateName(group.id, "u1", "phase4-renamed"),
        )
        // 4. updateMemberMute -> metadata_changed
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            moderation.updateMemberMute(group.id, "u1", "u3", System.currentTimeMillis() + 60_000L),
        )
        // 5. transferOwnership -> membership_changed
        assertEquals(
            TransferOwnershipResult.TRANSFERRED,
            membership.transferOwnership(group.id, "u1", "u2"),
        )
        // 6. removeMember (u3) -> membership_changed；被移出者不再属于 chat_participants
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            membership.removeMember(group.id, "u2", "u3"),
        )
        // 7. leave (u1) -> 群仍存活（剩 u2），产生 membership_changed
        assertEquals(
            LeaveConversationResult.LEFT,
            lifecycle.leave(group.id, "u1").result,
        )

        val expectedPayloadRefs = listOf(
            UserEventPayloadRef.MEMBERSHIP_CHANGED,
            UserEventPayloadRef.MEMBERSHIP_CHANGED,
            UserEventPayloadRef.METADATA_CHANGED,
            UserEventPayloadRef.METADATA_CHANGED,
            UserEventPayloadRef.MEMBERSHIP_CHANGED,
            UserEventPayloadRef.MEMBERSHIP_CHANGED,
            UserEventPayloadRef.MEMBERSHIP_CHANGED,
        )
        assertGroupEventRows(group.id, expectedPayloadRefs)

        // 当前在群成员 u2 可见全部 7 条群哨兵事件
        val u2Events = syncRepo.eventsSince("u2", deviceId = 1, sincePts = 0L).events
        assertEquals(expectedPayloadRefs, u2Events.map { it.payloadRef })
        assertTrue(u2Events.all { it.kind == UserEventKind.CONVERSATION && it.conversationId == group.id })

        // 已移出的 u3、已退群的 u1 与非成员 u4 均不可见群哨兵事件（方案 (a) 语义）
        assertTrue(syncRepo.eventsSince("u3", deviceId = 1, sincePts = 0L).events.isEmpty())
        assertTrue(syncRepo.eventsSince("u1", deviceId = 1, sincePts = 0L).events.isEmpty())
        assertTrue(syncRepo.eventsSince("u4", deviceId = 1, sincePts = 0L).events.isEmpty())
    }

    @Test
    fun `user settings and 1to1 disappearing timer emit per-user CONVERSATION events and skip no-ops`() = runBlocking {
        setupDb()
        val creation = ConversationCreationRepository()
        val settings = ConversationSettingsRepository()
        val syncRepo = UserSyncRepository()

        val dm = creation.create(
            participantIds = listOf("u1", "u2"),
            isGroup = false,
            creatorId = "u1",
        )
        // 建会话本身现在会写 1 条 payloadRef=created 事件（由 ConversationCreatedSyncEventTest 专门覆盖），
        // 这里清空基线，保持本类「某次变更恰好产生几条事件」的断言强度。
        transaction { UserEvents.deleteAll() }

        // 个人置顶：仅写 u1 专属行，u2 不可见；重复同值不重复写
        assertEquals(
            ConversationSettingsMutationResult.UPDATED,
            settings.updateUserSettings(dm.id, "u1", UpdateChatSettingsRequest(pinned = true)).result,
        )
        assertEquals(
            ConversationSettingsMutationResult.UPDATED,
            settings.updateUserSettings(dm.id, "u1", UpdateChatSettingsRequest(pinned = true)).result,
        )
        val u1AfterPin = syncRepo.eventsSince("u1", deviceId = 1, sincePts = 0L).events
        assertEquals(1, u1AfterPin.size)
        assertEquals(UserEventKind.CONVERSATION, u1AfterPin.single().kind)
        assertEquals(UserEventPayloadRef.METADATA_CHANGED, u1AfterPin.single().payloadRef)
        assertTrue(syncRepo.eventsSince("u2", deviceId = 1, sincePts = 0L).events.isEmpty())

        // 1:1 阅后即焚：变更时写入双方专属行；重复相同值跳过
        assertEquals(
            ConversationSettingsMutationResult.UPDATED,
            settings.setDisappearingMessages(dm.id, "u1", 86_400).result,
        )
        assertEquals(
            ConversationSettingsMutationResult.UPDATED,
            settings.setDisappearingMessages(dm.id, "u1", 86_400).result,
        )
        assertEquals(2, syncRepo.eventsSince("u1", deviceId = 1, sincePts = 0L).events.size)
        assertEquals(1, syncRepo.eventsSince("u2", deviceId = 1, sincePts = 0L).events.size)
    }

    @Test
    fun `real join paths hide pre-join group events while keeping each new member's own membership_changed event visible`() = runBlocking {
        setupDb()
        val creation = ConversationCreationRepository()
        val membership = GroupMembershipRepository()
        val invitations = GroupInvitationRepository()
        val channels = ChannelSubscriptionRepository(invitationRepository = invitations)
        val syncRepo = UserSyncRepository()
        val preJoinMs = System.currentTimeMillis() - 10_000L

        // 1. addMembers 入群（u2）
        val group = creation.create(
            participantIds = listOf("u1"),
            isGroup = true,
            groupName = "join-cutoff-group",
            creatorId = "u1",
        )
        // 建会话本身现在会写 1 条 payloadRef=created 事件（由 ConversationCreatedSyncEventTest 专门覆盖），
        // 这里清空基线，保持本类「某次变更恰好产生几条事件」的断言强度。
        transaction { UserEvents.deleteAll() }
        transaction {
            ChatParticipants.update({ (ChatParticipants.chatId eq group.id) and (ChatParticipants.userId eq "u1") }) {
                it[joinedAt] = preJoinMs - 1_000L
            }
        }
        val preGroupMsg = syncRepo.recordEvent(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.GROUP_MESSAGE,
            conversationId = group.id,
            payloadRef = "pre_msg_1",
            nowMs = preJoinMs,
        )
        val preGroupMeta = syncRepo.recordEvent(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.CONVERSATION,
            conversationId = group.id,
            payloadRef = UserEventPayloadRef.METADATA_CHANGED,
            nowMs = preJoinMs + 100L,
        )
        assertEquals(
            GroupMemberMutationResult.UPDATED,
            membership.addMembers(group.id, "u1", listOf("u2"), maxMembers = 100).result,
        )
        val u2JoinedAt = transaction {
            ChatParticipants.selectAll()
                .where { (ChatParticipants.chatId eq group.id) and (ChatParticipants.userId eq "u2") }
                .single()[ChatParticipants.joinedAt]
        }
        val u2Events = syncRepo.eventsSince("u2", deviceId = 1, sincePts = 0L).events
        assertEquals(1, u2Events.size, "addMembers 新成员应仅看到自己的入群事件，实际=$u2Events")
        assertEquals(UserEventKind.CONVERSATION, u2Events.single().kind)
        assertEquals(UserEventPayloadRef.MEMBERSHIP_CHANGED, u2Events.single().payloadRef)
        assertEquals(u2JoinedAt, u2Events.single().createdAt)
        assertEquals(u2Events.single().pts, syncRepo.currentPts("u2"))
        val u1Events = syncRepo.eventsSince("u1", deviceId = 1, sincePts = 0L).events
        assertEquals(listOf(preGroupMsg, preGroupMeta, u2Events.single().pts), u1Events.map { it.pts })

        // 2. inviteMembers + accept 入群（u3）
        val preBeforeU3 = syncRepo.recordEvent(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.GROUP_MESSAGE,
            conversationId = group.id,
            payloadRef = "pre_msg_u3",
            nowMs = System.currentTimeMillis() - 5_000L,
        )
        val invite = invitations.inviteMembers(group.id, "u1", listOf("u3"), maxMembers = 100)
        assertEquals(GroupMemberMutationResult.UPDATED, invite.result)
        val inviteId = invitations.listIncoming("u3").single().id
        val accepted = invitations.accept(inviteId, "u3", maxMembers = 100)
        assertEquals(GroupInviteAcceptResult.ACCEPTED, accepted.result)
        val u3Events = syncRepo.eventsSince("u3", deviceId = 1, sincePts = 0L, conversationFilter = group.id).events
        assertEquals(listOf(UserEventPayloadRef.MEMBERSHIP_CHANGED), u3Events.map { it.payloadRef })
        assertTrue(u3Events.single().pts > preBeforeU3)
        val u3JoinedAt = transaction {
            ChatParticipants.selectAll()
                .where { (ChatParticipants.chatId eq group.id) and (ChatParticipants.userId eq "u3") }
                .single()[ChatParticipants.joinedAt]
        }
        assertEquals(u3JoinedAt, u3Events.single().createdAt)

        // 3. consumeToken 入群（u4）
        val tokenResult = invitations.configureToken(
            chatId = group.id,
            actorId = "u1",
            rotate = true,
            expiresAt = System.currentTimeMillis() + 60_000L,
            maxUses = 10,
        )
        assertEquals(GroupMemberMutationResult.UPDATED, tokenResult.result)
        val token = tokenResult.invite!!.token
        val preBeforeU4 = syncRepo.recordEvent(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.GROUP_MESSAGE,
            conversationId = group.id,
            payloadRef = "pre_msg_u4",
            nowMs = System.currentTimeMillis() - 5_000L,
        )
        val joinedByToken = invitations.consumeToken(token, "u4", maxMembers = 100)
        assertTrue(joinedByToken != null && joinedByToken.newlyJoined)
        val u4Events = syncRepo.eventsSince("u4", deviceId = 1, sincePts = 0L, conversationFilter = group.id).events
        assertEquals(listOf(UserEventPayloadRef.MEMBERSHIP_CHANGED), u4Events.map { it.payloadRef })
        assertTrue(u4Events.single().pts > preBeforeU4)
        val u4JoinedAt = transaction {
            ChatParticipants.selectAll()
                .where { (ChatParticipants.chatId eq group.id) and (ChatParticipants.userId eq "u4") }
                .single()[ChatParticipants.joinedAt]
        }
        assertEquals(u4JoinedAt, u4Events.single().createdAt)

        // 4. joinChannel 自助订阅频道（u2）
        val channel = creation.create(
            participantIds = listOf("u1"),
            isGroup = true,
            groupName = "join-cutoff-channel",
            creatorId = "u1",
            chatType = ChatType.CHANNEL,
        )
        assertTrue(channels.updateChannelUsername(channel.id, "u1", "phase4_ch") is ChannelUsernameUpdateResult.Updated)
        val preChannelMsg = syncRepo.recordEvent(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.GROUP_MESSAGE,
            conversationId = channel.id,
            payloadRef = "pre_ch_msg",
            nowMs = System.currentTimeMillis() - 5_000L,
        )
        val joinedCh = channels.joinChannel("phase4_ch", "u2", maxSubscribers = 100)
        assertTrue(joinedCh != null && joinedCh.newlyJoined)
        val u2ChEvents = syncRepo.eventsSince("u2", deviceId = 1, sincePts = 0L, conversationFilter = channel.id).events
        assertEquals(listOf(UserEventPayloadRef.MEMBERSHIP_CHANGED), u2ChEvents.map { it.payloadRef })
        assertTrue(u2ChEvents.single().pts > preChannelMsg)
        val u2ChJoinedAt = transaction {
            ChatParticipants.selectAll()
                .where { (ChatParticipants.chatId eq channel.id) and (ChatParticipants.userId eq "u2") }
                .single()[ChatParticipants.joinedAt]
        }
        assertEquals(u2ChJoinedAt, u2ChEvents.single().createdAt)
    }

    private fun assertGroupEventRows(chatId: String, expectedPayloadRefs: List<String>) {
        transaction {
            val rows = UserEvents
                .selectAll()
                .where { UserEvents.conversationId eq chatId }
                .orderBy(UserEvents.id)
                .toList()
            assertEquals(expectedPayloadRefs.size, rows.size)
            assertTrue(rows.all { it[UserEvents.userId] == GROUP_EVENT_SCOPE_USER_ID })
            assertTrue(rows.all { it[UserEvents.kind] == UserEventKind.CONVERSATION })
            assertEquals(expectedPayloadRefs, rows.map { it[UserEvents.payloadRef] })
        }
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
