package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.ScheduledMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 会话列表本地投影（草稿 / 回执 / 锁定密聊 / 消息搜索）。
 *
 * 端口化：列表状态经 getChats/chatsFlow 与各 update 端口读写，草稿走纯模型
 * ChatDraft（Room 实体在 app 侧调用点映射），会话门禁、文案与日志走端口。
 */
class ChatListLocalProjectionCoordinator(
    private val scope: CoroutineScope,
    private val getChats: () -> List<Chat>,
    private val chatsFlow: Flow<List<Chat>>,
    private val getIdentityChangedUserIds: () -> Set<String>,
    private val updateIdentityChangedUserIds: (Set<String>) -> Unit,
    private val updateLockedChatIds: (Set<String>) -> Unit,
    private val updateSecretChatIds: (Set<String>) -> Unit,
    private val updateScheduledByChat: (Map<String, Int>) -> Unit,
    private val updateSelectedTab: (Int) -> Unit,
    private val updateShowArchived: (Boolean) -> Unit,
    private val updateErrorMessage: (String?) -> Unit,
    private val updateOwnerTransferRequiredChatId: (String?) -> Unit,
    private val getSearchQuery: () -> String,
    private val updateSearchQuery: (String) -> Unit,
    private val updateMessageMatchedChatIds: (Set<String>) -> Unit,
    private val updateDrafts: (Map<String, ChatDraft>) -> Unit,
    private val updateReceiptsByChat: (Map<String, Receipt>) -> Unit,
    private val ownerUserId: () -> String,
    private val observeDraftsForOwner: (ownerUserId: String) -> Flow<List<ChatDraft>>,
    private val getRecentMessages: suspend (chatId: String, limit: Int) -> List<Message>,
    private val listLockedChatIds: suspend () -> Set<String>,
    private val searchChatIdsByMessageContent: suspend (escaped: String) -> List<String>,
    private val listSecretChatIds: suspend () -> Set<String>,
    private val trustChangedRemoteIds: suspend (ownerUserId: String, remoteIds: Set<String>) -> Set<String>,
    private val searchFailedText: () -> String,
    private val logWarning: (String, Throwable?) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val searchDebounceMs: Long = LIST_MESSAGE_SEARCH_DEBOUNCE_MS,
    private val searchMaxLength: Int = LIST_SEARCH_MAX_LENGTH,
    private val listScheduled: () -> List<ScheduledMessage> = { emptyList() },
    private val now: () -> Long = System::currentTimeMillis,
    private val receiptSweepIntervalMs: Long = RECEIPT_SWEEP_INTERVAL_MS,
) {
    private var messageSearchJob: Job? = null

    /** 已读回执缓存：只保存「最后一条消息时间 + 推导出的回执」，避免每条会话每帧都查库。 */
    private class ReceiptCacheEntry(
        val lastMessageTime: Long,
        val receipt: Receipt?,
    )

    fun start() {
        observeDrafts()
        observeReceipts()
    }

    /** 1.165：扫描本地 identity_trust，标记身份密钥已变更（CHANGED）的对端用户（纯本地，无网络请求）。 */
    fun refreshIdentityWarnings() {
        val owner = ownerUserId()
        if (owner.isBlank() || owner == "me") return
        val remoteIds = getChats()
            .filter { !it.isGroup }
            .mapNotNull { chat -> chat.participants.firstOrNull { it.id != owner }?.id }
            .toSet()
        if (remoteIds.isEmpty()) {
            // 没有可核验的私聊对端时必须清空陈旧告警（例如全部会话被删除后）。
            if (getIdentityChangedUserIds().isNotEmpty()) updateIdentityChangedUserIds(emptySet())
            return
        }
        scope.launch(ioDispatcher) {
            val changed = try {
                trustChangedRemoteIds(owner, remoteIds)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptySet()
            }
            if (ownerUserId() != owner) return@launch
            if (changed != getIdentityChangedUserIds()) {
                updateIdentityChangedUserIds(changed)
            }
        }
    }

    fun refreshLockedChats() {
        val owner = ownerUserId()
        if (owner.isBlank()) return
        scope.launch(ioDispatcher) {
            val ids = try {
                listLockedChatIds()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptySet()
            }
            if (ownerUserId() != owner) return@launch
            updateLockedChatIds(ids)
        }
    }

    fun refreshSecretChats() {
        val owner = ownerUserId()
        if (owner.isBlank()) return
        scope.launch(ioDispatcher) {
            val ids = getChats().filter { it.isSecret }.map { it.id }.toSet()
            if (ownerUserId() != owner) return@launch
            updateSecretChatIds(ids)
        }
    }

    /** 1.146：刷新各会话待发送定时消息数（本地 prefs store，非流式 → 按需刷新）。 */
    fun refreshScheduledCounts() {
        val owner = ownerUserId()
        // listScheduled 在 app 侧是同步阻塞 DAO（runBlocking），不能留在调用线程（列表主线程）上。
        scope.launch(ioDispatcher) {
            val counts = try {
                listScheduled()
                    .groupingBy { it.chatId }
                    .eachCount()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyMap()
            }
            if (ownerUserId() != owner) return@launch
            updateScheduledByChat(counts)
        }
    }

    fun onTabSelected(tab: Int) { updateSelectedTab(tab) }

    fun setShowArchived(show: Boolean) { updateShowArchived(show) }

    fun clearError() { updateErrorMessage(null) }

    fun clearOwnerTransferRequired() { updateOwnerTransferRequiredChatId(null) }

    fun onSearchQueryChange(query: String) {
        // 8.52 UX：列表搜索框长度上限（对齐其它搜索框，防超长 LIKE 查询）
        val clipped = if (query.length > searchMaxLength) query.take(searchMaxLength) else query
        updateSearchQuery(clipped)
        messageSearchJob?.cancel()
        if (clipped.isBlank() || clipped.length < 2) {
            updateMessageMatchedChatIds(emptySet())
            return
        }
        // Debounce + single-flight: rapid typing must not apply a slower older LIKE result.
        messageSearchJob = scope.launch {
            delay(searchDebounceMs)
            val searchOwnerUserId = ownerUserId()
            if (searchOwnerUserId.isBlank()) {
                updateMessageMatchedChatIds(emptySet())
                return@launch
            }
            // 9.156：转义与陈旧比对统一使用 clipped
            val escaped = LikeQueryPolicy.escapeForContains(clipped)
            if (escaped.isBlank()) {
                updateMessageMatchedChatIds(emptySet())
                return@launch
            }
            try {
                val matchedIds = withContext(ioDispatcher) {
                    val locked = listLockedChatIds()
                    val secret = listSecretChatIds()
                    searchChatIdsByMessageContent(escaped)
                        .filterNot { it in locked || it in secret }
                }
                // Drop if user kept typing past this snapshot or account switched mid-search.
                if (getSearchQuery() != clipped) return@launch
                if (ownerUserId() != searchOwnerUserId) return@launch
                updateMessageMatchedChatIds(matchedIds.toSet())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (getSearchQuery() != clipped) return@launch
                if (ownerUserId() != searchOwnerUserId) return@launch
                logWarning("list message search failed", error)
                updateMessageMatchedChatIds(emptySet())
                updateErrorMessage(searchFailedText())
            }
        }
    }

    private fun observeDrafts() {
        val owner = ownerUserId()
        if (owner.isBlank()) return
        scope.launch {
            observeDraftsForOwner(owner).collect { drafts ->
                // Drop if process-local session switched while Flow was still open.
                if (ownerUserId() != owner) return@collect
                updateDrafts(drafts.associateBy(ChatDraft::chatId))
            }
        }
    }

    /** Telegram ticks: latest local message per chat, no schema change. */
    private fun observeReceipts() {
        val owner = ownerUserId()
        if (owner.isBlank()) return
        scope.launch(ioDispatcher) {
            val cache = mutableMapOf<String, ReceiptCacheEntry>()
            var lastSweepAt = Long.MIN_VALUE
            chatsFlow
                .map { chats -> chats.map { it.id } to chats.map { it.lastMessageTime } }
                .distinctUntilChanged()
                .collect { (chatIds, lastMessageTimes) ->
                    if (ownerUserId() != owner) return@collect
                    val chatsById = getChats().associateBy { it.id }
                    val currentMs = now()
                    // 聚合策略：只有「最后一条消息时间变了」的会话才重查；其余复用缓存。
                    // 状态可能只变（SENT→READ）而不推进 lastMessageTime，所以按固定窗口做一次全量校正。
                    val sweepAll = lastSweepAt == Long.MIN_VALUE ||
                        currentMs - lastSweepAt >= receiptSweepIntervalMs
                    if (sweepAll) lastSweepAt = currentMs
                    cache.keys.retainAll(chatIds.toHashSet())
                    val receipts = LinkedHashMap<String, Receipt>(chatIds.size)
                    chatIds.forEachIndexed { index, chatId ->
                        val lastMessageTime = lastMessageTimes[index]
                        val cached = cache[chatId]
                        val entry = if (sweepAll || cached == null || cached.lastMessageTime != lastMessageTime) {
                            queryReceiptEntry(
                                currentUserId = owner,
                                chatId = chatId,
                                lastMessageTime = lastMessageTime,
                                isGroup = chatsById[chatId]?.isGroup == true,
                            )
                        } else {
                            cached
                        }
                        cache[chatId] = entry
                        entry.receipt?.let { receipts[chatId] = it }
                    }
                    if (ownerUserId() != owner) return@collect
                    updateReceiptsByChat(receipts)
                }
        }
    }

    private suspend fun queryReceiptEntry(
        currentUserId: String,
        chatId: String,
        lastMessageTime: Long,
        isGroup: Boolean,
    ): ReceiptCacheEntry {
        val latest = try {
            getRecentMessages(chatId, 1).firstOrNull()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 查询失败不缓存时间戳：下一次 chatsFlow 发射会重试该会话。
            return ReceiptCacheEntry(lastMessageTime = Long.MIN_VALUE, receipt = null)
        }
        return ReceiptCacheEntry(
            lastMessageTime = lastMessageTime,
            receipt = ChatListReceiptPolicy.fromLatest(
                senderId = latest?.senderId,
                status = latest?.status,
                isHidden = latest?.type?.isHidden == true,
                currentUserId = currentUserId,
                isGroup = isGroup,
            ),
        )
    }

    companion object {
        const val LIST_MESSAGE_SEARCH_DEBOUNCE_MS: Long = 250L
        const val LIST_SEARCH_MAX_LENGTH: Int = 200
        const val RECEIPT_SWEEP_INTERVAL_MS: Long = 5_000L
    }
}
