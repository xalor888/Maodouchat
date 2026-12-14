package com.maodouchat.domain.groups

import com.maodouchat.core.model.GroupAuditLogDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GroupAuditLoadControllerTest {

    private val dispatcher = StandardTestDispatcher()

    private fun log(id: String) = GroupAuditLogDto(
        id = id,
        actorId = "u1",
        actorName = "Ann",
        action = "ADD_MEMBER",
        createdAt = 1L,
    )

    private class Harness(
        initial: GroupDetailUiState,
        val gateway: FakeGroupNetworkGateway,
        val dispatcher: TestDispatcher,
        sessionActive: (String) -> Boolean = { true },
    ) {
        var live: GroupDetailUiState = initial
        var offset = 0
        var owner = "me"
        val scope = CoroutineScope(dispatcher)
        val controller = GroupAuditLoadController(
            scope = scope,
            currentState = { live },
            updateState = { transform -> live = transform(live) },
            chatId = { "c1" },
            ownerUserId = { owner },
            sessionActive = sessionActive,
            groupAuditController = GroupAuditController(
                tokenProvider = { "t" },
                gateway = gateway,
                ioDispatcher = dispatcher,
            ),
            auditOffsetGet = { offset },
            auditOffsetSet = { offset = it },
        )
    }

    private fun harness(
        initial: GroupDetailUiState = GroupDetailUiState(hasMoreAudit = true),
        sessionActive: (String) -> Boolean = { true },
    ) = Harness(initial, FakeGroupNetworkGateway(), dispatcher, sessionActive)

    private fun awaitQuiescence() {
        dispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun `loads page, appends deduped logs and advances offset`() = runTest(dispatcher) {
        val h = harness()
        h.gateway.getGroupAudit = { _, _, _, _ ->
            Result.success(listOf(log("a1"), log("a2")))
        }

        h.controller.loadMoreAudit()
        awaitQuiescence()

        assertEquals(listOf("a1", "a2"), h.live.auditLogs.map { it.id })
        assertEquals(2, h.offset)
        assertFalse(h.live.isLoadingMoreAudit)
        assertFalse(h.live.hasMoreAudit)
    }

    @Test
    fun `empty page clears hasMoreAudit`() = runTest(dispatcher) {
        val h = harness()
        h.gateway.getGroupAudit = { _, _, _, _ -> Result.success(emptyList()) }

        h.controller.loadMoreAudit()
        awaitQuiescence()

        assertTrue(h.live.auditLogs.isEmpty())
        assertFalse(h.live.hasMoreAudit)
        assertFalse(h.live.isLoadingMoreAudit)
    }

    @Test
    fun `skips load while already loading`() = runTest(dispatcher) {
        val h = harness(initial = GroupDetailUiState(hasMoreAudit = true, isLoadingMoreAudit = true))
        var calls = 0
        h.gateway.getGroupAudit = { _, _, _, _ ->
            calls += 1
            Result.success(emptyList())
        }

        h.controller.loadMoreAudit()
        awaitQuiescence()

        assertEquals(0, calls)
    }

    @Test
    fun `session inactive clears loading flag without fetching`() = runTest(dispatcher) {
        val h = harness(sessionActive = { false })
        var calls = 0
        h.gateway.getGroupAudit = { _, _, _, _ ->
            calls += 1
            Result.success(emptyList())
        }

        h.controller.loadMoreAudit()
        awaitQuiescence()

        assertEquals(0, calls)
        assertFalse(h.live.isLoadingMoreAudit)
    }

    @Test
    fun `failed page keeps hasMoreAudit and reports error message`() = runTest(dispatcher) {
        val h = harness(
            initial = GroupDetailUiState(hasMoreAudit = true, auditLogs = listOf(log("a0"))),
        )
        h.gateway.getGroupAudit = { _, _, _, _ ->
            Result.failure(IllegalStateException("audit down"))
        }

        h.controller.loadMoreAudit()
        awaitQuiescence()

        assertTrue(h.live.hasMoreAudit)
        assertFalse(h.live.isLoadingMoreAudit)
        assertEquals("audit down", h.live.message)
        assertEquals(listOf("a0"), h.live.auditLogs.map { it.id })
        assertEquals(0, h.offset)
    }

    @Test
    fun `owner switch during audit fetch does not write new account state`() = runTest(dispatcher) {
        val h = harness(initial = GroupDetailUiState(hasMoreAudit = true))
        val gate = CompletableDeferred<Unit>()
        h.gateway.getGroupAudit = { _, _, _, _ ->
            gate.await()
            Result.success(listOf(log("old")))
        }
        h.controller.loadMoreAudit()
        awaitQuiescence()

        val newAccountState = GroupDetailUiState(
            auditLogs = listOf(log("new")),
            hasMoreAudit = false,
            isLoadingMoreAudit = true,
            message = "new-account",
        )
        h.owner = "other"
        h.live = newAccountState
        gate.complete(Unit)
        awaitQuiescence()

        assertEquals(newAccountState, h.live)
        assertEquals(0, h.offset)
    }

    @Test
    fun `session inactive after audit fetch resets loading without appending`() = runTest(dispatcher) {
        var active = true
        val h = harness(
            initial = GroupDetailUiState(hasMoreAudit = true),
            sessionActive = { active },
        )
        val gate = CompletableDeferred<Unit>()
        h.gateway.getGroupAudit = { _, _, _, _ ->
            gate.await()
            Result.success(listOf(log("a1")))
        }
        h.controller.loadMoreAudit()
        awaitQuiescence()

        active = false
        gate.complete(Unit)
        awaitQuiescence()

        assertFalse(h.live.isLoadingMoreAudit)
        assertTrue(h.live.hasMoreAudit)
        assertTrue(h.live.auditLogs.isEmpty())
        assertEquals(0, h.offset)
    }

    @Test
    fun `audit fetch cancellation rethrows and resets loading`() = runTest(dispatcher) {
        val cancelled = CancellationException("audit cancelled")
        val h = harness(initial = GroupDetailUiState(hasMoreAudit = true))
        h.gateway.getGroupAudit = { _, _, _, _ -> throw cancelled }
        h.controller.loadMoreAudit()
        val child = h.scope.coroutineContext[Job]!!.children.single()
        var completionCause: Throwable? = null
        child.invokeOnCompletion { completionCause = it }
        awaitQuiescence()

        assertTrue(completionCause is CancellationException)
        assertEquals("audit cancelled", completionCause?.message)
        assertFalse(h.live.isLoadingMoreAudit)
        assertTrue(h.live.hasMoreAudit)
        assertNull(h.live.message)
    }
}
