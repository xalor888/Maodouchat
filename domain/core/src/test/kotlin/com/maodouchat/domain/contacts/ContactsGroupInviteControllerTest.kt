package com.maodouchat.domain.contacts

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.GroupInvitationDto
import com.maodouchat.core.model.GroupInviteAcceptResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ContactsGroupInviteControllerTest {

    private val dispatcher = UnconfinedTestDispatcher()

    private class Harness(
        scope: CoroutineScope,
        var sessionActive: Boolean = true,
        var sessionAnswers: ArrayDeque<Boolean>? = null,
        var loadResult: Result<List<GroupInvitationDto>> = Result.success(emptyList()),
        var acceptResult: Result<GroupInviteAcceptResponse> = Result.success(GroupInviteAcceptResponse("ACCEPTED", "g1")),
        var declineResult: Result<GroupInviteAcceptResponse> = Result.success(GroupInviteAcceptResponse("DECLINED", "g1")),
        initialState: ContactsUiState = ContactsUiState(),
    ) {
        var liveState: ContactsUiState = initialState
        var acceptedCallbackCount = 0
        var loadCalls = 0
        val controller = ContactsGroupInviteController(
            scope = scope,
            updateState = { transform -> liveState = transform(liveState) },
            isGroupInviteBusy = { liveState.isGroupInviteBusy },
            hasSession = { true },
            sessionOwnerUserId = { "owner-1" },
            sessionMayContinue = { sessionAnswers?.removeFirstOrNull() ?: sessionActive },
            text = { message, _ -> "[${message.name}]" },
            groupInviteLoader = {
                loadCalls++
                loadResult
            },
            groupInviteAcceptor = { acceptResult },
            groupInviteDecliner = { declineResult },
            onInviteAccepted = { acceptedCallbackCount++ },
        )
    }

    private fun sampleInvite(id: String = "inv-1", chatName: String = "") = GroupInvitationDto(
        id = id,
        chatId = "g1",
        userId = "owner-1",
        inviterName = "Alice",
        chatName = chatName,
        memberCount = 5,
        createdAt = 123L,
    )

    @Test
    fun `loadGroupInvites maps unnamed groups using localized fallback`() = runTest(dispatcher) {
        val harness = Harness(backgroundScope, loadResult = Result.success(listOf(sampleInvite())))

        harness.controller.loadGroupInvites()
        dispatcher.scheduler.advanceUntilIdle()

        val item = harness.liveState.groupInvites.single()
        assertEquals("inv-1", item.id)
        assertEquals("[CONTACTS_GROUP_UNNAMED]", item.chatName)
        assertEquals("Alice", item.inviterName)
    }

    @Test
    fun `acceptGroupInvite removes invite triggers callback and reloads`() = runTest(dispatcher) {
        val initial = ContactsUiState(
            groupInvites = listOf(GroupInviteItem("inv-1", "g1", "Team", "Alice")),
        )
        val harness = Harness(backgroundScope, initialState = initial)

        harness.controller.acceptGroupInvite("inv-1")
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(harness.liveState.isGroupInviteBusy)
        assertEquals("[CONTACTS_GROUP_INVITE_ACCEPTED]", harness.liveState.infoMessage)
        assertTrue(harness.liveState.groupInvites.isEmpty())
        assertEquals(1, harness.acceptedCallbackCount)
        assertEquals(1, harness.loadCalls)
    }

    @Test
    fun `session drop after mutation still resets busy flag`() = runTest(dispatcher) {
        val harness = Harness(
            scope = backgroundScope,
            sessionAnswers = ArrayDeque(listOf(true, false)),
        )

        harness.controller.declineGroupInvite("inv-1")
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(harness.liveState.isGroupInviteBusy)
        assertNull(harness.liveState.infoMessage)
        assertEquals(0, harness.loadCalls)
    }

    @Test
    fun `failure maps known server code and clears busy flag`() = runTest(dispatcher) {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 409,
            serverCode = "GROUP_MEMBER_LIMIT_EXCEEDED",
            serverMessage = "full",
        )
        val harness = Harness(backgroundScope, acceptResult = Result.failure(error))

        harness.controller.acceptGroupInvite("inv-1")
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(harness.liveState.isGroupInviteBusy)
        assertEquals("[CONTACTS_GROUP_MEMBER_LIMIT]", harness.liveState.errorMessage)
    }

    @Test
    fun `cancellation resets busy flag without overwriting errorMessage`() = runTest(dispatcher) {
        val harness = Harness(
            scope = backgroundScope,
            acceptResult = Result.success(GroupInviteAcceptResponse("ACCEPTED", "g1")),
        )
        val cancellingController = ContactsGroupInviteController(
            scope = backgroundScope,
            updateState = { transform -> harness.liveState = transform(harness.liveState) },
            isGroupInviteBusy = { harness.liveState.isGroupInviteBusy },
            hasSession = { true },
            sessionOwnerUserId = { "owner-1" },
            sessionMayContinue = { true },
            text = { message, _ -> "[${message.name}]" },
            groupInviteLoader = { Result.success(emptyList()) },
            groupInviteAcceptor = { throw CancellationException("cancelled") },
            groupInviteDecliner = { Result.success(GroupInviteAcceptResponse()) },
            onInviteAccepted = {},
        )

        cancellingController.acceptGroupInvite("inv-1")
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(harness.liveState.isGroupInviteBusy)
        assertNull(harness.liveState.errorMessage)
    }
}
