package com.maodouchat.ui.screen.chatlist

import com.maodouchat.domain.conversation.ChatFolder
import com.maodouchat.domain.conversation.ChatFolderRule
import com.maodouchat.data.local.entity.ChatDraftEntity
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.conversation.ArchiveSuggestion
import com.maodouchat.domain.conversation.ChatDraft
import com.maodouchat.domain.conversation.ChatListVisibleChats
import com.maodouchat.domain.conversation.Receipt

data class ChatListUiState(
    val chats: List<Chat> = emptyList(),
    val searchQuery: String = "",
    val messageMatchedChatIds: Set<String> = emptySet(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    /** Non-blocking banner when realtime WS is down (cleared on Connected). */
    val realtimeBanner: String? = null,
    val ownerTransferRequiredChatId: String? = null,
    val selectedTab: Int = 0,
    val missedCalls: List<com.maodouchat.core.model.MissedCall> = emptyList(),
    val drafts: Map<String, ChatDraftEntity> = emptyMap(),
    /** 各会话待发送的本地定时消息数（chatId -> count） */
    val scheduledByChat: Map<String, Int> = emptyMap(),
    val showArchived: Boolean = false,
    /** 本地会话文件夹；null/all 表示全部 */
    val folders: List<ChatFolder> = emptyList(),
    /** 本地文件夹动态规则与排除名单（folderId -> rule） */
    val folderRules: Map<String, ChatFolderRule> = emptyMap(),
    val selectedFolderId: String? = null,
    /** 未读智能优先（本地排序，默认开） */
    val unreadPriorityEnabled: Boolean = true,
    /** 本地 PIN 锁定的会话 id */
    val lockedChatIds: Set<String> = emptySet(),
    /** 密聊会话 id（chatType=SECRET，双方同步的独立 1:1） */
    val secretChatIds: Set<String> = emptySet(),
    /** 从列表发起密聊成功后打开新会话 */
    val createdSecretChatId: String? = null,
    /** 正在删除中的会话 id，防止双击删除并发重复清理本地数据 */
    val deletingChatIds: Set<String> = emptySet(),
    /** 服务端活跃公告（未读 + 生效窗口内，已按优先级排序） */
    val activeAnnouncements: List<com.maodouchat.domain.conversation.AnnouncementData> = emptyList(),
    /** 智能归档建议（纯本地启发式；采纳走现有归档流程） */
    val archiveSuggestions: List<ArchiveSuggestion> = emptyList(),
    /** 对端正在输入（chatId -> userId，3s 过期） */
    val typingByChat: Map<String, String> = emptyMap(),
    /** 身份密钥已变更（CHANGED）的对端 userId（本地 identity_trust 聚合，会话列表警告）。 */
    val identityChangedUserIds: Set<String> = emptySet(),
    /** 多选模式（批量置顶/已读/删除，对标 TG/微信会话列表长按多选） */
    val selectionMode: Boolean = false,
    /** 多选模式下已勾选的会话 id */
    val selectedChatIds: Set<String> = emptySet(),
    /** 本机最近一条可见消息的回执（chatId → 自己发出时才有）。不进 Room schema。 */
    val receiptsByChat: Map<String, Receipt> = emptyMap(),
    /** 当前登录用户 id：搜索参与者时排除自己，避免“搜自己名字命中所有会话”。 */
    val currentUserId: String = "",
) {
    /**
     * 过滤+排序结果每次 state 实例只算一次。
     *
     * 这里原来写成 `get()` 计算属性，一次组合里被读 4 次
     * （ChatListScaffoldChrome.kt:76 / ChatListContent.kt:293/354 /
     * ChatListSearchModeOverlay.kt:171），每次都重跑全量 filter + 搜索匹配 +
     * sortedWith。state 是 data class 的不可变快照，字段不变结果就不变，
     * 所以缓存到实例上既省掉重复计算，又不会读到过期数据。
     */
    private val cachedFilteredChats: List<Chat> by lazy(LazyThreadSafetyMode.NONE) {
        ChatListVisibleChats.filterVisibleChats(
            chats = chats,
            showArchived = showArchived,
            selectedFolderId = selectedFolderId,
            folders = folders,
            secretChatIds = secretChatIds,
            lockedChatIds = lockedChatIds,
            searchQuery = searchQuery,
            messageMatchedChatIds = messageMatchedChatIds,
            drafts = drafts.mapValues { (_, draft) -> ChatDraft(draft.chatId, draft.text, draft.updatedAt) },
            unreadPriorityEnabled = unreadPriorityEnabled,
            currentUserId = currentUserId,
            folderRules = folderRules,
        )
    }

    val filteredChats: List<Chat>
        get() = cachedFilteredChats

    /**
     * 文件夹 chip 的未读数：一次遍历算完所有 chip。
     *
     * 改前每个 chip 调一次 `unreadInFolder`，每个都重新 `filter`+`map` 全量会话；
     * 一个 chip 组（未读/群/私聊/密聊/锁定 + N 个自定义文件夹）就是 8+ 遍扫描，
     * 而 `ChatFolderStrip` 的 lambda 每次重组都会重跑。这里与 `filteredChats`
     * 一样缓存到 state 实例上，一次组合只算一次。
     */
    private val cachedFolderUnreadCounts: ChatListVisibleChats.FolderUnreadCounts
        by lazy(LazyThreadSafetyMode.NONE) {
            ChatListVisibleChats.folderUnreadCounts(
                chats = chats,
                folders = folders,
                secretChatIds = secretChatIds,
                lockedChatIds = lockedChatIds,
                folderRules = folderRules,
                currentUserId = currentUserId,
            )
        }

    val unreadChatCount: Int
        get() = ChatListVisibleChats.unreadChatCount(chats)

    /**
     * 归档会话数：会话列表顶部的「已归档」入口用。
     *
     * 改前这个计数写在 `LazyColumn` 的内容 lambda 里（`state.chats.count { it.archived }`），
     * 那个 lambda 每次列表重组都会重新执行，于是每次都对全部会话扫一遍。和
     * `filteredChats`/`folderUnreadCounts` 一样缓存到 state 实例上，一次组合只算一次。
     */
    private val cachedArchivedChatCount: Int by lazy(LazyThreadSafetyMode.NONE) {
        chats.count { it.archived }
    }

    val archivedChatCount: Int
        get() = cachedArchivedChatCount

    val showUnreadPriorityHint: Boolean
        get() = ChatListVisibleChats.showUnreadPriorityHint(unreadPriorityEnabled, chats, searchQuery)

    fun unreadInFolder(folderId: String): Int =
        cachedFolderUnreadCounts.forFolder(folderId)
}
