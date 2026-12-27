package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.messaging.v2.ServiceMessagingV2Event
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.model.MessageResponse
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Phase 4 集成测试：验证 Bot/系统服务消息在统一事件流（`user_events`）中的生产语义：
 * - 私聊按已过滤的实际收件人写 `MESSAGE` 事件（被拉黑/被排除用户、非成员、发送方 Bot、无确认设备用户均无事件）；
 * - 群聊/频道写 1 条 `GROUP_MESSAGE` 哨兵行（`user_id = "*"`，O(1) 扇出）；
 * - `publish` 与 `enqueueServiceMessage` 幂等重放不产生第二条事件；
 * - 群内全员不可投递时不写哨兵行；部分排除时不写被排除者信封；
 * - `EDIT`/`DELETE`/`REACTION_SET` 等 `EVENT` 类变更不写 `user_events`。
 */
class ServiceMessageSyncEventIntegrationTest {

    private var database: Database? = null

    private fun setupDb() {
        val url = "jdbc:h2:mem:svc-sync-events-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1"
        database = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        seedUserWithDevice("alice", deviceId = 1)
        seedUserWithDevice("bob", deviceId = 1)
        seedUserWithDevice("carol", deviceId = 1)
        seedUserWithDevice("outsider", deviceId = 1)
        seedUserWithoutDevice("no_device_user")
    }

    @AfterEach
    fun tearDownDb() {
        database?.let(TransactionManager::closeAndUnregister)
        database = null
    }

    private suspend fun createBot(username: String = "sync_bot"): String {
        val created = BotRepository.create("alice", "Sync Bot", username, null)
        assertIs<BotCreateResult.Success>(created)
        return created.bot.id
    }

