package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.R
import com.maodouchat.navigation.ContactsCreateIntent
import com.maodouchat.navigation.MainTab
import com.maodouchat.ui.component.PinnedBottomNavMetrics

/** 悬浮新建按钮（原 `Scaffold(floatingActionButton = { ... })` 的内容）。 */
@Composable
internal fun ChatListFab(
    state: ChatListUiState,
    viewModel: ChatListViewModel,
    liquidGlass: Boolean,
    notifUnread: Int,
    bottomBarOverlays: Boolean,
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
) {
    if (!liquidGlass && !state.selectionMode) {
        Box(
            Modifier
                // M3 Scaffold 的 FabSpacing 固定 16dp；差值把 FAB 收到右 20 / 下 14。
                .offset(
                    x = MaodouDesign.Spacing.lg - MaodouDesign.Spacing.chatFabEndInset,
                    y = MaodouDesign.Spacing.lg - MaodouDesign.Spacing.chatFabBottomInset
                )
                .navigationBarsPadding()
                // 底部有 tab 栏时才抬高；宽屏（Medium/Expanded）底部没有栏，贴着系统导航条即可。
                .padding(bottom = if (bottomBarOverlays) PinnedBottomNavMetrics.BarHeight else 0.dp)
        ) {
            FloatingActionButton(
                onClick = { onShowCreateMenuChange(true) },
                modifier = Modifier.size(MaodouDesign.Size.minTouchTarget).testTag(ChatListFabTestTag),
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.chat_empty_action_add))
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
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) }
                )
            }
        }
    }
}

/** 供几何测试定位 FAB 的语义标签。 */
internal const val ChatListFabTestTag = "chatListFab"
