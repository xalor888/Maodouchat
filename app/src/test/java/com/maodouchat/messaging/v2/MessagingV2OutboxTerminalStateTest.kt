package com.maodouchat.messaging.v2

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.EncryptedDeviceEnvelopeRequestV2
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessageEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxState
import com.maodouchat.domain.messaging.OutboxGiveUpPolicy
import com.maodouchat.network.ApiService
import io.mockk.coEvery
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * W34：发件箱「放弃」终态。
 *
 * 缺陷现场：一条永久失败的消息从 01:29 转到 01:48 一直显示转圈——outbox 没有终态，
 * 重试策略每 5 分钟再试一次、永不停止，用户既看不到错误也没有重试/删除入口。
 *
 * 这里用真实内存 Room 跑协调器：断言放弃时 **outbox 行消失 + message.status == FAILED**，
 * 并且 403 这类永久错误第一次就放弃、503 这类暂时性错误仍按 8 次上限退避。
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
    fun `repeated transient failures give up at the attempt ceiling and mark the message failed`() = runTest {
        seedSendingMessage()
        failWith(apiError(503))

        val coordinator = coordinator()
        repeat(OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS - 1) {
            coordinator.flush(TOKEN, OWNER)
            val row = outboxOf()
            assertNotNull(row, "第 ${it + 1} 次失败后 outbox 行必须还在重试")
            assertEquals(MessagingV2OutboxState.RETRY_SEND, row.state)
            assertEquals(it + 1, row.attempts)
            assertEquals(MessageStatus.SENDING.name, statusOf())
            now += 10L * 60L * 1_000L
        }

        coordinator.flush(TOKEN, OWNER)

        assertNull(outboxOf(), "第 8 次失败后 outbox 行必须被删掉，不能再占槽位")
        assertEquals(MessageStatus.FAILED.name, statusOf(), "放弃时消息必须落成 FAILED，UI 才会停止转圈")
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
