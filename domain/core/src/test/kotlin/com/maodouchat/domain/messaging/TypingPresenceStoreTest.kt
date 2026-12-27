package com.maodouchat.domain.messaging

import com.maodouchat.core.realtime.DefaultRealtimeEventDispatcher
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
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TypingPresenceStoreTest {

    private var me = "me-owner"

    @BeforeTest
    fun setUp() {
        me = "me-owner"
        TypingPresenceStore.clear()
    }

    @AfterTest
    fun tearDown() {
        TypingPresenceStore.clear()
    }

    private fun TestScope.startStore(timeoutMs: Long = 3_000L): DefaultRealtimeEventDispatcher {
        val dispatcher = DefaultRealtimeEventDispatcher()
        TypingPresenceStore.start(dispatcher, currentUserId = { me }, scope = backgroundScope, timeoutMs = timeoutMs)
        // 先泵一次，让订阅协程真正挂上 typingEvents 再发事件：SharedFlow replay=0，订阅前的首个事件会丢。
        runCurrent()
        return dispatcher
    }

    private fun typing(userId: String, chatId: String = "chat-1", isTyping: Boolean = true) =
        RealtimeDomainEvent.Typing(userId = userId, chatId = chatId, isTyping = isTyping)

    @Test
    fun typingEventSetsTypingByChat() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing("user-a"))
        runCurrent()

        assertEquals(mapOf("chat-1" to "user-a"), TypingPresenceStore.typingByChat.value)
        assertEquals("user-a", TypingPresenceStore.isTyping("chat-1"))
    }

    @Test
    fun stopEventClearsTheChatEntry() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing("user-a"))
        runCurrent()
        dispatcher.dispatch(typing("user-a", isTyping = false))
        runCurrent()

        assertTrue(TypingPresenceStore.typingByChat.value.isEmpty())
        assertNull(TypingPresenceStore.isTyping("chat-1"))
    }

    @Test
    fun ownUserTypingEventIsIgnored() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing("me-owner"))
        runCurrent()

        assertTrue(TypingPresenceStore.typingByChat.value.isEmpty())
    }

    @Test
    fun blankAndMeUserIdsAreIgnored() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing(""))
        dispatcher.dispatch(typing("me"))
        runCurrent()
        assertTrue(TypingPresenceStore.typingByChat.value.isEmpty())

        me = ""
        dispatcher.dispatch(typing("user-a"))
        runCurrent()
        assertTrue(TypingPresenceStore.typingByChat.value.isEmpty())
    }

    @Test
    fun userSwitchClearsPreviousState() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing("user-a"))
        runCurrent()
        assertEquals(mapOf("chat-1" to "user-a"), TypingPresenceStore.typingByChat.value)

        me = "me-other"
        dispatcher.dispatch(typing("user-b", chatId = "chat-2"))
        runCurrent()
        assertEquals(mapOf("chat-2" to "user-b"), TypingPresenceStore.typingByChat.value)

        advanceTimeBy(3_000L)
        runCurrent()
        assertTrue(TypingPresenceStore.typingByChat.value.isEmpty())
    }

    @Test
    fun entryExpiresAfterTimeout() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing("user-a"))
        runCurrent()

        advanceTimeBy(3_000L)
        runCurrent()
        assertTrue(TypingPresenceStore.typingByChat.value.isEmpty())
    }

    @Test
    fun renewalExtendsTheLease() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing("user-a"))
        runCurrent()

        advanceTimeBy(2_000L)
        dispatcher.dispatch(typing("user-a"))
        runCurrent()
        advanceTimeBy(1_100L)
        runCurrent()
        assertEquals("user-a", TypingPresenceStore.isTyping("chat-1"))

        advanceTimeBy(1_900L)
        runCurrent()
        assertTrue(TypingPresenceStore.typingByChat.value.isEmpty())
    }

    @Test
    fun clearEmptiesMapAndCancelsPendingExpiry() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing("user-a"))
        runCurrent()

        TypingPresenceStore.clear()
        assertTrue(TypingPresenceStore.typingByChat.value.isEmpty())

        advanceTimeBy(5_000L)
        runCurrent()
        assertTrue(TypingPresenceStore.typingByChat.value.isEmpty())
    }

    @Test
    fun `starting twice keeps only one active collector`() = runTest {
        val first = CountingTypingDispatcher()
        val second = CountingTypingDispatcher()

        TypingPresenceStore.start(first, currentUserId = { me }, scope = backgroundScope)
        runCurrent()
        TypingPresenceStore.start(second, currentUserId = { me }, scope = backgroundScope)
        runCurrent()

        assertEquals(
            1,
            first.activeCollectors + second.activeCollectors,
            "重复 start 必须复用/替换旧 collector，而不是叠加订阅",
        )
    }

    @Test
    fun `a stale expiry callback cannot clear a renewed lease`() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing("user-a"))
        runCurrent()
        advanceTimeBy(1_000L)
        dispatcher.dispatch(typing("user-a"))
        runCurrent()
        assertEquals("user-a", TypingPresenceStore.isTyping("chat-1"))

        // 模拟旧 timer 已越过 delay、随后才进入锁：它不是当前 lease 的 Job。
        TypingPresenceStore.expire(TypingKey("chat-1", "user-a"), Job())

        assertEquals(
            "user-a",
            TypingPresenceStore.isTyping("chat-1"),
            "旧定时器只应清掉自己那一次 lease，不能清新 lease",
        )
    }

    @Test
    fun `stopping one sender does not clear another sender in the same chat`() = runTest {
        val dispatcher = startStore()
        dispatcher.dispatch(typing("user-a"))
        runCurrent()
        dispatcher.dispatch(typing("user-b"))
        runCurrent()
        assertEquals("user-b", TypingPresenceStore.isTyping("chat-1"))

        dispatcher.dispatch(typing("user-a", isTyping = false))
        runCurrent()
        assertEquals(
            "user-b",
            TypingPresenceStore.isTyping("chat-1"),
            "A 停止输入不能清掉当前显示的 B",
        )

        dispatcher.dispatch(typing("user-b", isTyping = false))
        runCurrent()
        assertNull(TypingPresenceStore.isTyping("chat-1"))
    }
}

