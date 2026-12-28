package com.maodouchat.di

import com.maodouchat.core.model.IncomingCallWake
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.OpenContactsRequest
import com.maodouchat.core.model.OpenMissedCallsRequest
import com.maodouchat.core.realtime.DefaultRealtimeEventDispatcher
import com.maodouchat.core.realtime.RealtimeEventDispatcher
import com.maodouchat.core.realtime.WebSocketEventBridge
import com.maodouchat.domain.conversation.AttachmentFinalizedEvent
import com.maodouchat.domain.conversation.ChatMessageSentEvent
import com.maodouchat.domain.conversation.ChatReadEvent
import com.maodouchat.domain.conversation.ChatTopicSendEventBus
import com.maodouchat.domain.groups.GroupMembershipStore
import com.maodouchat.domain.groups.InMemoryGroupMembershipStore
import com.maodouchat.domain.messaging.MessagingV2MutationEventBus
import com.maodouchat.util.InAppSoundPlayer
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filterNotNull

/**
 * 进程级、不依赖登录账号与 Android Context 的依赖图。
 *
 * 承载全局协程域、实时事件分发/桥接、V2 变更总线、群成员内存快照存储，
 * 以及跨 ViewModel 的纯进程级事件流与请求序号。由于不依赖 [android.content.Context]，
 * 可在 `MaodouchatApp.Companion` 类加载时直接创建，JVM 单测无需初始化 `MaodouchatApp.instance`。
 */
internal class AppGraph(
    private val sessionGenerationProvider: () -> Long,
) {
    // 全局应用作用域 — 用 SupervisorJob + CoroutineExceptionHandler 避免未捕获异常直接崩溃
    val applicationScope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            android.util.Log.e("MaodouchatApp", "applicationScope coroutine failed", throwable)
        },
    )

    val realtimeEventDispatcher: RealtimeEventDispatcher by lazy {
        DefaultRealtimeEventDispatcher()
    }

    val webSocketEventBridge: WebSocketEventBridge by lazy {
        WebSocketEventBridge(realtimeEventDispatcher)
    }

    val messagingV2MutationEvents: MessagingV2MutationEventBus by lazy {
        MessagingV2MutationEventBus()
    }

    val chatTopicSendEvents: ChatTopicSendEventBus by lazy {
        ChatTopicSendEventBus()
    }

    /** 群成员状态与快照存储（U06；登出/换号时由 SecureSessionManager 显式清空）。 */
    val groupMembershipStore: GroupMembershipStore by lazy {
        InMemoryGroupMembershipStore()
    }

    private val navigationRequestSequence = AtomicLong(0L)
    private val incomingCallWakeSlot = PendingRequestSlot<IncomingCallWake>()
    private val openMissedCallsSlot = PendingRequestSlot<OpenMissedCallsRequest>()
    private val openContactsSlot = PendingRequestSlot<OpenContactsRequest>()

    /**
     * 跨 ViewModel 共享的"已读事件"流：
     * ChatDetailViewModel 标记消息已读后 emit chatId，
     * ChatListViewModel 收集后将对应聊天的 unreadCount 归零。
     */
    private val _chatReadEvents = MutableSharedFlow<ChatReadEvent>(extraBufferCapacity = 16)
    val chatReadEvents: SharedFlow<ChatReadEvent> = _chatReadEvents.asSharedFlow()

    fun emitChatRead(chatId: String) {
        _chatReadEvents.tryEmit(
            ChatReadEvent(chatId = chatId, sessionGeneration = sessionGenerationProvider()),
        )
    }

    /**
     * 跨 ViewModel 共享的"列表预览变更"流：
     * - 发送/附件 finalize：带 previewText + typeWire，列表单调更新时间
     * - delete/revoke 本地成功：forceFromLocal=true，列表从 Room 重算 tail（可清空/回退）
     */
    private val _chatMessageSentEvents =
        MutableSharedFlow<ChatMessageSentEvent>(extraBufferCapacity = 16)
    val chatMessageSentEvents: SharedFlow<ChatMessageSentEvent> =
        _chatMessageSentEvents.asSharedFlow()

    fun emitMessageSent(
        chatId: String,
        previewText: String,
        messageTypeWire: String = "TEXT",
        playSendSound: Boolean = true,
    ) {
        // 只在用户真正发出消息时响。解密预览/进会话刷新不得走发送音。
        if (playSendSound) {
            InAppSoundPlayer.playSendTone()
        }
        _chatMessageSentEvents.tryEmit(
            ChatMessageSentEvent(
                chatId = chatId,
                previewText = previewText,
                messageTypeWire = messageTypeWire,
                forceFromLocal = false,
                sessionGeneration = sessionGenerationProvider(),
            ),
        )
    }

    /** After local delete/revoke (or head edit), list recomputes lastMessage from Room. */
    fun emitChatListPreviewRefresh(chatId: String) {
        if (chatId.isBlank()) return
        _chatMessageSentEvents.tryEmit(
            ChatMessageSentEvent(
                chatId = chatId,
                forceFromLocal = true,
                sessionGeneration = sessionGenerationProvider(),
            ),
        )
    }

    private val _attachmentFinalizedEvents =
        MutableSharedFlow<AttachmentFinalizedEvent>(extraBufferCapacity = 16)
    val attachmentFinalizedEvents: SharedFlow<AttachmentFinalizedEvent> =
        _attachmentFinalizedEvents.asSharedFlow()

    fun emitAttachmentFinalized(message: Message) {
        _attachmentFinalizedEvents.tryEmit(
            AttachmentFinalizedEvent(
                message = message,
                sessionGeneration = sessionGenerationProvider(),
            ),
        )
    }

    val incomingCallWakeEvents: Flow<IncomingCallWake> = incomingCallWakeSlot.events

    fun emitIncomingCallWake(wake: IncomingCallWake = IncomingCallWake()) {
        incomingCallWakeSlot.emit(
            wake.copy(
                sessionGeneration = wake.sessionGeneration.takeIf { it != 0L }
                    ?: sessionGenerationProvider(),
                requestId = navigationRequestSequence.incrementAndGet(),
            ),
        )
    }

    fun consumeIncomingCallWake(wake: IncomingCallWake) {
        incomingCallWakeSlot.consume(wake)
    }

    val openMissedCallsEvents: Flow<OpenMissedCallsRequest> = openMissedCallsSlot.events

    fun emitOpenMissedCalls(atMillis: Long = System.currentTimeMillis()) {
        openMissedCallsSlot.emit(
            OpenMissedCallsRequest(
                atMillis = atMillis,
                sessionGeneration = sessionGenerationProvider(),
                requestId = navigationRequestSequence.incrementAndGet(),
            ),
        )
    }

    fun consumeOpenMissedCalls(request: OpenMissedCallsRequest) {
        openMissedCallsSlot.consume(request)
    }

    val openContactsEvents: Flow<OpenContactsRequest> = openContactsSlot.events

    fun emitOpenContacts(atMillis: Long = System.currentTimeMillis()) {
        openContactsSlot.emit(
            OpenContactsRequest(
                atMillis = atMillis,
                sessionGeneration = sessionGenerationProvider(),
                requestId = navigationRequestSequence.incrementAndGet(),
            ),
        )
    }

    fun consumeOpenContacts(request: OpenContactsRequest) {
        openContactsSlot.consume(request)
    }
}

private class PendingRequestSlot<T : Any> {
    private val state = MutableStateFlow<T?>(null)
    val events: Flow<T> = state.filterNotNull()

    fun emit(value: T) {
        state.value = value
    }

    fun consume(value: T) {
        state.compareAndSet(value, null)
    }
}
