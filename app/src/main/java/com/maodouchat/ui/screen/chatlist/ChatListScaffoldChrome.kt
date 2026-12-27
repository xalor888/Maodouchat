package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatFolderPolicy
import com.maodouchat.navigation.ContactsCreateIntent
import com.maodouchat.navigation.MainTab
import com.maodouchat.ui.component.CollapsingGlassLargeTopBar
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 会话列表的 M3 + Liquid Glass 折叠顶栏：
 * 多选态切换成清晰的选择栏（批量操作条移至底部悬浮玻璃条），平时随滚动将 Large Title 收缩并浮现液态玻璃。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatListTopBar(
    state: ChatListUiState,
    viewModel: ChatListViewModel,
    liquidGlass: Boolean,
    notifUnread: Int,
    showCreateMenu: Boolean,
    showBatchDeleteConfirm: Boolean,
    showThirdPartyServerDialog: Boolean,
    onShowCreateMenuChange: (Boolean) -> Unit,
    onShowBatchDeleteConfirmChange: (Boolean) -> Unit,
    onShowThirdPartyServerDialogChange: (Boolean) -> Unit,
    onNavigateToTab: (Int) -> Unit,
    onOpenGlobalSearch: () -> Unit,
    onOpenNotificationCenter: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenPublicChannelLookup: () -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(),
) {
    val context = LocalContext.current

    if (state.selectionMode) {
        val visibleIds = state.filteredChats.map { it.id }
        val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in state.selectedChatIds }
        TopAppBar(
            title = {
                Text(
                    pluralStringResource(
                        R.plurals.chat_list_selected_count,
                        state.selectedChatIds.size,
                        state.selectedChatIds.size
                    ),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.semantics { heading() }
                )
            },
            navigationIcon = {
                IconButton(onClick = viewModel::exitSelectionMode) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_close))
                }
            },
            actions = {
                IconButton(
                    onClick = {
                        if (allVisibleSelected) {
                            viewModel.exitSelectionMode()
                        } else {
                            visibleIds.forEach { id ->
                                if (id !in state.selectedChatIds) {
                                    viewModel.toggleSelectChat(id)
                                }
                            }
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SelectAll,
                        contentDescription = stringResource(
                            if (allVisibleSelected) R.string.chat_clear_selection else R.string.chat_select_all_loaded
                        ),
                        tint = if (allVisibleSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        )
        return
    }

    val titleText = if (state.showArchived) {
        stringResource(R.string.chat_archived_title)
    } else {
        stringResource(R.string.nav_chats)
    }
    val unreadBadgeCount = state.unreadChatCount
    val subtitleText = if (!state.showArchived && unreadBadgeCount > 0) {
        unreadBadgeCount.toString()
    } else {
        null
    }

    CollapsingGlassLargeTopBar(
        title = titleText,
        subtitle = subtitleText,
        scrollBehavior = scrollBehavior,
        navigationIcon = {
            if (state.showArchived) {
                IconButton(onClick = { viewModel.setShowArchived(false) }) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.common_back)
                    )
                }
            }
        },
        actions = {
            if (com.maodouchat.network.ServerIdentity.isThirdPartyServer &&
                !com.maodouchat.network.ServerIdentity.isWarningAcknowledged(
                    context,
                    com.maodouchat.network.ApiConfig.BASE_URL
                )
            ) {
                IconButton(onClick = { onShowThirdPartyServerDialogChange(true) }) {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        contentDescription = stringResource(R.string.home_third_server_title),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                    )
                }
            }
            if (state.selectedFolderId == ChatFolderPolicy.SYSTEM_UNREAD_ID) {
                IconButton(
                    onClick = viewModel::markAllUnreadChatsRead,
                    enabled = state.unreadInFolder(ChatFolderPolicy.SYSTEM_UNREAD_ID) > 0
                ) {
                    Icon(
                        Icons.Outlined.DoneAll,
                        contentDescription = stringResource(R.string.notif_center_mark_all_read)
                    )
                }
            }
            IconButton(onClick = onOpenGlobalSearch) {
                Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.global_search_title))
            }
            IconButton(onClick = onOpenNotificationCenter) {
                Box {
                    Icon(Icons.Outlined.Notifications, contentDescription = stringResource(R.string.notif_center_title))
                    if (notifUnread > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
        .size(8.dp)
                                .clip(CircleShape)
                                .background(LocalChatPalette.current.unreadRed)
                        )
                    }
                }
            }
            IconButton(onClick = {
                if (state.selectionMode) viewModel.exitSelectionMode()
                viewModel.setShowArchived(!state.showArchived)
            }) {
                Icon(
                    if (state.showArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                    contentDescription = stringResource(R.string.chat_archived_title)
                )
            }
            if (liquidGlass) {
                Box {
                    IconButton(onClick = { onShowCreateMenuChange(true) }) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.chat_empty_action_add))
                    }
                    DropdownMenu(
                        expanded = showCreateMenu,
                        onDismissRequest = { onShowCreateMenuChange(false) }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.contacts_add_contact)) },
                            onClick = {
                                onShowCreateMenuChange(false)
                                onNavigateToTab(MainTab.CONTACTS)
                            },
                            leadingIcon = { Icon(Icons.Outlined.PersonAdd, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.contacts_start_group)) },
                            onClick = {
                                onShowCreateMenuChange(false)
                                ContactsCreateIntent.request(ContactsCreateIntent.Kind.NEW_GROUP)
                                onNavigateToTab(MainTab.CONTACTS)
                            },
                            leadingIcon = { Icon(Icons.Filled.Group, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_create_channel)) },
                            onClick = {
                                onShowCreateMenuChange(false)
                                ContactsCreateIntent.request(ContactsCreateIntent.Kind.NEW_CHANNEL)
                                onNavigateToTab(MainTab.CONTACTS)
                            },
                            leadingIcon = { Icon(Icons.Outlined.Campaign, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.channel_lookup_entry)) },
                            onClick = {
                                onShowCreateMenuChange(false)
                                onOpenPublicChannelLookup()
                            },
                            leadingIcon = { Icon(Icons.Outlined.Public, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.contacts_scan)) },
                            onClick = {
                                onShowCreateMenuChange(false)
                                onOpenScan()
                            },
                            leadingIcon = { Icon(Icons.Outlined.QrCodeScanner, contentDescription = null) }
                        )
                    }
                }
            }
        }
    )
}
