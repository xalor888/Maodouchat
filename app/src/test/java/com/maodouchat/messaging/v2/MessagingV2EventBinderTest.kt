package com.maodouchat.messaging.v2

import com.maodouchat.core.model.WebSocketEvent
import com.maodouchat.core.realtime.RealtimeConnectionState
import com.maodouchat.core.realtime.RealtimeDomainEvent
import com.maodouchat.core.realtime.RealtimeEventDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class MessagingV2EventBinderTest {

    private class FakeRealtimeEventDispatcher : RealtimeEventDispatcher {
        val wakes = MutableSharedFlow<RealtimeDomainEvent.Wake>(extraBufferCapacity = 8)
        val revisions = MutableSharedFlow<RealtimeDomainEvent.GroupRevision>(extraBufferCapacity = 8)
        val state = MutableStateFlow(RealtimeConnectionState.DISCONNECTED)

        override val allEvents: SharedFlow<RealtimeDomainEvent> = MutableSharedFlow()
        override val wakeEvents: Flow<RealtimeDomainEvent.Wake> = wakes
        override val presenceEvents: Flow<RealtimeDomainEvent.Presence> = emptyFlow()
        override val typingEvents: Flow<RealtimeDomainEvent.Typing> = emptyFlow()
        override val callSignalingEvents: Flow<RealtimeDomainEvent.CallSignaling> = emptyFlow()
        override val groupRevisionEvents: Flow<RealtimeDomainEvent.GroupRevision> = revisions
        override val groupPlayEvents: Flow<RealtimeDomainEvent.GroupPlay> = emptyFlow()
        override val groupTopicsEvents: Flow<RealtimeDomainEvent.GroupTopicsChanged> = emptyFlow()
        override val groupTopicReadEvents: Flow<RealtimeDomainEvent.GroupTopicReadChanged> = emptyFlow()
        override val groupInviteEvents: Flow<RealtimeDomainEvent.GroupInvite> = emptyFlow()
        override val adminNoticeEvents: Flow<RealtimeDomainEvent.AdminNotice> = emptyFlow()
        override val socialEvents: Flow<RealtimeDomainEvent.SocialUpdate> = emptyFlow()
        override val errorEvents: Flow<RealtimeDomainEvent.RealtimeError> = emptyFlow()
        override val connectionState: StateFlow<RealtimeConnectionState> = state

        override fun dispatch(event: RealtimeDomainEvent) = Unit
        override fun updateConnectionState(state: RealtimeConnectionState, message: String?) {
            this.state.value = state
        }
    }

    @Test
    fun `dispatcher path routes wake pts hint revision invalidation and connected cache clear`() = runTest {
        val dispatcher = FakeRealtimeEventDispatcher()
        val jobs = mutableListOf<Job>()
        val actions = mutableListOf<String>()
        var active = true
        var owner: String? = "u1"

        bindMessagingV2Events(
            registrar = MessagingV2RuntimeJobRegistrar { block ->
                backgroundScope.launch(block = block).also(jobs::add)
            },
            generation = 7L,
            realtimeDispatcher = dispatcher,
            webSocketEvents = emptyFlow(),
            isActiveGeneration = { active && it == 7L },
            currentOwnerUserId = { owner },
            onServerPtsHint = { user, pts -> actions += "pts:$user:$pts" },
            onSync = { generation -> actions += "sync:$generation" },
            onGroupRevisionChanged = { chatId -> actions += "rev:$chatId" },
            onConnected = { actions += "connected" },
        )
        runCurrent()

        dispatcher.wakes.emit(RealtimeDomainEvent.Wake(serverPts = 42L))
        runCurrent()
        owner = ""
        dispatcher.wakes.emit(RealtimeDomainEvent.Wake(serverPts = 99L))
        dispatcher.revisions.emit(RealtimeDomainEvent.GroupRevision(chatId = "g1", memberRevision = 3L, reason = "add"))
        dispatcher.state.value = RealtimeConnectionState.CONNECTING
        dispatcher.state.value = RealtimeConnectionState.CONNECTED
        runCurrent()

        active = false
        dispatcher.wakes.emit(RealtimeDomainEvent.Wake(serverPts = 123L))
        dispatcher.revisions.emit(RealtimeDomainEvent.GroupRevision(chatId = "g2", memberRevision = 4L, reason = "add"))
        dispatcher.state.value = RealtimeConnectionState.DISCONNECTED
        dispatcher.state.value = RealtimeConnectionState.CONNECTED
        runCurrent()

        assertEquals(
            listOf("pts:u1:42", "sync:7", "sync:7", "rev:g1", "connected"),
            actions,
        )
        jobs.forEach(Job::cancel)
    }

    @Test
    fun `websocket fallback path mirrors dispatcher semantics and ignores failed connects`() = runTest {
        val wsEvents = MutableSharedFlow<WebSocketEvent>(extraBufferCapacity = 8)
        val jobs = mutableListOf<Job>()
        val actions = mutableListOf<String>()
        var active = true

        bindMessagingV2Events(
            registrar = MessagingV2RuntimeJobRegistrar { block ->
                backgroundScope.launch(block = block).also(jobs::add)
            },
            generation = 3L,
            realtimeDispatcher = null,
            webSocketEvents = wsEvents,
            isActiveGeneration = { active && it == 3L },
            currentOwnerUserId = { "u2" },
            onServerPtsHint = { user, pts -> actions += "pts:$user:$pts" },
            onSync = { generation -> actions += "sync:$generation" },
            onGroupRevisionChanged = { chatId -> actions += "rev:$chatId" },
            onConnected = { actions += "connected" },
        )
        runCurrent()

        wsEvents.emit(WebSocketEvent.InboxAvailableV2)
        wsEvents.emit(WebSocketEvent.InboxAvailableV2WithPts(11L))
        wsEvents.emit(WebSocketEvent.GroupRevisionChanged(chatId = "g9", memberRevision = 2L, reason = "remove"))
        wsEvents.emit(WebSocketEvent.Connected(success = false))
        wsEvents.emit(WebSocketEvent.Connected(success = true))
        wsEvents.emit(WebSocketEvent.Disconnected)
        runCurrent()

        active = false
        wsEvents.emit(WebSocketEvent.InboxAvailableV2WithPts(55L))
        wsEvents.emit(WebSocketEvent.GroupRevisionChanged(chatId = "g10", memberRevision = 3L, reason = "remove"))
        wsEvents.emit(WebSocketEvent.Connected(success = true))
        runCurrent()

        assertEquals(
            listOf("sync:3", "pts:u2:11", "sync:3", "rev:g9", "connected"),
            actions,
        )
        jobs.forEach(Job::cancel)
    }
}
