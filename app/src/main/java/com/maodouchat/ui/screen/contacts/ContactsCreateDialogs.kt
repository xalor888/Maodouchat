package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.User
import com.maodouchat.domain.contacts.ContactMemberCandidates
import com.maodouchat.domain.groups.GroupNamePolicy
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.ui.unit.dp

/**
 * 「新建群 / 新建频道」两个弹窗（G 从 ContactsCreateAndScroll.kt 拆出，纯搬移）。
 *
 * 两弹窗结构一致：名称输入 + 成员搜索 + 成员勾选列表 + 确认 / 取消。
 * 拆出来是为了让 ContactsCreateAndScroll.kt 只留联系人行渲染。
 */
@Composable
internal fun NewGroupDialog(
    contacts: List<User>,
    onDismiss: () -> Unit,
    onConfirm: (groupName: String, members: List<User>) -> Unit
) {
    var groupName by remember { mutableStateOf("") }
    var memberQuery by remember { mutableStateOf("") }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    val selectedMembers = remember(selectedIds, contacts) { ContactMemberCandidates.selectedMembers(contacts, selectedIds) }
    val filteredContacts = remember(contacts, memberQuery) {
        ContactMemberCandidates.filterAndSort(contacts, memberQuery)
    }
    val canCreate = groupName.trim().isNotEmpty()

    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.contacts_new_group),
        content = {
            Column {
                TextField(
                    value = groupName,
                    onValueChange = { groupName = GroupNamePolicy.filterInput(it) },
                    placeholder = { Text(stringResource(R.string.contacts_group_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.smallGap))
                TextField(
                    value = memberQuery,
                    onValueChange = { memberQuery = it.take(120) },
                    placeholder = { Text(stringResource(R.string.contacts_search_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.smallGap))
                Text(
                    stringResource(R.string.contacts_group_members_optional),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textHint
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                Text(stringResource(R.string.contacts_select_members, selectedMembers.size), style = MaterialTheme.typography.labelLarge, color = LocalChatPalette.current.textSecondary)
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.smallGap))
                if (filteredContacts.isEmpty()) {
                    Text(
                        stringResource(
                            if (memberQuery.isNotBlank()) R.string.contacts_new_group_search_empty
                            else R.string.contacts_empty
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textHint,
                        modifier = Modifier.padding(vertical = MaodouDesign.Spacing.md)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxHeight(0.5f).heightIn(
                            min = MaodouDesign.Spacing.contactPickerMinHeight,
                            max = MaodouDesign.Size.reminderMaxHeight,
                        ),
                    ) {
                        items(filteredContacts, key = { it.id }, contentType = { "member_candidate" }) { user ->
                            val selected = user.id in selectedIds
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    selectedIds = if (selected) selectedIds - user.id else selectedIds + user.id
                                }.padding(vertical = MaodouDesign.Spacing.tight)
                            ) {
                                Checkbox(
                                    checked = selected,
                                    onCheckedChange = { checked ->
                                        selectedIds = if (checked) selectedIds + user.id else selectedIds - user.id
                                    }
                                )
                                Avatar(name = user.displayName, avatarUrl = user.avatar, size = AvatarSize.SM, isOnline = user.isOnline)
                                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(user.displayName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val subtitle = when {
                                        user.isOnline -> stringResource(R.string.contacts_online)
                                        user.email.isNotBlank() -> user.email
                                        else -> stringResource(R.string.contacts_offline)
                                    }
                                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = if (user.isOnline) MaterialTheme.colorScheme.primary else LocalChatPalette.current.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            MaodouButton(
                onClick = { onConfirm(groupName.trim(), selectedMembers) },
                enabled = canCreate,
                style = MaodouButtonStyle.Filled,
            ) { Text(stringResource(R.string.contacts_create)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
            }
        }
    )
}

@Composable
internal fun NewChannelDialog(
    contacts: List<User>,
    onDismiss: () -> Unit,
    onConfirm: (channelName: String, members: List<User>) -> Unit
) {
    var channelName by remember { mutableStateOf("") }
    var memberQuery by remember { mutableStateOf("") }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    val selectedMembers = remember(selectedIds, contacts) { ContactMemberCandidates.selectedMembers(contacts, selectedIds) }
    val filteredContacts = remember(contacts, memberQuery) {
        ContactMemberCandidates.filterAndSort(contacts, memberQuery)
    }
    val canCreate = channelName.trim().isNotEmpty()

    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.chat_channel_create_title),
        content = {
            Column {
                Text(stringResource(R.string.chat_channel_create_subtitle), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.compact))
                TextField(
                    value = channelName,
                    onValueChange = { channelName = it.take(50) },
                    placeholder = { Text(stringResource(R.string.chat_channel_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.smallGap))
                TextField(
                    value = memberQuery,
                    onValueChange = { memberQuery = it.take(120) },
                    placeholder = { Text(stringResource(R.string.contacts_search_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                Text(stringResource(R.string.contacts_select_members, selectedMembers.size), style = MaterialTheme.typography.labelLarge, color = LocalChatPalette.current.textSecondary)
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.smallGap))
                if (filteredContacts.isEmpty()) {
                    Text(
                        stringResource(
                            if (memberQuery.isNotBlank()) R.string.contacts_new_group_search_empty
                            else R.string.contacts_empty
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textHint,
                        modifier = Modifier.padding(vertical = MaodouDesign.Spacing.md)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxHeight(0.5f).heightIn(
                            min = MaodouDesign.Spacing.contactPickerMinHeight,
                            max = MaodouDesign.Size.reminderMaxHeight,
                        ),
                    ) {
                        items(filteredContacts, key = { it.id }, contentType = { "channel_candidate" }) { user ->
                            val selected = user.id in selectedIds
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    selectedIds = if (selected) selectedIds - user.id else selectedIds + user.id
                                }.padding(vertical = MaodouDesign.Spacing.tight)
                            ) {
                                Checkbox(
                                    checked = selected,
                                    onCheckedChange = { checked ->
                                        selectedIds = if (checked) selectedIds + user.id else selectedIds - user.id
                                    }
                                )
                                Avatar(name = user.displayName, avatarUrl = user.avatar, size = AvatarSize.SM, isOnline = user.isOnline)
                                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(user.displayName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val subtitle = if (user.isOnline) stringResource(R.string.contacts_online) else stringResource(R.string.contacts_offline)
                                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = if (user.isOnline) MaterialTheme.colorScheme.primary else LocalChatPalette.current.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            MaodouButton(
                onClick = { onConfirm(channelName.trim(), selectedMembers) },
                enabled = canCreate,
                style = MaodouButtonStyle.Filled,
            ) { Text(stringResource(R.string.chat_channel_create_button)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
            }
        }
    )
}
