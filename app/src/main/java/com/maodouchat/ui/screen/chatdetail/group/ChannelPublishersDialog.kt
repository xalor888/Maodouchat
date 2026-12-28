package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelPublisherEntry
import com.maodouchat.domain.groups.ChannelPublisherRoster
import com.maodouchat.domain.groups.GroupMemberUi
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.screen.chatdetail.capabilityLabelRes
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun ChannelPublishersDialog(
    roster: ChannelPublisherRoster,
    query: String,
    canManagePublishers: Boolean,
    isUpdating: Boolean,
    onQueryChange: (String) -> Unit,
    onPromotePublisher: (String) -> Unit,
    onDemotePublisher: (String) -> Unit,
    onEditTitle: (GroupMemberUi) -> Unit,
    onDismiss: () -> Unit,
) {
    val hasNoMatches = query.isNotBlank() && roster.admins.isEmpty() && roster.subscribers.isEmpty()
    val adminsGroupTitle = stringResource(R.string.channel_publishers_admins_group)
    val adminsEmptyMessage = stringResource(R.string.channel_publishers_no_admins)
    val subscribersGroupTitle = stringResource(R.string.channel_publishers_subscribers_group)
    val subscribersEmptyMessage = stringResource(R.string.channel_publishers_no_subscribers)

    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.channel_publishers_dialog_title),
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                TextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.channel_publishers_search_placeholder)) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = groupTextFieldColors(),
                    shape = MaodouDesign.DesignShapes.chip,
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = MaodouDesign.Size.qrCode),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                ) {
                    roster.owner?.let { owner ->
                        item(key = "owner_header") {
                            Text(
                                text = stringResource(R.string.channel_publishers_owner_group),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        item(key = "owner_${owner.member.userId}") {
                            PublisherOwnerRow(entry = owner)
                        }
                    }
                    if (hasNoMatches) {
                        item(key = "no_matches") {
                            Text(
                                text = stringResource(R.string.channel_publishers_no_matches),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = MaodouDesign.Spacing.sm),
                            )
                        }
                    } else {
                        publisherGroupSection(
                            headerKey = "admins_header",
                            headerTitle = adminsGroupTitle,
                            emptyKey = "admins_empty",
                            emptyMessage = adminsEmptyMessage,
                            entries = roster.admins,
                            itemKey = { "admin_${it.member.userId}" },
                        ) { entry ->
                            PublisherAdminRow(
                                entry = entry,
                                canManagePublishers = canManagePublishers,
                                isUpdating = isUpdating,
                                onEditTitle = { onEditTitle(entry.member) },
                                onDemote = { onDemotePublisher(entry.member.userId) },
                            )
                        }
                        publisherGroupSection(
                            headerKey = "subscribers_header",
                            headerTitle = subscribersGroupTitle,
                            emptyKey = "subscribers_empty",
                            emptyMessage = subscribersEmptyMessage,
                            entries = roster.subscribers,
                            itemKey = { "sub_${it.userId}" },
                        ) { subscriber ->
                            PublisherSubscriberRow(
                                member = subscriber,
                                canManagePublishers = canManagePublishers,
                                isUpdating = isUpdating,
                                onPromote = { onPromotePublisher(subscriber.userId) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_done))
            }
        },
    )
}

private fun <T> LazyListScope.publisherGroupSection(
    headerKey: String,
    headerTitle: String,
    emptyKey: String,
    emptyMessage: String,
    entries: List<T>,
    itemKey: (T) -> Any,
    itemContent: @Composable (T) -> Unit,
) {
    item(key = headerKey) {
        Text(
            text = headerTitle,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = MaodouDesign.Spacing.xs),
        )
    }
    if (entries.isEmpty()) {
        item(key = emptyKey) {
            Text(
                text = emptyMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        items(items = entries, key = itemKey) { entry ->
            itemContent(entry)
        }
    }
}

@Composable
private fun formatPublisherSubtitle(entry: ChannelPublisherEntry): String = listOfNotNull(
    stringResource(entry.capability.capabilityLabelRes()),
    entry.member.title?.takeIf { it.isNotBlank() },
).joinToString(" · ")

@Composable
private fun PublisherOwnerRow(entry: ChannelPublisherEntry) {
    PublisherMemberRow(
        member = entry.member,
        nameStyle = MaterialTheme.typography.bodyLarge,
        subtitle = formatPublisherSubtitle(entry),
        subtitleStyle = MaterialTheme.typography.bodySmall,
        subtitleColor = MaterialTheme.colorScheme.primary,
        nameBadge = {
            Icon(
                imageVector = Icons.Outlined.VerifiedUser,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
            )
        },
    )
}

@Composable
private fun PublisherAdminRow(
    entry: ChannelPublisherEntry,
    canManagePublishers: Boolean,
    isUpdating: Boolean,
    onEditTitle: () -> Unit,
    onDemote: () -> Unit,
) {
    PublisherMemberRow(
        member = entry.member,
        nameStyle = MaterialTheme.typography.bodyMedium,
        subtitle = formatPublisherSubtitle(entry),
        subtitleStyle = MaterialTheme.typography.labelSmall,
        subtitleColor = MaterialTheme.colorScheme.onSurfaceVariant,
        subtitleMaxLines = 2,
        bottomActions = if (canManagePublishers) {
            {
                ChannelSettingsActionRow(
                    modifier = Modifier.padding(start = MaodouDesign.Size.composerButton),
                ) {
                    TextButton(onClick = onEditTitle, enabled = !isUpdating) {
                        Text(stringResource(R.string.channel_publishers_set_title_action))
                    }
                    TextButton(onClick = onDemote, enabled = !isUpdating) {
                        Text(
                            text = stringResource(R.string.channel_publishers_demote_action),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun PublisherSubscriberRow(
    member: GroupMemberUi,
    canManagePublishers: Boolean,
    isUpdating: Boolean,
    onPromote: () -> Unit,
) {
    PublisherMemberRow(
        member = member,
        nameStyle = MaterialTheme.typography.bodyMedium,
        subtitle = member.title?.takeIf { it.isNotBlank() },
        subtitleStyle = MaterialTheme.typography.labelSmall,
        subtitleColor = MaterialTheme.colorScheme.onSurfaceVariant,
        trailingAction = if (canManagePublishers) {
            {
                TextButton(onClick = onPromote, enabled = !isUpdating) {
                    Text(stringResource(R.string.channel_publishers_promote_action))
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun PublisherMemberRow(
    member: GroupMemberUi,
    nameStyle: TextStyle,
    subtitle: String?,
    subtitleStyle: TextStyle,
    subtitleColor: Color,
    subtitleMaxLines: Int = 1,
    nameBadge: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    bottomActions: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xs),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Avatar(
                name = member.name,
                avatarUrl = member.avatar,
                size = AvatarSize.SM,
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
                ) {
                    Text(
                        text = member.displayName,
                        style = nameStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    nameBadge?.invoke()
                }
                subtitle?.let { text ->
                    Text(
                        text = text,
                        style = subtitleStyle,
                        color = subtitleColor,
                        maxLines = subtitleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailingAction?.invoke()
        }
        bottomActions?.invoke()
    }
}
