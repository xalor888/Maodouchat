package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.ScheduledMessage
import com.maodouchat.core.model.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent

@OptIn(ExperimentalCoroutinesApi::class)
class ChatListLocalProjectionCoordinatorTest {

    private val dispatcher = StandardTestDispatcher()

    /** 替代 app 侧 ChatListUiState 的最小状态：协调器读写的十三个字段。 */
    private class State(initialChats: List<Chat> = emptyList()) {
        val chatsFlow = MutableStateFlow(initialChats)
        var identityChangedUserIds: Set<String> = emptySet()
        var lockedChatIds: Set<String> = emptySet()
        var secretChatIds: Set<String> = emptySet()
        var scheduledByChat: Map<String, Int> = emptyMap()
        var selectedTab: Int = 0
        var showArchived: Boolean = false
        var errorMessage: String? = null
        var ownerTransferRequiredChatId: String? = null
        var searchQuery: String = ""
        var messageMatchedChatIds: Set<String> = emptySet()
        var drafts: Map<String, ChatDraft> = emptyMap()
        var receiptsByChat: Map<String, Receipt> = emptyMap()
    }

    private fun CoroutineScope.buildCoordinator(
        state: State,
        ownerId: String = "me",
        drafts: Flow<List<ChatDraft>> = flowOf(emptyList()),
        getRecentMessages: suspend (String, Int) -> List<Message> = { _, _ -> emptyList() },
        listLockedChatIds: suspend () -> Set<String> = { emptySet() },
        searchChatIdsByMessageContent: suspend (String) -> List<String> = { emptyList() },
        listSecretChatIds: suspend () -> Set<String> = { emptySet() },
        trustChangedRemoteIds: suspend (String, Set<String>) -> Set<String> = { _, _ -> emptySet() },
        listScheduled: () -> List<ScheduledMessage> = { emptyList() },
        warnings: MutableList<Pair<String, Throwable?>> = mutableListOf(),
        searchDebounceMs: Long = 250L,
        ioDispatcher: CoroutineDispatcher = dispatcher,
        now: () -> Long = { 1_000L },
        receiptSweepIntervalMs: Long = 5_000L,
    ) = ChatListLocalProjectionCoordinator(
        scope = this,
        getChats = { state.chatsFlow.value },
        chatsFlow = state.chatsFlow,
        getIdentityChangedUserIds = { state.identityChangedUserIds },
        updateIdentityChangedUserIds = { state.identityChangedUserIds = it },
        updateLockedChatIds = { state.lockedChatIds = it },
        updateSecretChatIds = { state.secretChatIds = it },
        updateScheduledByChat = { state.scheduledByChat = it },
        updateSelectedTab = { state.selectedTab = it },
        updateShowArchived = { state.showArchived = it },
        updateErrorMessage = { state.errorMessage = it },
        updateOwnerTransferRequiredChatId = { state.ownerTransferRequiredChatId = it },
        getSearchQuery = { state.searchQuery },
        updateSearchQuery = { state.searchQuery = it },
        updateMessageMatchedChatIds = { state.messageMatchedChatIds = it },
        updateDrafts = { state.drafts = it },
        updateReceiptsByChat = { state.receiptsByChat = it },
        ownerUserId = { ownerId },
        observeDraftsForOwner = { drafts },
        getRecentMessages = getRecentMessages,
        listLockedChatIds = listLockedChatIds,
        searchChatIdsByMessageContent = searchChatIdsByMessageContent,
        listSecretChatIds = listSecretChatIds,
        trustChangedRemoteIds = trustChangedRemoteIds,
        listScheduled = listScheduled,
        searchFailedText = { "search-failed" },
        logWarning = { message, error -> warnings += message to error },
        ioDispatcher = ioDispatcher,
        searchDebounceMs = searchDebounceMs,
        now = now,
        receiptSweepIntervalMs = receiptSweepIntervalMs,
    )

    @Test
    fun refreshIdentityWarningsSkipsBlankOwner() = runTest(dispatcher) {
        val state = State()
        var calls = 0
        val coordinator = buildCoordinator(
            state,
            ownerId = "",
            trustChangedRemoteIds = { _, _ -> calls++; setOf("u2") },
        )
        coordinator.refreshIdentityWarnings()
        advanceUntilIdle()
        assertEquals(0, calls)
        assertTrue(state.identityChangedUserIds.isEmpty())
    }

