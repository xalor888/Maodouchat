// Fuzz / random-oracle tests for WebSocketEventBridge (checklist line 931, 220th block).
// Test-only, zero production changes. Oracle is the when-table hand-transcribed
// from WebSocketEventBridge.start; Wake 的 timestamp 是 wall-clock，不参与相等比较。
package com.maodouchat.core.realtime

import com.maodouchat.core.model.FriendRequestDto
import com.maodouchat.core.model.GroupInvitationDto
import com.maodouchat.core.model.PinnedMessageDto
import com.maodouchat.core.model.UserDto
import com.maodouchat.core.model.WebSocketErrorKind
import com.maodouchat.core.model.WebSocketEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

// ---------- oracle ----------

private sealed interface Outcome220 {
    data class Dispatch(val event: RealtimeDomainEvent) : Outcome220
    data class State(val state: RealtimeConnectionState, val message: String?) : Outcome220
    data object Nothing : Outcome220
}

private fun oracle220(event: WebSocketEvent): Outcome220 = when (event) {
    is WebSocketEvent.InboxAvailableV2 ->
        Outcome220.Dispatch(RealtimeDomainEvent.Wake(0L))
    is WebSocketEvent.UserOnline ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.Presence(
                event.userId, event.isOnline, event.lastSeen,
                event.onlineRevoked, event.statusRevoked
            )
        )
    is WebSocketEvent.UserTyping ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.Typing(event.userId, event.chatId, event.isTyping)
        )
    is WebSocketEvent.SignalingReceived ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.CallSignaling(
                event.fromUserId, event.type, event.payload, event.callId,
                event.groupId, event.groupMemberIds, event.groupInvite,
                event.epoch, event.sequence, event.idempotencyKey
            )
        )
    is WebSocketEvent.GroupRevisionChanged ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.GroupRevision(
                event.chatId, event.memberRevision, event.reason,
                event.actorId, event.targetUserId
            )
        )
    is WebSocketEvent.GroupPlayUpdated ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.GroupPlay(event.chatId, event.event, event.payloadJson)
        )
    is WebSocketEvent.GroupInviteUpdated ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.GroupInvite(
                event.action, event.invite.id, event.invite.chatId,
                event.invite.inviterId, event.invite.userId,
                event.invite.inviterName, event.invite.chatName
            )
        )
    is WebSocketEvent.AdminBroadcast ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.AdminNotice(event.title, event.text, event.ts)
        )
    is WebSocketEvent.FriendRequestUpdated ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.SocialUpdate(
                kind = "friend_request", targetId = event.request.id,
                action = event.action, fromUserId = event.request.fromUser.id,
                fromUserName = event.request.fromUser.name,
                toUserId = event.request.toUser.id, message = event.request.message
            )
        )
    is WebSocketEvent.PostDeleted ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.SocialUpdate(kind = "post_deleted", targetId = event.postId)
        )
    is WebSocketEvent.PostCommentsChanged ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.SocialUpdate(kind = "post_comments_changed", targetId = event.postId)
        )
    is WebSocketEvent.Connected ->
        Outcome220.State(
            if (event.success) RealtimeConnectionState.CONNECTED
            else RealtimeConnectionState.FAILED, null
        )
    is WebSocketEvent.Disconnected ->
        Outcome220.State(RealtimeConnectionState.DISCONNECTED, null)
    is WebSocketEvent.Error ->
        Outcome220.State(
            RealtimeConnectionState.FAILED, event.debugDetail ?: event.kind.name
        )
    is WebSocketEvent.ServerError ->
        Outcome220.Dispatch(
            RealtimeDomainEvent.RealtimeError(
                code = event.code, message = event.message,
                retryAfterSeconds = event.retryAfterSeconds
            )
        )
    else -> Outcome220.Nothing
}

// Wake 只比类型：生产侧 timestamp 取 System.currentTimeMillis()，两次构造恒不等。
private fun sameEvent220(a: RealtimeDomainEvent, b: RealtimeDomainEvent): Boolean =
    if (a is RealtimeDomainEvent.Wake && b is RealtimeDomainEvent.Wake) true else a == b

private fun assertSameEvents220(
    expected: List<RealtimeDomainEvent>,
    actual: List<RealtimeDomainEvent>
) {
    assertEquals(expected.size, actual.size)
    assertTrue(expected.zip(actual).all { (e, a) -> sameEvent220(e, a) })
}

