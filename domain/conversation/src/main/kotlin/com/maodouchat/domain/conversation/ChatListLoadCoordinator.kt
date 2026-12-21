package com.maodouchat.domain.conversation

import com.maodouchat.core.model.ConversationLocalCleanupSession
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.MissedCall
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ChatDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Chat list load + missed-call observation (ChatList 瘦身：网络/Room 编排切片).
 *
 * Owns getChats request coalescing, silent vs visible reload, stale cleanup orchestration,
 * and missed-call Room projection. Preview enrichment and identity refresh stay callbacks
 * so ViewModel keeps those domain helpers without owning the load job machine.
 * 列表状态经端口读写，`ChatListUiState` 仍在 app 侧；会话门禁与登录态走端口。
 */
class ChatListLoadCoordinator(
    private val scope: CoroutineScope,
    private val getState: () -> ChatListLoadState,
    private val updateState: ((ChatListLoadState) -> ChatListLoadState) -> Unit,
    private val deletedChatIds: MutableSet<String>,
    private val ownerUserId: () -> String,
    private val getAllChats: suspend () -> Flow<List<Chat>>,
    private val getChatById: suspend (String) -> Chat?,
    private val cacheChats: suspend (List<Chat>) -> Unit,
    private val fetchRemoteChats: suspend () -> Result<List<ChatDto>>,
    private val enrichServerChatPreview: suspend (Chat, ownerUserId: String) -> Chat,
    private val cleanupLocalChat: suspend (chatId: String, session: ConversationLocalCleanupSession) -> Unit,
    private val cleanupSessionFor: (ownerUserId: String) -> ConversationLocalCleanupSession,
    private val activeChatId: () -> String?,
    private val observeMissedCalls: () -> Flow<List<MissedCall>>,
    private val trimMissedCalls: suspend () -> Unit,
    private val text: (Int) -> String,
    private val onRefreshIdentityWarnings: () -> Unit,
    private val sessionExpiredMessageRes: Int,
    private val refreshFailedCachedMessageRes: Int,
    private val sessionActive: (String) -> Boolean,
    private val hasSession: () -> Boolean,
    private val currentOwnerUserId: () -> String,
    private val logWarning: (String, Throwable?) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private var debouncedLoadChatsJob: Job? = null
    private var loadChatsJob: Job? = null
    private var loadChatsRequestId: Long = 0L

    fun startMissedCallObservation() {
        observeMissedCallsInternal()
    }

    fun requestLoadChats(trigger: Trigger) {
        val mode = ChatListReloadPolicy.modeFor(trigger)
        val wait = ChatListReloadPolicy.debounceMs(mode, trigger)
        if (wait > 0L) {
            debouncedLoadChatsJob?.cancel()
            debouncedLoadChatsJob = scope.launch {
                delay(wait)
                loadChats(showLoading = false)
            }
            return
        }
        debouncedLoadChatsJob?.cancel()
        loadChats(showLoading = ChatListReloadPolicy.shouldShowLoading(mode))
    }

    fun loadChats(showLoading: Boolean = true) {
        loadChatsJob?.cancel()
        val requestId = ++loadChatsRequestId
        val loadOwnerUserId = ownerUserId()
        val loadCleanupSession = cleanupSessionFor(loadOwnerUserId)
        if (showLoading) {
            updateState { it.copy(isLoading = true, errorMessage = null) }
        } else {
            updateState { it.copy(isLoading = false) }
        }
        loadChatsJob = scope.launch {
            fun stillCurrent(): Boolean = requestId == loadChatsRequestId &&
                sessionActive(loadOwnerUserId)

            fun finishIfCurrent(errorMessage: String? = null, chats: List<Chat>? = null) {
                if (requestId != loadChatsRequestId) return
                updateState { state ->
                    state.copy(
                        chats = chats ?: state.chats,
                        isLoading = false,
                        errorMessage = errorMessage,
                    )
                }
            }

            try {
                if (!hasSession() || loadOwnerUserId.isBlank()) {
                    val chats = getAllChats().firstOrNull() ?: emptyList()
                    // 三次校验：请求还是不是最新的、账号还是不是同一个、
                    // 以及会话是不是在等待期间出现了（出现了就该走远端，别再拿本地回退）。
                    // 最后一条原来是 `!token.isNullOrBlank()`，极性是「有令牌才放弃」，
                    // 改写时我写成了 `!hasSession()`，正好反了（G332 修）。
                    if (requestId != loadChatsRequestId ||
                        currentOwnerUserId() != loadOwnerUserId ||
                        hasSession()
                    ) {
                        finishIfCurrent()
                        return@launch
                    }
                    updateState {
                        it.copy(
                            chats = chats,
                            isLoading = false,
                            errorMessage = if (chats.isEmpty()) text(sessionExpiredMessageRes) else null,
                        )
                    }
                    return@launch
                }

                if (requestId != loadChatsRequestId) {
                    return@launch
                }
                if (!stillCurrent()) {
                    finishIfCurrent(errorMessage = text(sessionExpiredMessageRes))
                    return@launch
                }
                // 离线优先（Telegram 体感）：冷启动/空列表时先把本地 SQLCipher 缓存会话
                // 直接上屏，不必等远端 /chats 返回（弱网下此前一直停在骨架屏）。
                // 远端成功后会按原逻辑整表替换；失败则走 onFailure 的本地回退。
                if (getState().chats.isEmpty()) {
                    val cachedChats = try {
                        getAllChats().firstOrNull().orEmpty()
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Exception) {
                        emptyList()
                    }.let { ChatListRemoteMergePolicy.filterDeleted(it, deletedChatIds) }
                    if (cachedChats.isNotEmpty() && requestId == loadChatsRequestId && stillCurrent()) {
                        updateState { state ->
                            // getAllChats 挂起期间可能已有新状态写入 chats：不得用旧缓存覆盖。
                            if (state.chats.isNotEmpty()) {
                                state
                            } else {
                                state.copy(
                                    chats = cachedChats,
                                    isLoading = false,
                                    secretChatIds = cachedChats.filter { it.isSecret }.map { it.id }.toSet(),
                                )
                            }
                        }
                    }
                }
                val result = fetchRemoteChats()
                result.fold(
                    onSuccess = { chatDtos ->
                        if (requestId != loadChatsRequestId) return@fold
                        if (!stillCurrent()) {
                            finishIfCurrent(errorMessage = text(sessionExpiredMessageRes))
                            return@fold
                        }
                        val currentUserId = currentOwnerUserId()
                        val localById = getAllChats().firstOrNull().orEmpty().associateBy { it.id }
                        val uiById = getState().chats.associateBy { it.id }
                        val activeId = activeChatId()
                        val chats = chatDtos.map { dto ->
                            val local = uiById[dto.id] ?: localById[dto.id]
                            val isActive = !activeId.isNullOrBlank() && activeId == dto.id
                            val base = ChatListRemoteMergePolicy.mergeRemoteChat(
                                dto = dto,
                                local = local,
                                currentUserId = currentUserId,
                                isActiveChat = isActive,
                            )
                            enrichServerChatPreview(base, loadOwnerUserId)
                        }
                        val filteredChats = ChatListRemoteMergePolicy.filterDeleted(chats, deletedChatIds)
                        val serverChatIds = filteredChats.mapTo(hashSetOf()) { it.id }
                        val staleChatIds = ChatListRemoteMergePolicy.staleChatIds(
                            localIds = getAllChats().firstOrNull().orEmpty().map { it.id },
                            serverChatIds = serverChatIds,
                        )
                        if (requestId != loadChatsRequestId) return@fold
                        if (!stillCurrent()) {
                            finishIfCurrent(errorMessage = text(sessionExpiredMessageRes))
                            return@fold
                        }
                        withContext(ioDispatcher + NonCancellable) {
                            try {
                                for (staleId in staleChatIds) {
                                    if (requestId != loadChatsRequestId) return@withContext
                                    if (!stillCurrent()) {
                                        finishIfCurrent(errorMessage = text(sessionExpiredMessageRes))
                                        return@withContext
                                    }
                                    cleanupLocalChat(staleId, loadCleanupSession)
                                }
                                if (requestId != loadChatsRequestId) return@withContext
                                if (!stillCurrent()) {
                                    finishIfCurrent(errorMessage = text(sessionExpiredMessageRes))
                                    return@withContext
                                }
                                cacheChats(filteredChats)
                            } catch (cleanupError: CancellationException) {
                                if (requestId == loadChatsRequestId) finishIfCurrent()
                                throw cleanupError
                            } catch (cleanupError: Exception) {
                                logWarning("Chat cleanup failed", cleanupError)
                            }
                            if (requestId != loadChatsRequestId) return@withContext
                            if (!stillCurrent()) {
                                finishIfCurrent(errorMessage = text(sessionExpiredMessageRes))
                                return@withContext
                            }
                            val nickMerged = filteredChats.map { c ->
                                getChatById(c.id) ?: c
                            }
                            if (requestId != loadChatsRequestId) return@withContext
                            if (!stillCurrent()) {
                                finishIfCurrent(errorMessage = text(sessionExpiredMessageRes))
                                return@withContext
                            }
                            updateState {
                                it.copy(
                                    chats = nickMerged,
                                    isLoading = false,
                                    errorMessage = null,
                                    secretChatIds = nickMerged.filter { chat -> chat.isSecret }
                                        .map { chat -> chat.id }
                                        .toSet(),
                                )
                            }
                            onRefreshIdentityWarnings()
                        }
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        if (requestId != loadChatsRequestId) return@fold
                        if (!stillCurrent()) {
                            finishIfCurrent(errorMessage = text(sessionExpiredMessageRes))
                            return@fold
                        }
                        val chats = getAllChats().firstOrNull() ?: emptyList()
                        if (requestId != loadChatsRequestId) return@fold
                        val rateLimited = (error as? ApiException)?.statusCode == 429 ||
                            error.message.orEmpty().contains("频繁")
                        val nextError = ChatListRemoteMergePolicy.nextErrorOnFailure(
                            showLoading = showLoading,
                            rateLimited = rateLimited,
                            currentError = getState().errorMessage,
                            failureMessage = error.message,
                            fallback = text(refreshFailedCachedMessageRes),
                        )
                        finishIfCurrent(errorMessage = nextError, chats = chats)
                        onRefreshIdentityWarnings()
                    },
                )
            } catch (error: CancellationException) {
                if (requestId == loadChatsRequestId) finishIfCurrent()
                throw error
            } catch (error: Exception) {
                logWarning("loadChats failed", error)
                if (requestId != loadChatsRequestId) return@launch
                val chats = try {
                    getAllChats().firstOrNull() ?: emptyList()
                } catch (cancellation: CancellationException) {
                    if (requestId == loadChatsRequestId) finishIfCurrent()
                    throw cancellation
                } catch (_: Exception) {
                    emptyList()
                }
                finishIfCurrent(
                    errorMessage = error.message?.takeIf { message -> message.isNotBlank() }
                        ?: text(refreshFailedCachedMessageRes),
                    chats = chats,
                )
            }
        }
    }

    private fun observeMissedCallsInternal() {
        val missedOwnerUserId = ownerUserId()
        scope.launch {
            if (!sessionActive(missedOwnerUserId)
            ) {
                return@launch
            }
            try {
                trimMissedCalls()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logWarning("missed-call trim failed", error)
            }
            observeMissedCalls().collect { list ->
                if (!sessionActive(missedOwnerUserId)
                ) {
                    return@collect
                }
                updateState { it.copy(missedCalls = list) }
            }
        }
    }

}
