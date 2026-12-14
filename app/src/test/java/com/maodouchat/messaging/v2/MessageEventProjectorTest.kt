package com.maodouchat.messaging.v2

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.MaodouchatApp
import com.maodouchat.attachment.AttachmentTransferCoordinator
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.MessagingV2Event
import com.maodouchat.core.model.MessagingV2EventAction
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.data.repository.LocalMessageStore
import com.maodouchat.util.MediaCache
import com.maodouchat.util.ScheduledMessageScheduler
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.Runs
import io.mockk.unmockkObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessageEventProjectorTest {

    private lateinit var database: AppDatabase
    private lateinit var app: MaodouchatApp
    private lateinit var messageStore: LocalMessageStore
    private val previews = mutableListOf<String>()

    @BeforeTest
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        app = mockk(relaxed = true)
        every { app.database } returns database
        every { app.notificationCenter } returns mockk(relaxed = true)
        messageStore = LocalMessageStore(database.messageDao(), database)

        mockkObject(AttachmentTransferCoordinator)
        coEvery { AttachmentTransferCoordinator.discardTerminal(any(), any(), any()) } just Runs
        mockkObject(MediaCache)
        every { MediaCache.deleteCachedMediaForMessage(any(), any()) } returns true
        mockkObject(ScheduledMessageScheduler)
        every { ScheduledMessageScheduler.cancel(any(), any()) } just Runs
    }

    @AfterTest
    fun tearDown() {
        unmockkObject(AttachmentTransferCoordinator)
        unmockkObject(MediaCache)
        unmockkObject(ScheduledMessageScheduler)
        database.close()
    }

    @Test
    fun `revoke preview is emitted only after the commit point`() = runTest {
        seedMessage()
        var previewsAtCommit = -1
        val projector = projector(beforeRevokeCommit = { previewsAtCommit = previews.size })

        projector.projectEvent(envelope(), revokeEvent())

        assertEquals(0, previewsAtCommit, "事务提交前不得发预览")
        assertEquals(listOf(CHAT_ID), previews)
        assertEquals(MessageType.REVOKED, messageStore.getMessageById(MESSAGE_ID)?.type)
    }

    @Test
    fun `revoke transaction failure emits no preview and rolls back`() = runTest {
        seedMessage()
        val projector = projector(
            beforeRevokeCommit = { throw IllegalStateException("commit failure") },
        )

        assertFailsWith<IllegalStateException> {
            projector.projectEvent(envelope(), revokeEvent())
        }

        assertEquals(emptyList(), previews, "事务失败不得发预览")
        assertEquals(MessageType.TEXT, messageStore.getMessageById(MESSAGE_ID)?.type)
    }

    @Test
    fun `cleanup steps rethrow cancellation and skip later steps`() = runTest {
        var laterStepRan = false

        assertFailsWith<CancellationException> {
            runTerminalCleanupSteps(
                listOf(
                    { throw CancellationException("cancelled") },
                    { laterStepRan = true },
                ),
            )
        }

        assertFalse(laterStepRan, "取消后不得继续执行后置清理动作")
    }

    private fun projector(beforeRevokeCommit: suspend () -> Unit = {}) = MessageEventProjector(
        app = app,
        messageStore = messageStore,
        ownerUserId = { OWNER },
        receiptProjector = mockk(relaxed = true),
        emitPreview = { previews += it },
        beforeRevokeCommit = beforeRevokeCommit,
    )

    private suspend fun seedMessage() {
        database.chatDao().insertChats(
            listOf(ChatEntity(id = CHAT_ID, participantIds = "$OWNER,$PEER")),
        )
        database.messageDao().insertMessage(
            Message(
                id = MESSAGE_ID,
                chatId = CHAT_ID,
                senderId = PEER,
                content = "hello",
                type = MessageType.TEXT,
                timestamp = 1L,
            ).toEntity(),
        )
    }

    private fun envelope() = MessagingV2InboxEntity(
        envelopeId = "env-1",
        ownerUserId = OWNER,
        deviceId = 1,
        sequence = 1L,
        messageId = "envelope-message-1",
        conversationId = CHAT_ID,
        senderUserId = PEER,
        senderDeviceId = 2,
        kind = "EVENT",
        clientTimestamp = 10L,
        serverTimestamp = 10L,
        ciphertextType = "EVENT",
        ciphertext = "",
    )

    private fun revokeEvent() = MessagingV2Event(
        action = MessagingV2EventAction.REVOKE,
        targetMessageId = MESSAGE_ID,
    )

    private companion object {
        const val OWNER = "owner"
        const val PEER = "peer"
        const val CHAT_ID = "chat-1"
        const val MESSAGE_ID = "message-1"
    }
}
