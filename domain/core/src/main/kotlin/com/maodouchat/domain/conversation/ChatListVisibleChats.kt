package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User

// 会话列表可见会话的纯决策：文件夹过滤 + 搜索 + 置顶/未读优先排序；草稿用纯模型 ChatDraft。
object ChatListVisibleChats {

    /**
     * 一次遍历算出所有文件夹 chip 的未读数。
     *
     * 改前 `ChatListContent` 给每个 chip 传 `unreadInFolder(id)`：每 chip 内部至少
     * 两次 `filter`+`map`（组/私聊/密聊/锁定），再加自定义文件夹的 `associate`，
     * 一次组合要扫 8+ 遍全量会话，而 `ChatFolderStrip` 的 lambda 在每次重组时都会重跑。
     *
     * 这里统一走单遍：结果与逐个调用 `unreadInFolder` 逐字一致（由测试钉住）。
     */
    class FolderUnreadCounts(
        val unread: Int,
        val groups: Int,
        val direct: Int,
        val secret: Int,
        val locked: Int,
        private val customByFolderId: Map<String, Int>,
    ) {
        /** 系统文件夹返回预统计值，自定义文件夹查表，未知 id 为 0。 */
        fun forFolder(folderId: String): Int = when (folderId) {
            ChatFolderPolicy.SYSTEM_UNREAD_ID -> unread
            ChatFolderPolicy.SYSTEM_GROUPS_ID -> groups
            ChatFolderPolicy.SYSTEM_DIRECT_ID -> direct
            ChatFolderPolicy.SYSTEM_SECRET_ID -> secret
            ChatFolderPolicy.SYSTEM_LOCKED_ID -> locked
            else -> customByFolderId[folderId] ?: 0
        }
    }

    fun folderUnreadCounts(
        chats: List<Chat>,
        folders: List<ChatFolder>,
        secretChatIds: Set<String>,
        lockedChatIds: Set<String>,
        folderRules: Map<String, ChatFolderRule> = emptyMap(),
        currentUserId: String = "",
    ): FolderUnreadCounts {
        var unreadChats = 0
        var groups = 0
        var direct = 0
        var secret = 0
        var locked = 0
        val unreadByChatId = HashMap<String, Int>(chats.size * 2)
        val ruleFolders = if (folderRules.isEmpty()) emptyList() else folders.filter {
            folderRules[it.id]?.isEmpty == false
        }
        val ruleManualIds = ruleFolders.associate { it.id to it.chatIds.toSet() }
        val ruleUnreadByFolderId = HashMap<String, Int>(ruleFolders.size * 2)
        for (chat in chats) {
            if (!chat.isSecret) unreadByChatId[chat.id] = chat.unreadCount
            val hasUnread = ChatFolderPolicy.isUnreadChat(chat.unreadCount, chat.markedUnread)
            if (!chat.archived && !chat.isSecret && hasUnread) unreadChats++
            if (!chat.archived && chat.isGroup && hasUnread) groups++
            if (!chat.archived && !chat.isGroup && !chat.isSecret && hasUnread) direct++
            if (!chat.archived && (chat.isSecret || chat.id in secretChatIds) && hasUnread) secret++
            if (!chat.archived && chat.id in lockedChatIds && !chat.isSecret && hasUnread) locked++
            if (ruleFolders.isNotEmpty() && !chat.archived && !chat.isSecret && chat.id !in secretChatIds && chat.unreadCount > 0) {
                for (folder in ruleFolders) {
                    val rule = folderRules[folder.id]
                    if (ChatFolderRulePolicy.includesChat(
                            folder = folder,
                            rule = rule,
                            chat = chat,
                            secretChatIds = secretChatIds,
                            currentUserId = currentUserId,
                            manualChatIds = ruleManualIds[folder.id],
                        )
                    ) {
                        ruleUnreadByFolderId[folder.id] = (ruleUnreadByFolderId[folder.id] ?: 0) + chat.unreadCount
                    }
                }
            }
        }
        val custom = folders.associate { folder ->
            val rule = folderRules[folder.id]
            val count = if (rule == null || rule.isEmpty) {
                ChatFolderPolicy.unreadInFolder(folder, unreadByChatId)
            } else {
                ruleUnreadByFolderId[folder.id] ?: 0
            }
            folder.id to count
        }
        return FolderUnreadCounts(
            unread = unreadChats,
            groups = groups,
            direct = direct,
            secret = secret,
            locked = locked,
            customByFolderId = custom,
        )
    }

