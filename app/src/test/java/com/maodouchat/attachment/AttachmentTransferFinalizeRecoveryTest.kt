package com.maodouchat.attachment

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.AttachmentTransferEntity
import com.maodouchat.data.local.entity.AttachmentTransferState
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.domain.messaging.AttachmentFinalizeDispositionPolicy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AttachmentTransferFinalizeRecoveryTest {

    private lateinit var database: AppDatabase

    @BeforeTest
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun `retry exhausted marks transfer and SENDING message failed`() = runTest {
        seed(messageStatus = MessageStatus.SENDING)

        markFinalizeRetryExhausted(database, MESSAGE_ID, OWNER)

        val transfer = database.attachmentTransferDao().get(MESSAGE_ID, OWNER)
        assertEquals(AttachmentTransferState.FAILED, transfer?.state)
        assertEquals(
            AttachmentFinalizeDispositionPolicy.FINALIZE_RETRY_EXHAUSTED_CODE,
            transfer?.lastErrorCode,
        )
        assertEquals(
            MessageStatus.FAILED.name,
            database.messageDao().getMessageById(MESSAGE_ID)?.status,
        )
    }

    @Test
    fun `terminal message status is not overwritten by retry exhaustion`() = runTest {
        seed(messageStatus = MessageStatus.DELIVERED)

        markFinalizeRetryExhausted(database, MESSAGE_ID, OWNER)
        markFinalizeRetryExhausted(database, MESSAGE_ID, OWNER)

        assertEquals(
            MessageStatus.DELIVERED.name,
            database.messageDao().getMessageById(MESSAGE_ID)?.status,
        )
        assertEquals(
            AttachmentTransferState.FAILED,
            database.attachmentTransferDao().get(MESSAGE_ID, OWNER)?.state,
        )
    }

    @Test
    fun `cancelled coroutine still releases claim and keeps outer cancellation`() = runTest {
        val scope = CoroutineScope(currentCoroutineContext())
        var released = false
        val job = scope.launch {
            currentCoroutineContext().cancel()
            releaseSendingNonCancellable(
                ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            ) {
                yield()
                released = true
            }
        }

        job.join()

        assertTrue(job.isCancelled)
        assertTrue(released, "取消后仍必须释放 SENDING claim")
    }

    private suspend fun seed(messageStatus: MessageStatus) {
        database.chatDao().insertChats(listOf(ChatEntity(id = CHAT_ID, participantIds = "$OWNER,$PEER")))
        database.messageDao().insertMessage(
            Message(
                id = MESSAGE_ID,
                chatId = CHAT_ID,
                senderId = OWNER,
                content = "attachment",
                type = MessageType.FILE,
                timestamp = 1L,
                status = messageStatus,
            ).toEntity(),
        )
        database.attachmentTransferDao().upsert(
            AttachmentTransferEntity(
                messageId = MESSAGE_ID,
                ownerUserId = OWNER,
                chatId = CHAT_ID,
                sourceUri = "content://source",
                encryptedPath = "/tmp/encrypted",
                fileName = "file.bin",
                mimeType = "application/octet-stream",
                plainSize = 1L,
                keyBase64 = "key",
                ivBase64 = "iv",
                cipherSha256 = "cipher-sha",
                plainSha256 = "plain-sha",
                cipherSize = 1L,
                attachmentId = "att-1",
                uploadedBytes = 1L,
                state = AttachmentTransferState.READY,
            ),
        )
    }

    private companion object {
        const val OWNER = "owner"
        const val PEER = "peer"
        const val CHAT_ID = "chat-1"
        const val MESSAGE_ID = "message-1"
    }
}
