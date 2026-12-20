package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.domain.conversation.ChatListEmptyKind
import com.maodouchat.domain.conversation.ChatListEmptyStatePolicy
import com.maodouchat.domain.conversation.chatListEmptyKind
import com.maodouchat.ui.component.ShimmerChatRow
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun ShimmerChatList() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = MaodouDesign.Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)
    ) {
        repeat(8) { ShimmerChatRow() }
    }
}

/**
 * 会话列表空态图标。
 *
 * 与设置页空态同一套：单色图标 + `onSurfaceVariant`，尺寸走 [MaodouDesign.Size.iconLarge]。
 */
@Composable
internal fun ChatListEmptyStateIcon(type: EmptyStateType) {
    val vector = when (type) {
        EmptyStateType.CHAT_LIST -> Icons.Outlined.ChatBubbleOutline
        EmptyStateType.SEARCH -> Icons.Outlined.SearchOff
        EmptyStateType.CONTACTS -> Icons.Outlined.ChatBubbleOutline
        EmptyStateType.MOMENTS -> Icons.Outlined.ChatBubbleOutline
        EmptyStateType.NETWORK_ERROR -> Icons.Outlined.WifiOff
        EmptyStateType.GENERIC -> Icons.Outlined.ChatBubbleOutline
    }
    Icon(
        imageVector = vector,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(MaodouDesign.Size.iconLarge),
    )
}

@Composable
internal fun EmptyChatState(
    hasSearchQuery: Boolean,
    showArchived: Boolean,
    selectedFolderId: String?,
    loadError: String? = null,
    onRetry: (() -> Unit)? = null,
    onAddContact: () -> Unit,
    onExplore: () -> Unit,
    onScan: (() -> Unit)?
) {
    if (ChatListEmptyStatePolicy.isLoadErrorState(loadError, hasSearchQuery, showArchived, selectedFolderId)) {
        MaodouEmptyState(
            title = stringResource(R.string.chat_load_failed_title),
            message = loadError,
            icon = { ChatListEmptyStateIcon(EmptyStateType.NETWORK_ERROR) },
            action = {
                MaodouButton(
                    onClick = { onRetry?.invoke() },
                    style = MaodouButtonStyle.Tonal,
                ) {
                    Text(stringResource(R.string.chat_load_failed_retry))
                }
            },
        )
        return
    }
    val emptyKind = chatListEmptyKind(hasSearchQuery, showArchived, selectedFolderId)
    val title = stringResource(
        when (emptyKind) {
            ChatListEmptyKind.SEARCH -> R.string.chat_empty_search_title
            ChatListEmptyKind.ARCHIVED -> R.string.chat_empty_archived_title
            ChatListEmptyKind.UNREAD -> R.string.chat_folder_empty_unread_title
            ChatListEmptyKind.GROUPS -> R.string.chat_folder_empty_groups_title
            ChatListEmptyKind.DIRECT -> R.string.chat_folder_empty_direct_title
            ChatListEmptyKind.SECRET -> R.string.chat_folder_empty_secret_title
            ChatListEmptyKind.LOCKED -> R.string.chat_folder_empty_locked_title
            ChatListEmptyKind.CUSTOM_FOLDER -> R.string.chat_folder_empty
            ChatListEmptyKind.DEFAULT -> R.string.chat_empty_title
        }
    )
    val subtitle = stringResource(
        when (emptyKind) {
            ChatListEmptyKind.SEARCH -> R.string.chat_empty_search_subtitle
            ChatListEmptyKind.ARCHIVED -> R.string.chat_empty_archived_subtitle
            ChatListEmptyKind.UNREAD -> R.string.chat_folder_empty_unread_subtitle
            ChatListEmptyKind.GROUPS -> R.string.chat_folder_empty_groups_subtitle
            ChatListEmptyKind.DIRECT -> R.string.chat_folder_empty_direct_subtitle
            ChatListEmptyKind.SECRET -> R.string.chat_folder_empty_secret_subtitle
            ChatListEmptyKind.LOCKED -> R.string.chat_folder_empty_locked_subtitle
            ChatListEmptyKind.CUSTOM_FOLDER -> R.string.chat_folder_empty_subtitle
            ChatListEmptyKind.DEFAULT -> R.string.chat_empty_subtitle
        }
    )
    val showActions = ChatListEmptyStatePolicy.showEmptyActions(hasSearchQuery, showArchived, selectedFolderId)
    MaodouEmptyState(
        title = title,
        message = subtitle.takeIf { it.isNotBlank() },
        icon = {
            ChatListEmptyStateIcon(
                if (hasSearchQuery) EmptyStateType.SEARCH else EmptyStateType.CHAT_LIST
            )
        },
        action = {
            if (showActions) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MaodouButton(
                        onClick = onAddContact,
                        style = MaodouButtonStyle.Filled,
                    ) {
                        Text(stringResource(R.string.chat_empty_action_add))
                    }
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                    MaodouButton(
                        onClick = onExplore,
                        style = MaodouButtonStyle.Outlined,
                    ) {
                        Text(stringResource(R.string.nav_explore))
                    }
                    if (onScan != null) {
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                        MaodouButton(
                            onClick = onScan,
                            style = MaodouButtonStyle.Outlined,
                        ) {
                            Text(stringResource(R.string.chat_empty_action_scan))
                        }
                    }
                }
            }
        },
    )
}