    fun filterVisibleChats(
        chats: List<Chat>,
        showArchived: Boolean,
        selectedFolderId: String?,
        folders: List<ChatFolder>,
        secretChatIds: Set<String>,
        lockedChatIds: Set<String>,
        searchQuery: String,
        messageMatchedChatIds: Set<String>,
        drafts: Map<String, ChatDraft>,
        unreadPriorityEnabled: Boolean,
        currentUserId: String = "",
        folderRules: Map<String, ChatFolderRule> = emptyMap(),
    ): List<Chat> {
        val visible = chats.filter { it.archived == showArchived }
        val folderFiltered = when {
            selectedFolderId.isNullOrBlank() ->
                visible.filter { !SecretChatDisplayPolicy.excludeFromAllChats(it.isSecret) }
            selectedFolderId == ChatFolderPolicy.SYSTEM_GROUPS_ID ->
                visible.filter { it.isGroup }
            selectedFolderId == ChatFolderPolicy.SYSTEM_DIRECT_ID ->
                visible.filter { !it.isGroup && !it.isSecret }
            selectedFolderId == ChatFolderPolicy.SYSTEM_UNREAD_ID ->
                visible.filter {
                    !it.isSecret &&
                        ChatFolderPolicy.isUnreadChat(it.unreadCount, it.markedUnread)
                }
            selectedFolderId == ChatFolderPolicy.SYSTEM_SECRET_ID ->
                visible.filter { it.isSecret || it.id in secretChatIds }
            selectedFolderId == ChatFolderPolicy.SYSTEM_LOCKED_ID ->
                visible.filter { it.id in lockedChatIds && !it.isSecret }
            else -> {
                val folder = folders.firstOrNull { it.id == selectedFolderId }
                if (folder == null) visible.filter { !it.isSecret }
                else {
                    val rule = folderRules[folder.id]
                    val ids = folder.chatIds.toSet()
                    if (rule == null || rule.isEmpty) {
                        visible.filter { it.id in ids && !it.isSecret }
                    } else {
                        visible.filter { chat ->
                            ChatFolderRulePolicy.includesChat(
                                folder = folder,
                                rule = rule,
                                chat = chat,
                                secretChatIds = secretChatIds,
                                currentUserId = currentUserId,
                                manualChatIds = ids,
                            )
                        }
                    }
                }
            }
        }
        val matched = if (searchQuery.isBlank()) folderFiltered else folderFiltered.filter { chat ->
            val secretChat = chat.isSecret || chat.id in secretChatIds
            // 参与者匹配必须排除自己，否则搜自己的名字会命中所有会话。
            val participantsExceptSelf = chat.participants.filterNot { it.id == currentUserId }
            fun User.matchesName(query: String): Boolean =
                displayName.contains(query, ignoreCase = true) ||
                    name.contains(query, ignoreCase = true) ||
                    (nickname?.contains(query, ignoreCase = true) == true)

            // 标题优先取群名，否则取第一个非自己的参与者；participants[0] 是自己时也不能用自己顶上。
            val title = chat.groupName?.takeIf { it.isNotBlank() }
                ?: participantsExceptSelf.firstOrNull()?.displayName
                ?: ""
            val nameHit = title.contains(searchQuery, ignoreCase = true) ||
                participantsExceptSelf.any { it.matchesName(searchQuery) }
            if (secretChat) {
                // 密聊只允许标题/昵称命中；正文、草稿、FTS 索引与未脱敏邮箱一律不得参与匹配。
                return@filter nameHit
            }
            val publicNameHit = nameHit ||
                participantsExceptSelf.any { it.email.contains(searchQuery, ignoreCase = true) }
            // PIN-locked chats: match by title/participants only; hide body/draft hits.
            if (chat.id in lockedChatIds) return@filter publicNameHit
            publicNameHit ||
                chat.lastMessage.contains(searchQuery, ignoreCase = true) ||
                drafts[chat.id]?.text?.contains(searchQuery, ignoreCase = true) == true ||
                chat.id in messageMatchedChatIds
        }
        return matched.sortedWith(
            compareByDescending<Chat> { it.pinnedAt > 0 }
                .thenByDescending { it.pinnedAt }
                .thenByDescending { chat ->
                    if (unreadPriorityEnabled) {
                        UnreadPriorityPolicy.activityScore(
                            lastMessageTime = chat.lastMessageTime,
                            draftUpdatedAt = drafts[chat.id]?.updatedAt ?: 0L,
                            unreadCount = chat.unreadCount,
                            markedUnread = chat.markedUnread,
                            muted = chat.notificationsMuted
                        )
                    } else {
                        maxOf(chat.lastMessageTime, drafts[chat.id]?.updatedAt ?: 0L)
                    }
                }
                // 时间相近时静音会话排后面（微信式；仅在未读优先关闭时生效）
                .thenBy { if (!unreadPriorityEnabled && it.notificationsMuted) 1 else 0 }
        )
    }