    @Test
    fun refreshIdentityWarningsSkipsMeOwner() = runTest(dispatcher) {
        val state = State()
        var calls = 0
        val coordinator = buildCoordinator(
            state,
            ownerId = "me",
            trustChangedRemoteIds = { _, _ -> calls++; setOf("u2") },
        )
        coordinator.refreshIdentityWarnings()
        advanceUntilIdle()
        assertEquals(0, calls)
    }

    @Test
    fun refreshIdentityWarningsMarksChangedRemoteIds() = runTest(dispatcher) {
        val chat = Chat(
            id = "c1",
            participants = listOf(User(id = "owner1", name = "Owner"), User(id = "u2", name = "U2")),
        )
        val state = State(listOf(chat))
        val coordinator = buildCoordinator(
            state,
            trustChangedRemoteIds = { owner, remoteIds ->
                assertEquals("owner1", owner)
                assertEquals(setOf("u2"), remoteIds)
                setOf("u2")
            },
            ownerId = "owner1",
        )
        coordinator.refreshIdentityWarnings()
        advanceUntilIdle()
        assertEquals(setOf("u2"), state.identityChangedUserIds)
    }

    @Test
    fun refreshLockedChatsWritesIds() = runTest(dispatcher) {
        val state = State()
        val coordinator = buildCoordinator(state, listLockedChatIds = { setOf("c1", "c2") })
        coordinator.refreshLockedChats()
        advanceUntilIdle()
        assertEquals(setOf("c1", "c2"), state.lockedChatIds)
    }

    @Test
    fun refreshSecretChatsDerivesFromChats() = runTest(dispatcher) {
        val secret = Chat(id = "c2", chatType = "SECRET")
        val direct = Chat(id = "c1")
        val state = State(listOf(direct, secret))
        val coordinator = buildCoordinator(state)
        coordinator.refreshSecretChats()
        advanceUntilIdle()
        assertEquals(setOf("c2"), state.secretChatIds)
    }

    @Test
    fun refreshScheduledCountsGroupsByChat() = runTest(dispatcher) {
        val state = State()
        val coordinator = buildCoordinator(
            state,
            listScheduled = {
                listOf(
                    ScheduledMessage(id = "s1", chatId = "c1", peerUserId = "u2", text = "a", sendAtMillis = 1L, createdAtMillis = 1L),
                    ScheduledMessage(id = "s2", chatId = "c1", peerUserId = "u2", text = "b", sendAtMillis = 1L, createdAtMillis = 1L),
                    ScheduledMessage(id = "s3", chatId = "c2", peerUserId = "u3", text = "c", sendAtMillis = 1L, createdAtMillis = 1L),
                )
            },
        )
        coordinator.refreshScheduledCounts()
        advanceUntilIdle()
        assertEquals(mapOf("c1" to 2, "c2" to 1), state.scheduledByChat)
    }

    @Test
    fun tabArchiveAndClearWriteThrough() = runTest(dispatcher) {
        val state = State().apply {
            errorMessage = "boom"
            ownerTransferRequiredChatId = "c9"
        }
        val coordinator = buildCoordinator(state)
        coordinator.onTabSelected(2)
        coordinator.setShowArchived(true)
        coordinator.clearError()
        coordinator.clearOwnerTransferRequired()
        assertEquals(2, state.selectedTab)
        assertTrue(state.showArchived)
        assertNull(state.errorMessage)
        assertNull(state.ownerTransferRequiredChatId)
    }

    @Test
    fun onSearchQueryChangeClipsLongQuery() = runTest(dispatcher) {
        val state = State()
        val coordinator = buildCoordinator(state, searchDebounceMs = 100L)
        coordinator.onSearchQueryChange("x".repeat(250))
        assertEquals(200, state.searchQuery.length)
        advanceUntilIdle()
        assertTrue(state.messageMatchedChatIds.isEmpty())
    }

    @Test
    fun onSearchQueryChangeShortQueryClearsMatched() = runTest(dispatcher) {
        val state = State().apply { messageMatchedChatIds = setOf("c1") }
        val coordinator = buildCoordinator(state)
        coordinator.onSearchQueryChange("x")
        assertEquals(setOf<String>(), state.messageMatchedChatIds)
    }

