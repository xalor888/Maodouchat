package com.maodouchat.messaging.v2

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.MaodouchatApp
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.MessagingV2EventAction
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.messaging.decryptedEnvelopeContent
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PlayReceiptEndToEndTest {
    private lateinit var database: AppDatabase
    private lateinit var app: MaodouchatApp

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        app = mockk(relaxed = true)
        every { app.database } returns database
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `sender enqueue receiver decrypt projection persists playedAt`() = runTest {
        database.chatDao().insertChats(
            listOf(
                ChatEntity(
                    id = CHAT_ID,
                    participantIds = "$OWNER,$PEER",
                ),
            ),
        )
        database.messageDao().insertMessage(
            Message(
                id = MESSAGE_ID,
                chatId = CHAT_ID,
                senderId = OWNER,
                content = "voice",
                type = MessageType.VOICE,
                timestamp = NOW - 1_000L,
            ).toEntity(),
        )

        val outbox = MessagingV2Outbox(
            database = database,
            dao = database.messagingV2Dao(),
            ownerUserId = { OWNER },
            deviceId = { 1 },
            wakeTransport = {},
            clock = { NOW },
        )
        val receiptId = outbox.enqueuePlayReceipt(CHAT_ID, MESSAGE_ID)
        val outboxRow = assertNotNull(
            database.messagingV2Dao().getOutbox(receiptId, OWNER),
            "发送端必须先入队 PLAY_RECEIPT",
        )
        assertEquals("RECEIPT", outboxRow.kind)

        val content = assertNotNull(
            decryptedEnvelopeContent("RECEIPT", outboxRow.localPayload),
            "接收端必须接受发送端入队的 PLAY_RECEIPT 明文",
        )
        assertEquals(MessagingV2EventAction.PLAY_RECEIPT, content.event?.action)

        val envelope = MessagingV2InboxEntity(
            envelopeId = "env-$receiptId",
            ownerUserId = OWNER,
            deviceId = 1,
            sequence = 1L,
            messageId = receiptId,
            conversationId = CHAT_ID,
            senderUserId = PEER,
            senderDeviceId = 2,
            kind = "RECEIPT",
            clientTimestamp = NOW,
            serverTimestamp = NOW,
            ciphertextType = "RECEIPT",
            ciphertext = outboxRow.localPayload,
        )
        val messageStore = LocalMessageStore(database.messageDao(), database)
        MessageEventProjector(
            app = app,
            messageStore = messageStore,
            ownerUserId = { OWNER },
            receiptProjector = MessageReceiptProjector(app, messageStore, clock = { NOW + 1 }),
        ).projectEvent(envelope, assertNotNull(content.event))

        val receipt = assertNotNull(
            database.messagingV2Dao().getReceipt(OWNER, MESSAGE_ID, PEER),
            "投影后必须落一条对端回执",
        )
        assertEquals(NOW, receipt.playedAt)
        assertEquals(NOW, receipt.deliveredAt)
        assertEquals(NOW, receipt.readAt)
    }

    private companion object {
        const val OWNER = "owner"
        const val PEER = "peer"
        const val CHAT_ID = "chat-play-receipt"
        const val MESSAGE_ID = "message-voice-1"
        const val NOW = 1_000_000L
    }
}
