package com.maodouchat.watermark

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.ReversiblePayload
import com.maodouchat.core.watermark.TextWatermarkDecoder
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.messaging.DecodedContentPayload
import com.maodouchat.domain.messaging.MessagingV2Content
import com.maodouchat.domain.messaging.MessagingV2MessageGatewayOutcome
import com.maodouchat.messaging.v2.MessagingV2MessageGateway
import com.maodouchat.messaging.v2.MessagingV2Outbox
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessagingV2MessageGatewayWatermarkTest {

    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
    private val key = ByteArray(32) { i -> (i * 3 + 5).toByte() }
    private val fixedNow = 1_766_359_800_000L
    private lateinit var database: AppDatabase
    private lateinit var messageStore: LocalMessageStore
    private lateinit var outbox: MessagingV2Outbox

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        messageStore = LocalMessageStore(database.messageDao(), database)
        outbox = MessagingV2Outbox(
            database = database,
            dao = database.messagingV2Dao(),
            ownerUserId = { OWNER_ID },
            deviceId = { 1 },
            wakeTransport = {},
            clock = { fixedNow },
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seedChat() {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID)))
    }

    private fun textMessage(id: String, content: String, type: MessageType = MessageType.TEXT) = Message(
        id = id,
        chatId = CHAT_ID,
        senderId = OWNER_ID,
        content = content,
        type = type,
        timestamp = fixedNow,
        status = MessageStatus.SENDING,
    )

    @Test
    fun `default null policy leaves both outbox payload and local content verbatim`() = runTest {
        seedChat()
        val gateway = MessagingV2MessageGateway(
            database = database,
            messageStore = messageStore,
            outbox = outbox,
        )
        val original = "默认关闭不改变任何字节"
        val outcome = gateway.stage(
            message = textMessage("m-null", original),
            payload = DecodedContentPayload(type = MessageType.TEXT, body = original),
            groupRevision = null,
        )
        val staged = assertIs<MessagingV2MessageGatewayOutcome.Staged>(outcome)
        assertEquals(original, staged.message.content)
        assertEquals(original, database.messageDao().getMessageById("m-null")?.content)

        val outboxRow = assertNotNull(database.messagingV2Dao().getOutbox("m-null", OWNER_ID))
        val wireContent = json.decodeFromString(MessagingV2Content.serializer(), outboxRow.localPayload)
        assertEquals(original, wireContent.body)
    }

    @Test
    fun `enabled policy watermarks outbound outbox body while keeping local message and index clean`() = runTest {
        seedChat()
        val indexed = mutableListOf<Message>()
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { key },
            keyId = "w1-gw",
            clock = { fixedNow },
        )
        val gateway = MessagingV2MessageGateway(
            database = database,
            messageStore = messageStore,
            outbox = outbox,
            indexMessage = { indexed += it },
            watermarkPolicy = policy,
        )
        val original = "本地保持原文，出站带水印"
        val outcome = gateway.stage(
            message = textMessage("m-wm", original),
            payload = DecodedContentPayload(type = MessageType.TEXT, body = original),
            groupRevision = null,
        )
        val staged = assertIs<MessagingV2MessageGatewayOutcome.Staged>(outcome)
        // Local timeline display, returned message, and FTS index must remain un-watermarked.
        assertEquals(original, staged.message.content)
        assertEquals(original, database.messageDao().getMessageById("m-wm")?.content)
        assertEquals(listOf(original), indexed.map { it.content })

        val outboxRow = assertNotNull(database.messagingV2Dao().getOutbox("m-wm", OWNER_ID))
        val wireContent = json.decodeFromString(MessagingV2Content.serializer(), outboxRow.localPayload)
        assertNotEquals(original, wireContent.body)
        assertEquals(original, TextWatermarkDecoder.stripZeroWidth(wireContent.body))
        assertEquals(
            ReversiblePayload(senderId = OWNER_ID, timestampMs = fixedNow, keyId = "w1-gw"),
            TextWatermarkDecoder.extractReversible(wireContent.body, key),
        )
    }

    @Test
    fun `enabled policy skips non text payload and keeps both sides verbatim`() = runTest {
        seedChat()
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { key },
            keyId = "w1-gw",
            clock = { fixedNow },
        )
        val gateway = MessagingV2MessageGateway(
            database = database,
            messageStore = messageStore,
            outbox = outbox,
            watermarkPolicy = policy,
        )
        val refBody = """{"attachmentId":"att-1"}"""
        gateway.stage(
            message = textMessage("m-img", "file://local/img.jpg", MessageType.IMAGE),
            payload = DecodedContentPayload(type = MessageType.IMAGE, body = refBody),
            groupRevision = null,
        )
        assertEquals("file://local/img.jpg", database.messageDao().getMessageById("m-img")?.content)
        val outboxRow = assertNotNull(database.messagingV2Dao().getOutbox("m-img", OWNER_ID))
        val wireContent = json.decodeFromString(MessagingV2Content.serializer(), outboxRow.localPayload)
        assertEquals(refBody, wireContent.body)
    }

    @Test
    fun `retry enqueuing missing outbox row applies watermark only to outbound payload`() = runTest {
        seedChat()
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { key },
            keyId = "w1-retry",
            clock = { fixedNow },
        )
        val gateway = MessagingV2MessageGateway(
            database = database,
            messageStore = messageStore,
            outbox = outbox,
            watermarkPolicy = policy,
        )
        val original = "重试入队同样只给发件箱加水印"
        val outcome = gateway.retry(
            message = textMessage("m-retry", original),
            payload = DecodedContentPayload(type = MessageType.TEXT, body = original),
            groupRevision = null,
        )
        val staged = assertIs<MessagingV2MessageGatewayOutcome.Staged>(outcome)
        assertEquals(original, staged.message.content)
        assertEquals(original, database.messageDao().getMessageById("m-retry")?.content)

        val outboxRow = assertNotNull(database.messagingV2Dao().getOutbox("m-retry", OWNER_ID))
        val wireContent = json.decodeFromString(MessagingV2Content.serializer(), outboxRow.localPayload)
        assertNotEquals(original, wireContent.body)
        assertEquals(original, TextWatermarkDecoder.stripZeroWidth(wireContent.body))
        assertEquals(
            ReversiblePayload(senderId = OWNER_ID, timestampMs = fixedNow, keyId = "w1-retry"),
            TextWatermarkDecoder.extractReversible(wireContent.body, key),
        )
    }

    companion object {
        private const val OWNER_ID = "owner-u1"
        private const val CHAT_ID = "chat-c1"
    }
}
