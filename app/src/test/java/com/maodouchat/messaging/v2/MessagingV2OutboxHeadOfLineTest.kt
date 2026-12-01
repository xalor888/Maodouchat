package com.maodouchat.messaging.v2

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.EncryptedDeviceEnvelopeRequestV2
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.SendMessageResponseV2
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessageEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxState
import com.maodouchat.data.repository.LocalMessageStore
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
 * W87：同会话发件箱队头阻塞（head-of-line blocking）。
 *
 * `nextProcessableOutbox` 为 DATA/EVENT 保持严格 FIFO：同会话前面的行没处理完，后面的行不能被选中。
 * 但旧实现把「处于退避等待、`nextAttemptAt` 在未来」的前行也当成阻塞项，于是断网连发多条时，
 * 只有队头能进入下一次重试，后面的消息要陪跑它的 5 分钟（覆盖缺口 15 分钟）退避——正是 W85 实测
 * 「6 条积压 23 分钟只有 1 条进入终态」的直接原因。
 *
 * 目标：顺序不变（已到点的前行仍必须优先），但在途/退避区分开——
 * 只有 `PREPARING`/`SENDING`（正在被本次 flush 处理）或已到点的前行才阻塞后续。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessagingV2OutboxHeadOfLineTest {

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

    /** 直接落一行 outbox + 对应的本机消息，rowid 由插入顺序决定。 */
    private suspend fun seedOutbox(
        messageId: String,
        conversationId: String = CHAT_ID,
        kind: String = "DATA",
        state: String = MessagingV2OutboxState.READY,
        nextAttemptAt: Long = 0L,
        attempts: Int = 0,
        prepared: Boolean = true,
    ) {
        database.chatDao().insertChats(listOf(ChatEntity(id = conversationId)))
        database.messageDao().insertMessage(
            MessageEntity(
                id = messageId,
                chatId = conversationId,
                senderId = OWNER,
                content = "body-$messageId",
                status = MessageStatus.SENDING.name,
            ),
        )
        database.messagingV2Dao().enqueueOutbox(
            MessagingV2OutboxEntity(
                messageId = messageId,
                ownerUserId = OWNER,
                conversationId = conversationId,
                kind = kind,
                localPayload = """{"type":"TEXT","body":"body-$messageId"}""",
                clientTimestamp = now,
                preparedEnvelopesJson = if (prepared && kind == "DATA") {
                    json.encodeToString(
                        ListSerializer(EncryptedDeviceEnvelopeRequestV2.serializer()),
                        listOf(EncryptedDeviceEnvelopeRequestV2("peer", 1, "TEXT", "cipher")),
                    )
                } else {
                    null
                },
                state = state,
                attempts = attempts,
                nextAttemptAt = nextAttemptAt,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    private fun coordinator() = MessagingV2OutboxCoordinator(
        dao = database.messagingV2Dao(),
        preparer = { _, _ -> error("test only exercises the send phase") },
        onCompleted = { message ->
            LocalMessageStore(database.messageDao())
                .updateMessageStatus(message.messageId, MessageStatus.SENT)
        },
        terminalPort = MessagingV2OutboxTerminalStore(database),
        clock = { now },
    )

    private suspend fun outboxOf(messageId: String) =
        database.messagingV2Dao().getOutbox(messageId, OWNER)

    @Test
    fun `backed off head does not block a due follower in the same conversation`() = runTest {
        seedOutbox(
            messageId = "head",
            state = MessagingV2OutboxState.RETRY_SEND,
            nextAttemptAt = now + 300_000L,
            attempts = 3,
        )
        seedOutbox(messageId = "follower")

        val claimed = database.messagingV2Dao().claimNextOutbox(OWNER, now)

        assertNotNull(claimed, "队头在退避等待时，已到点的后续消息必须能被选中")
        assertEquals("follower", claimed.messageId)
        assertEquals(
            MessagingV2OutboxState.SENDING,
            claimed.state,
            "READY 行被认领后应进入 SENDING",
        )
    }

    @Test
    fun `due head still wins to preserve per-conversation order`() = runTest {
        seedOutbox(messageId = "head", state = MessagingV2OutboxState.QUEUED, prepared = false)
        seedOutbox(messageId = "follower")

        val claimed = database.messagingV2Dao().claimNextOutbox(OWNER, now)

        assertNotNull(claimed)
        assertEquals("head", claimed.messageId, "前面的行已到点时必须先发它，不能乱序")
        assertEquals(MessagingV2OutboxState.PREPARING, claimed.state)
    }

    @Test
    fun `in flight head blocks the follower even with a zero next attempt`() = runTest {
        seedOutbox(messageId = "head", state = MessagingV2OutboxState.SENDING, nextAttemptAt = 0L)
        seedOutbox(messageId = "follower")

        assertNull(
            database.messagingV2Dao().claimNextOutbox(OWNER, now),
            "队头正在发送/准备时不能并发认领第二条，否则会乱序",
        )
    }

    @Test
    fun `receipt still preempts queued data in the same conversation`() = runTest {
        seedOutbox(messageId = "data", state = MessagingV2OutboxState.QUEUED, prepared = false)
        seedOutbox(messageId = "receipt", kind = "RECEIPT", state = MessagingV2OutboxState.QUEUED, prepared = false)

        val claimed = database.messagingV2Dao().claimNextOutbox(OWNER, now)

        assertNotNull(claimed)
        assertEquals("receipt", claimed.messageId, "控制消息优先权不变")
    }

    @Test
    fun `backed off head in one conversation does not block another conversation`() = runTest {
        seedOutbox(
            messageId = "other-head",
            conversationId = "chat-other",
            state = MessagingV2OutboxState.RETRY_SEND,
            nextAttemptAt = now + 300_000L,
            attempts = 3,
        )
        seedOutbox(messageId = "this-conversation")

        val claimed = database.messagingV2Dao().claimNextOutbox(OWNER, now)

        assertNotNull(claimed)
        assertEquals("this-conversation", claimed.messageId)
    }

    @Test
    fun `flush sends the due follower while the backed off head keeps its own retry state`() = runTest {
        seedOutbox(
            messageId = "head",
            state = MessagingV2OutboxState.RETRY_SEND,
            nextAttemptAt = now + 300_000L,
            attempts = 3,
        )
        seedOutbox(messageId = "follower")
        coEvery { ApiService.sendMessageV2(any(), any()) } returns
            Result.success(SendMessageResponseV2("follower", 2L, 1, false))

        coordinator().flush(TOKEN, OWNER)

        assertNull(outboxOf("follower"), "已到点的后续消息必须真的被补发并从 outbox 移除")
        assertEquals(
            MessageStatus.SENT.name,
            database.messageDao().getMessageById("follower")?.status,
        )
        val head = assertNotNull(outboxOf("head"), "退避中的队头不能被顺手发掉")
        assertEquals(3, head.attempts, "队头自己的重试计数不能被后续消息的发送改动")
        assertEquals(now + 300_000L, head.nextAttemptAt, "队头自己的退避时刻不能被改动")
    }

    private companion object {
        const val OWNER = "owner"
        const val CHAT_ID = "chat-1"
        const val TOKEN = "token"
    }
}
