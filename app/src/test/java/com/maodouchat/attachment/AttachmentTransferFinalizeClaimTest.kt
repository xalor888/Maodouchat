package com.maodouchat.attachment

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.dao.AttachmentTransferDao
import com.maodouchat.data.local.entity.AttachmentTransferEntity
import com.maodouchat.data.local.entity.AttachmentTransferState
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Finalize claim lifecycle against the real Room query.
 *
 * A cancelled worker must free SENDING so the retry can finalize without a
 * false "already claimed" failure; a terminal row must remain untouched.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AttachmentTransferFinalizeClaimTest {

    private lateinit var database: AppDatabase
    private lateinit var dao: AttachmentTransferDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        dao = database.attachmentTransferDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `retry after released claim can finalize`() = runTest {
        dao.upsert(readyTransfer())

        assertEquals(1, dao.claimForSending(MESSAGE_ID, ownerUserId = OWNER))
        val claimed = assertNotNull(dao.get(MESSAGE_ID, OWNER))
        assertEquals(AttachmentTransferState.SENDING, claimed.state)

        assertEquals(1, dao.releaseSending(MESSAGE_ID, ownerUserId = OWNER))
        assertEquals(1, dao.claimForSending(MESSAGE_ID, ownerUserId = OWNER))
        assertEquals(AttachmentTransferState.SENDING, assertNotNull(dao.get(MESSAGE_ID, OWNER)).state)
    }

    @Test
    fun `terminal transfer stays terminal and cannot be claimed`() = runTest {
        val transfer = readyTransfer().copy(
            messageId = MESSAGE_ID,
            state = AttachmentTransferState.READY,
        )
        dao.upsert(transfer)
        assertEquals(1, dao.claimForSending(MESSAGE_ID, ownerUserId = OWNER))
        assertEquals(0, dao.releaseSending(MESSAGE_ID, ownerUserId = "other-owner"))
        assertEquals(0, dao.claimForSending(MESSAGE_ID, ownerUserId = "other-owner"))
    }

    @Test
    fun `claiming a sending row is idempotently rejected`() = runTest {
        dao.upsert(readyTransfer())

        assertEquals(1, dao.claimForSending(MESSAGE_ID, ownerUserId = OWNER))
        assertEquals(0, dao.claimForSending(MESSAGE_ID, ownerUserId = OWNER))
    }

    private fun readyTransfer() = AttachmentTransferEntity(
        messageId = MESSAGE_ID,
        ownerUserId = OWNER,
        chatId = CHAT_ID,
        messageType = "FILE",
        sourceUri = "content://document/1",
        encryptedPath = "attachment-uploads/$MESSAGE_ID.bin",
        fileName = "report.txt",
        mimeType = "text/plain",
        plainSize = 34L,
        keyBase64 = "key",
        ivBase64 = "iv",
        cipherSha256 = "cipher-sha",
        plainSha256 = "plain-sha",
        cipherSize = 64L,
        attachmentId = "att_ready",
        state = AttachmentTransferState.READY,
        uploadedBytes = 64L,
    )

    private companion object {
        const val MESSAGE_ID = "m_claim"
        const val OWNER = "u_owner"
        const val CHAT_ID = "c_direct"
    }
}
