package com.maodouchat.messaging.v2

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.MaodouchatApp
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.domain.messaging.MessagingV2Content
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
import kotlin.test.assertTrue

/**
 * P0-05：对端刚建好会话就发首条消息时，本端还没有 chats 行。
 *
 * messages.chatId 对 chats.id 有严格外键；TimelineProjector 必须先在同一个事务里
 * 建一条最小占位会话，再落消息。否则 insertMessage 抛 FK，InboxSynchronizer 会把
 * 整条接收队列停在这一封，8 次后 dead-letter + ACK，消息永久丢失。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessagingV2NewConversationProjectionTest {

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
        MaodouchatApp.appInForeground = true
        MaodouchatApp.activeChatId = null
        MaodouchatApp.openChatDetailId = null
    }

    @After
    fun tearDown() {
        MaodouchatApp.appInForeground = false
        MaodouchatApp.activeChatId = null
        MaodouchatApp.openChatDetailId = null
        database.close()
    }

    @Test
    fun `first message in a brand new conversation creates the parent chat before insert`() = runTest {
        val projector = projector()
        val envelope = envelope(conversationId = CHAT_ID, messageId = MESSAGE_ID)

        projector.project(envelope, MessagingV2Content(type = "TEXT", body = "hello"))

        val chat = database.chatDao().getChatById(CHAT_ID)
        assertNotNull(chat, "首条入站消息必须先把 chats 父行建出来，否则 messages.chatId 外键违约")
        val participants = chat.participantIds.split(",").filter(String::isNotBlank)
        assertTrue(OWNER in participants, "占位会话必须包含本机用户，实际=$participants")
        assertTrue(PEER in participants, "占位会话必须包含发送者，实际=$participants")
        assertEquals("hello", chat.lastMessage, "同一事务里的 projectMessageArrival 必须更新占位会话")
        assertEquals(MESSAGE_ID, database.messageDao().getMessageById(MESSAGE_ID)?.id)
    }

    @Test
    fun `placeholder never overwrites an existing authoritative chat row`() = runTest {
        database.chatDao().insertChats(
            listOf(
                ChatEntity(
                    id = CHAT_ID,
                    isGroup = true,
                    chatType = "GROUP",
                    groupName = "authoritative group name",
                    participantIds = "$OWNER,$PEER,$THIRD",
                    memberRevision = 7L,
                    lastMessageTime = 0L,
                ),
            ),
        )

        projector().project(
            envelope(conversationId = CHAT_ID, messageId = MESSAGE_ID, groupRevision = 7L),
            MessagingV2Content(type = "TEXT", body = "hello"),
        )

        val chat = assertNotNull(database.chatDao().getChatById(CHAT_ID))
        assertEquals("authoritative group name", chat.groupName)
        assertEquals("$OWNER,$PEER,$THIRD", chat.participantIds)
        assertEquals(7L, chat.memberRevision)
        assertEquals("hello", chat.lastMessage)
    }

    private fun projector(): MessagingV2TimelineProjector = MessagingV2TimelineProjector(
        app = app,
        messageStore = LocalMessageStore(database.messageDao(), database),
        ownerUserId = { OWNER },
        notifier = mockk(relaxed = true),
        sendDeliveryReceipt = {},
        receiptProjector = mockk(relaxed = true),
        eventProjector = mockk(relaxed = true),
        clock = { NOW },
    )

    private fun envelope(
        conversationId: String,
        messageId: String,
        groupRevision: Long? = null,
    ) = MessagingV2InboxEntity(
        envelopeId = "env-$messageId",
        ownerUserId = OWNER,
        deviceId = 1,
        sequence = 1L,
        messageId = messageId,
        conversationId = conversationId,
        senderUserId = PEER,
        senderDeviceId = 2,
        kind = "TEXT",
        groupRevision = groupRevision,
        clientTimestamp = NOW - 1_000L,
        serverTimestamp = NOW,
        ciphertextType = "TEXT",
        ciphertext = "ciphertext",
    )

    private companion object {
        const val OWNER = "owner"
        const val PEER = "peer"
        const val THIRD = "third"
        const val CHAT_ID = "c_new_chat"
        const val MESSAGE_ID = "m_first"
        const val NOW = 1_000_000L
    }
}