// ---------- harness ----------

private class RecordingDispatcher220 : RealtimeEventDispatcher {
    val dispatched = mutableListOf<RealtimeDomainEvent>()
    val states = mutableListOf<Pair<RealtimeConnectionState, String?>>()
    override val allEvents: SharedFlow<RealtimeDomainEvent> = MutableSharedFlow()
    override val wakeEvents: Flow<RealtimeDomainEvent.Wake> = emptyFlow()
    override val presenceEvents: Flow<RealtimeDomainEvent.Presence> = emptyFlow()
    override val typingEvents: Flow<RealtimeDomainEvent.Typing> = emptyFlow()
    override val callSignalingEvents: Flow<RealtimeDomainEvent.CallSignaling> = emptyFlow()
    override val groupRevisionEvents: Flow<RealtimeDomainEvent.GroupRevision> = emptyFlow()
    override val groupPlayEvents: Flow<RealtimeDomainEvent.GroupPlay> = emptyFlow()
    override val groupInviteEvents: Flow<RealtimeDomainEvent.GroupInvite> = emptyFlow()
    override val adminNoticeEvents: Flow<RealtimeDomainEvent.AdminNotice> = emptyFlow()
    override val socialEvents: Flow<RealtimeDomainEvent.SocialUpdate> = emptyFlow()
    override val errorEvents: Flow<RealtimeDomainEvent.RealtimeError> = emptyFlow()
    override val connectionState: StateFlow<RealtimeConnectionState> =
        MutableStateFlow(RealtimeConnectionState.DISCONNECTED)

    override fun dispatch(event: RealtimeDomainEvent) {
        dispatched.add(event)
    }

    override fun updateConnectionState(state: RealtimeConnectionState, message: String?) {
        states.add(state to message)
    }
}

private fun harness220(): Triple<RecordingDispatcher220, MutableSharedFlow<WebSocketEvent>, WebSocketEventBridge> {
    val dispatcher = RecordingDispatcher220()
    val events = MutableSharedFlow<WebSocketEvent>(extraBufferCapacity = 64)
    return Triple(dispatcher, events, WebSocketEventBridge(dispatcher))
}

// ---------- random input ----------

private val IDS_220 = listOf("", "a", "chat-1", "user-a", "x".repeat(64), "x y", "🔑", "c-42")

private fun randStr220(r: Random): String = IDS_220[r.nextInt(IDS_220.size)]

private fun randLong220(r: Random): Long = when (r.nextInt(5)) {
    0 -> 0L
    1 -> r.nextLong(-10L, 11L)
    2 -> r.nextLong()
    3 -> Long.MAX_VALUE
    else -> Long.MIN_VALUE
}

private fun randomEvent220(r: Random): WebSocketEvent = when (r.nextInt(17)) {
    0 -> WebSocketEvent.PostDeleted(randStr220(r))
    1 -> WebSocketEvent.PinnedMessagesUpdated(
        randStr220(r), randStr220(r),
        List(r.nextInt(0, 3)) {
            PinnedMessageDto(randStr220(r), randStr220(r), randStr220(r), randLong220(r))
        }
    )
    2 -> WebSocketEvent.DisappearingMessagesUpdated(
        randStr220(r), r.nextInt(-100, 100000), randLong220(r)
    )
    3 -> WebSocketEvent.UserOnline(
        randStr220(r), r.nextBoolean(), randLong220(r), r.nextBoolean(), r.nextBoolean()
    )
    4 -> WebSocketEvent.AdminBroadcast(randStr220(r), randStr220(r), randLong220(r))
    5 -> WebSocketEvent.SignalingReceived(
        randStr220(r), randStr220(r), randStr220(r), randStr220(r), randStr220(r),
        List(r.nextInt(0, 4)) { randStr220(r) }, r.nextBoolean(),
        randLong220(r), randLong220(r), randStr220(r)
    )
    6 -> WebSocketEvent.ServerError(
        if (r.nextBoolean()) randStr220(r) else null,
        if (r.nextBoolean()) randLong220(r) else null,
        randStr220(r)
    )
    7 -> WebSocketEvent.UserTyping(randStr220(r), randStr220(r), r.nextBoolean())
    8 -> WebSocketEvent.GroupRevisionChanged(
        randStr220(r), randLong220(r), randStr220(r),
        if (r.nextBoolean()) randStr220(r) else null,
        if (r.nextBoolean()) randStr220(r) else null
    )
    9 -> WebSocketEvent.FriendRequestUpdated(
        randStr220(r),
        FriendRequestDto(
            randStr220(r), UserDto(randStr220(r), randStr220(r)),
            UserDto(randStr220(r), randStr220(r)), randStr220(r), randStr220(r)
        )
    )
    10 -> WebSocketEvent.GroupPlayUpdated(randStr220(r), randStr220(r), randStr220(r))
    11 -> WebSocketEvent.GroupInviteUpdated(
        randStr220(r),
        GroupInvitationDto(
            randStr220(r), randStr220(r), randStr220(r),
            randStr220(r), randStr220(r), randStr220(r)
        )
    )
    12 -> WebSocketEvent.Connected(r.nextBoolean())
    13 -> WebSocketEvent.InboxAvailableV2
    14 -> WebSocketEvent.Error(
        WebSocketErrorKind.entries[r.nextInt(WebSocketErrorKind.entries.size)],
        if (r.nextBoolean()) randStr220(r) else null
    )
    15 -> WebSocketEvent.PostCommentsChanged(randStr220(r))
    else -> WebSocketEvent.Disconnected
}

