package com.maodouchat.server.messaging.v2

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatTopicMessages
import com.maodouchat.server.db.ChatTopicReadStates
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.PinnedMessages
import com.maodouchat.server.db.ServiceMessageReactions
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.StarMessages
import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.retention.MailboxRetentionPolicy
import com.maodouchat.server.messaging.retention.MailboxRetentionService
import com.maodouchat.server.model.CreateReportRequest
import com.maodouchat.server.model.MessageResponse
import com.maodouchat.server.repository.CreateResult
import com.maodouchat.server.repository.ExecuteActionResult
import com.maodouchat.server.repository.ReportWorkflow
import com.maodouchat.server.repository.createReport
import com.maodouchat.server.repository.executeActionAfterBusinessSuccess
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MessagingV2ClusterBehaviorTest {

    private val databases = mutableListOf<Database>()

    @AfterEach
    fun tearDown() {
        databases.asReversed().forEach(TransactionManager::closeAndUnregister)
        databases.clear()
    }

    @Test
    fun `message admission enforces direct coverage, replay bypass, topic rules, and atomic rollback`() = runBlocking {
        val db = connectDb("admission-behavior")
        seedUser(db, "alice")
        seedUser(db, "bob")
        seedUser(db, "carol")
        seedDeviceWithBundle(db, "alice", 1, status = "CONFIRMED")
        seedDeviceWithBundle(db, "bob", 1, status = "CONFIRMED")
        seedDeviceWithBundle(db, "carol", 1, status = "PENDING")
        seedChat(db, "dm-no-peer-device", isGroup = false, members = listOf("alice", "carol"), memberRevision = 1L)
        seedChat(db, "group-topic", isGroup = true, members = listOf("alice", "bob", "carol"), memberRevision = 4L)
        transaction(db) {
            ChatTopics.insert {
                it[id] = "topic-open"
                it[chatId] = "group-topic"
                it[title] = "Open"
                it[titleNormalized] = "open"
                it[isClosed] = false
                it[createdBy] = "alice"
                it[createdAt] = 10L
                it[updatedAt] = 10L
            }
            ChatTopics.insert {
                it[id] = "topic-closed"
                it[chatId] = "group-topic"
                it[title] = "Closed"
                it[titleNormalized] = "closed"
                it[isClosed] = true
                it[createdBy] = "alice"
                it[createdAt] = 10L
                it[updatedAt] = 10L
            }
        }
        val repository = MessagingV2Repository { 15_000L }

        assertFailsWith<MessagingV2CoverageException> {
            repository.send(
                SendMessageV2Command(
                    id = "dm-missing-peer",
                    conversationId = "dm-no-peer-device",
                    senderUserId = "alice",
                    senderDeviceId = 1,
                    kind = "DATA",
                    clientTimestamp = 100L,
                    groupRevision = null,
                    envelopes = emptyList(),
                ),
            )
        }
        assertFailsWith<MessagingV2TopicNotGroupException> {
            repository.send(
                SendMessageV2Command(
                    id = "dm-topic-invalid",
                    conversationId = "dm-no-peer-device",
                    senderUserId = "alice",
                    senderDeviceId = 1,
                    kind = "DATA",
                    clientTimestamp = 101L,
                    groupRevision = null,
                    topicId = "topic-open",
                    envelopes = emptyList(),
                ),
            )
        }

        val groupCommand = SendMessageV2Command(
            id = "grp-topic-msg",
            conversationId = "group-topic",
            senderUserId = "alice",
            senderDeviceId = 1,
            kind = "DATA",
            clientTimestamp = 200L,
            groupRevision = 4L,
            topicId = "topic-open",
            envelopes = listOf(OutboundEnvelope(DeviceTarget("bob", 1), "SENDER_KEY", "ct-bob")),
        )
        assertFailsWith<MessagingV2TopicNotFoundException> {
            repository.send(groupCommand.copy(id = "grp-topic-missing", topicId = "missing"))
        }
        assertFailsWith<MessagingV2TopicClosedException> {
            repository.send(groupCommand.copy(id = "grp-topic-closed", topicId = "topic-closed"))
        }
        assertFailsWith<MessagingV2AttachmentNotReadyException> {
            repository.send(groupCommand.copy(id = "grp-topic-bad-att", attachmentIds = listOf("missing-att")))
        }
        transaction(db) {
            assertNull(MessagingV2Messages.selectAll().where { MessagingV2Messages.id eq "grp-topic-bad-att" }.firstOrNull())
            assertEquals(0L, MessagingV2Envelopes.selectAll().where { MessagingV2Envelopes.messageId eq "grp-topic-bad-att" }.count())
            assertEquals(0L, UserEvents.selectAll().where { UserEvents.payloadRef eq "grp-topic-bad-att" }.count())
            assertEquals(0L, ChatTopicMessages.selectAll().where { ChatTopicMessages.messageId eq "grp-topic-bad-att" }.count())
        }

        var admissions = 0
        val firstSend = repository.send(groupCommand) { admissions++; true }
        assertFalse(firstSend.idempotentReplay)
        assertEquals("topic-open", firstSend.topicId)
        assertEquals(setOf("bob"), firstSend.recipientUserIds)
        assertEquals(setOf("alice", "bob", "carol"), firstSend.topicRecipientUserIds)

        val replaySend = repository.send(groupCommand) { admissions++; false }
        assertTrue(replaySend.idempotentReplay)
        assertEquals("topic-open", replaySend.topicId)
        assertEquals(1, admissions)
        assertFailsWith<MessagingV2DuplicateMessageException> {
            repository.send(groupCommand.copy(topicId = "topic-closed"))
        }
        transaction(db) {
            assertEquals(1L, UserEvents.selectAll().where { UserEvents.payloadRef eq "grp-topic-msg" }.count())
            assertEquals(1L, ChatTopicMessages.selectAll().where { ChatTopicMessages.messageId eq "grp-topic-msg" }.count())
            val readState = ChatTopicReadStates.selectAll().where {
                ChatTopicReadStates.userId eq "alice"
            }.single()
            assertEquals("grp-topic-msg", readState[ChatTopicReadStates.lastReadMessageId])
            assertEquals(15_000L, readState[ChatTopicReadStates.lastReadTimestamp])
        }
    }

    @Test
    fun `mailbox pending paginates in sequence order and acknowledge stays device scoped`() = runBlocking {
        val db = connectDb("mailbox-behavior")
        seedUser(db, "alice")
        seedUser(db, "bob")
        seedChat(db, "group-1", isGroup = true, members = listOf("alice", "bob"))
        seedMessage(db, "msg-1", "group-1", "alice", "DATA", MessagingV2RecordClass.MESSAGE)
        seedMessage(db, "msg-2", "group-1", "alice", "DATA", MessagingV2RecordClass.MESSAGE)
        seedMessage(db, "msg-3", "group-1", "alice", "DATA", MessagingV2RecordClass.MESSAGE)
        seedEnvelope(db, "env-1", "msg-1", "bob", 1, timestamp = 100L)
        seedEnvelope(db, "env-2", "msg-2", "bob", 1, timestamp = 101L)
        seedEnvelope(db, "env-3", "msg-3", "bob", 1, timestamp = 102L)
        seedEnvelope(db, "env-foreign", "msg-1", "bob", 2, timestamp = 100L)

        var now = 5_000L
        val mailbox = EnvelopeMailboxStore { now }
        assertEquals(0, mailbox.acknowledge("bob", 1, emptySet()))
        assertEquals(0, mailbox.acknowledge("bob", 1, setOf("env-foreign")))

        val firstPage = mailbox.pending("bob", 1, limit = 2)
        assertTrue(firstPage.hasMore)
        assertEquals(listOf("env-1", "env-2"), firstPage.envelopes.map { envelope -> envelope.envelopeId })

        assertEquals(1, mailbox.acknowledge("bob", 1, setOf("env-1", "env-foreign")))
        val ackedAtFirst = transaction(db) {
            MessagingV2Envelopes.selectAll().where { MessagingV2Envelopes.id eq "env-1" }.single()[MessagingV2Envelopes.acknowledgedAt]
        }
        assertEquals(5_000L, ackedAtFirst)

        now = 9_000L
        assertEquals(1, mailbox.acknowledge("bob", 1, setOf("env-1")))
        val ackedAtReplay = transaction(db) {
            MessagingV2Envelopes.selectAll().where { MessagingV2Envelopes.id eq "env-1" }.single()[MessagingV2Envelopes.acknowledgedAt]
        }
        assertEquals(5_000L, ackedAtReplay)

        val remainingPage = mailbox.pending("bob", 1, limit = 2)
        assertFalse(remainingPage.hasMore)
        assertEquals(listOf("env-2", "env-3"), remainingPage.envelopes.map { envelope -> envelope.envelopeId })
        assertEquals(1, mailbox.pending("bob", 2, limit = 10).envelopes.size)
    }

    @Test
    fun `metadata in-tx helpers compose cleanly with executeActionAfterBusinessSuccess`() = runBlocking {
        val db = connectDb("metadata-intx")
        seedUser(db, "alice")
        seedUser(db, "bob")
        seedUser(db, "moderator")
        seedChat(db, "group-1", isGroup = true, members = listOf("alice", "bob"))
        seedMessage(db, "msg-visible", "group-1", "alice", "DATA", MessagingV2RecordClass.MESSAGE)
        seedMessage(db, "msg-event", "group-1", "alice", "SERVICE", MessagingV2RecordClass.EVENT)
        seedEnvelope(db, "env-visible", "msg-visible", "bob", 1, timestamp = 100L)
        seedEnvelope(db, "env-event", "msg-event", "bob", 1, timestamp = 101L)
        transaction(db) {
            EncryptedAttachments.insert {
                it[id] = "att-1"
                it[chatId] = "group-1"
                it[uploaderId] = "alice"
                it[messageId] = "msg-visible"
                it[cipherSha256] = "a".repeat(64)
                it[cipherSize] = 10L
                it[uploadedBytes] = 10L
                it[status] = "COMMITTED"
                it[createdAt] = 1L
            }
            StarMessages.insert {
                it[userId] = "bob"
                it[messageId] = "msg-visible"
            }
            PinnedMessages.insert {
                it[chatId] = "group-1"
                it[messageId] = "msg-visible"
                it[pinnedBy] = "alice"
            }
            ServiceMessages.insert {
                it[id] = "msg-visible"
                it[chatId] = "group-1"
                it[senderId] = "alice"
                it[content] = "body"
                it[type] = "TEXT"
                it[timestamp] = 100L
            }
            ServiceMessageReactions.insert {
                it[messageId] = "msg-visible"
                it[botUserId] = "alice"
                it[emoji] = "ok"
                it[reactedAt] = 101L
            }
        }
        val repository = MessagingV2Repository()
        val reportWorkflow = ReportWorkflow()
        val created = reportWorkflow.createReport(
            reporterId = "bob",
            request = CreateReportRequest(
                targetType = "MESSAGE",
                targetId = "msg-visible",
                reason = "abuse",
            ),
        )
        assertTrue(created is CreateResult.Success)
        val reportId = created.report.id

        assertNull(repository.messageMetadata("missing"))
        assertNull(repository.deleteMessageForModeration("msg-event"))
        assertNotNull(repository.messageMetadata("msg-event"))

        var deletedAttachments: List<String> = emptyList()
        val completed = reportWorkflow.executeActionAfterBusinessSuccess(
            reportId = reportId,
            reviewerId = "moderator",
            action = "DELETE_CONTENT",
            resolutionNote = "removed",
            businessAction = { pending ->
                val messageId = pending.messageId ?: pending.targetId
                val deleted = repository.deleteMessageForModerationInTx(messageId)
                if (deleted != null) {
                    deletedAttachments = deleted.deletedAttachmentIds
                    true
                } else {
                    repository.messageMetadataInTx(messageId) == null
                }
            },
        )
        assertTrue(completed is ExecuteActionResult.Completed)
        assertEquals(listOf("att-1"), deletedAttachments)
        assertNull(repository.messageMetadata("msg-visible"))
        transaction(db) {
            assertTrue(EncryptedAttachments.selectAll().empty())
            assertTrue(StarMessages.selectAll().empty())
            assertTrue(PinnedMessages.selectAll().empty())
            assertTrue(ServiceMessages.selectAll().empty())
            assertTrue(ServiceMessageReactions.selectAll().empty())
            assertEquals(0L, MessagingV2Envelopes.selectAll().where { MessagingV2Envelopes.messageId eq "msg-visible" }.count())
        }

        val repeatCheck = reportWorkflow.createReport(
            reporterId = "bob",
            request = CreateReportRequest(targetType = "MESSAGE", targetId = "msg-event", reason = "test"),
        )
        assertTrue(repeatCheck is CreateResult.Failure)
    }

    @Test
    fun `retention service batches active device checks and honors priority and pagination`() = runBlocking {
        val db = connectDb("retention-batch")
        seedUser(db, "sender")
        seedUser(db, "u1")
        seedUser(db, "u2")
        seedDeviceWithBundle(db, "u1", 1, status = "CONFIRMED")
        seedDeviceWithBundle(db, "u2", 1, status = "CONFIRMED")
        seedChat(db, "chat-1", isGroup = true, members = listOf("sender", "u1", "u2"))
        val now = 10_000L
        seedMessage(db, "m-1", "chat-1", "sender", "DATA", MessagingV2RecordClass.MESSAGE)
        seedMessage(db, "m-2", "chat-1", "sender", "DATA", MessagingV2RecordClass.MESSAGE)
        seedMessage(db, "m-3", "chat-1", "sender", "DATA", MessagingV2RecordClass.MESSAGE)
        seedMessage(db, "m-4", "chat-1", "sender", "DATA", MessagingV2RecordClass.MESSAGE)
        seedEnvelope(db, "retired-and-old", "m-1", "u1", 2, timestamp = now - 500L)
        seedEnvelope(db, "active-too-young", "m-2", "u2", 1, timestamp = now - 50L)
        seedEnvelope(db, "active-unacked-old", "m-3", "u1", 1, timestamp = now - 500L)
        seedEnvelope(db, "ack-old", "m-4", "u2", 1, timestamp = now - 50L, acknowledgedAt = now - 200L)

        val service = MailboxRetentionService { now }
        assertFailsWith<IllegalArgumentException> { service.purgeBatch(maxRows = 0) }
        assertFailsWith<IllegalArgumentException> { service.purgeBatch(maxRows = 2_001) }

        val policy = MailboxRetentionPolicy(
            acknowledgedRetentionMs = 100L,
            unacknowledgedRetentionMs = 200L,
            retiredDeviceRetentionMs = 20L,
        )
        val firstBatch = service.purgeBatch(policy = policy, maxRows = 2)
        assertTrue(firstBatch.hasMore)
        assertEquals(1, firstBatch.deviceRetired)
        assertEquals(1, firstBatch.unacknowledged)
        assertEquals(0, firstBatch.acknowledged)

        val secondBatch = service.purgeBatch(policy = policy, maxRows = 2)
        assertFalse(secondBatch.hasMore)
        assertEquals(0, secondBatch.deviceRetired)
        assertEquals(0, secondBatch.unacknowledged)
        assertEquals(1, secondBatch.acknowledged)

        transaction(db) {
            assertEquals(
                listOf("active-too-young"),
                MessagingV2Envelopes.selectAll().map { row -> row[MessagingV2Envelopes.id] },
            )
        }
    }

    @Test
    fun `service publisher enforces idempotency, conflict, validation, and sync event rules`() = runBlocking {
        val db = connectDb("service-publish")
        seedUser(db, "alice")
        seedUser(db, "bob")
        seedUser(db, "bot_helper")
        seedDeviceWithBundle(db, "alice", 1, status = "CONFIRMED")
        seedDeviceWithBundle(db, "bob", 1, status = "PENDING")
        seedChat(db, "dm-bot", isGroup = false, members = listOf("alice", "bot_helper"), memberRevision = 1L)
        seedChat(db, "grp-bot", isGroup = true, members = listOf("alice", "bob", "bot_helper"), memberRevision = 5L)
        var now = 20_000L
        val repository = MessagingV2Repository { now }

        assertFailsWith<IllegalArgumentException> {
            repository.enqueueServiceMessage(
                MessageResponse("not-bot", "dm-bot", "alice", "hi", timestamp = 1L),
                setOf("alice"),
            )
        }
        assertFailsWith<MessagingV2ConversationNotFoundException> {
            repository.enqueueServiceMessage(
                MessageResponse("missing-chat-msg", "no-such-chat", "bot_helper", "hi", timestamp = 1L),
                setOf("alice"),
            )
        }

        val dmMessage = MessageResponse("svc-dm-1", "dm-bot", "bot_helper", "hello", timestamp = 100L)
        val firstDm = repository.enqueueServiceMessage(dmMessage, setOf("alice", "bot_helper"))
        assertFalse(firstDm.idempotentReplay)
        assertEquals(20_000L, firstDm.serverTimestamp)
        assertEquals(1, firstDm.envelopeCount)
        assertEquals(setOf("alice"), firstDm.recipientUserIds)
        now = 25_000L
        val replayDm = repository.enqueueServiceMessage(dmMessage, setOf("alice", "bot_helper"))
        assertTrue(replayDm.idempotentReplay)
        assertEquals(20_000L, replayDm.serverTimestamp)
        assertFailsWith<MessagingV2DuplicateMessageException> {
            repository.enqueueServiceMessage(dmMessage.copy(content = "tampered"), setOf("alice"))
        }
        transaction(db) {
            assertNull(
                MessagingV2Messages.selectAll().where { MessagingV2Messages.id eq "svc-dm-1" }.single()[MessagingV2Messages.groupRevision],
            )
            assertEquals(1L, UserEvents.selectAll().where { UserEvents.payloadRef eq "svc-dm-1" }.count())
        }

        val reactionEvent = ServiceMessagingV2Event(
            action = "REACTION_SET",
            targetMessageId = "svc-dm-1",
            reactionEmoji = "👍",
        )
        val firstEvent = repository.enqueueServiceEvent(
            id = "svc-evt-1",
            conversationId = "grp-bot",
            senderUserId = "bot_helper",
            clientTimestamp = 200L,
            event = reactionEvent,
            recipientUserIds = setOf("alice", "bob"),
        )
        assertFalse(firstEvent.idempotentReplay)
        assertEquals(setOf("alice"), firstEvent.recipientUserIds)
        val replayEvent = repository.enqueueServiceEvent(
            id = "svc-evt-1",
            conversationId = "grp-bot",
            senderUserId = "bot_helper",
            clientTimestamp = 200L,
            event = reactionEvent,
            recipientUserIds = setOf("alice", "bob"),
        )
        assertTrue(replayEvent.idempotentReplay)
        assertEquals(25_000L, replayEvent.serverTimestamp)
        assertFailsWith<MessagingV2DuplicateMessageException> {
            repository.enqueueServiceEvent(
                id = "svc-evt-1",
                conversationId = "grp-bot",
                senderUserId = "bot_helper",
                clientTimestamp = 200L,
                event = reactionEvent.copy(reactionEmoji = "❤️"),
                recipientUserIds = setOf("alice"),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            repository.enqueueServiceEvent(
                id = "svc-evt-sys-bad",
                conversationId = "grp-bot",
                senderUserId = "system",
                clientTimestamp = 201L,
                event = ServiceMessagingV2Event(action = "EDIT", targetMessageId = "svc-dm-1", content = "no", editedAt = 201L),
                recipientUserIds = setOf("alice"),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            repository.enqueueServiceEvent(
                id = "svc-evt-untrusted",
                conversationId = "grp-bot",
                senderUserId = "alice",
                clientTimestamp = 201L,
                event = ServiceMessagingV2Event(action = "DELETE", targetMessageId = "svc-dm-1"),
                recipientUserIds = setOf("bob"),
            )
        }
        assertFailsWith<MessagingV2NotParticipantException> {
            repository.enqueueServiceEvent(
                id = "svc-evt-outsider",
                conversationId = "dm-bot",
                senderUserId = "bot_outsider",
                clientTimestamp = 201L,
                event = ServiceMessagingV2Event(action = "DELETE", targetMessageId = "svc-dm-1"),
                recipientUserIds = setOf("alice"),
            )
        }
        transaction(db) {
            assertEquals(
                5L,
                MessagingV2Messages.selectAll().where { MessagingV2Messages.id eq "svc-evt-1" }.single()[MessagingV2Messages.groupRevision],
            )
            assertEquals(0L, UserEvents.selectAll().where { UserEvents.payloadRef eq "svc-evt-1" }.count())
        }
    }

    @Test
    fun `all refactored clusters follow newly connected database across serverTransaction calls`() = runBlocking {
        val firstDb = connectDb("cluster-db-first")
        seedUser(firstDb, "alice")
        seedUser(firstDb, "bot_helper")
        seedDeviceWithBundle(firstDb, "alice", 1, status = "CONFIRMED")
        seedChat(firstDb, "chat-db1", isGroup = false, members = listOf("alice", "bot_helper"))
        val repository = MessagingV2Repository { 30_000L }
        val retention = MailboxRetentionService { 30_000L }

        repository.enqueueServiceMessage(
            MessageResponse("db1-msg", "chat-db1", "bot_helper", "from db1", timestamp = 1L),
            setOf("alice"),
        )
        assertEquals("chat-db1", repository.messageMetadata("db1-msg")?.conversationId)
        assertEquals(1, repository.pending("alice", 1, 10).envelopes.size)
        assertEquals(1, retention.purgeRetiredDevice("alice", 1))

        val secondDb = connectDb("cluster-db-second")
        seedUser(secondDb, "alice")
        seedUser(secondDb, "bob")
        seedUser(secondDb, "bot_helper")
        seedDeviceWithBundle(secondDb, "alice", 2, status = "CONFIRMED")
        seedDeviceWithBundle(secondDb, "bob", 1, status = "CONFIRMED")
        seedChat(secondDb, "chat-db2", isGroup = false, members = listOf("alice", "bot_helper"))
        seedChat(secondDb, "dm-db2", isGroup = false, members = listOf("alice", "bob"))

        assertNull(repository.messageMetadata("db1-msg"))
        assertTrue(repository.pending("alice", 1, 10).envelopes.isEmpty())
        val db2Admission = repository.send(
            SendMessageV2Command(
                id = "db2-data",
                conversationId = "dm-db2",
                senderUserId = "alice",
                senderDeviceId = 2,
                kind = "DATA",
                clientTimestamp = 1L,
                groupRevision = null,
                envelopes = listOf(OutboundEnvelope(DeviceTarget("bob", 1), "PREKEY", "ct-db2")),
            ),
        )
        assertEquals(1, db2Admission.envelopeCount)
        assertEquals(1, repository.pending("bob", 1, 10).envelopes.size)
        val db2Send = repository.enqueueServiceEvent(
            id = "db2-evt",
            conversationId = "chat-db2",
            senderUserId = "system",
            clientTimestamp = 2L,
            event = ServiceMessagingV2Event(action = "DELETE", targetMessageId = "x"),
            recipientUserIds = setOf("alice"),
        )
        assertEquals(1, db2Send.envelopeCount)
        assertEquals(1, repository.pending("alice", 2, 10).envelopes.size)
        assertEquals(1, retention.purgeRetiredDevice("alice", 2))
    }

    private fun connectDb(prefix: String): Database {
        val url = "jdbc:h2:mem:$prefix-${counter.incrementAndGet()}-${UUID.randomUUID()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        val db = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        databases += db
        initDatabase()
        return db
    }

    private fun seedUser(db: Database, userId: String) {
        transaction(db) {
            Users.insert {
                it[id] = userId
                it[name] = userId
                it[email] = "$userId@example.test"
                it[passwordHash] = "test-hash"
            }
        }
    }

    private fun seedDeviceWithBundle(db: Database, userId: String, deviceId: Int, status: String) {
        transaction(db) {
            SignalDevices.insert {
                it[SignalDevices.userId] = userId
                it[SignalDevices.deviceId] = deviceId
                it[deviceName] = "$userId-$deviceId"
                it[SignalDevices.status] = status
                it[confirmedAt] = if (status == "CONFIRMED") 1L else null
                it[confirmedByDeviceId] = if (status == "CONFIRMED") deviceId else null
                it[createdAt] = 1L
                it[lastSeenAt] = 1L
            }
            listOf(
                "identity_key" to "id-key-$userId-$deviceId",
                "registration_id" to (1000 + deviceId).toString(),
                "signed_pre_key" to "spk-$userId-$deviceId",
                "signed_pre_key_signature" to "sig-$userId-$deviceId",
            ).forEach { (type, value) ->
                SignalKeys.insert {
                    it[id] = "$type-$userId-$deviceId-${UUID.randomUUID()}"
                    it[SignalKeys.userId] = userId
                    it[SignalKeys.deviceId] = deviceId
                    it[keyType] = type
                    it[keyData] = value
                    it[createdAt] = 1L
                }
            }
        }
    }

    private fun seedChat(
        db: Database,
        chatId: String,
        isGroup: Boolean,
        members: List<String>,
        memberRevision: Long = 1L,
    ) {
        transaction(db) {
            Chats.insert {
                it[id] = chatId
                it[Chats.isGroup] = isGroup
                it[chatType] = if (isGroup) "GROUP" else "DIRECT"
                it[Chats.memberRevision] = memberRevision
            }
            members.forEach { memberId ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = memberId
                    it[role] = "MEMBER"
                    it[joinedAt] = 1L
                }
            }
        }
    }

    private fun seedMessage(
        db: Database,
        messageId: String,
        conversationId: String,
        senderUserId: String,
        kind: String,
        recordClass: String,
    ) {
        transaction(db) {
            MessagingV2Messages.insert {
                it[id] = messageId
                it[MessagingV2Messages.conversationId] = conversationId
                it[MessagingV2Messages.senderUserId] = senderUserId
                it[senderDeviceId] = 1
                it[MessagingV2Messages.kind] = kind
                it[MessagingV2Messages.recordClass] = recordClass
                it[clientTimestamp] = 1L
                it[serverTimestamp] = 1L
                it[requestDigest] = "digest-$messageId"
            }
        }
    }

    private fun seedEnvelope(
        db: Database,
        id: String,
        messageId: String,
        recipientUserId: String,
        recipientDeviceId: Int,
        timestamp: Long,
        acknowledgedAt: Long? = null,
    ) {
        transaction(db) {
            MessagingV2Envelopes.insert {
                it[MessagingV2Envelopes.id] = id
                it[MessagingV2Envelopes.messageId] = messageId
                it[MessagingV2Envelopes.recipientUserId] = recipientUserId
                it[MessagingV2Envelopes.recipientDeviceId] = recipientDeviceId
                it[ciphertextType] = "PREKEY"
                it[ciphertext] = "cipher-$id"
                it[serverTimestamp] = timestamp
                it[MessagingV2Envelopes.acknowledgedAt] = acknowledgedAt
            }
        }
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