    // 未读会话数：已归档与密聊不计入。
    fun unreadChatCount(chats: List<Chat>): Int =
        UnreadPriorityPolicy.countUnreadChats(
            unreadCounts = chats.filter { !it.archived && !it.isSecret }.map { it.unreadCount },
            markedUnreadFlags = chats.filter { !it.archived && !it.isSecret }.map { it.markedUnread }
        )

    fun showUnreadPriorityHint(
        unreadPriorityEnabled: Boolean,
        chats: List<Chat>,
        searchQuery: String
    ): Boolean =
        UnreadPriorityPolicy.shouldShowHint(
            enabled = unreadPriorityEnabled,
            totalUnreadChats = unreadChatCount(chats),
            isSearching = searchQuery.isNotBlank()
        )

    fun unreadInFolder(
        chats: List<Chat>,
        folders: List<ChatFolder>,
        secretChatIds: Set<String>,
        lockedChatIds: Set<String>,
        folderId: String,
        folderRules: Map<String, ChatFolderRule> = emptyMap(),
        currentUserId: String = "",
    ): Int {
        if (folderId == ChatFolderPolicy.SYSTEM_GROUPS_ID) {
            return UnreadPriorityPolicy.countUnreadChats(
                unreadCounts = chats.filter { !it.archived && it.isGroup }.map { it.unreadCount },
                markedUnreadFlags = chats.filter { !it.archived && it.isGroup }.map { it.markedUnread }
            )
        }
        if (folderId == ChatFolderPolicy.SYSTEM_DIRECT_ID) {
            return UnreadPriorityPolicy.countUnreadChats(
                unreadCounts = chats.filter { !it.archived && !it.isGroup && !it.isSecret }.map { it.unreadCount },
                markedUnreadFlags = chats.filter { !it.archived && !it.isGroup && !it.isSecret }.map { it.markedUnread }
            )
        }
        if (folderId == ChatFolderPolicy.SYSTEM_UNREAD_ID) {
            return unreadChatCount(chats)
        }
        if (folderId == ChatFolderPolicy.SYSTEM_SECRET_ID) {
            val secretVisible = chats.filter { !it.archived && (it.isSecret || it.id in secretChatIds) }
            return UnreadPriorityPolicy.countUnreadChats(
                unreadCounts = secretVisible.map { it.unreadCount },
                markedUnreadFlags = secretVisible.map { it.markedUnread }
            )
        }
        if (folderId == ChatFolderPolicy.SYSTEM_LOCKED_ID) {
            val lockedVisible = chats.filter { !it.archived && it.id in lockedChatIds && !it.isSecret }
            return UnreadPriorityPolicy.countUnreadChats(
                unreadCounts = lockedVisible.map { it.unreadCount },
                markedUnreadFlags = lockedVisible.map { it.markedUnread }
            )
        }
        val folder = folders.firstOrNull { it.id == folderId } ?: return 0
        val rule = folderRules[folder.id]
        if (rule == null || rule.isEmpty) {
            val unreadMap = chats.filter { !it.isSecret }.associate { it.id to it.unreadCount }
            return ChatFolderPolicy.unreadInFolder(folder, unreadMap)
        }
        val manualIds = folder.chatIds.toSet()
        var total = 0
        for (chat in chats) {
            if (!chat.archived && !chat.isSecret && chat.id !in secretChatIds && chat.unreadCount > 0 &&
                ChatFolderRulePolicy.includesChat(
                    folder = folder,
                    rule = rule,
                    chat = chat,
                    secretChatIds = secretChatIds,
                    currentUserId = currentUserId,
                    manualChatIds = manualIds,
                )
            ) {
                total += chat.unreadCount
            }
        }
        return total
    }
}
