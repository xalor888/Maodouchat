package com.maodouchat.messaging.v2

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.crypto.SignalExchangeException
import com.maodouchat.core.crypto.SignalExchangeFailure
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.EncryptedDeviceEnvelopeRequestV2
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessageEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxState
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.messaging.OutboxGiveUpPolicy
import com.maodouchat.domain.messaging.OutboxTerminalPort
import com.maodouchat.domain.messaging.PreparedMessageV2
import com.maodouchat.network.ApiService
import io.mockk.coEvery
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * W34：发件箱「放弃」终态。
 *
 * 缺陷现场：一条永久失败的消息从 01:29 转到 01:48 一直显示转圈——outbox 没有终态，
 * 重试策略每 5 分钟再试一次、永不停止，用户既看不到错误也没有重试/删除入口。
 *
 * 这里用真实内存 Room 跑协调器：断言放弃时 **outbox 行消失 + message.status == FAILED**，
 * 403 这类永久错误第一次就放弃；503 / IOException 这类瞬态错误永远不因 attempts 放弃，
 * 只有 24h 超龄才终止（W86）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessagingV2OutboxTerminalStateTest {

    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
    private lateinit var database: AppDatabase
    private var now = 1_000_000L

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        mockkObject(ApiService)
    }

    @After
    fun tearDown() {
        unmockkObject(ApiService)
        database.close()
    }

    private fun coordinator() = MessagingV2OutboxCoordinator(
        dao = database.messagingV2Dao(),
        preparer = { _, _ -> error("test only exercises the send phase") },
        terminalPort = MessagingV2OutboxTerminalStore(database),
        clock = { now },
    )

    private fun sendingCoordinator(onTerminal: (String, String, String) -> Boolean = { _, _, _ -> false }) =
        MessagingV2OutboxCoordinator(
            dao = database.messagingV2Dao(),
            preparer = { _, _ -> error("test only exercises the send phase") },
            onCompleted = { message ->
                LocalMessageStore(database.messageDao())
                    .updateMessageStatus(message.messageId, MessageStatus.SENT)
            },
            terminalPort = OutboxTerminalPort(onTerminal),
            clock = { now },
        )

    private suspend fun seedSendingMessage(
        messageId: String = MESSAGE_ID,
        attempts: Int = 0,
        createdAt: Long = now,
        state: String = MessagingV2OutboxState.READY,
    ) {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
        database.messageDao().insertMessage(
            MessageEntity(
                id = messageId,
                chatId = CHAT_ID,
                senderId = OWNER,
                content = "hello",
                status = MessageStatus.SENDING.name,
            ),
        )
        database.messagingV2Dao().enqueueOutbox(
            MessagingV2OutboxEntity(
                messageId = messageId,
                ownerUserId = OWNER,
                conversationId = CHAT_ID,
                kind = "DATA",
                localPayload = """{"type":"TEXT","body":"hello"}""",
                clientTimestamp = createdAt,
                preparedEnvelopesJson = json.encodeToString(
                    ListSerializer(EncryptedDeviceEnvelopeRequestV2.serializer()),
                    listOf(EncryptedDeviceEnvelopeRequestV2("peer", 1, "TEXT", "cipher")),
                ),
                state = state,
                attempts = attempts,
                createdAt = createdAt,
                updatedAt = createdAt,
            ),
        )
    }

    private suspend fun seedQueuedMessage() {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
        database.messageDao().insertMessage(
            MessageEntity(
                id = MESSAGE_ID,
                chatId = CHAT_ID,
                senderId = OWNER,
                content = "hello",
                status = MessageStatus.SENDING.name,
            ),
        )
        database.messagingV2Dao().enqueueOutbox(
            MessagingV2OutboxEntity(
                messageId = MESSAGE_ID,
                ownerUserId = OWNER,
                conversationId = CHAT_ID,
                kind = "DATA",
                localPayload = """{"type":"TEXT","body":"hello"}""",
                clientTimestamp = now,
                state = MessagingV2OutboxState.QUEUED,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    /** 同会话再排两条更晚的消息：第一条卡住的 waiting 行会阻塞它们的 FIFO 机会。 */
    private suspend fun seedFollowerSendingMessages(count: Int = 2): List<String> {
        val ids = (1..count).map { "follower-$it" }
        ids.forEachIndexed { index, messageId ->
            database.messageDao().insertMessage(
                MessageEntity(
                    id = messageId,
                    chatId = CHAT_ID,
                    senderId = OWNER,
                    content = "later $index",
                    timestamp = now + index + 1,
                    status = MessageStatus.SENDING.name,
                ),
            )
            database.messagingV2Dao().enqueueOutbox(
                MessagingV2OutboxEntity(
                    messageId = messageId,
                    ownerUserId = OWNER,
                    conversationId = CHAT_ID,
                    kind = "DATA",
                    localPayload = """{"type":"TEXT","body":"later $index"}""",
                    clientTimestamp = now + index + 1,
                    preparedEnvelopesJson = json.encodeToString(
                        ListSerializer(EncryptedDeviceEnvelopeRequestV2.serializer()),
                        listOf(EncryptedDeviceEnvelopeRequestV2("peer", 1, "TEXT", "cipher")),
                    ),
                    state = MessagingV2OutboxState.READY,
                    createdAt = now + index + 1,
                    updatedAt = now + index + 1,
                ),
            )
        }
        return ids
    }

    private fun failWith(error: Exception) {
        coEvery { ApiService.sendMessageV2(any(), any()) } returns Result.failure(error)
    }

    private fun apiError(status: Int, serverCode: String? = null) = ApiException(
        kind = ApiFailureKind.HTTP,
        statusCode = status,
        serverCode = serverCode,
    )

    private suspend fun statusOf(messageId: String = MESSAGE_ID): String? =
        database.messageDao().getMessageById(messageId)?.status

    private suspend fun outboxOf(messageId: String = MESSAGE_ID) =
        database.messagingV2Dao().getOutbox(messageId, OWNER)

    @Test
    fun `transient 503 past the attempt ceiling keeps the row and sends once the network returns`() = runTest {
        seedSendingMessage()
        failWith(apiError(503))
        val coordinator = sendingCoordinator()

        repeat(OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS) {
            coordinator.flush(TOKEN, OWNER)
            val row = outboxOf()
            assertNotNull(row, "第 ${it + 1} 次瞬态失败后 outbox 行必须还在重试")
            assertEquals(MessagingV2OutboxState.RETRY_SEND, row.state)
            assertEquals(it + 1, row.attempts)
            assertEquals(MessageStatus.SENDING.name, statusOf())
            now = row.nextAttemptAt
        }

        mockkObject(ApiService)
        coEvery { ApiService.sendMessageV2(any(), any()) } returns
            Result.success(com.maodouchat.core.model.SendMessageResponseV2(MESSAGE_ID, 2L, 1, false))
        coordinator.flush(TOKEN, OWNER)

        assertNull(outboxOf(), "网络恢复后下一次到点的 flush 必须自动补发")
        assertEquals(MessageStatus.SENT.name, statusOf())
    }

    @Test
    fun `eight consecutive IOException failures leave the row queued and the ninth send succeeds`() = runTest {
        seedSendingMessage()
        failWith(IOException("network is unreachable"))
        var terminalCalls = 0
        val coordinator = sendingCoordinator(
            onTerminal = { _, _, _ ->
                terminalCalls++
                false
            },
        )

        repeat(8) {
            coordinator.flush(TOKEN, OWNER)
            val row = outboxOf()
            assertNotNull(row, "断网第 ${it + 1} 次失败后消息不能进放弃终态")
            assertEquals(it + 1, row.attempts)
            assertEquals(MessageStatus.SENDING.name, statusOf(), "瞬态失败期间气泡保持发送中")
            now = row.nextAttemptAt
        }

        assertEquals(0, terminalCalls, "IOException 永不触发 failTerminal")
        mockkObject(ApiService)
        coEvery { ApiService.sendMessageV2(any(), any()) } returns
            Result.success(com.maodouchat.core.model.SendMessageResponseV2(MESSAGE_ID, 2L, 1, false))
        coordinator.flush(TOKEN, OWNER)

        assertNull(outboxOf(), "第 9 次成功必须送出并清掉 outbox 行")
        assertEquals(MessageStatus.SENT.name, statusOf())
    }

    @Test
    fun `permanent 403 gives up on the very first failure`() = runTest {
        seedSendingMessage()
        failWith(apiError(403))

        coordinator().flush(TOKEN, OWNER)

        assertNull(outboxOf(), "403 是永久失败，第一次就应删掉 outbox 行")
        assertEquals(MessageStatus.FAILED.name, statusOf())
    }

    @Test
    fun `authentication 401 keeps the outbox row and sending state`() = runTest {
        seedSendingMessage()
        failWith(apiError(401))

        coordinator().flush(TOKEN, OWNER)

        val row = outboxOf()
        assertNotNull(row, "401 只能暂停发送等 token 刷新/重登，绝不能删除 outbox 行")
        assertEquals(MessagingV2OutboxState.RETRY_SEND, row.state)
        assertEquals(1, row.attempts)
        assertEquals(MessageStatus.SENDING.name, statusOf(), "401 不能把消息打成 FAILED")
    }

    @Test
    fun `authentication 401 pauses the rest of the current flush`() = runTest {
        seedSendingMessage()
        val followers = seedFollowerSendingMessages(count = 1)
        failWith(apiError(401))

        coordinator().flush(TOKEN, OWNER)

        val follower = outboxOf(requireNotNull(followers.singleOrNull()))
        assertNotNull(follower, "同一个失效 token 下不能继续消耗后续排队消息")
        assertEquals(MessagingV2OutboxState.READY, follower.state)
        assertEquals(0, follower.attempts)
    }

    @Test
    fun `recoverable 409 conflicts keep every message queued`() = runTest {
        listOf(
            "DEVICE_NOT_READY",
            "DEVICE_IDENTITY_MISMATCH",
            "ATTACHMENT_NOT_READY",
        ).forEachIndexed { index, code ->
            val messageId = "conflict-$index"
            seedSendingMessage(messageId = messageId)
            failWith(apiError(409, code))

            coordinator().flush(TOKEN, OWNER)

            val row = outboxOf(messageId)
            assertNotNull(row, "409 $code 可恢复，第一次失败后 outbox 行必须保留")
            assertEquals(MessagingV2OutboxState.RETRY_SEND, row.state)
            assertEquals(1, row.attempts)
            assertEquals(MessageStatus.SENDING.name, statusOf(messageId))
        }
    }

    @Test
    fun `nested signal exchange coverage gap still re-encrypts and stores the stable code`() = runTest {
        seedSendingMessage()
        failWith(
            SignalExchangeException(
                failure = SignalExchangeFailure.HTTP,
                statusCode = 400,
                serverCode = "DEVICE_COVERAGE_MISMATCH",
                cause = apiError(400),
            ),
        )

        coordinator().flush(TOKEN, OWNER)

        val row = outboxOf()
        assertNotNull(row, "嵌套在 SignalExchangeException 里的覆盖缺口仍是可恢复的")
        assertEquals(MessagingV2OutboxState.RETRY_PREPARE, row.state, "必须重新加密，不能原样重发")
        assertEquals(OutboxGiveUpPolicy.DEVICE_COVERAGE_MISMATCH, row.lastErrorCode)
        assertEquals(MessageStatus.SENDING.name, statusOf())
    }

    @Test
    fun `permanent 404 while preparing also gives up immediately`() = runTest {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
        database.messageDao().insertMessage(
            MessageEntity(
                id = MESSAGE_ID,
                chatId = CHAT_ID,
                senderId = OWNER,
                content = "hello",
                status = MessageStatus.SENDING.name,
            ),
        )
        database.messagingV2Dao().enqueueOutbox(
            MessagingV2OutboxEntity(
                messageId = MESSAGE_ID,
                ownerUserId = OWNER,
                conversationId = CHAT_ID,
                kind = "DATA",
                localPayload = """{"type":"TEXT","body":"hello"}""",
                clientTimestamp = now,
                state = MessagingV2OutboxState.QUEUED,
                createdAt = now,
                updatedAt = now,
            ),
        )
        val coordinator = MessagingV2OutboxCoordinator(
            dao = database.messagingV2Dao(),
            preparer = { _, _ -> throw apiError(404) },
            terminalPort = MessagingV2OutboxTerminalStore(database),
            clock = { now },
        )

        coordinator.flush(TOKEN, OWNER)

        assertNull(outboxOf(), "准备阶段的 404 同样永久失败，outbox 行必须消失")
        assertEquals(MessageStatus.FAILED.name, statusOf())
    }

    @Test
    fun `coverage mismatch still re-encrypts instead of giving up`() = runTest {
        seedSendingMessage()
        failWith(apiError(400, "DEVICE_COVERAGE_MISMATCH"))

        coordinator().flush(TOKEN, OWNER)

        val row = outboxOf()
        assertNotNull(row, "覆盖集不一致是可恢复的，outbox 行必须保留")
        assertEquals(MessagingV2OutboxState.RETRY_PREPARE, row.state, "必须回到准备态重新加密")
        assertEquals(1, row.attempts)
        assertEquals(MessageStatus.SENDING.name, statusOf(), "可恢复失败不能把消息打成 FAILED")
    }

    @Test
    fun `waiting device explains every own sending message in the conversation`() = runTest {
        seedSendingMessage(attempts = OutboxGiveUpPolicy.DEVICE_WAIT_DISPLAY_MIN_ATTEMPTS - 1)
        val followers = seedFollowerSendingMessages()
        failWith(apiError(400, "DEVICE_COVERAGE_MISMATCH"))

        coordinator().flush(TOKEN, OWNER)

        assertEquals(
            (listOf(MESSAGE_ID) + followers).toSet(),
            database.messagingV2Dao()
                .observeWaitingDeviceMessageIds(OWNER, CHAT_ID, OutboxGiveUpPolicy.DEVICE_WAIT_DISPLAY_MIN_ATTEMPTS)
                .first()
                .toSet(),
            "第一条进入等待设备后，同会话后续 SENDING 也必须得到解释，不能裸转圈",
        )
    }

    @Test
    fun `waiting device observation clears after the first message is delivered`() = runTest {
        seedSendingMessage(attempts = OutboxGiveUpPolicy.DEVICE_WAIT_DISPLAY_MIN_ATTEMPTS - 1)
        failWith(apiError(400, "DEVICE_COVERAGE_MISMATCH"))
        coordinator().flush(TOKEN, OWNER)
        val waiting = requireNotNull(outboxOf())
        val watch = database.messagingV2Dao()
            .observeWaitingDeviceMessageIds(OWNER, CHAT_ID, OutboxGiveUpPolicy.DEVICE_WAIT_DISPLAY_MIN_ATTEMPTS)
        assertEquals(listOf(MESSAGE_ID), watch.first())

        now = waiting.nextAttemptAt
        mockkObject(ApiService)
        coEvery { ApiService.sendMessageV2(any(), any()) } returns
            Result.success(com.maodouchat.core.model.SendMessageResponseV2(MESSAGE_ID, 2L, 1, false))
        coordinator().flush(TOKEN, OWNER)

        assertEquals(emptyList<String>(), watch.first(), "第一条送达后等待集合必须清空")
    }

    @Test
    fun `coverage mismatch at the attempt ceiling keeps waiting instead of failing`() = runTest {
        // W83 回归：第 8 次仍遇到「对方没有 CONFIRMED 设备」时，绝不能走 failTerminal——
        // 否则对方一注册设备消息就已经死了，自动补发永远不会发生。
        seedSendingMessage(attempts = OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS - 1)
        failWith(apiError(400, "DEVICE_COVERAGE_MISMATCH"))
        var terminalCalls = 0
        val coordinator = MessagingV2OutboxCoordinator(
            dao = database.messagingV2Dao(),
            preparer = { _, _ -> error("SENDING 状态不该再走 prepare") },
            terminalPort = OutboxTerminalPort { _, _, _ ->
                terminalCalls++
                false
            },
            clock = { now },
        )

        coordinator.flush(TOKEN, OWNER)

        assertEquals(0, terminalCalls, "等待设备不是终态，failTerminal 不能被调用")
        val row = outboxOf()
        assertNotNull(row, "outbox 行必须留着，下一个 flush 才能自动补发")
        assertEquals(MessagingV2OutboxState.RETRY_PREPARE, row.state)
        assertEquals(OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS, row.attempts, "第 8 次失败必须计数")
        assertEquals(
            OutboxGiveUpPolicy.DEVICE_COVERAGE_MISMATCH,
            row.lastErrorCode,
            "必须存稳定服务端码，UI/DAO 才能识别等待设备",
        )
        assertEquals(
            now + OutboxGiveUpPolicy.DEVICE_WAIT_RETRY_MS,
            row.nextAttemptAt,
            "等待设备必须用 15 分钟长退避，而不是继续 5 分钟短退避",
        )
        assertEquals(MessageStatus.SENDING.name, statusOf(), "消息必须仍是 SENDING，不能误报 FAILED")
        assertEquals(
            listOf(MESSAGE_ID),
            database.messagingV2Dao()
                .observeWaitingDeviceMessageIds(OWNER, CHAT_ID, OutboxGiveUpPolicy.DEVICE_WAIT_DISPLAY_MIN_ATTEMPTS)
                .first(),
            "超过快速重试预算后，UI 才把这行标成等待设备",
        )
    }

    @Test
    fun `waiting device observation stays hidden during the fast retry budget`() = runTest {
        seedSendingMessage()
        failWith(apiError(400, "DEVICE_COVERAGE_MISMATCH"))

        coordinator().flush(TOKEN, OWNER)

        val dao = database.messagingV2Dao()
        assertEquals(
            emptyList<String>(),
            dao.observeWaitingDeviceMessageIds(OWNER, CHAT_ID, OutboxGiveUpPolicy.DEVICE_WAIT_DISPLAY_MIN_ATTEMPTS).first(),
            "前 8 次是在快速重加密，不该过早显示「等待设备」",
        )
        assertEquals(
            listOf(MESSAGE_ID),
            dao.observeWaitingDeviceMessageIds(OWNER, CHAT_ID, minAttempts = 1).first(),
            "错误码本身仍已落库，达到预算后即可显示",
        )
    }

    @Test
    fun `ordinary transient 503 at the attempt ceiling keeps retrying instead of failing`() = runTest {
        seedSendingMessage(attempts = OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS - 1)
        failWith(apiError(503))

        coordinator().flush(TOKEN, OWNER)

        val row = outboxOf()
        assertNotNull(row, "503 是暂时性的，到上限也必须留在 outbox 等恢复")
        assertEquals(OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS, row.attempts)
        assertEquals(MessagingV2OutboxState.RETRY_SEND, row.state)
        assertEquals(MessageStatus.SENDING.name, statusOf())
    }

    @Test
    fun `waiting device row is claimable at its long backoff and sends once the peer registers`() = runTest {
        seedSendingMessage(attempts = OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS - 1)
        failWith(apiError(400, "DEVICE_COVERAGE_MISMATCH"))
        val waitingCoordinator = MessagingV2OutboxCoordinator(
            dao = database.messagingV2Dao(),
            preparer = { _, _ ->
                PreparedMessageV2(
                    groupRevision = null,
                    envelopes = listOf(EncryptedDeviceEnvelopeRequestV2("peer", 1, "TEXT", "cipher")),
                )
            },
            onCompleted = { LocalMessageStore(database.messageDao()).updateMessageStatus(it.messageId, MessageStatus.SENT) },
            terminalPort = MessagingV2OutboxTerminalStore(database),
            clock = { now },
        )
        waitingCoordinator.flush(TOKEN, OWNER)
        val waiting = requireNotNull(outboxOf())

        assertEquals(
            null,
            database.messagingV2Dao().nextProcessableOutbox(OWNER, now = now),
            "长退避未到点前不能被抢跑",
        )
        assertNotNull(
            database.messagingV2Dao().nextProcessableOutbox(
                OWNER,
                now = waiting.nextAttemptAt,
            ),
            "到点后必须重新可处理，否则等待行会被 nextAttemptAt 卡死",
        )

        // 对方注册设备后，下一次 flush 命中即可成功。
        now = waiting.nextAttemptAt
        mockkObject(ApiService)
        coEvery { ApiService.sendMessageV2(any(), any()) } returns
            Result.success(com.maodouchat.core.model.SendMessageResponseV2(MESSAGE_ID, 2L, 1, false))
        waitingCoordinator.flush(TOKEN, OWNER)

        assertNull(outboxOf(), "设备就绪后消息应自动送出并从 outbox 移除")
    }

    @Test
    fun `group revision mismatch still re-encrypts instead of giving up`() = runTest {
        seedSendingMessage()
        failWith(apiError(409, "GROUP_REVISION_MISMATCH"))

        coordinator().flush(TOKEN, OWNER)

        val row = outboxOf()
        assertNotNull(row, "群版本不一致是可恢复的，outbox 行必须保留")
        assertEquals(MessagingV2OutboxState.RETRY_PREPARE, row.state)
        assertEquals(MessageStatus.SENDING.name, statusOf())
    }

    @Test
    fun `rate limited 429 keeps retrying instead of giving up`() = runTest {
        seedSendingMessage()
        failWith(apiError(429))

        coordinator().flush(TOKEN, OWNER)

        val row = outboxOf()
        assertNotNull(row, "429 是暂时性的，第一次不能放弃")
        assertEquals(MessagingV2OutboxState.RETRY_SEND, row.state)
        assertEquals(1, row.attempts)
        assertEquals(MessageStatus.SENDING.name, statusOf())
    }

    @Test
    fun `aged outbox row gives up even with no attempts`() = runTest {
        seedSendingMessage(createdAt = now - OutboxGiveUpPolicy.MAX_AGE_MS)
        failWith(apiError(503))

        coordinator().flush(TOKEN, OWNER)

        assertNull(outboxOf(), "超过 24 小时的消息再重试没有意义，直接放弃")
        assertEquals(MessageStatus.FAILED.name, statusOf())
    }

    @Test
    fun `aged outbox row still gives up when the failure is 401`() = runTest {
        seedSendingMessage(createdAt = now - OutboxGiveUpPolicy.MAX_AGE_MS)
        failWith(apiError(401))

        coordinator().flush(TOKEN, OWNER)

        assertNull(outboxOf(), "401 可无限等待刷新，但 24h 绝对年龄兜底仍必须生效")
        assertEquals(MessageStatus.FAILED.name, statusOf())
    }

    @Test
    fun `inbox sync failure does not block offline outbox attempts from retrying past the ceiling`() = runTest {
        seedQueuedMessage()
        val coordinator = MessagingV2OutboxCoordinator(
            dao = database.messagingV2Dao(),
            preparer = { _, _ -> throw IOException("network is unreachable") },
            terminalPort = MessagingV2OutboxTerminalStore(database),
            clock = { now },
        )
        var inboxAttempts = 0
        val deferredStages = mutableListOf<String>()

        repeat(OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS + 2) { attempt ->
            convergeTransportStages(
                syncInbox = {
                    inboxAttempts++
                    throw IOException("offline inbox")
                },
                flushOutbox = { coordinator.flush(TOKEN, OWNER) },
                onDeferred = { stage, _ -> deferredStages += stage },
            )
            val row = outboxOf()
            if (attempt == 0) {
                assertNotNull(row, "inbox 抛错时 outbox 仍必须被刷写")
                assertEquals(1, row.attempts, "第一次失败必须累计 attempts")
                assertEquals(MessagingV2OutboxState.RETRY_PREPARE, row.state)
            }
            now = (row ?: error("outbox row missing at attempt $attempt")).nextAttemptAt
        }

        assertEquals(OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS + 2, inboxAttempts)
        assertEquals(
            List(OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS + 2) { INBOX_STAGE },
            deferredStages,
            "只有 inbox 阶段失败",
        )
        assertNotNull(outboxOf(), "整机断网是瞬态的，超过 8 次也不得删除 outbox 行")
        assertEquals(MessageStatus.SENDING.name, statusOf(), "瞬态失败期间消息必须保持发送中")
    }

    @Test
    fun `outbox flush failure does not abort the next inbox pass`() = runTest {
        var inboxPasses = 0
        var outboxAttempts = 0
        val deferredStages = mutableListOf<String>()

        repeat(2) {
            convergeTransportStages(
                syncInbox = { inboxPasses++ },
                flushOutbox = {
                    outboxAttempts++
                    throw IOException("offline outbox")
                },
                onDeferred = { stage, _ -> deferredStages += stage },
            )
        }

        assertEquals(2, inboxPasses, "outbox 抛错后下一轮 inbox 仍必须执行")
        assertEquals(2, outboxAttempts)
        assertEquals(listOf(OUTBOX_STAGE, OUTBOX_STAGE), deferredStages)
    }

    @Test
    fun `cancellation is rethrown instead of being reported as deferred`() = runTest {
        var outboxFlushed = false

        assertFailsWith<CancellationException> {
            convergeTransportStages(
                syncInbox = { throw CancellationException("stop") },
                flushOutbox = { outboxFlushed = true },
                onDeferred = { stage, _ -> fail("cancellation must not be deferred: $stage") },
            )
        }

        assertFalse(outboxFlushed, "取消后不得继续刷写 outbox")
    }

    @Test
    fun `terminal transfer is idempotent when another path already removed the row`() = runTest {
        seedSendingMessage(state = MessagingV2OutboxState.SENDING)
        val store = MessagingV2OutboxTerminalStore(database)

        assertEquals(
            true,
            store.failTerminal(MESSAGE_ID, OWNER, MessagingV2OutboxState.SENDING),
        )
        assertEquals(
            false,
            store.failTerminal(MESSAGE_ID, OWNER, MessagingV2OutboxState.SENDING),
            "并发下别人先处理过时，放弃路径必须幂等返回而不是崩",
        )
        assertNull(outboxOf())
        assertEquals(MessageStatus.FAILED.name, statusOf())
    }

    private companion object {
        const val TOKEN = "token"
        const val OWNER = "owner"
        const val CHAT_ID = "chat"
        const val MESSAGE_ID = "message-1"
    }
}
