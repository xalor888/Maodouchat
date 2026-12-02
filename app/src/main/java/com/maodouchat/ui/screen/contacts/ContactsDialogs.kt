package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.UserFacingErrorPolicy
import com.maodouchat.domain.contacts.ContactsUiState
import com.maodouchat.core.model.User
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.screen.chatdetail.ReportDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/** 通讯录屏尾部对话框簇：通知/建群/建频道/长按操作/拉黑确认/删好友确认/改备注/好友申请（从 ContactsListScreen.kt 纯搬移）。 */
@Composable
internal fun ContactsDialogs(
    state: ContactsUiState,
    viewModel: ContactsViewModel,
    showGroupDialog: Boolean,
    onShowGroupDialogChange: (Boolean) -> Unit,
    showChannelDialog: Boolean,
    onShowChannelDialogChange: (Boolean) -> Unit,
    contactActionTarget: User?,
    onContactActionTargetChange: (User?) -> Unit,
    blockContactTarget: User?,
    onBlockContactTargetChange: (User?) -> Unit,
    removeFriendTarget: User?,
    onRemoveFriendTargetChange: (User?) -> Unit,
    nicknameTarget: User?,
    onNicknameTargetChange: (User?) -> Unit,
    friendRequestTarget: User?,
    onFriendRequestTargetChange: (User?) -> Unit,
) {
    var reportTarget by remember { mutableStateOf<User?>(null) }
    val primaryMessage = state.errorMessage ?: state.infoMessage
    val dialogMessage = if (state.errorMessage != null) {
        UserFacingErrorPolicy.sanitizeDisplayedCopy(
            primaryMessage,
            stringResource(R.string.error_operation_failed)
        )
    } else {
        primaryMessage
    }
    dialogMessage?.let { message ->
        MaodouDialog(
            onDismissRequest = { viewModel.clearError() },
            title = stringResource(R.string.contacts_notice),
            message = message,
            // 8.52 UX：加载失败且列表为空时提供「重试」（否则确认后落入无入口的空列表）
            dismissButton = if (state.errorMessage != null && state.contacts.isEmpty()) {
                {
                    TextButton(onClick = { viewModel.reloadContacts() }) {
                        Text(stringResource(R.string.chat_load_failed_retry), color = MaterialTheme.colorScheme.primary)
                    }
                }
            } else null,
            confirmButton = {
                TextButton(onClick = { viewModel.clearError() }) {
                    Text(stringResource(R.string.chat_acknowledge), color = MaterialTheme.colorScheme.primary)
                }
            }
        )
    }

    if (showGroupDialog) {
        NewGroupDialog(
            contacts = state.contacts,
            onDismiss = { onShowGroupDialogChange(false) },
            onConfirm = { groupName, members ->
                viewModel.createGroupChat(groupName, members)
                if (groupName.isNotBlank()) onShowGroupDialogChange(false)
            }
        )
    }

    if (showChannelDialog) {
        NewChannelDialog(
            contacts = state.contacts,
            onDismiss = { onShowChannelDialogChange(false) },
            onConfirm = { channelName, members ->
                viewModel.createChannelChat(channelName, members)
                if (channelName.isNotBlank()) onShowChannelDialogChange(false)
            }
        )
    }

    contactActionTarget?.let { user ->
        MaodouDialog(
            onDismissRequest = { onContactActionTargetChange(null) },
            title = user.displayName,
            content = {
                Column {
                    Text(stringResource(R.string.contacts_long_press_actions))
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                    TextButton(
                        onClick = { onContactActionTargetChange(null); viewModel.startSecretChat(user) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.secret_chat_menu_start), modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = { onContactActionTargetChange(null); onNicknameTargetChange(user) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.contacts_action_set_nickname), modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = { onContactActionTargetChange(null); onRemoveFriendTargetChange(user) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.contacts_action_remove_friend), modifier = Modifier.fillMaxWidth(), color = LocalChatPalette.current.textSecondary) }
                    // 1.291：拉黑（隐私入口，与设置页黑名单管理配套）
                    TextButton(
                        onClick = { onContactActionTargetChange(null); onBlockContactTargetChange(user) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.contacts_action_block), modifier = Modifier.fillMaxWidth(), color = LocalChatPalette.current.unreadRed) }
                    TextButton(
                        onClick = { onContactActionTargetChange(null); reportTarget = user },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.chat_report_user), modifier = Modifier.fillMaxWidth(), color = LocalChatPalette.current.unreadRed) }
                }
            },
            confirmButton = {
                TextButton(onClick = { onContactActionTargetChange(null) }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        )
    }

    reportTarget?.let { user ->
        ReportDialog(
            title = stringResource(R.string.chat_report_user),
            onDismiss = { reportTarget = null },
            onReport = { reason, description ->
                viewModel.reportUser(user, reason, description)
                reportTarget = null
            }
        )
    }

    // 1.291：拉黑确认
    blockContactTarget?.let { user ->
        MaodouDialog(
            onDismissRequest = { onBlockContactTargetChange(null) },
            title = stringResource(R.string.contacts_block_title),
            message = stringResource(R.string.contacts_block_message, user.displayName),
            confirmButton = {
                TextButton(onClick = {
                    viewModel.blockUser(user)
                    onBlockContactTargetChange(null)
                }) { Text(stringResource(R.string.contacts_action_block), color = LocalChatPalette.current.unreadRed) }
            },
            dismissButton = {
                TextButton(onClick = { onBlockContactTargetChange(null) }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        )
    }

    removeFriendTarget?.let { user ->
        MaodouDialog(
            onDismissRequest = { onRemoveFriendTargetChange(null) },
            title = stringResource(R.string.contacts_remove_friend_title),
            message = stringResource(R.string.contacts_remove_friend_message, user.displayName),
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeFriend(user)
                    onRemoveFriendTargetChange(null)
                }) { Text(stringResource(R.string.contacts_remove_friend_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { onRemoveFriendTargetChange(null) }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        )
    }

    nicknameTarget?.let { user ->
        var draft by remember(user.id) { mutableStateOf(user.nickname.orEmpty()) }
        MaodouDialog(
            onDismissRequest = { onNicknameTargetChange(null) },
            title = stringResource(R.string.contacts_nickname_title),
            content = {
                Column {
                    Text(user.name, style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.smallGap))
                    TextField(
                        value = draft,
                        onValueChange = { draft = it.take(50) },
                        placeholder = { Text(stringResource(R.string.contacts_nickname_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setContactNickname(user, draft)
                    onNicknameTargetChange(null)
                }) { Text(stringResource(R.string.contacts_nickname_save), color = MaterialTheme.colorScheme.primary) }
            },
            dismissButton = {
                Row {
                    if (!user.nickname.isNullOrBlank() || draft.isNotBlank()) {
                        TextButton(onClick = {
                            viewModel.setContactNickname(user, "")
                            onNicknameTargetChange(null)
                        }) { Text(stringResource(R.string.contacts_nickname_clear), color = LocalChatPalette.current.textSecondary) }
                    }
                    TextButton(onClick = { onNicknameTargetChange(null) }) {
                        Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                    }
                }
            }
        )
    }

    friendRequestTarget?.let { user ->
        var message by remember(user.id) { mutableStateOf("") }
        MaodouDialog(
            onDismissRequest = { onFriendRequestTargetChange(null) },
            title = stringResource(R.string.contacts_friend_request_message_title),
            content = {
                Column {
                    Text(user.displayName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.smallGap))
                    TextField(
                        value = message,
                        onValueChange = { message = it.take(300) },
                        placeholder = { Text(stringResource(R.string.contacts_friend_request_message_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.sendFriendRequest(user, message)
                    onFriendRequestTargetChange(null)
                }) { Text(stringResource(R.string.contacts_friend_request_send), color = MaterialTheme.colorScheme.primary) }
            },
            dismissButton = {
                TextButton(onClick = { onFriendRequestTargetChange(null) }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        )
    }
}