    private fun seedChat(
        chatId: String,
        isGroup: Boolean,
        chatType: String = if (isGroup) ChatType.GROUP else ChatType.DIRECT,
        members: List<Pair<String, String>>,
    ) {
        transaction {
            Chats.insert {
                it[id] = chatId
                it[Chats.isGroup] = isGroup
                it[Chats.chatType] = chatType
                it[memberRevision] = 1L
            }
            members.forEach { (userId, role) ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = userId
                    it[ChatParticipants.role] = role
                    it[joinedAt] = 1_000L
                }
            }
        }
    }

    @Test
    fun `direct bot service message emits MESSAGE only for filtered eligible recipients with devices`() = runBlocking {
        setupDb()
        val botId = createBot("dm_sync_bot")
        val serviceRepo = ServiceMessageRepository()
        val syncRepo = UserSyncRepository()
        seedChat(
            chatId = "dm_bot_alice",
            isGroup = false,
            chatType = ChatType.DIRECT,
            members = listOf(botId to "MEMBER", "alice" to "MEMBER"),
        )
        seedChat(
            chatId = "dm_bot_bob",
            isGroup = false,
            chatType = ChatType.DIRECT,
            members = listOf(botId to "MEMBER", "bob" to "MEMBER"),
        )
        seedChat(
            chatId = "dm_bot_nodevice",
            isGroup = false,
            chatType = ChatType.DIRECT,
            members = listOf(botId to "MEMBER", "no_device_user" to "MEMBER"),
        )

        // 1. 正常私聊：即便调用方多传了非成员 outsider，也只应给实际参与者 alice 写 1 条 MESSAGE
        val ok = serviceRepo.publish(
            id = "bot_dm_1",
            chatId = "dm_bot_alice",
            botUserId = botId,
            content = "hello alice",
            timestamp = 1_000L,
            recipientUserIds = setOf("alice", "outsider", botId),
        )
        assertIs<Published>(ok)
        assertEquals(1, ok.mailbox.envelopeCount)

        val aliceEvents = syncRepo.eventsSince("alice", deviceId = 1, sincePts = 0L).events
        assertEquals(1, aliceEvents.size)
        assertEquals(UserEventKind.MESSAGE, aliceEvents.single().kind)
        assertEquals("dm_bot_alice", aliceEvents.single().conversationId)
        assertEquals("bot_dm_1", aliceEvents.single().payloadRef)
        assertTrue(syncRepo.eventsSince("outsider", deviceId = 1, sincePts = 0L).events.isEmpty())
        assertTrue(syncRepo.eventsSince(botId, deviceId = 1, sincePts = 0L).events.isEmpty())
        assertEquals(1L, transaction { UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_dm_1" }.count() })

        // 2. 被拉黑/被排除用户：调用方已从 recipientUserIds 移除 bob -> bob 看不到指针事件
        val blocked = serviceRepo.publish(
            id = "bot_dm_blocked",
            chatId = "dm_bot_bob",
            botUserId = botId,
            content = "blocked for bob",
            timestamp = 2_000L,
            recipientUserIds = emptySet(),
        )
        assertIs<Published>(blocked)
        assertEquals(0, blocked.mailbox.envelopeCount)
        assertTrue(syncRepo.eventsSince("bob", deviceId = 1, sincePts = 0L).events.isEmpty())
        assertEquals(0L, transaction { UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_dm_blocked" }.count() })

        // 3. 无确认设备用户：无信封 -> 不写悬空指针事件
        val noDevice = serviceRepo.publish(
            id = "bot_dm_nodevice",
            chatId = "dm_bot_nodevice",
            botUserId = botId,
            content = "no device",
            timestamp = 3_000L,
            recipientUserIds = setOf("no_device_user"),
        )
        assertIs<Published>(noDevice)
        assertEquals(0, noDevice.mailbox.envelopeCount)
        assertTrue(syncRepo.eventsSince("no_device_user", deviceId = 1, sincePts = 0L).events.isEmpty())
        assertEquals(0L, transaction { UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_dm_nodevice" }.count() })
    }

    @Test
    fun `group and channel bot service messages emit single GROUP_MESSAGE sentinel row`() = runBlocking {
        setupDb()
        val botId = createBot("grp_sync_bot")
        val serviceRepo = ServiceMessageRepository()
        val syncRepo = UserSyncRepository()
        seedChat(
            chatId = "grp_bot_1",
            isGroup = true,
            chatType = ChatType.GROUP,
            members = listOf(botId to "MEMBER", "alice" to "OWNER", "bob" to "MEMBER", "carol" to "MEMBER"),
        )
        seedChat(
            chatId = "ch_bot_1",
            isGroup = true,
            chatType = ChatType.CHANNEL,
            members = listOf(botId to "ADMIN", "alice" to "OWNER", "bob" to "MEMBER"),
        )
        // 兼容 chatType = CHANNEL 但 isGroup = false 的存量行
        seedChat(
            chatId = "ch_bot_legacy_flag",
            isGroup = false,
            chatType = ChatType.CHANNEL,
            members = listOf(botId to "OWNER", "alice" to "MEMBER"),
        )

        val grpRes = serviceRepo.publish(
            id = "bot_grp_1",
            chatId = "grp_bot_1",
            botUserId = botId,
            content = "group broadcast",
            timestamp = 1_000L,
            recipientUserIds = setOf("alice", "bob", "carol"),
        )
        assertIs<Published>(grpRes)
        assertEquals(3, grpRes.mailbox.envelopeCount)

        // 群内只应有 1 条哨兵行（user_id = "*"），不是 3 条
        transaction {
            val rows = UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_grp_1" }.toList()
            assertEquals(1, rows.size, "3 人群 Bot 服务消息应只写 1 条共享 GROUP_MESSAGE 哨兵行")
            assertEquals(GROUP_EVENT_SCOPE_USER_ID, rows.single()[UserEvents.userId])
            assertEquals(UserEventKind.GROUP_MESSAGE, rows.single()[UserEvents.kind])
            assertEquals("grp_bot_1", rows.single()[UserEvents.conversationId])
        }
        assertEquals(listOf("bot_grp_1"), syncRepo.eventsSince("alice", deviceId = 1, sincePts = 0L).events.map { it.payloadRef })
        assertEquals(listOf("bot_grp_1"), syncRepo.eventsSince("bob", deviceId = 1, sincePts = 0L).events.map { it.payloadRef })
        assertEquals(listOf("bot_grp_1"), syncRepo.eventsSince("carol", deviceId = 1, sincePts = 0L).events.map { it.payloadRef })
        assertTrue(syncRepo.eventsSince("outsider", deviceId = 1, sincePts = 0L).events.isEmpty())

        // 频道同样只写 1 条哨兵行
        val chRes = serviceRepo.publish(
            id = "bot_ch_1",
            chatId = "ch_bot_1",
            botUserId = botId,
            content = "channel post",
            timestamp = 2_000L,
            recipientUserIds = setOf("alice", "bob"),
        )
        assertIs<Published>(chRes)
        transaction {
            val rows = UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_ch_1" }.toList()
            assertEquals(1, rows.size)
            assertEquals(GROUP_EVENT_SCOPE_USER_ID, rows.single()[UserEvents.userId])
            assertEquals(UserEventKind.GROUP_MESSAGE, rows.single()[UserEvents.kind])
        }

        // chatType = CHANNEL 且 isGroup = false 也按频道写 1 条哨兵行
        val legacyChRes = serviceRepo.publish(
            id = "bot_ch_legacy",
            chatId = "ch_bot_legacy_flag",
            botUserId = botId,
            content = "legacy channel post",
            timestamp = 3_000L,
            recipientUserIds = setOf("alice"),
        )
        assertIs<Published>(legacyChRes)
        transaction {
            val rows = UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_ch_legacy" }.toList()
            assertEquals(1, rows.size)
            assertEquals(GROUP_EVENT_SCOPE_USER_ID, rows.single()[UserEvents.userId])
            assertEquals(UserEventKind.GROUP_MESSAGE, rows.single()[UserEvents.kind])
        }

        // 群内所有收件人均被拉黑/排除（recipientUserIds 为空）-> 0 条哨兵行
        val emptyGrpRes = serviceRepo.publish(
            id = "bot_grp_empty",
            chatId = "grp_bot_1",
            botUserId = botId,
            content = "nobody receives",
            timestamp = 4_000L,
            recipientUserIds = emptySet(),
        )
        assertIs<Published>(emptyGrpRes)
        assertEquals(0, emptyGrpRes.mailbox.envelopeCount)
        assertEquals(0L, transaction { UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_grp_empty" }.count() })

        // 群内部分排除（carol 被排除）：保持 O(1) 1 条哨兵行，且 carol 在信箱中无信封（拿不到消息内容）
        val partialGrpRes = serviceRepo.publish(
            id = "bot_grp_partial",
            chatId = "grp_bot_1",
            botUserId = botId,
            content = "carol excluded",
            timestamp = 5_000L,
            recipientUserIds = setOf("alice", "bob"),
        )
        assertIs<Published>(partialGrpRes)
        assertEquals(setOf("alice", "bob"), partialGrpRes.mailbox.recipientUserIds)
        transaction {
            val rows = UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_grp_partial" }.toList()
            assertEquals(1, rows.size)
            assertEquals(GROUP_EVENT_SCOPE_USER_ID, rows.single()[UserEvents.userId])
            val envelopeUsers = MessagingV2Envelopes.selectAll()
                .where { MessagingV2Envelopes.messageId eq "bot_grp_partial" }
                .map { it[MessagingV2Envelopes.recipientUserId] }
                .toSet()
            assertEquals(setOf("alice", "bob"), envelopeUsers)
        }
    }

    @Test
    fun `replaying publish or enqueueServiceMessage does not emit duplicate events`() = runBlocking {
        setupDb()
        val botId = createBot("replay_sync_bot")
        val serviceRepo = ServiceMessageRepository()
        val v2Repo = MessagingV2Repository { 10_000L }
        seedChat(
            chatId = "dm_replay",
            isGroup = false,
            chatType = ChatType.DIRECT,
            members = listOf(botId to "MEMBER", "alice" to "MEMBER"),
        )
        seedChat(
            chatId = "grp_replay",
            isGroup = true,
            chatType = ChatType.GROUP,
            members = listOf(botId to "MEMBER", "alice" to "MEMBER", "bob" to "MEMBER"),
        )

        // publish 重放：第二次返回 Rejected，事件仍为 1 条
        val firstPublish = serviceRepo.publish(
            id = "bot_pub_replay",
            chatId = "dm_replay",
            botUserId = botId,
            content = "once",
            timestamp = 1_000L,
            recipientUserIds = setOf("alice"),
        )
        assertIs<Published>(firstPublish)
        val secondPublish = serviceRepo.publish(
            id = "bot_pub_replay",
            chatId = "dm_replay",
            botUserId = botId,
            content = "once",
            timestamp = 1_000L,
            recipientUserIds = setOf("alice"),
        )
        assertIs<Rejected>(secondPublish)
        assertEquals(1L, transaction { UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_pub_replay" }.count() })

        // enqueueServiceMessage 直接重放（私聊）：第二次 idempotentReplay = true，事件仍为 1 条
        val dmMsg = MessageResponse(
            id = "bot_enq_dm_replay",
            chatId = "dm_replay",
            senderId = botId,
            content = "direct replay",
            timestamp = 2_000L,
        )
        val enqDm1 = v2Repo.enqueueServiceMessage(dmMsg, setOf("alice"))
        val enqDm2 = v2Repo.enqueueServiceMessage(dmMsg, setOf("alice"))
        assertEquals(false, enqDm1.idempotentReplay)
        assertEquals(true, enqDm2.idempotentReplay)
        assertEquals(1L, transaction { UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_enq_dm_replay" }.count() })

        // enqueueServiceMessage 直接重放（群聊）：第二次 idempotentReplay = true，哨兵行仍为 1 条
        val grpMsg = MessageResponse(
            id = "bot_enq_grp_replay",
            chatId = "grp_replay",
            senderId = botId,
            content = "group replay",
            timestamp = 3_000L,
        )
        val enqGrp1 = v2Repo.enqueueServiceMessage(grpMsg, setOf("alice", "bob"))
        val enqGrp2 = v2Repo.enqueueServiceMessage(grpMsg, setOf("alice", "bob"))
        assertEquals(false, enqGrp1.idempotentReplay)
        assertEquals(true, enqGrp2.idempotentReplay)
        assertEquals(1L, transaction { UserEvents.selectAll().where { UserEvents.payloadRef eq "bot_enq_grp_replay" }.count() })
    }

    @Test
    fun `service mutation EVENT operations do not emit user_events`() = runBlocking {
        setupDb()
        val botId = createBot("evt_sync_bot")
        val serviceRepo = ServiceMessageRepository()
        val v2Repo = MessagingV2Repository { 10_000L }
        seedChat(
            chatId = "grp_evt",
            isGroup = true,
            chatType = ChatType.GROUP,
            members = listOf(botId to "MEMBER", "alice" to "OWNER", "bob" to "MEMBER"),
        )

        val published = serviceRepo.publish(
            id = "bot_evt_target",
            chatId = "grp_evt",
            botUserId = botId,
            content = "initial",
            timestamp = 1_000L,
            recipientUserIds = setOf("alice", "bob"),
        )
        assertIs<Published>(published)
        val baselineEventCount = transaction { UserEvents.selectAll().count() }
        assertEquals(1L, baselineEventCount)

        // EDIT / DELETE / REACTION_SET / 系统 DELETE 均不应新增 user_events
        serviceRepo.editOwn("bot_evt_target", botId, "edited", 1_100L)
        v2Repo.enqueueServiceEvent(
            id = "bot_event_edit_1",
            conversationId = "grp_evt",
            senderUserId = botId,
            clientTimestamp = 1_100L,
            event = ServiceMessagingV2Event(
                action = "EDIT",
                targetMessageId = "bot_evt_target",
                content = "edited",
                editedAt = 1_100L,
            ),
            recipientUserIds = setOf("alice", "bob"),
        )
        serviceRepo.setReaction("bot_evt_target", botId, "👍")
        v2Repo.enqueueServiceEvent(
            id = "bot_event_react_1",
            conversationId = "grp_evt",
            senderUserId = botId,
            clientTimestamp = 1_200L,
            event = ServiceMessagingV2Event(
                action = "REACTION_SET",
                targetMessageId = "bot_evt_target",
                reactionEmoji = "👍",
            ),
            recipientUserIds = setOf("alice", "bob"),
        )
        serviceRepo.deleteOwn("bot_evt_target", botId)
        v2Repo.enqueueServiceEvent(
            id = "bot_event_del_1",
            conversationId = "grp_evt",
            senderUserId = botId,
            clientTimestamp = 1_300L,
            event = ServiceMessagingV2Event(
                action = "DELETE",
                targetMessageId = "bot_evt_target",
            ),
            recipientUserIds = setOf("alice", "bob"),
        )
        v2Repo.enqueueServiceEvent(
            id = "system_event_del_1",
            conversationId = "grp_evt",
            senderUserId = "system",
            clientTimestamp = 1_400L,
            event = ServiceMessagingV2Event(
                action = "DELETE",
                targetMessageId = "bot_evt_target",
            ),
            recipientUserIds = setOf("alice", "bob"),
        )

        assertEquals(baselineEventCount, transaction { UserEvents.selectAll().count() })
    }

    private fun seedUserWithoutDevice(userId: String) {
        transaction {
            Users.insert {
                it[id] = userId
                it[name] = userId
                it[username] = userId
                it[email] = "$userId@example.com"
                it[passwordHash] = "hash"
            }
        }
    }

    private fun seedUserWithDevice(userId: String, deviceId: Int) {
        seedUserWithoutDevice(userId)
        transaction {
            SignalDevices.insert {
                it[SignalDevices.userId] = userId
                it[SignalDevices.deviceId] = deviceId
                it[deviceName] = "$userId-$deviceId"
                it[status] = "CONFIRMED"
                it[confirmedAt] = 1L
                it[confirmedByDeviceId] = deviceId
                it[createdAt] = 1L
                it[lastSeenAt] = 1L
            }
            listOf("identity_key", "registration_id", "signed_pre_key", "signed_pre_key_signature")
                .forEach { keyType ->
                    SignalKeys.insert {
                        it[id] = "$userId-$deviceId-$keyType"
                        it[SignalKeys.userId] = userId
                        it[SignalKeys.deviceId] = deviceId
                        it[SignalKeys.keyType] = keyType
                        it[keyData] = "x"
                        it[createdAt] = 1L
                    }
                }
        }
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