private fun randomConnectionEvent220(r: Random): WebSocketEvent = when (r.nextInt(4)) {
    0 -> WebSocketEvent.Connected(true)
    1 -> WebSocketEvent.Connected(false)
    2 -> WebSocketEvent.Disconnected
    else -> WebSocketEvent.Error(
        WebSocketErrorKind.entries[r.nextInt(WebSocketErrorKind.entries.size)],
        if (r.nextBoolean()) randStr220(r) else null
    )
}

// ---------- tests ----------

@OptIn(ExperimentalCoroutinesApi::class)
class WebSocketEventBridgeFuzzTest {

    @Test
    fun randomEventStreams() = runTest {
        val r = Random(220304)
        repeat(60) {
            val (dispatcher, events, bridge) = harness220()
            bridge.start(events, backgroundScope)
            // 先让收集器订阅：replay=0 的 SharedFlow 不会把订阅前的事件补给新订阅者。
            runCurrent()
            val input = List(12) { randomEvent220(r) }
            val expectedDispatched = mutableListOf<RealtimeDomainEvent>()
            val expectedStates = mutableListOf<Pair<RealtimeConnectionState, String?>>()
            for (e in input) {
                when (val o = oracle220(e)) {
                    is Outcome220.Dispatch -> expectedDispatched += o.event
                    is Outcome220.State -> expectedStates += o.state to o.message
                    Outcome220.Nothing -> Unit
                }
            }
            for (e in input) events.emit(e)
            runCurrent()
            assertSameEvents220(expectedDispatched, dispatcher.dispatched)
            assertEquals(expectedStates, dispatcher.states)
        }
    }

    @Test
    fun randomConnectionStreams() = runTest {
        val r = Random(220305)
        repeat(80) {
            val (dispatcher, events, bridge) = harness220()
            bridge.start(events, backgroundScope)
            runCurrent()
            val input = List(8) { randomConnectionEvent220(r) }
            val expectedStates = input.map { e ->
                when (e) {
                    is WebSocketEvent.Connected ->
                        (if (e.success) RealtimeConnectionState.CONNECTED
                        else RealtimeConnectionState.FAILED) to null
                    is WebSocketEvent.Disconnected ->
                        RealtimeConnectionState.DISCONNECTED to null
                    is WebSocketEvent.Error ->
                        RealtimeConnectionState.FAILED to (e.debugDetail ?: e.kind.name)
                    else -> error("connection-only stream")
                }
            }
            for (e in input) events.emit(e)
            runCurrent()
            assertEquals(expectedStates, dispatcher.states)
            assertTrue(dispatcher.dispatched.isEmpty())
        }
    }

    @Test
    fun unhandledVariantsDispatchNothing() = runTest {
        val r = Random(220306)
        repeat(50) {
            val (dispatcher, events, bridge) = harness220()
            bridge.start(events, backgroundScope)
            runCurrent()
            repeat(10) {
                val e = if (r.nextBoolean()) {
                    WebSocketEvent.PinnedMessagesUpdated(
                        randStr220(r), randStr220(r),
                        List(r.nextInt(0, 3)) {
                            PinnedMessageDto(
                                randStr220(r), randStr220(r),
                                randStr220(r), randLong220(r)
                            )
                        }
                    )
                } else {
                    WebSocketEvent.DisappearingMessagesUpdated(
                        randStr220(r), r.nextInt(-100, 100000), randLong220(r)
                    )
                }
                events.emit(e)
            }
            runCurrent()
            assertTrue(dispatcher.dispatched.isEmpty())
            assertTrue(dispatcher.states.isEmpty())
        }
    }

