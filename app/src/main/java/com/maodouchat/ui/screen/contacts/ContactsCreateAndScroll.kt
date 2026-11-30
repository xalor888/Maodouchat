package com.maodouchat.ui.screen.contacts

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.User
import com.maodouchat.domain.contacts.ContactMemberCandidates
import com.maodouchat.domain.groups.GroupNamePolicy
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.LocalChatPalette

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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.contacts_new_group)) },
        text = {
            Column {
                TextField(
                    value = groupName,
                    onValueChange = { groupName = GroupNamePolicy.filterInput(it) },
                    placeholder = { Text(stringResource(R.string.contacts_group_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                TextField(
                    value = memberQuery,
                    onValueChange = { memberQuery = it.take(120) },
                    placeholder = { Text(stringResource(R.string.contacts_search_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    stringResource(R.string.contacts_group_members_optional),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textHint
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(stringResource(R.string.contacts_select_members, selectedMembers.size), style = MaterialTheme.typography.labelLarge, color = LocalChatPalette.current.textSecondary)
                Spacer(modifier = Modifier.height(8.dp))
                if (filteredContacts.isEmpty()) {
                    Text(
                        stringResource(
                            if (memberQuery.isNotBlank()) R.string.contacts_new_group_search_empty
                            else R.string.contacts_empty
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textHint,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxHeight(0.5f).heightIn(min = 160.dp, max = 360.dp)) {
                        items(filteredContacts, key = { it.id }, contentType = { "member_candidate" }) { user ->
                            val selected = user.id in selectedIds
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    selectedIds = if (selected) selectedIds - user.id else selectedIds + user.id
                                }.padding(vertical = 6.dp)
                            ) {
                                Checkbox(
                                    checked = selected,
                                    onCheckedChange = { checked ->
                                        selectedIds = if (checked) selectedIds + user.id else selectedIds - user.id
                                    }
                                )
                                Avatar(name = user.displayName, avatarUrl = user.avatar, size = AvatarSize.SM, isOnline = user.isOnline)
                                Spacer(modifier = Modifier.width(10.dp))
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
            Button(
                onClick = { onConfirm(groupName.trim(), selectedMembers) },
                enabled = canCreate
            ) { Text(stringResource(R.string.contacts_create)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_channel_create_title)) },
        text = {
            Column {
                Text(stringResource(R.string.chat_channel_create_subtitle), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
                Spacer(modifier = Modifier.height(10.dp))
                TextField(
                    value = channelName,
                    onValueChange = { channelName = it.take(50) },
                    placeholder = { Text(stringResource(R.string.chat_channel_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                TextField(
                    value = memberQuery,
                    onValueChange = { memberQuery = it.take(120) },
                    placeholder = { Text(stringResource(R.string.contacts_search_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(stringResource(R.string.contacts_select_members, selectedMembers.size), style = MaterialTheme.typography.labelLarge, color = LocalChatPalette.current.textSecondary)
                Spacer(modifier = Modifier.height(8.dp))
                if (filteredContacts.isEmpty()) {
                    Text(
                        stringResource(
                            if (memberQuery.isNotBlank()) R.string.contacts_new_group_search_empty
                            else R.string.contacts_empty
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textHint,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxHeight(0.5f).heightIn(min = 160.dp, max = 360.dp)) {
                        items(filteredContacts, key = { it.id }, contentType = { "channel_candidate" }) { user ->
                            val selected = user.id in selectedIds
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    selectedIds = if (selected) selectedIds - user.id else selectedIds + user.id
                                }.padding(vertical = 6.dp)
                            ) {
                                Checkbox(
                                    checked = selected,
                                    onCheckedChange = { checked ->
                                        selectedIds = if (checked) selectedIds + user.id else selectedIds - user.id
                                    }
                                )
                                Avatar(name = user.displayName, avatarUrl = user.avatar, size = AvatarSize.SM, isOnline = user.isOnline)
                                Spacer(modifier = Modifier.width(10.dp))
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
            Button(
                onClick = { onConfirm(channelName.trim(), selectedMembers) },
                enabled = canCreate
            ) { Text(stringResource(R.string.chat_channel_create_button)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContactItem(user: User, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 500f),
        label = "contactPressScale"
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Avatar(name = user.displayName, avatarUrl = user.avatar, size = AvatarSize.MD, isOnline = user.isOnline)
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                user.displayName,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = when {
                !user.nickname.isNullOrBlank() && user.nickname != user.name -> user.name
                user.isOnline -> stringResource(R.string.contacts_online)
                user.status.isNotBlank() && com.maodouchat.ui.component.localizedCustomStatusLabel(user.status) != stringResource(R.string.contacts_online) -> com.maodouchat.ui.component.localizedCustomStatusLabel(user.status)
                else -> stringResource(R.string.contacts_offline)
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = if (user.isOnline && user.nickname.isNullOrBlank()) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

