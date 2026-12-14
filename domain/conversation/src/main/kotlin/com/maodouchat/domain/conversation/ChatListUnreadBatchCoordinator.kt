package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatSettingsResponse
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.UpdateChatSettingsRequest
import com.maodouchat.core.session.OwnerSessionSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 会话列表批量已读（ChatList 瘦身：全部已读 / 多选已读）。
 *
 * 乐观 UI 归零 → Room 投影 → tray 清理 → 服务端 markedUnread=false → 普通会话 durable v2 read watermark。
 * 会话列表状态经端口读写，`ChatListUiState` 仍在 app 侧；登录态判断走 `hasSession` 端口。
 * 密聊只清本地角标，不发已读回执。
 */
class ChatListUnreadBatchCoordinator(
    private val scope: CoroutineScope,
    private val getChats: () -> List<Chat>,
    private val updateChats: ((List<Chat>) -> List<Chat>) -> Unit,
    private val getSelectedChatIds: () -> Set<String>,
    private val ownerUserId: () -> String,
    private val ownerSession: (ownerUserId: String) -> OwnerSessionSnapshot,
    private val isOwnerSessionCurrent: (OwnerSessionSnapshot) -> Boolean,
    private val withOwnerRoomWrite: suspend (OwnerSessionSnapshot, suspend () -> Unit) -> Boolean,
    private val getCachedChat: suspend (chatId: String) -> Chat?,
    private val cacheChats: suspend (List<Chat>) -> Unit,
    private val getLatestIncomingMessage: suspend (chatId: String, ownerUserId: String) -> Message?,
    private val enqueueReadReceipt: suspend (
        conversationId: String,
        throughMessageId: String,
        groupRevision: Long?,
    ) -> Unit,
    private val cancelMessageNotification: (chatId: String) -> Unit,
    private val hasSession: () -> Boolean,
    private val updateChatSettingsRemote: suspend (
        chatId: String,
        request: UpdateChatSettingsRequest,
    ) -> Result<ChatSettingsResponse>,
    private val logWarning: (String, Throwable?) -> Unit,
) {
    /** Failed `markedUnread=false` syncs from the current owner, retried by the next batch. */
    private var pendingServerClearOwnerUserId: String? = null
    private val pendingServerClearChatIds = mutableSetOf<String>()

    /**
     * 未读文件夹「全部已读」：本地原子清零，再为每个普通会话写入持久 v2 已读水位。
     * 乐观投影会落 Room，保证列表即时收敛且进程死亡不复活角标。
     */
    fun markAllUnreadChatsRead() {
        val chats = getChats()
        markReadBatch(
            chatIds = chats.map { it.id }.toSet(),
            excludeArchived = true,
        )
    }

    /** Batch local read projection plus one durable v2 read watermark per conversation. */
    fun batchMarkReadSelected() {
        val selected = getSelectedChatIds()
        if (selected.isEmpty()) return
        markReadBatch(chatIds = selected, excludeArchived = false)
    }

    private fun markReadBatch(chatIds: Set<String>, excludeArchived: Boolean) {
        val owner = ownerUserId()
        if (owner.isBlank() || chatIds.isEmpty()) return
        if (pendingServerClearOwnerUserId != owner) {
            pendingServerClearOwnerUserId = owner
            pendingServerClearChatIds.clear()
        }
        val currentChats = getChats()
        pendingServerClearChatIds.retainAll(currentChats.mapTo(HashSet()) { it.id })
        val targets = selectUnreadBatchTargets(
            currentChats,
            chatIds,
            excludeArchived = excludeArchived,
        )
        val pendingTargets = currentChats.filter { chat ->
            chat.id in pendingServerClearChatIds &&
                chat.id in chatIds &&
                (!excludeArchived || !chat.archived)
        }
        val toRead = (targets.ordinary + targets.secret + pendingTargets).distinctBy { it.id }
        if (toRead.isEmpty()) return
        val ordinary = targets.ordinary
        val session = ownerSession(owner)
        val allReadIds = toRead.map { it.id }.toSet()
        updateChats { zeroChatsUnread(it, allReadIds) }
        scope.launch {
            toRead.forEach { chat ->
                if (!isOwnerSessionCurrent(session)) return@launch
                // 这里读令牌**只是**为了判断「还在不在登录态」（读到的值从未被使用），
                // 所以用会话层的判断而不是取凭据（G332）。
                if (!hasSession()) return@launch
                try {
                    withOwnerRoomWrite(session) {
                        val cached = getCachedChat(chat.id)
                        val zeroed = cached?.copy(unreadCount = 0, markedUnread = false)
                            ?: chat.copy(unreadCount = 0, markedUnread = false)
                        if (cached == null || cached.unreadCount != 0 || cached.markedUnread) {
                            cacheChats(listOf(zeroed))
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // 本地已读缓存失败不阻塞后续清理，但至少留痕。
                    logWarning("cacheChats failed for ${chat.id}", error)
                }
                // 已读后清理该会话的 tray 通知（与聊天页进入后的行为一致）
                runCatching { cancelMessageNotification(chat.id) }
            }
            toRead.forEach { chat ->
                if (!isOwnerSessionCurrent(session) || !hasSession()) return@launch
                val optimistic = bumpOptimisticSettingsClock(
                    chat.copy(unreadCount = 0, markedUnread = false),
                    System.currentTimeMillis(),
                )
                updateChatSettingsRemote(
                    chat.id,
                    UpdateChatSettingsRequest(markedUnread = false),
                ).fold(
                    onSuccess = { settings ->
                        pendingServerClearChatIds.remove(chat.id)
                        if (!isOwnerSessionCurrent(session)) return@fold
                        val confirmed = applyConfirmedSettings(optimistic, settings)
                        try {
                            withOwnerRoomWrite(session) {
                                cacheChats(listOf(confirmed))
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            logWarning("batch mark read settings cache failed for ${chat.id}", error)
                        }
                        updateChats { chats ->
                            chats.map { current ->
                                if (current.id == chat.id) {
                                    current.copy(
                                        unreadCount = 0,
                                        markedUnread = confirmed.markedUnread,
                                        pinnedAt = confirmed.pinnedAt,
                                        notificationsMuted = confirmed.notificationsMuted,
                                        archived = confirmed.archived,
                                        settingsUpdatedAt = confirmed.settingsUpdatedAt,
                                    )
                                } else {
                                    current
                                }
                            }
                        }
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        pendingServerClearChatIds.add(chat.id)
                        if (isOwnerSessionCurrent(session)) {
                            logWarning("batch mark read settings sync failed for ${chat.id}", error)
                        }
                    },
                )
            }
            if (ordinary.isNotEmpty() && isOwnerSessionCurrent(session)) {
                ordinary.forEach { chat ->
                    val boundary = getLatestIncomingMessage(chat.id, owner) ?: return@forEach
                    enqueueReadReceipt(
                        chat.id,
                        boundary.id,
                        chat.memberRevision.takeIf { chat.isGroup },
                    )
                }
            }
        }
    }
}
