package com.maodouchat.messaging.v2

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.SendMessageResponseV2
import com.maodouchat.data.local.dao.MessagingV2Dao
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxState
import com.maodouchat.network.ApiService
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals

class MessagingV2OutboxInvalidationTest {

    private val dao = mockk<MessagingV2Dao>(relaxed = true)

    @Before
    fun setUp() {
        mockkObject(ApiService)
    }

    @After
    fun tearDown() {
        unmockkObject(ApiService)
    }

    private fun sendingOutbox(kind: String = "DATA") = MessagingV2OutboxEntity(
        messageId = "m1",
        ownerUserId = "u1",
        conversationId = "c1",
        kind = kind,
        state = MessagingV2OutboxState.SENDING,
        localPayload = """{"type":"TEXT","body":"hi"}""",
        preparedEnvelopesJson = "[]",
        clientTimestamp = 1_000L,
        groupRevision = 3L,
    )

    @Test
    fun `409 DEVICE_COVERAGE_MISMATCH triggers snapshot and prekey force refresh`() = runTest {
        val events = mutableListOf<Triple<String, String, Boolean>>()
        coEvery { dao.claimNextOutbox(any(), any()) } returnsMany listOf(sendingOutbox(), null)
        coEvery { ApiService.sendMessageV2(any(), any()) } returns Result.failure(
            ApiException(kind = ApiFailureKind.HTTP, statusCode = 409, serverCode = "DEVICE_COVERAGE_MISMATCH"),
        )
        val coordinator = MessagingV2OutboxCoordinator(
            dao = dao,
            preparer = { _, _ -> error("not used") },
            onSendInvalidation = { owner, convId, refreshPreKeys ->
                events += Triple(owner, convId, refreshPreKeys)
            },
        )

        coordinator.flush("token", "u1")

        assertEquals(listOf(Triple("u1", "c1", true)), events)
    }

    @Test
    fun `409 GROUP_REVISION_MISMATCH triggers snapshot invalidation without prekey force refresh`() = runTest {
        val events = mutableListOf<Triple<String, String, Boolean>>()
        coEvery { dao.claimNextOutbox(any(), any()) } returnsMany listOf(sendingOutbox(), null)
        coEvery { ApiService.sendMessageV2(any(), any()) } returns Result.failure(
            ApiException(kind = ApiFailureKind.HTTP, statusCode = 409, serverCode = "GROUP_REVISION_MISMATCH"),
        )
        val coordinator = MessagingV2OutboxCoordinator(
            dao = dao,
            preparer = { _, _ -> error("not used") },
            onSendInvalidation = { owner, convId, refreshPreKeys ->
                events += Triple(owner, convId, refreshPreKeys)
            },
        )

        coordinator.flush("token", "u1")

        assertEquals(listOf(Triple("u1", "c1", false)), events)
    }

    @Test
    fun `successful send does not invalidate snapshot cache`() = runTest {
        val events = mutableListOf<Triple<String, String, Boolean>>()
        coEvery { dao.claimNextOutbox(any(), any()) } returnsMany listOf(sendingOutbox(), null)
        coEvery { dao.completeOutbox("m1", "u1") } returns 1
        coEvery { ApiService.sendMessageV2(any(), any()) } returns Result.success(
            SendMessageResponseV2("m1", 2_000L, 1, false),
        )
        val coordinator = MessagingV2OutboxCoordinator(
            dao = dao,
            preparer = { _, _ -> error("not used") },
            onSendInvalidation = { owner, convId, refreshPreKeys ->
                events += Triple(owner, convId, refreshPreKeys)
            },
        )

        coordinator.flush("token", "u1")

        assertEquals(emptyList(), events)
    }
}