private class CountingTypingDispatcher : RealtimeEventDispatcher {
    private val typing = MutableSharedFlow<RealtimeDomainEvent.Typing>(extraBufferCapacity = 8)
    var activeCollectors = 0
        private set

    override val allEvents: SharedFlow<RealtimeDomainEvent> = MutableSharedFlow()
    override val wakeEvents: Flow<RealtimeDomainEvent.Wake> = emptyFlow()
    override val presenceEvents: Flow<RealtimeDomainEvent.Presence> = emptyFlow()
    override val typingEvents: Flow<RealtimeDomainEvent.Typing> =
        typing.onStart { activeCollectors++ }.onCompletion { activeCollectors-- }
    override val callSignalingEvents: Flow<RealtimeDomainEvent.CallSignaling> = emptyFlow()
    override val groupRevisionEvents: Flow<RealtimeDomainEvent.GroupRevision> = emptyFlow()
    override val groupPlayEvents: Flow<RealtimeDomainEvent.GroupPlay> = emptyFlow()
    override val groupTopicsEvents: Flow<RealtimeDomainEvent.GroupTopicsChanged> = emptyFlow()
    override val groupTopicReadEvents: Flow<RealtimeDomainEvent.GroupTopicReadChanged> = emptyFlow()
    override val groupInviteEvents: Flow<RealtimeDomainEvent.GroupInvite> = emptyFlow()
    override val adminNoticeEvents: Flow<RealtimeDomainEvent.AdminNotice> = emptyFlow()
    override val socialEvents: Flow<RealtimeDomainEvent.SocialUpdate> = emptyFlow()
    override val errorEvents: Flow<RealtimeDomainEvent.RealtimeError> = emptyFlow()
    override val connectionState: StateFlow<RealtimeConnectionState> =
        MutableStateFlow(RealtimeConnectionState.DISCONNECTED)

    override fun dispatch(event: RealtimeDomainEvent) = Unit

    override fun updateConnectionState(state: RealtimeConnectionState, message: String?) = Unit
}
