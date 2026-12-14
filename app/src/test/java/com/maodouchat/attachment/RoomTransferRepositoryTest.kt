package com.maodouchat.attachment

import android.content.Context
import com.maodouchat.data.local.dao.AttachmentTransferDao
import com.maodouchat.data.local.entity.AttachmentTransferEntity
import com.maodouchat.domain.messaging.TransferStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoomTransferRepositoryTest {
    private val dao = mockk<AttachmentTransferDao>()
    private val invalidTransitions = mutableListOf<String>()
    private val repository = RoomTransferRepository(
        context = mockk<Context>(relaxed = true),
        dao = dao,
        onInvalidTransition = { invalidTransitions += it },
    )

    private fun transfer(state: String) = AttachmentTransferEntity(
        messageId = "m1",
        ownerUserId = "u1",
        chatId = "c1",
        sourceUri = "source",
        encryptedPath = "encrypted",
        fileName = "file.bin",
        mimeType = "application/octet-stream",
        plainSize = 1L,
        keyBase64 = "key",
        ivBase64 = "iv",
        cipherSha256 = "cipher-sha",
        plainSha256 = "plain-sha",
        cipherSize = 1L,
        state = state,
    )

    @Test
    fun `updateStatus writes an allowed failed to finalizing transition once`() = runTest {
        coEvery { dao.get("m1", "u1") } returns transfer("FAILED")
        coEvery { dao.upsert(any()) } returns Unit
        val written = slot<AttachmentTransferEntity>()

        assertTrue(repository.updateStatus("m1", "u1", TransferStatus.FINALIZING))

        coVerify(exactly = 1) { dao.upsert(capture(written)) }
        assertEquals("READY", written.captured.state)
        assertTrue(invalidTransitions.isEmpty(), "allowed transitions must not be recorded: $invalidTransitions")
    }

    @Test
    fun `updateStatus rejects an illegal rollback and never writes`() = runTest {
        coEvery { dao.get("m1", "u1") } returns transfer("SENDING")
        coEvery { dao.upsert(any()) } returns Unit

        assertFalse(repository.updateStatus("m1", "u1", TransferStatus.UPLOADING))

        coVerify(exactly = 0) { dao.upsert(any()) }
        assertEquals(1, invalidTransitions.size)
        assertTrue(
            invalidTransitions.single().contains("SENDING->UPLOADING"),
            invalidTransitions.single(),
        )
    }

    @Test
    fun `a missing row cannot be revived except by idempotent commit`() = runTest {
        coEvery { dao.get("m1", "u1") } returns null

        assertFalse(repository.updateStatus("m1", "u1", TransferStatus.UPLOADING))
        assertTrue(repository.updateStatus("m1", "u1", TransferStatus.COMMITTED))

        coVerify(exactly = 0) { dao.upsert(any()) }
    }
}
