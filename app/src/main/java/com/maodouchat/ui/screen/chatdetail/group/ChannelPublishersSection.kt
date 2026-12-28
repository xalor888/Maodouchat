package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelPublisherEntry
import com.maodouchat.domain.groups.ChannelPublisherPolicy
import com.maodouchat.domain.groups.ChannelPublisherRoster
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.domain.groups.GroupMemberUi
import com.maodouchat.data.repository.ChannelPublisherSettingsSyncRuntime
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.ChannelPublisherPreferences

@Composable
internal fun ChannelPublishersSection(
    chatId: String,
    members: List<GroupMemberUi>,
    myRole: String,
    isUpdating: Boolean,
    onPromotePublisher: (String) -> Unit,
    onDemotePublisher: (String) -> Unit,
    onSetTitle: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val settingsRepository = remember(context) { ChannelPublisherSettingsSyncRuntime.get(context) }
    var settings by remember(context, chatId) {
        mutableStateOf(settingsRepository.getLocalSettings(chatId))
    }
    LaunchedEffect(context, chatId) {
        settings = settingsRepository.getLocalSettings(chatId)
        settingsRepository.syncChannel(chatId)?.let { synced ->
            settings = synced
        }
    }
    LaunchedEffect(context, chatId) {
        ChannelPublisherPreferences.changes.collect { change ->
            val activeUserId = settingsRepository.currentOwnerUserId()
            if (
                activeUserId.isNotEmpty() &&
                change.userId == activeUserId &&
                (change.channelId == null || change.channelId == chatId)
            ) {
                settings = settingsRepository.getLocalSettings(chatId)
            }
        }
    }
    var showDialog by rememberSaveable(chatId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(chatId) { mutableStateOf("") }
    var titleTarget by remember(chatId) { mutableStateOf<GroupMemberUi?>(null) }
    var statusMessage by remember(chatId) { mutableStateOf<String?>(null) }

    val savedMessage = stringResource(R.string.channel_publishers_signature_saved)
    val canToggleSignature = ChannelPublisherPolicy.canToggleSignMessages(myRole)
    val canManagePublishers = ChannelPublisherPolicy.canManagePublishers(myRole)
    val summaryRoster = remember(members) { ChannelPublisherPolicy.buildRoster(members) }
    val filteredRoster = remember(members, searchQuery) {
        ChannelPublisherPolicy.buildRoster(members, searchQuery)
    }

    fun updateSettings(next: ChannelPublisherSettings) {
        settings = settingsRepository.updateLocalAndSync(chatId, next)
        statusMessage = savedMessage
    }

    ChannelPublishersCard(
        roster = summaryRoster,
        settings = settings,
        canToggleSignature = canToggleSignature,
        canManagePublishers = canManagePublishers,
        enabled = !isUpdating,
        statusMessage = statusMessage,
        onSignMessagesChange = { checked ->
            updateSettings(settings.copy(signMessages = checked))
        },
        onIncludeTitleChange = { checked ->
            updateSettings(settings.copy(includeCustomTitle = checked))
        },
        onManageClick = { showDialog = true },
    )

    if (showDialog) {
        ChannelPublishersDialog(
            roster = filteredRoster,
            query = searchQuery,
            canManagePublishers = canManagePublishers,
            isUpdating = isUpdating,
            onQueryChange = { searchQuery = it.take(64) },
            onPromotePublisher = onPromotePublisher,
            onDemotePublisher = onDemotePublisher,
            onEditTitle = { member -> titleTarget = member },
            onDismiss = {
                showDialog = false
                searchQuery = ""
            },
        )
    }

    titleTarget?.let { target ->
        SetTitleDialog(
            member = target,
            onDismiss = { titleTarget = null },
            onSave = { nextTitle ->
                titleTarget = null
                onSetTitle(target.userId, nextTitle)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelPublishersCard(
    roster: ChannelPublisherRoster,
    settings: ChannelPublisherSettings,
    canToggleSignature: Boolean,
    canManagePublishers: Boolean,
    enabled: Boolean,
    statusMessage: String?,
    onSignMessagesChange: (Boolean) -> Unit,
    onIncludeTitleChange: (Boolean) -> Unit,
    onManageClick: () -> Unit,
) {
    val sampleName = roster.owner?.member?.displayName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.channel_publishers_signature_sample_name)
    val sampleTitle = if (roster.owner != null) {
        stringResource(R.string.group_detail_role_owner)
    } else {
        stringResource(R.string.group_detail_role_admin)
    }
    val previewText = ChannelPublisherPolicy.formatPostSignature(
        authorName = sampleName,
        authorTitle = sampleTitle,
        includeCustomTitle = settings.includeCustomTitle,
    )

    Column(
        modifier = Modifier
            .groupSettingsSurface(isTop = true, isBottom = true)
            .padding(
                horizontal = MaodouDesign.Group.itemHorizontal,
                vertical = MaodouDesign.Group.itemVertical,
            ),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Outlined.AdminPanelSettings,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconDense),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
            ) {
                Text(
                    text = stringResource(R.string.channel_publishers_card_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
                ) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.channel_publishers_admin_count,
                            roster.adminCount,
                            roster.adminCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                    Text(
                        text = pluralStringResource(
                            R.plurals.channel_publishers_subscriber_count,
                            roster.subscriberCount,
                            roster.subscriberCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
            }
            Button(
                onClick = onManageClick,
                enabled = enabled,
            ) {
                Text(stringResource(R.string.channel_publishers_manage_action))
            }
        }
        Text(
            text = stringResource(R.string.channel_publishers_summary_owner_and_admins),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
            ) {
                Text(
                    text = stringResource(R.string.channel_publishers_sign_messages_title),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.channel_publishers_sign_messages_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
            }
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
            Switch(
                checked = settings.signMessages,
                onCheckedChange = onSignMessagesChange,
                enabled = canToggleSignature,
            )
        }
        if (settings.signMessages) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
                ) {
                    Text(
                        text = stringResource(R.string.channel_publishers_include_title_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.channel_publishers_include_title_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                Switch(
                    checked = settings.includeCustomTitle,
                    onCheckedChange = onIncludeTitleChange,
                    enabled = canToggleSignature,
                )
            }
            if (previewText != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
                    )
                    Text(
                        text = stringResource(R.string.channel_publishers_signature_preview, previewText),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (!canManagePublishers) {
            Text(
                text = stringResource(R.string.channel_publishers_owner_only_manage_hint),
                style = MaterialTheme.typography.labelSmall,
                color = LocalChatPalette.current.textHint,
            )
        }
        Text(
            text = stringResource(R.string.channel_publishers_server_admission_note),
            style = MaterialTheme.typography.labelSmall,
            color = LocalChatPalette.current.textHint,
        )
        statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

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
    val hasQuery = query.isNotBlank()
    val hasNoMatches = hasQuery && roster.admins.isEmpty() && roster.subscribers.isEmpty()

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
                        item(key = "admins_header") {
                            Text(
                                text = stringResource(R.string.channel_publishers_admins_group),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = MaodouDesign.Spacing.xs),
                            )
                        }
                        if (roster.admins.isEmpty()) {
                            item(key = "admins_empty") {
                                Text(
                                    text = stringResource(R.string.channel_publishers_no_admins),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(roster.admins, key = { "admin_${it.member.userId}" }) { entry ->
                                PublisherAdminRow(
                                    entry = entry,
                                    canManagePublishers = canManagePublishers,
                                    isUpdating = isUpdating,
                                    onEditTitle = { onEditTitle(entry.member) },
                                    onDemote = { onDemotePublisher(entry.member.userId) },
                                )
                            }
                        }
                        item(key = "subscribers_header") {
                            Text(
                                text = stringResource(R.string.channel_publishers_subscribers_group),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = MaodouDesign.Spacing.xs),
                            )
                        }
                        if (roster.subscribers.isEmpty()) {
                            item(key = "subscribers_empty") {
                                Text(
                                    text = stringResource(R.string.channel_publishers_no_subscribers),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(roster.subscribers, key = { "sub_${it.userId}" }) { subscriber ->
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
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_done))
            }
        },
    )
}

@Composable
private fun PublisherOwnerRow(entry: ChannelPublisherEntry) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xs),
    ) {
        Avatar(
            name = entry.member.name,
            avatarUrl = entry.member.avatar,
            size = AvatarSize.SM,
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
            ) {
                Text(
                    text = entry.member.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    imageVector = Icons.Outlined.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
                )
            }
            Text(
                text = listOfNotNull(
                    stringResource(R.string.channel_publishers_capability_owner),
                    entry.member.title?.takeIf { it.isNotBlank() },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PublisherAdminRow(
    entry: ChannelPublisherEntry,
    canManagePublishers: Boolean,
    isUpdating: Boolean,
    onEditTitle: () -> Unit,
    onDemote: () -> Unit,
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
                name = entry.member.name,
                avatarUrl = entry.member.avatar,
                size = AvatarSize.SM,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.member.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        stringResource(R.string.channel_publishers_capability_admin),
                        entry.member.title?.takeIf { it.isNotBlank() },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (canManagePublishers) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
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
    }
}

@Composable
private fun PublisherSubscriberRow(
    member: GroupMemberUi,
    canManagePublishers: Boolean,
    isUpdating: Boolean,
    onPromote: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xs),
    ) {
        Avatar(
            name = member.name,
            avatarUrl = member.avatar,
            size = AvatarSize.SM,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = member.displayName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            member.title?.takeIf { it.isNotBlank() }?.let { title ->
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (canManagePublishers) {
            TextButton(onClick = onPromote, enabled = !isUpdating) {
                Text(stringResource(R.string.channel_publishers_promote_action))
            }
        }
    }
}
