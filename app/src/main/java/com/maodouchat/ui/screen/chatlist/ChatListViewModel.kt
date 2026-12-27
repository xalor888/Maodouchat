package com.maodouchat.ui.screen.chatlist

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.chatlist.AndroidChatListPorts
import com.maodouchat.chatlist.ChatListPorts
import com.maodouchat.conversation.conversationLocalCleanupSession
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.conversation.Trigger
import com.maodouchat.domain.conversation.ChatListAnnouncementCoordinator
import com.maodouchat.domain.conversation.ChatListArchiveSuggestionCoordinator
import com.maodouchat.domain.conversation.ChatListBadgeCoordinator
import com.maodouchat.domain.conversation.ChatListLoadCoordinator
import com.maodouchat.domain.conversation.ChatListLoadState
import com.maodouchat.domain.conversation.ChatListLocalCleanupCoordinator
import com.maodouchat.domain.conversation.ChatListMissedCallCoordinator
import com.maodouchat.domain.conversation.ChatListOwnerSessionGuard
import com.maodouchat.domain.conversation.ChatListRealtimeCoordinator
import com.maodouchat.domain.conversation.ChatListSelection
import com.maodouchat.domain.conversation.ChatListSelectionCoordinator
import com.maodouchat.domain.conversation.ChatListSettingsToggleCoordinator
import com.maodouchat.domain.conversation.ChatListUnreadBatchCoordinator
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.SecureSessionAccess
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.domain.messaging.TypingPresenceStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 会话列表 ViewModel：组合与分发调度层，业务逻辑在各 Coordinator。主构造器保持 private，测试走 createForTest。 */
class ChatListViewModel private constructor(
    application: Application,
    private val ports: ChatListPorts,
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application,
        AndroidChatListPorts.create(application),
    )

    private val chatRepo = ports.chatRepository
    private val messageRepo = ports.messageStore
    private val missedRepo = ports.missedCallRepository
    private val conversationScheduleCoordinator = ports.scheduleCoordinator
    private val conversationLocalStateCoordinator = ports.conversationLocalStateCoordinator
    private val notificationRepo = ports.notificationCenter

    private val ownerSessionGuard = ChatListOwnerSessionGuard(
        currentUserId = { com.maodouchat.session.CurrentSession.snapshot().userId },
        currentToken = { com.maodouchat.session.CurrentSession.snapshot().token },
        sessionGeneration = ports.sessionGeneration,
        isPurgeInProgress = ports.isPurgeInProgress,
        withRoomTransaction = ports.withRoomTransaction,
    )

    private fun text(id: Int): String = getApplication<Application>().getString(id)

    // 显式类型：断开与 loadCoordinator 的初始化类型互推断（CI 曾报 recursive problem）。
    private val localCleanupCoordinator: ChatListLocalCleanupCoordinator = ChatListLocalCleanupCoordinator(
        scope = viewModelScope,
        ownerUserId = { ownerSessionGuard.currentUserIdStr },
        localStateCoordinator = conversationLocalStateCoordinator,
        deleteDraftForChat = ports.deleteDraftForChat,
        reloadChats = { loadCoordinator.loadChats(showLoading = false) },
        cleanupSessionFor = { conversationLocalCleanupSession(it) },
        logWarning = { message, error -> Log.w("ChatListViewModel", message, error) },
    )

    /** 清空指定会话的本地明文（保留会话/PIN/草稿/同步游标）。不清游标，避免重拉密文 Duplicate。 */
    fun clearLocalChatHistory(chatId: String) = localCleanupCoordinator.clearLocalChatHistory(chatId)

    private val _uiState = MutableStateFlow(ChatListUiState(currentUserId = ownerSessionGuard.currentUserIdStr))
    val uiState: StateFlow<ChatListUiState> = _uiState.asStateFlow()

    private val badgeCoordinator = ChatListBadgeCoordinator(
        scope = viewModelScope,
        notificationItems = notificationRepo.items,
        initialNotificationUnreadCount = notificationRepo::unreadCount,
        uiResetEvents = SecureSessionAccess.manager.uiResetEvents,
        chats = _uiState.map { it.chats },
        typingByChat = TypingPresenceStore.typingByChat,
        updateTypingByChat = { typing -> _uiState.update { it.copy(typingByChat = typing) } },
    )

    val notificationCenterUnread: StateFlow<Int> = badgeCoordinator.notificationCenterUnread
    val exploreBadgeCount: StateFlow<Int> = badgeCoordinator.exploreBadgeCount

    private val folderController = createChatFolderController(application = application, scope = viewModelScope, uiState = _uiState)

    /** 本 VM 生命周期内已成功删除（退出服务端）的会话 id：删除先乐观移除，服务端 leave 未生效时同步快照可能重新带回，合并时丢弃。 */
    private val deletedChatIds = mutableSetOf<String>()

    private val previewCoordinator = createChatListPreviewCoordinator(
        scope = viewModelScope,
        getChats = { _uiState.value.chats },
        updateChats = { transform -> _uiState.update { it.copy(chats = transform(it.chats)) } },
        currentUserId = { ownerSessionGuard.currentUserIdStr },
        currentSessionGeneration = ports.sessionGeneration,
        isOwnerSessionCurrent = { ownerSessionGuard.isOwnerSessionCurrent(it) },
        withOwnerRoomWrite = { session, block -> ownerSessionGuard.withOwnerRoomWrite(session, block) },
        getCachedChat = { chatRepo.getChatById(it) },
        cacheChats = { chatRepo.cacheChats(it) },
        getRecentMessages = { chatId, limit -> messageRepo.getRecentMessages(chatId, limit) },
        text = { text(it) },
        nudgeYouNudged = { target -> getApplication<Application>().getString(R.string.chat_nudge_you_nudged, target) },
        nudgeTheyNudgedYou = { sender -> getApplication<Application>().getString(R.string.chat_nudge_they_nudged_you, sender) },
        nudgeTheyNudgedTarget = { sender, target -> getApplication<Application>().getString(R.string.chat_nudge_they_nudged_target, sender, target) },
    )

    private val loadCoordinator = ChatListLoadCoordinator(
        scope = viewModelScope,
        getState = {
            ChatListLoadState(
                chats = _uiState.value.chats, isLoading = _uiState.value.isLoading, errorMessage = _uiState.value.errorMessage,
                secretChatIds = _uiState.value.secretChatIds, missedCalls = _uiState.value.missedCalls,
            )
        },
        updateState = { transform ->
            _uiState.update {
                val next = transform(
                    ChatListLoadState(
                        chats = it.chats,
                        isLoading = it.isLoading,
                        errorMessage = it.errorMessage,
                        secretChatIds = it.secretChatIds,
                        missedCalls = it.missedCalls,
                    ),
                )
                it.copy(
                    chats = next.chats, isLoading = next.isLoading,
                    errorMessage = next.errorMessage,
                    secretChatIds = next.secretChatIds,
                    missedCalls = next.missedCalls,
                )
            }
        },
        deletedChatIds = deletedChatIds,
        ownerUserId = { ownerSessionGuard.currentUserIdStr },
        getAllChats = { chatRepo.getAllChats() },
        getChatById = { chatRepo.getChatById(it) },
        cacheChats = { chatRepo.cacheChats(it) },
        fetchRemoteChats = ports.fetchRemoteChats,
        enrichServerChatPreview = { chat, ownerUserId -> previewCoordinator.enrichServerChatPreview(chat, ownerUserId) },
        cleanupLocalChat = { chatId, session -> localCleanupCoordinator.cleanupLocalChat(chatId, session) },
        cleanupSessionFor = { conversationLocalCleanupSession(it) },
        activeChatId = ports.activeChatId,
        observeMissedCalls = { missedRepo.observeRecent() },
        trimMissedCalls = { missedRepo.trimToRetention() },
        text = { text(it) },
        onRefreshIdentityWarnings = { localProjectionCoordinator.refreshIdentityWarnings() },
        sessionExpiredMessageRes = R.string.error_session_expired,
        refreshFailedCachedMessageRes = R.string.chat_refresh_failed_cached,
        sessionActive = { BackgroundSessionGate.mayContinue(expectedUserId = it) },
        hasSession = { com.maodouchat.session.CurrentSession.hasSession() },
        currentOwnerUserId = { com.maodouchat.session.CurrentSession.ownerUserId() },
        logWarning = { message, error -> Log.w("ChatListLoad", message, error) },
    )

    // 设置开关（置顶/静音/归档/标未读）入口级重入保护：防止同帧连点发出方向相反的两笔请求
    private val settingsInFlight = mutableSetOf<String>()

    private val announcementCoordinator = ChatListAnnouncementCoordinator(
        scope = viewModelScope,
        hasSession = { com.maodouchat.session.CurrentSession.hasSession() },
        ownerUserId = { ownerSessionGuard.currentUserIdStr },
        sessionMayContinue = { BackgroundSessionGate.mayContinue(expectedUserId = it) },
        getActiveAnnouncements = { _uiState.value.activeAnnouncements },
        updateActiveAnnouncements = { transform -> _uiState.update { it.copy(activeAnnouncements = transform(it.activeAnnouncements)) } },
        fetchActiveAnnouncements = ports.fetchActiveAnnouncements,
        ackAnnouncementRemote = ports.ackAnnouncementRemote,
        fetchPushVerifyKeyRaw = ports.fetchPushVerifyKeyRaw,
        applyPushVerifyKey = ports.applyPushVerifyKey,
    )

    private val mutationCoordinator = createChatListMutationCoordinator(
        scope = viewModelScope,
        uiState = _uiState,
        deletedChatIds = deletedChatIds,
        settingsInFlight = settingsInFlight,
        ownerUserId = { ownerSessionGuard.currentUserIdStr },
        cacheChats = { chatRepo.cacheChats(it) },
        updateChatSettingsRemote = ports.updateChatSettingsRemote,
        deleteChatRemote = ports.deleteChatRemote,
        createChatRemote = ports.createChatRemote,
        touchSecretChat = ports.touchSecretChat,
        cleanupLocalChat = { chatId, session -> localCleanupCoordinator.cleanupLocalChat(chatId, session) },
        cleanupSessionFor = { conversationLocalCleanupSession(it) },
        onMuteApplied = { chatId ->
            try {
                ports.cancelMessageNotification(chatId)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) { }
            try {
                ports.markChatMessagesRead(chatId)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) { }
        },
        text = { text(it) },
        secretChatFeatureEnabled = ports.secretChatFeatureEnabled,
        secretChatDisabledMessage = ports.secretChatDisabledMessage,
        secretChatStartFailedMessage = ports.secretChatStartFailedMessage,
    )

    private val settingsToggleCoordinator = ChatListSettingsToggleCoordinator(
        getChats = { _uiState.value.chats },
        showError = { message -> _uiState.update { it.copy(errorMessage = message) } },
        pinEnabled = { ports.isFlagEnabled(RuntimeFlags.CHAT_PIN) },
        muteEnabled = { ports.isFlagEnabled(RuntimeFlags.CHAT_MUTE) },
        archiveEnabled = { ports.isFlagEnabled(RuntimeFlags.CHAT_ARCHIVE) },
        markedUnreadEnabled = { ports.isFlagEnabled(RuntimeFlags.MARKED_UNREAD) },
        featureDisabledText = { text(R.string.feature_disabled_by_admin) },
        updateChatSettings = mutationCoordinator::updateChatSettings,
    )

    private val realtimeCoordinator = ChatListRealtimeCoordinator(
        scope = viewModelScope,
        getChats = { _uiState.value.chats },
        updateChats = { transform -> _uiState.update { it.copy(chats = transform(it.chats)) } },
        setRealtimeBanner = { banner -> _uiState.update { it.copy(realtimeBanner = banner) } },
        realtimeEventDispatcher = ports.realtimeEventDispatcher,
        addNotification = { item, userId -> notificationRepo.add(item, expectedUserId = userId) },
        chatReadEvents = ports.chatReadEvents,
        chatMessageSentEvents = ports.chatMessageSentEvents,
        ownerUserId = { ownerSessionGuard.currentUserIdStr },
        ownerSession = { ownerSessionGuard.ownerSession() },
        isOwnerSessionCurrent = { ownerSessionGuard.isOwnerSessionCurrent(it) },
        withOwnerRoomWrite = { session, block -> ownerSessionGuard.withOwnerRoomWrite(session, block) },
        getCachedChat = { chatRepo.getChatById(it) },
        cacheChats = { chatRepo.cacheChats(it) },
        applyRealtimeVisibility = ports.applyRealtimeVisibility,
        wsConnectionFailedText = text(R.string.chat_ws_connection_failed),
        adminBroadcastDefaultTitle = text(R.string.notification_admin_broadcast_default_title),
        adminBroadcastSenderLabel = text(R.string.notification_admin_broadcast_sender),
        sessionActive = { BackgroundSessionGate.mayContinue(expectedUserId = it) },
        logWarning = { message, error -> Log.w("ChatListRealtime", message, error) },
        onRequestLoadChats = { loadCoordinator.requestLoadChats(it) },
        onApplyChatListPreview = { chatId, previewText, messageType, timestamp, ownerUserId, sessionGeneration ->
            previewCoordinator.applyChatListPreview(chatId, previewText, messageType, timestamp, ownerUserId = ownerUserId, sessionGeneration = sessionGeneration)
        },
        onRefreshPreviewFromLocal = { chatId, ownerUserId, sessionGeneration -> previewCoordinator.refreshChatListPreviewFromLocal(chatId, ownerUserId, sessionGeneration) },
        onClearMarkedUnreadAfterOpen = { mutationCoordinator.clearMarkedUnreadAfterOpen(it) },
        onRequestBacklogSync = ports.requestBacklogSync,
    )

    private val missedCallCoordinator = ChatListMissedCallCoordinator(
        scope = viewModelScope,
        getMissedCalls = { _uiState.value.missedCalls },
        getChats = { _uiState.value.chats },
        updateMissedCalls = { transform -> _uiState.update { it.copy(missedCalls = transform(it.missedCalls)) } },
        ownerUserId = { ownerSessionGuard.currentUserIdStr },
        markAllRead = { missedRepo.markAllRead() },
        clearAll = { missedRepo.clearAll() },
        deleteCall = { missedRepo.delete(it) },
        cancelMissedCallNotification = ports.cancelMissedCallNotification,
        removeCenterItem = { id -> notificationRepo.remove(id) },
        sessionActive = { BackgroundSessionGate.mayContinue(expectedUserId = it) },
        logWarning = { message, error -> Log.w("ChatListMissedCall", message, error) },
    )

    private val archiveSuggestionCoordinator = ChatListArchiveSuggestionCoordinator(
        scope = viewModelScope,
        getArchiveSuggestions = { _uiState.value.archiveSuggestions },
        updateArchiveSuggestions = { transform -> _uiState.update { it.copy(archiveSuggestions = transform(it.archiveSuggestions)) } },
        getChats = { _uiState.value.chats },
        logWarning = { message, error -> Log.w("ChatListArchiveSuggest", message, error) },
        ownerUserId = { ownerSessionGuard.currentUserIdStr },
        ownerSession = { ownerSessionGuard.ownerSession(it) },
        isOwnerSessionCurrent = { ownerSessionGuard.isOwnerSessionCurrent(it) },
        loadDismissedIds = ports.loadDismissedArchiveIds,
        addDismissal = ports.addArchiveDismissal,
        refreshSuggestions = ports.refreshArchiveSuggestions,
        onArchiveChat = { chat -> toggleArchived(chat.id) },
    )

    private val unreadBatchCoordinator = ChatListUnreadBatchCoordinator(
        scope = viewModelScope,
        getChats = { _uiState.value.chats },
        updateChats = { transform -> _uiState.update { it.copy(chats = transform(it.chats)) } },
        getSelectedChatIds = { _uiState.value.selectedChatIds },
        ownerUserId = { ownerSessionGuard.currentUserIdStr },
        ownerSession = { ownerSessionGuard.ownerSession(it) },
        isOwnerSessionCurrent = { ownerSessionGuard.isOwnerSessionCurrent(it) },
        withOwnerRoomWrite = { session, block -> ownerSessionGuard.withOwnerRoomWrite(session, block) },
        getCachedChat = { chatRepo.getChatById(it) },
        cacheChats = { chatRepo.cacheChats(it) },
        getLatestIncomingMessage = { chatId, owner -> messageRepo.getLatestIncomingMessage(chatId, owner) },
        enqueueReadReceipt = ports.enqueueReadReceipt,
        cancelMessageNotification = ports.cancelMessageNotification, hasSession = { com.maodouchat.session.CurrentSession.hasSession() },
        updateChatSettingsRemote = ports.updateChatSettingsRemote, logWarning = { message, error -> Log.w("ChatListUnreadBatch", message, error) },
    )

    private val selectionCoordinator = ChatListSelectionCoordinator(
        getSelection = { ChatListSelection(_uiState.value.selectionMode, _uiState.value.selectedChatIds) },
        updateSelection = { next -> _uiState.update { it.copy(selectionMode = next.selectionMode, selectedChatIds = next.selectedChatIds) } },
        togglePinned = ::togglePinned,
        deleteChat = ::deleteChat,
    )

    private val localProjectionCoordinator = createChatListLocalProjectionCoordinator(
        scope = viewModelScope,
        uiState = _uiState,
        ownerUserId = { ownerSessionGuard.currentUserIdStr },
        observeDraftsForOwner = ports.observeDraftsForOwner,
        getRecentMessages = { chatId, limit -> messageRepo.getRecentMessages(chatId, limit) },
        listLockedChatIds = ports.listLockedChatIds,
        searchChatIdsByMessageContent = ports.searchChatIdsByMessageContent,
        listSecretChatIds = ports.listSecretChatIds,
        trustChangedRemoteIds = ports.trustChangedRemoteIds,
        text = { text(it) },
        listScheduled = { conversationScheduleCoordinator.listAllScheduled() },
    )

    init {
        folderController.loadFolders()
        folderController.loadUnreadPriority()
        localProjectionCoordinator.refreshLockedChats()
        localProjectionCoordinator.refreshSecretChats()
        loadCoordinator.requestLoadChats(Trigger.INITIAL)
        localProjectionCoordinator.start()
        realtimeCoordinator.start()
        loadCoordinator.startMissedCallObservation()
        refreshAnnouncements()
        fetchPushVerifyKey()
        archiveSuggestionCoordinator.start()
        // 会话列表显示待发送定时消息数（本地 store，prefs 非流式 → 按需刷新）
        refreshScheduledCounts()
        // 智能归档建议（纯本地，全库扫描较重），延迟到主页稳定后一次性计算
        viewModelScope.launch {
            delay(3_000L)
            archiveSuggestionCoordinator.loadArchiveSuggestions()
        }
        // 角标订阅（未读汇总/Explore/typing presence）与会话重建后归零
        badgeCoordinator.start()
    }

    /** 重算智能归档建议（纯本地 SQLCipher 打分，无服务端调用）。 */
    fun loadArchiveSuggestions() = archiveSuggestionCoordinator.loadArchiveSuggestions()

    /** 忽略单条归档建议（持久化，进程重启后不重现）。 */
    fun dismissArchiveSuggestion(chatId: String) = archiveSuggestionCoordinator.dismissArchiveSuggestion(chatId)

    /** 忽略全部归档建议（持久化）。 */
    fun dismissAllArchiveSuggestions() = archiveSuggestionCoordinator.dismissAllArchiveSuggestions()

    /** 采纳智能归档建议：归档会话（复用 toggleArchived 服务端同步）并移除建议。 */
    fun archiveChatFromSuggestion(chat: Chat) = archiveSuggestionCoordinator.archiveChatFromSuggestion(chat)

    /** 经认证通道拉取推送 HMAC 校验密钥（P0 修复后续：密钥不再匿名暴露于 status 端点）。 */
    private fun fetchPushVerifyKey() = announcementCoordinator.fetchPushVerifyKey()

    fun refreshLockedChats() = localProjectionCoordinator.refreshLockedChats()

    fun refreshSecretChats() = localProjectionCoordinator.refreshSecretChats()

    fun clearCreatedSecretChat() = mutationCoordinator.clearCreatedSecretChat()

    fun startSecretChatWithPeer(peerId: String) = mutationCoordinator.startSecretChatWithPeer(peerId)

    /** 拉取服务端活跃公告 → 本地过滤（未读 + 生效窗口 + 合法级别）→ 展示列表。 */
    fun refreshAnnouncements() = announcementCoordinator.refreshAnnouncements()

    /** 公告已读确认：调服务端 ack 并从本地展示列表移除（inFlight 防重入）。 */
    fun ackAnnouncement(announcementId: String) = announcementCoordinator.ackAnnouncement(announcementId)

    fun refreshUnreadPriorityPreference() = folderController.refreshUnreadPriorityPreference()

    fun setUnreadPriorityEnabled(enabled: Boolean) = folderController.setUnreadPriorityEnabled(enabled)

    fun selectFolder(folderId: String?) = folderController.selectFolder(folderId)

    fun createFolder(name: String): Boolean = folderController.createFolder(name)

    fun renameFolder(folderId: String, name: String): Boolean = folderController.renameFolder(folderId, name)

    fun deleteFolder(folderId: String) = folderController.deleteFolder(folderId)

    fun moveFolder(folderId: String, delta: Int): Boolean = folderController.moveFolder(folderId, delta)

    fun reorderFolder(folderId: String, targetIndex: Int): Boolean = folderController.reorderFolder(folderId, targetIndex)

    fun moveChatToFolder(chatId: String, folderId: String?) = folderController.moveChatToFolder(chatId, folderId)

    fun saveFolderRule(folderId: String, rule: com.maodouchat.domain.conversation.ChatFolderRule): Boolean =
        folderController.saveFolderRule(folderId, rule)

    fun toggleChatInFolder(chatId: String, folderId: String) =
        folderController.toggleChatInFolder(chatId, folderId)

    fun removeChatFromAllFolders(chatId: String) =
        folderController.removeChatFromAllFolders(chatId)
    fun markMissedCallsRead() = missedCallCoordinator.markMissedCallsRead()

    fun clearMissedCalls() = missedCallCoordinator.clearMissedCalls()

    /** Resolve local 1:1 chat id for a missed-call peer, if a conversation already exists. */
    fun findDirectChatIdForUser(userId: String): String? = missedCallCoordinator.findDirectChatIdForUser(userId)

    /** 从会话列表移除单条通话记录：同步删 Room missed_calls + 更新本地 state（弹窗即时消失）。
     * CallLogStore 已由调用方删除。 */
    fun removeMissedCallLocally(callId: String) = missedCallCoordinator.removeMissedCallLocally(callId)

    fun refreshScheduledCounts() = localProjectionCoordinator.refreshScheduledCounts()

    fun onSearchQueryChange(query: String) = localProjectionCoordinator.onSearchQueryChange(query)

    fun onTabSelected(tab: Int) = localProjectionCoordinator.onTabSelected(tab)
    fun setShowArchived(show: Boolean) = localProjectionCoordinator.setShowArchived(show)
    fun refresh() = loadCoordinator.requestLoadChats(Trigger.USER_REFRESH)

    fun refreshOnForeground() = loadCoordinator.requestLoadChats(Trigger.FOREGROUND)

    fun clearError() = localProjectionCoordinator.clearError()
    fun clearRealtimeBanner() = realtimeCoordinator.clearRealtimeBanner()
    fun clearOwnerTransferRequired() = localProjectionCoordinator.clearOwnerTransferRequired()

    fun togglePinned(chatId: String) = settingsToggleCoordinator.togglePinned(chatId)

    fun toggleNotificationsMuted(chatId: String) = settingsToggleCoordinator.toggleNotificationsMuted(chatId)

    fun toggleArchived(chatId: String) = settingsToggleCoordinator.toggleArchived(chatId)

    fun toggleMarkedUnread(chatId: String) = settingsToggleCoordinator.toggleMarkedUnread(chatId)

    /** 未读文件夹「全部已读」：本地原子清零，再为每个普通会话写入持久 v2 已读水位。
     * 乐观投影会落 Room，保证列表即时收敛且进程死亡不复活角标。 */
    fun markAllUnreadChatsRead() = unreadBatchCoordinator.markAllUnreadChatsRead()

    fun enterSelectionMode() = selectionCoordinator.enterSelectionMode()

    fun exitSelectionMode() = selectionCoordinator.exitSelectionMode()

    fun toggleSelectChat(chatId: String) = selectionCoordinator.toggleSelectChat(chatId)

    fun batchTogglePinSelected() = selectionCoordinator.batchTogglePinSelected()

    /** Batch local read projection plus one durable v2 read watermark per conversation. */
    fun batchMarkReadSelected() = unreadBatchCoordinator.batchMarkReadSelected()

    fun batchDeleteSelected() = selectionCoordinator.batchDeleteSelected()

    /** 删除聊天：退出服务端会话 + 清理本地缓存 + 从 UI 列表移除。 */
    fun deleteChat(chatId: String) = mutationCoordinator.deleteChat(chatId)
    fun removeDissolvedChat(chatId: String) = mutationCoordinator.forgetDissolvedChat(chatId)
    /** 会话列表长按菜单「清除草稿」（本地，不打开会话）。 */
    fun clearChatDraft(chatId: String) = localCleanupCoordinator.clearChatDraft(chatId)

    companion object {
        /** Same-module test / DI seam — production uses the Application constructor. */
        internal fun createForTest(
            application: Application,
            ports: ChatListPorts,
        ): ChatListViewModel = ChatListViewModel(application, ports)
    }
}