    @Test
    fun pinnedFullFieldMapping() = runTest {
        val (dispatcher, events, bridge) = harness220()
        bridge.start(events, backgroundScope)
        runCurrent()
        val input = listOf(
            WebSocketEvent.InboxAvailableV2,
            WebSocketEvent.UserOnline("u1", true, 123L, true, true),
            WebSocketEvent.UserTyping("u1", "c1", false),
            WebSocketEvent.SignalingReceived(
                "u1", "offer", "sdp", "call-1", "g-1",
                listOf("m1", "m2"), true, 7L, 8L, "key-1"
            ),
            WebSocketEvent.GroupRevisionChanged("c1", 9L, "kick", "a1", "t1"),
            WebSocketEvent.GroupPlayUpdated("c1", "pk_created", "{}"),
            WebSocketEvent.GroupInviteUpdated(
                "ACCEPTED",
                GroupInvitationDto(
                    "inv-1", "c1", "u2", "u1", "Ann", "G"
                )
            ),
            WebSocketEvent.AdminBroadcast("T", "X", 777L),
            WebSocketEvent.FriendRequestUpdated(
                "accepted",
                FriendRequestDto(
                    "fr-1", UserDto("u1", "Ann"),
                    UserDto("u2", "Bob"), "hi", "PENDING"
                )
            ),
            WebSocketEvent.PostDeleted("p-9"),
            WebSocketEvent.PostCommentsChanged("p-9"),
            WebSocketEvent.ServerError("500", 30L, "boom"),
            WebSocketEvent.ServerError(null, null, "")
        )
        for (e in input) events.emit(e)
        events.emit(WebSocketEvent.Error(WebSocketErrorKind.TYPING_PARSE, null))
        events.emit(WebSocketEvent.Error(WebSocketErrorKind.CONNECTION, "boom"))
        runCurrent()
        assertEquals(1, dispatcher.dispatched.filterIsInstance<RealtimeDomainEvent.Wake>().size)
        assertSameEvents220(
            listOf(
                RealtimeDomainEvent.Wake(0L),
                RealtimeDomainEvent.Presence("u1", true, 123L, true, true),
                RealtimeDomainEvent.Typing("u1", "c1", false),
                RealtimeDomainEvent.CallSignaling(
                    "u1", "offer", "sdp", "call-1", "g-1",
                    listOf("m1", "m2"), true, 7L, 8L, "key-1"
                ),
                RealtimeDomainEvent.GroupRevision("c1", 9L, "kick", "a1", "t1"),
                RealtimeDomainEvent.GroupPlay("c1", "pk_created", "{}"),
                RealtimeDomainEvent.GroupInvite(
                    "ACCEPTED", "inv-1", "c1", "u1", "u2", "Ann", "G"
                ),
                RealtimeDomainEvent.AdminNotice("T", "X", 777L),
                RealtimeDomainEvent.SocialUpdate(
                    kind = "friend_request", targetId = "fr-1", action = "accepted",
                    fromUserId = "u1", fromUserName = "Ann", toUserId = "u2", message = "hi"
                ),
                RealtimeDomainEvent.SocialUpdate(kind = "post_deleted", targetId = "p-9"),
                RealtimeDomainEvent.SocialUpdate(kind = "post_comments_changed", targetId = "p-9"),
                RealtimeDomainEvent.RealtimeError(
                    code = "500", message = "boom", retryAfterSeconds = 30L
                ),
                RealtimeDomainEvent.RealtimeError(
                    code = null, message = "", retryAfterSeconds = null
                )
            ),
            dispatcher.dispatched
        )
        assertIs<RealtimeDomainEvent.Wake>(dispatcher.dispatched.first())
        assertEquals(
            listOf<Pair<RealtimeConnectionState, String?>>(
                RealtimeConnectionState.FAILED to "TYPING_PARSE",
                RealtimeConnectionState.FAILED to "boom"
            ),
            dispatcher.states
        )
    }
}
