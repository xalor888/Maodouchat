package com.maodouchat.ui.screen.chatlist

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 会话列表多选态的底部批量操作条（从 `ChatListScreen.kt` 拆出，纯搬移）。
 *
 * 批量置顶 / 标记已读 / 静音 / 归档 / 删除，统一挂在列表底部。
 */
@Composable
internal fun ChatListBatchActions(
    state: ChatListUiState,
    viewModel: ChatListViewModel,
    onBatchDeleteConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ChatListMultiSelectBar(
        visible = state.selectionMode,
        hasSelection = state.selectedChatIds.isNotEmpty(),
        onBatchPin = {
            viewModel.batchTogglePinSelected()
            viewModel.exitSelectionMode()
        },
        onBatchMarkRead = {
            viewModel.batchMarkReadSelected()
            viewModel.exitSelectionMode()
        },
        onBatchMute = {
            state.selectedChatIds.toList().forEach { id -> viewModel.toggleNotificationsMuted(id) }
            viewModel.exitSelectionMode()
        },
        onBatchArchive = {
            state.selectedChatIds.toList().forEach { id -> viewModel.toggleArchived(id) }
            viewModel.exitSelectionMode()
        },
        onBatchDelete = onBatchDeleteConfirm,
        modifier = modifier,
    )
}
