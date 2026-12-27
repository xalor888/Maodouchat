package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.conversation.ChatListIdentityChangePolicy
import com.maodouchat.domain.conversation.ChatListLayoutMode
import com.maodouchat.ui.component.SwipeableChatItem
import com.maodouchat.ui.theme.MotionSettings
import com.maodouchat.util.ChatListLeftSwipeAction
import com.maodouchat.util.ChatListLayoutPreferences
import com.maodouchat.util.ChatListSwipePreferences

/**
 * 会话列表左滑动作来源：读本地偏好（按账号隔离），设置页改完回列表立即生效。
 */
@Composable
internal fun rememberLeftSwipeAction(): ChatListLeftSwipeAction {
    val stored by ChatListSwipePreferences.leftSwipeAction.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        ChatListSwipePreferences.getLeftSwipeAction(context)
    }
    return stored ?: ChatListLeftSwipeAction.DEFAULT
}

@Composable
internal fun rememberChatListLayoutMode(): ChatListLayoutMode {
    val stored by ChatListLayoutPreferences.layoutMode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        ChatListLayoutPreferences.getLayoutMode(context)
    }
    return stored ?: ChatListLayoutMode.DEFAULT
}

/**
 * 单条会话行：滑动动作 + 行内容。从 `ChatListContent.kt` 搬出（第 15 轮），
 * 让列表主体只保留布局与分页逻辑。
 */
@Composable
internal fun LazyItemScope.ChatListSwipeRow(
    chat: Chat,
    state: ChatListUiState,
    viewModel: ChatListViewModel,
    isUnread: Boolean,
    leftSwipeAction: ChatListLeftSwipeAction,
    layoutMode: ChatListLayoutMode = ChatListLayoutMode.DEFAULT,
    openedSwipeChatId: String?,
    onOpenStateChange: (Boolean, String) -> Unit,
    onMoveToFolder: () -> Unit,
    motion: MotionSettings,
    onChatClick: (String) -> Unit,
    onMenuChatChange: (Chat) -> Unit,
) {
    SwipeableChatItem(
        isPinned = chat.pinnedAt > 0,
        isMuted = chat.notificationsMuted,
        isArchived = chat.archived,
        isUnread = isUnread,
        onPin = { viewModel.togglePinned(chat.id) },
        onToggleRead = { viewModel.toggleMarkedUnread(chat.id) },
        onMute = { viewModel.toggleNotificationsMuted(chat.id) },
        onArchive = { viewModel.toggleArchived(chat.id) },
        onDelete = { viewModel.deleteChat(chat.id) },
        onMoveToFolder = onMoveToFolder,
        leftSwipeAction = leftSwipeAction,
        isOpened = openedSwipeChatId == chat.id,
        onOpenStateChange = { open -> onOpenStateChange(open, chat.id) },
        swipeEnabled = !state.selectionMode,
        modifier = Modifier.animateItem(
            fadeInSpec = motion.listItemFadeInSpec(),
            fadeOutSpec = motion.listItemFadeOutSpec(),
            placementSpec = motion.listItemPlacementSpec()
        )
    ) {
        ChatListItem(
            chat = chat,
            draft = state.drafts[chat.id],
            typingUserId = state.typingByChat[chat.id],
            scheduledCount = state.scheduledByChat[chat.id] ?: 0,
            searchQuery = state.searchQuery,
            isLocked = chat.id in state.lockedChatIds,
            isSecret = chat.id in state.secretChatIds,
            identityChanged = ChatListIdentityChangePolicy.isPeerIdentityChanged(
                chat = chat,
                ownerUserId = state.currentUserId,
                identityChangedUserIds = state.identityChangedUserIds,
            ),
            isDeleting = chat.id in state.deletingChatIds,
            isSelecting = state.selectionMode,
            isSelected = chat.id in state.selectedChatIds,
            receipt = state.receiptsByChat[chat.id],
            layoutMode = layoutMode,
            onClick = {
                if (state.selectionMode) viewModel.toggleSelectChat(chat.id)
                else onChatClick(chat.id)
            },
            onLongClick = {
                if (state.selectionMode) viewModel.toggleSelectChat(chat.id)
                else onMenuChatChange(chat)
            },
            onBadgeClick = { viewModel.toggleMarkedUnread(chat.id) }
        )
    }
}