    @Test
    fun onSearchQueryChangeDebouncesAndFiltersLockedAndSecret() = runTest(dispatcher) {
        val state = State()
        val coordinator = buildCoordinator(
            state,
            searchChatIdsByMessageContent = { listOf("c1", "c2", "c3") },
            listLockedChatIds = { setOf("c2") },
            listSecretChatIds = { setOf("c3") },
            searchDebounceMs = 100L,
        )
        coordinator.onSearchQueryChange("hello")
        advanceTimeBy(99L)
        assertTrue(state.messageMatchedChatIds.isEmpty())
        advanceTimeBy(1L)
        advanceUntilIdle()
        assertEquals(setOf("c1"), state.messageMatchedChatIds)
    }

    @Test
    fun onSearchQueryChangeSetsErrorOnFailure() = runTest(dispatcher) {
        val state = State()
        val warnings = mutableListOf<Pair<String, Throwable?>>()
        val coordinator = buildCoordinator(
            state,
            searchChatIdsByMessageContent = { error("db down") },
            warnings = warnings,
            searchDebounceMs = 100L,
        )
        coordinator.onSearchQueryChange("hello")
        advanceTimeBy(100L)
        advanceUntilIdle()
        assertTrue(state.messageMatchedChatIds.isEmpty())
        assertEquals("search-failed", state.errorMessage)
        assertEquals(1, warnings.size)
    }

    @Test
    fun refreshScheduledCountsSwallowsErrors() = runTest(dispatcher) {
        val state = State().apply { scheduledByChat = mapOf("old" to 9) }
        val coordinator = buildCoordinator(state, listScheduled = { error("prefs broken") })
        coordinator.refreshScheduledCounts()
        advanceUntilIdle()
        assertEquals(emptyMap(), state.scheduledByChat)
    }

