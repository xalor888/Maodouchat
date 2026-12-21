package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChatLoadEffect
import com.maodouchat.core.model.ChatLoadInput
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.User
import com.maodouchat.core.model.GroupLifecycleService
import com.maodouchat.core.model.GroupMemberDto
import com.maodouchat.core.model.GroupMessagingCoordinator
import com.maodouchat.core.model.mergeMessageVersions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.ChatLoadPlan
import java.util.concurrent.atomic.AtomicInteger

// 消息加载/分页/刷新：从 ChatDetailViewModel 纯搬移；
// 仓库/网络/会话门禁/回执/R 文案与跨模块控制器走端口，其余逻辑逐字平移。
class ChatMessageLoadingController(
    private val uiState: MutableStateFlow<ChatDetailUiState>,
    private val scope: CoroutineScope,
    private val chatId: String,
    private val getActiveChatId: () -> String,
    private val getCurrentUserId: () -> String,
    private val getChatById: suspend (String) -> Chat?,
    private val cacheChats: suspend (List<Chat>) -> Unit,
    private val fetchChatById: suspend (String, String) -> Chat?,
    private val getRecentMessages: suspend (String, Int) -> List<Message>,
    private val getOlderMessages: suspend (String, Long, String, Int) -> List<Message>,
    private val getLatestIncomingMessage: suspend (String, String) -> Message?,
    private val chatUnreadCount: suspend (String) -> Int,
    private val groupLifecycleService: GroupLifecycleService,
    private val planChatLoad: (
        input: ChatLoadInput,
        currentState: ChatDetailUiState,
        formatGroupName: () -> String,
        formatMemberCount: (Int) -> String,
        formatRevisionWarning: () -> String,
    ) -> ChatLoadPlan,
    private val planLoadFailure: (
        currentState: ChatDetailUiState,
        formatError: () -> String,
    ) -> ChatDetailUiState,
    private val presentMembers: (ChatDetailUiState, List<GroupMemberDto>, String) -> ChatDetailUiState,
    private val initialHistoryLoaded: (ChatDetailUiState, List<Message>, String?) -> ChatDetailUiState,
    private val refreshPinnedMessages: suspend (String) -> Unit,
    private val cipherController: ChatSessionCipherController,
    private val loadGroupCandidates: () -> Unit,
    private val refreshBotCommands: (String) -> Unit,
    private val refreshBlockState: (String) -> Unit,
    private val scheduledMessageController: ScheduledMessageController,
    private val refreshIdentitySafetyState: (String) -> Unit,
    private val groupMessagingCoordinator: GroupMessagingCoordinator,
    private val prefetchRecentGroupCounts: () -> Unit,
    private val text: (ChatMessageLoadingText, Array<out Any>) -> String,
    private val quantityText: (ChatMessageLoadingText, Int, Array<out Any>) -> String,
    private val withLocalNickname: suspend (User) -> User,
    private val requestMediaAttachment: (String) -> Unit,
    private val maybeGenerateUnreadSummary: (List<Message>) -> Unit,
    private val armSecretDisappearing: suspend (String, String?) -> Unit,
    private val showNewDeviceHistoryBanner: (List<Message>) -> Unit,
    private val isLocalUriReadable: (String) -> Boolean,
    private val enqueueReadReceipt: suspend (String, String, Long?) -> Unit,
    private val emitChatRead: (String) -> Unit,
    private val currentToken: () -> String,
    private val sessionMayContinue: (String) -> Boolean,
) {
    private val olderLoadGeneration = AtomicInteger(0)

    /** 8.52 UX：初次加载失败后手动重试（UI 错误空态的重试按钮）。 */
    fun reloadChat() {
        uiState.update { it.copy(initialLoadError = null, isLoading = true, initialTimelineReady = false) }
        loadChat()
    }

    private fun applyInitialHistory(
        messages: List<Message>,
        unreadSeparatorId: String?,
        initialOlderGeneration: Int,
    ) {
        uiState.update { state ->
            val preserveOlder = olderLoadGeneration.get() != initialOlderGeneration ||
                state.messages.size > HISTORY_PAGE_SIZE
            val nextHasMore = if (preserveOlder) {
                state.hasMoreOlderMessages
            } else {
                messages.size >= HISTORY_PAGE_SIZE
            }
            initialHistoryLoaded(state, messages, unreadSeparatorId).copy(
                hasMoreOlderMessages = nextHasMore,
            )
        }
    }

    /** 纯决策产出的副作用清单真正执行掉（判定在 coordinator）。 */
    private suspend fun applyLoadEffects(
        plan: ChatLoadPlan,
        chat: Chat,
    ) {
        plan.effects.forEach { effect ->
            when (effect) {
                is ChatLoadEffect.OccupySessionCipher ->
                    cipherController.occupySessionCipher(effect.chatId, peerUserId = effect.peerUserId, updatePeer = true)
                ChatLoadEffect.LoadGroupCandidates -> loadGroupCandidates()
                is ChatLoadEffect.RefreshBotCommands -> refreshBotCommands(effect.chatId)
                is ChatLoadEffect.RefreshBlockState -> refreshBlockState(effect.peerUserId)
                ChatLoadEffect.RefreshScheduledMessages -> scheduledMessageController.refreshScheduledMessages()
                is ChatLoadEffect.RefreshIdentitySafety ->
                    refreshIdentitySafetyState(effect.peerUserId)
            }
        }
        if (plan.shouldInvalidateSenderKey) {
            invalidateGroupSenderKey(chat.id, chat.memberRevision)
        }
    }

    private fun applyChatLoadPlan(input: ChatLoadInput): ChatLoadPlan {
        var applied: ChatLoadPlan? = null
        uiState.update { current ->
            planChatLoad(
                input,
                current,
                { text(ChatMessageLoadingText.GROUP_NAME, emptyArray()) },
                { count -> quantityText(ChatMessageLoadingText.MEMBER_COUNT, count, arrayOf(count)) },
                { text(ChatMessageLoadingText.GROUP_MEMBERS_CHANGED, emptyArray()) },
            ).also { applied = it }.nextState
        }
        return checkNotNull(applied)
    }

    /**
     * 执行单次历史装载的阅读侧效果（密聊阅后即焚武装 或 非密聊已读回执 + emitChatRead）。
     * 返回 true 表示已实际触发过阅读侧效果，供同一 loadChat 的远端阶段去重。
     */
    private suspend fun executeReadSideEffects(
        effectiveChatId: String,
        historyPlan: HistoryLoadPlan,
        readBoundary: String?,
    ): Boolean {
        if (historyPlan.armSecretDisappearing) {
            armSecretDisappearing(effectiveChatId, readBoundary)
            return true
        }
        if (historyPlan.enqueueReadReceipt) {
            // 不变量：两者同源于 shouldReceipt（ChatHistoryLoadPolicy）。破约时跳过，绝不拿 chatId 冒充消息 id。
            val throughMessageId = historyPlan.readReceiptThroughMessageId ?: return false
            enqueueReadReceipt(
                effectiveChatId,
                throughMessageId,
                historyPlan.readReceiptGroupRevision,
            )
            emitChatRead(effectiveChatId)
            return true
        }
        return false
    }

    fun loadChat() {
        val initialOlderGeneration = olderLoadGeneration.get()
        uiState.update { it.copy(isLoading = true, initialTimelineReady = false) }
        scope.launch {
            try {
                val loadOwnerUserId = getCurrentUserId()
                // Snapshot resolved chat id once at launch: activeChatId may be reassigned on
                // create-on-send, so the constructor chatId could mark the wrong chat read.
                val effectiveChatId = getActiveChatId().ifBlank { chatId }
                if (loadOwnerUserId.isBlank() ||
                    !sessionMayContinue(loadOwnerUserId)
                ) {
                    uiState.update { it.copy(isLoading = false) }
                    return@launch
                }
                val liveToken = currentToken()
                val cachedChat = getChatById(chatId)
                val initialUiRevision = uiState.value.chat?.memberRevision
                var cachedPlan: ChatLoadPlan? = null
                var cachedResolved: Chat? = null
                var readSideEffectsHandled = false
                // 离线优先（Telegram 体感）：有本地缓存时先应用聊天头 + 最近消息上屏，
                // 并立即触发阅读侧效果（回执或阅后即焚武装），避免弱网退出/取消时丢失；
                // 附件补齐/副作用清单等仍等远端落定后统一执行一次，避免误用旧 revision 失效 SenderKey。
                if (cachedChat != null) {
                    val cached = cachedChat.copy(
                        participants = cachedChat.participants.map { p -> withLocalNickname(p) }
                    )
                    if (!sessionMayContinue(loadOwnerUserId)) {
                        uiState.update { it.copy(isLoading = false) }
                        return@launch
                    }
                    cachedResolved = cached
                    cachedPlan = applyChatLoadPlan(
                        ChatLoadInput(
                            chat = cached,
                            previousRevision = initialUiRevision,
                            currentUserId = getCurrentUserId(),
                            fromCache = true,
                        ),
                    )
                    withContext(Dispatchers.IO) {
                        if (!sessionMayContinue(loadOwnerUserId)) return@withContext
                        val cachedMessages = getRecentMessages(effectiveChatId, HISTORY_PAGE_SIZE)
                        val cachedUnreadCount = chatUnreadCount(effectiveChatId)
                        val cachedReadBoundary = getLatestIncomingMessage(effectiveChatId, loadOwnerUserId)?.id
                        val cachedHistoryPlan = ChatHistoryLoadPolicy.planHistoryLoad(
                            messages = cachedMessages,
                            unreadCount = cachedUnreadCount,
                            isSecretChat = uiState.value.isSecretChat == true,
                            readBoundaryMessageId = cachedReadBoundary,
                            groupRevision = uiState.value.chat?.memberRevision
                                ?.takeIf { uiState.value.chat?.isGroup == true },
                        )
                        applyInitialHistory(
                            messages = cachedMessages,
                            unreadSeparatorId = cachedHistoryPlan.unreadSeparatorId,
                            initialOlderGeneration = initialOlderGeneration,
                        )
                        if (executeReadSideEffects(effectiveChatId, cachedHistoryPlan, cachedReadBoundary)) {
                            readSideEffectsHandled = true
                        }
                    }
                    if (!sessionMayContinue(loadOwnerUserId)) {
                        uiState.update { it.copy(isLoading = false) }
                        return@launch
                    }
                }
                val fetchedChat = try {
                    fetchChatById(liveToken, chatId)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                // getChats can outlive logout/switch — do not invalidate SK / cache / paint meta for next owner.
                if (!sessionMayContinue(loadOwnerUserId)
                ) {
                    uiState.update { it.copy(isLoading = false) }
                    return@launch
                }
                if (fetchedChat != null) {
                    val chat = fetchedChat.let { raw ->
                        raw.copy(participants = raw.participants.map { p -> withLocalNickname(p) })
                    }
                    val previousRevision = initialUiRevision ?: cachedChat?.memberRevision
                    cacheChats(listOf(chat))
                    // 纯决策交给 ChatDetailLoadCoordinator（可单测），这里只编排副作用。
                    // 函数类型端口不支持具名实参，这里一律用位置实参（顺序与端口声明一致）。
                    val loadInput = ChatLoadInput(
                        chat = chat,
                        previousRevision = previousRevision,
                        currentUserId = getCurrentUserId(),
                        fromCache = false,
                    )
                    val plan = applyChatLoadPlan(loadInput)
                    applyLoadEffects(plan, chat)
                } else if (cachedPlan != null && cachedResolved != null) {
                    // API 失败：本地缓存已在首帧上屏（fromCache = true），保留内容不报错态，仅补执行副作用。
                    applyLoadEffects(cachedPlan, cachedResolved)
                } else {
                    // 8.52 UX：无本地缓存时记录加载失败，UI 显示错误态 + 重试（区别于真实空会话）
                    uiState.update { current ->
                        planLoadFailure(current) {
                            text(ChatMessageLoadingText.LOAD_FAILED_TITLE, emptyArray())
                        }
                    }
                }
                withContext(Dispatchers.IO) {
                    // 复制粘贴遗留的重复门禁已删，这里只留一次。
                    if (!sessionMayContinue(loadOwnerUserId)
                    ) {
                        return@withContext
                    }
                    val messages = getRecentMessages(effectiveChatId, HISTORY_PAGE_SIZE)
                    val unreadCount = chatUnreadCount(effectiveChatId)
                    val readBoundary = getLatestIncomingMessage(effectiveChatId, loadOwnerUserId)?.id
                    // 收尾判定（分隔线/阅后即焚/回执）下沉到纯策略，这里只执行
                    val historyPlan = ChatHistoryLoadPolicy.planHistoryLoad(
                        messages = messages,
                        unreadCount = unreadCount,
                        isSecretChat = uiState.value.isSecretChat == true,
                        readBoundaryMessageId = readBoundary,
                        groupRevision = uiState.value.chat?.memberRevision
                            ?.takeIf { uiState.value.chat?.isGroup == true },
                    )
                    applyInitialHistory(
                        messages = messages,
                        unreadSeparatorId = historyPlan.unreadSeparatorId,
                        initialOlderGeneration = initialOlderGeneration,
                    )
                    maybeAutoLoadLastGroupReadCount()
                    hydrateMissingLocalAttachments(messages)
                    maybeGenerateUnreadSummary(messages)
                    showNewDeviceHistoryBanner(messages)
                    // 去重取舍：本轮 loadChat 首帧已执行过回执/阅后即焚武装时不再重复发送
                    // （即便远端返回更高 memberRevision 或新 readBoundary，也留待状态观察/下次打开处理，
                    // 保证单次 loadChat 内阅读侧效果恰好执行一次）。
                    if (!readSideEffectsHandled) {
                        executeReadSideEffects(effectiveChatId, historyPlan, readBoundary)
                    }
                }
                refreshPinnedMessages(loadOwnerUserId)
                if (uiState.value.chatIsGroup) {
                    refreshMyMemberRole(loadOwnerUserId)
                }
            } catch (error: CancellationException) {
                uiState.update { it.copy(isLoading = false) }
                throw error
            }
        }
    }

    fun loadOlderMessages() {
        var snapshot = uiState.value
        while (true) {
            if (!snapshot.hasMoreOlderMessages || snapshot.isLoadingOlderMessages) return
            if (uiState.compareAndSet(snapshot, snapshot.copy(isLoadingOlderMessages = true))) break
            snapshot = uiState.value
        }
        val oldest = snapshot.messages.minWithOrNull(
            compareBy<Message> { it.timestamp }.thenBy { it.id },
        )
        if (oldest == null) {
            olderLoadGeneration.incrementAndGet()
            uiState.update { it.copy(hasMoreOlderMessages = false, isLoadingOlderMessages = false) }
            return
        }
        val loadOwnerUserId = getCurrentUserId()
        val effectiveChatId = getActiveChatId().ifBlank { chatId }
        if (loadOwnerUserId.isBlank() || effectiveChatId.isBlank() || !sessionMayContinue(loadOwnerUserId)) {
            uiState.update { it.copy(isLoadingOlderMessages = false) }
            return
        }
        scope.launch {
            try {
                val older = withContext(Dispatchers.IO) {
                    getOlderMessages(
                        effectiveChatId,
                        oldest.timestamp,
                        oldest.id,
                        HISTORY_PAGE_SIZE,
                    )
                }
                olderLoadGeneration.incrementAndGet()
                uiState.update { current ->
                    current.copy(
                        messages = mergeMessageVersions(current.messages, older),
                        hasMoreOlderMessages = older.size >= HISTORY_PAGE_SIZE,
                        isLoadingOlderMessages = false,
                    )
                }
            } catch (error: CancellationException) {
                uiState.update { it.copy(isLoadingOlderMessages = false) }
                throw error
            } catch (_: Exception) {
                uiState.update { it.copy(isLoadingOlderMessages = false) }
            }
        }
    }

    suspend fun refreshMyMemberRole(expectedUserId: String) {
        if (expectedUserId.isBlank() || chatId.isBlank()) return
        if (!sessionMayContinue(expectedUserId)
        ) {
            return
        }
        val liveToken = currentToken()
        if (liveToken.isBlank()) return
        groupLifecycleService.fetchGroupMembers(chatId).onSuccess { members ->
            if (!sessionMayContinue(expectedUserId)
            ) {
                return@onSuccess
            }
            uiState.update { state -> presentMembers(state, members, expectedUserId) }
        }
    }

    private fun maybeAutoLoadLastGroupReadCount() = prefetchRecentGroupCounts()

    private fun hydrateMissingLocalAttachments(messages: List<Message>) {
        if (uiState.value.isSecretChat == true) return
        messages.asSequence()
            .filter { message ->
                OwnSentMediaRestorePolicy.shouldHydrateMissingLocalAttachment(
                    isSecretChat = false,
                    type = message.type,
                    attachmentId = message.parsedMeta().attachmentId,
                    localUriReadable = isLocalUriReadable(message.parsedContent()),
                    senderIsCurrentUser = message.senderId == getCurrentUserId(),
                    autoDownload = message.type in AUTO_DOWNLOAD_MEDIA_TYPES
                )
            }
            .take(12)
            .forEach { requestMediaAttachment(it.id) }
    }

    private suspend fun invalidateGroupSenderKey(groupId: String, newRevision: Long? = null) {
        groupMessagingCoordinator.invalidateSenderKey(
            chatId = groupId,
            ownerUserId = getCurrentUserId(),
            newRevision = newRevision,
        )
    }

    companion object {
        private const val HISTORY_PAGE_SIZE = 100
    }
}