    @Test
    fun refreshScheduledCountsDoesNotBlockCallerThread() {
        val state = State().apply { scheduledByChat = mapOf("old" to 9) }
        val backendStarted = CountDownLatch(1)
        val releaseBackend = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val coordinator = scope.buildCoordinator(
            state,
            ioDispatcher = Dispatchers.IO,
            listScheduled = {
                backendStarted.countDown()
                releaseBackend.await(20, TimeUnit.SECONDS)
                listOf(
                    ScheduledMessage(
                        id = "s1",
                        chatId = "c1",
                        peerUserId = "u2",
                        text = "a",
                        sendAtMillis = 1L,
                        createdAtMillis = 1L,
                    ),
                )
            },
        )
        val caller = Executors.newSingleThreadExecutor()
        try {
            val future = caller.submit { coordinator.refreshScheduledCounts() }
            assertTrue(backendStarted.await(5, TimeUnit.SECONDS), "定时消息查询必须启动")
            val returnedWhileBackendBlocked = try {
                future.get(2, TimeUnit.SECONDS)
                true
            } catch (_: TimeoutException) {
                false
            }
            releaseBackend.countDown()
            assertTrue(
                returnedWhileBackendBlocked,
                "refreshScheduledCounts 不得在调用线程上同步等待定时消息 DB I/O",
            )
            future.get(2, TimeUnit.SECONDS)
            val deadline = System.currentTimeMillis() + 5_000
            while (state.scheduledByChat != mapOf("c1" to 1) && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            assertEquals(mapOf("c1" to 1), state.scheduledByChat)
        } finally {
            releaseBackend.countDown()
            caller.shutdownNow()
            scope.cancel()
        }
    }

    @Test
    fun refreshIdentityWarningsClearsStaleIdsWhenNoRemoteIds() = runTest(dispatcher) {
        val state = State(listOf(Chat(id = "group1", isGroup = true))).apply {
            identityChangedUserIds = setOf("stale-peer")
        }
        val coordinator = buildCoordinator(state, ownerId = "u1")
        coordinator.refreshIdentityWarnings()
        advanceUntilIdle()
        assertTrue(
            state.identityChangedUserIds.isEmpty(),
            "没有可核验的私聊对端时必须清空陈旧的身份变更告警",
        )
    }

    @Test
    fun observeDraftsMapsToChatDrafts() = runTest(dispatcher) {
        val state = State()
        val coordinator = backgroundScope.buildCoordinator(
            state,
            drafts = flowOf(listOf(ChatDraft(chatId = "c1", text = "hi", updatedAt = 5L))),
        )
        coordinator.start()
        runCurrent()
        assertEquals(
            mapOf("c1" to ChatDraft(chatId = "c1", text = "hi", updatedAt = 5L)),
            state.drafts,
        )
    }

    @Test
    fun observeReceiptsWritesLatestReceipt() = runTest(dispatcher) {
        val chat = Chat(id = "c1")
        val state = State(listOf(chat))
        val coordinator = backgroundScope.buildCoordinator(
            state,
            getRecentMessages = { _, _ ->
                listOf(Message(id = "m1", chatId = "c1", senderId = "me", content = "hi"))
            },
        )
        coordinator.start()
        runCurrent()
        assertEquals(
            mapOf("c1" to Receipt(fromMe = true, status = MessageStatus.SENT)),
            state.receiptsByChat,
        )
    }

    @Test
    fun observeReceiptsQueriesOnlyChatsChangedSinceLastEmission() = runTest(dispatcher) {
        val unchanged = Chat(id = "c1", lastMessageTime = 10L)
        val changed = Chat(id = "c2", lastMessageTime = 10L)
        val state = State(listOf(unchanged, changed))
        var queries = 0
        val coordinator = backgroundScope.buildCoordinator(
            state,
            getRecentMessages = { chatId, _ ->
                queries += 1
                listOf(Message(id = "m-$chatId-$queries", chatId = chatId, senderId = "me", content = "hi"))
            },
        )
        coordinator.start()
        runCurrent()
        assertEquals(2, queries)

        state.chatsFlow.value = listOf(unchanged, changed.copy(lastMessageTime = 20L))
        yield()
        advanceUntilIdle()

        assertEquals(
            3,
            queries,
            "只有最后一条消息时间变化的会话需要重新查询，未变化的会话必须复用缓存",
        )
        assertEquals(setOf("c1", "c2"), state.receiptsByChat.keys)
    }

    @Test
    fun observeReceiptsRepropagatesCancellationFromReceiptQuery() = runTest(dispatcher) {
        val state = State(listOf(Chat(id = "c1")))
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val coordinator = scope.buildCoordinator(
                state,
                getRecentMessages = { _, _ -> throw CancellationException("owner switched") },
            )
            coordinator.start()
            val childrenBeforeCollect = scope.coroutineContext[Job]!!.children.toList()
            advanceUntilIdle()
            assertTrue(
                childrenBeforeCollect.any { it.isCancelled },
                "observeReceipts 必须重抛 CancellationException，而不是用 runCatching 吞掉取消",
            )
            assertTrue(scope.coroutineContext[Job]!!.isActive)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun observeReceiptsSweepsAllChatsAfterRefreshInterval() = runTest(dispatcher) {
        val c1 = Chat(id = "c1", lastMessageTime = 10L)
        val c2 = Chat(id = "c2", lastMessageTime = 10L)
        val state = State(listOf(c1, c2))
        var queries = 0
        var clock = 1_000L
        val coordinator = backgroundScope.buildCoordinator(
            state,
            now = { clock },
            receiptSweepIntervalMs = 5_000L,
            getRecentMessages = { chatId, _ ->
                queries += 1
                listOf(Message(id = "m-$chatId-$queries", chatId = chatId, senderId = "me", content = "hi"))
            },
        )
        coordinator.start()
        runCurrent()
        assertEquals(2, queries)

        clock += 1_000L
        state.chatsFlow.value = listOf(c1.copy(lastMessageTime = 20L), c2)
        yield()
        advanceUntilIdle()
        assertEquals(3, queries)

        clock += 6_000L
        state.chatsFlow.value = listOf(c1.copy(lastMessageTime = 30L), c2)
        yield()
        advanceUntilIdle()
        assertEquals(
            5,
            queries,
            "超过校正窗口后必须全量重查，覆盖只改状态（SENT→READ）而不推进 lastMessageTime 的情况",
        )
    }
}
