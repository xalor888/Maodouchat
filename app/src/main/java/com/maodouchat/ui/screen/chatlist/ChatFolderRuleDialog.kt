package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.conversation.ChatFolder
import com.maodouchat.domain.conversation.ChatFolderMembership
import com.maodouchat.domain.conversation.ChatFolderRule
import com.maodouchat.domain.conversation.ChatFolderRulePolicy
import com.maodouchat.domain.conversation.FolderMutedFilter
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun formatFolderRuleSummary(rule: ChatFolderRule): String {
    val parts = buildList {
        if (rule.includeDirect) add(stringResource(R.string.chat_folder_rule_type_direct))
        if (rule.includeGroups) add(stringResource(R.string.chat_folder_rule_type_groups))
        if (rule.includeChannels) add(stringResource(R.string.chat_folder_rule_type_channels))
        if (rule.unreadOnly) add(stringResource(R.string.chat_folder_rule_unread_only))
        when (rule.mutedFilter) {
            FolderMutedFilter.ANY -> Unit
            FolderMutedFilter.EXCLUDE_MUTED -> add(stringResource(R.string.chat_folder_rule_muted_exclude))
            FolderMutedFilter.ONLY_MUTED -> add(stringResource(R.string.chat_folder_rule_muted_only))
        }
        val cleanedKeyword = ChatFolderRulePolicy.normalizeKeyword(rule.keyword)
        if (cleanedKeyword.isNotEmpty()) {
            add(stringResource(R.string.chat_folder_rule_summary_keyword, cleanedKeyword))
        }
        if (rule.excludedChatIds.isNotEmpty()) {
            add(stringResource(R.string.chat_folder_rule_summary_excluded, rule.excludedChatIds.size))
        }
    }
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatFolderRuleDialogContent(
    folder: ChatFolder,
    initialRule: ChatFolderRule,
    chats: List<Chat>,
    secretChatIds: Set<String>,
    currentUserId: String,
    onSave: (ChatFolderRule) -> Unit,
    onDismiss: () -> Unit,
) {
    var draftRule by remember(folder.id, initialRule) { mutableStateOf(initialRule) }
    val matchCount = remember(folder, draftRule, chats, secretChatIds, currentUserId) {
        ChatFolderRulePolicy.countMatches(
            folder = folder,
            rule = draftRule,
            chats = chats,
            secretChatIds = secretChatIds,
            currentUserId = currentUserId,
        )
    }
    val palette = LocalChatPalette.current

    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.chat_folder_rule_title, folder.name),
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                Text(
                    text = stringResource(R.string.chat_folder_rule_types_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                ) {
                    FilterChip(
                        selected = draftRule.includeDirect,
                        onClick = { draftRule = draftRule.copy(includeDirect = !draftRule.includeDirect) },
                        label = { Text(stringResource(R.string.chat_folder_rule_type_direct)) },
                    )
                    FilterChip(
                        selected = draftRule.includeGroups,
                        onClick = { draftRule = draftRule.copy(includeGroups = !draftRule.includeGroups) },
                        label = { Text(stringResource(R.string.chat_folder_rule_type_groups)) },
                    )
                    FilterChip(
                        selected = draftRule.includeChannels,
                        onClick = { draftRule = draftRule.copy(includeChannels = !draftRule.includeChannels) },
                        label = { Text(stringResource(R.string.chat_folder_rule_type_channels)) },
                    )
                }

                Text(
                    text = stringResource(R.string.chat_folder_rule_filters_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                ) {
                    FilterChip(
                        selected = draftRule.unreadOnly,
                        onClick = { draftRule = draftRule.copy(unreadOnly = !draftRule.unreadOnly) },
                        label = { Text(stringResource(R.string.chat_folder_rule_unread_only)) },
                    )
                    FilterChip(
                        selected = draftRule.mutedFilter == FolderMutedFilter.ANY,
                        onClick = { draftRule = draftRule.copy(mutedFilter = FolderMutedFilter.ANY) },
                        label = { Text(stringResource(R.string.chat_folder_rule_muted_any)) },
                    )
                    FilterChip(
                        selected = draftRule.mutedFilter == FolderMutedFilter.EXCLUDE_MUTED,
                        onClick = { draftRule = draftRule.copy(mutedFilter = FolderMutedFilter.EXCLUDE_MUTED) },
                        label = { Text(stringResource(R.string.chat_folder_rule_muted_exclude)) },
                    )
                    FilterChip(
                        selected = draftRule.mutedFilter == FolderMutedFilter.ONLY_MUTED,
                        onClick = { draftRule = draftRule.copy(mutedFilter = FolderMutedFilter.ONLY_MUTED) },
                        label = { Text(stringResource(R.string.chat_folder_rule_muted_only)) },
                    )
                }

                TextField(
                    value = draftRule.keyword,
                    onValueChange = { raw ->
                        draftRule = draftRule.copy(keyword = raw.take(ChatFolderRulePolicy.MAX_KEYWORD_LEN))
                    },
                    label = { Text(stringResource(R.string.chat_folder_rule_keyword_label)) },
                    placeholder = { Text(stringResource(R.string.chat_folder_rule_keyword_hint)) },
                    supportingText = {
                        Text(
                            text = stringResource(R.string.chat_folder_rule_keyword_privacy_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (draftRule.excludedChatIds.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.chat_folder_rule_excluded_count,
                                draftRule.excludedChatIds.size,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                        TextButton(onClick = { draftRule = draftRule.copy(excludedChatIds = emptySet()) }) {
                            Text(stringResource(R.string.chat_folder_rule_clear_excluded))
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.chat_folder_rule_match_count, matchCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(ChatFolderRulePolicy.normalizeRule(draftRule)) }) {
                Text(
                    text = stringResource(R.string.chat_folder_rule_save),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)) {
                if (!draftRule.isEmpty) {
                    TextButton(onClick = { draftRule = ChatFolderRule() }) {
                        Text(
                            text = stringResource(R.string.chat_folder_rule_reset),
                            color = palette.textSecondary,
                        )
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(
                        text = stringResource(android.R.string.cancel),
                        color = palette.textSecondary,
                    )
                }
            }
        },
    )
}

@Composable
internal fun ChatFolderMembershipDialogContent(
    chat: Chat,
    folders: List<ChatFolder>,
    folderRules: Map<String, ChatFolderRule>,
    secretChatIds: Set<String>,
    currentUserId: String,
    onToggleFolder: (String) -> Unit,
    onRemoveFromAll: () -> Unit,
    onCreateFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sortedFolders = remember(folders) { folders.sortedBy { it.sortOrder } }
    val isSecret = chat.isSecret || chat.id in secretChatIds
    val statuses = remember(sortedFolders, folderRules, chat, secretChatIds, currentUserId) {
        sortedFolders.associate { folder ->
            folder.id to ChatFolderRulePolicy.membershipStatus(
                folder = folder,
                rule = folderRules[folder.id],
                chat = chat,
                secretChatIds = secretChatIds,
                currentUserId = currentUserId,
            )
        }
    }
    val belongsToAny = statuses.values.any {
        it == ChatFolderMembership.MANUAL || it == ChatFolderMembership.RULE
    }
    val palette = LocalChatPalette.current

    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.chat_folder_membership_title),
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            ) {
                when {
                    isSecret -> {
                        Text(
                            text = stringResource(R.string.chat_folder_secret_not_supported),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary,
                        )
                    }

                    sortedFolders.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.chat_folder_list_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary,
                        )
                        Spacer(Modifier.height(MaodouDesign.Spacing.xs))
                        TextButton(onClick = onCreateFolder) {
                            Text(stringResource(R.string.chat_folder_create))
                        }
                    }

                    else -> {
                        Text(
                            text = stringResource(R.string.chat_folder_membership_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            modifier = Modifier.padding(bottom = MaodouDesign.Spacing.xs),
                        )
                        sortedFolders.forEach { folder ->
                            val status = statuses[folder.id] ?: ChatFolderMembership.NONE
                            val checked = status == ChatFolderMembership.MANUAL || status == ChatFolderMembership.RULE
                            val badgeText = when (status) {
                                ChatFolderMembership.RULE -> stringResource(R.string.chat_folder_membership_by_rule)
                                ChatFolderMembership.EXCLUDED -> stringResource(R.string.chat_folder_membership_excluded)
                                ChatFolderMembership.MANUAL, ChatFolderMembership.NONE -> {
                                    val rule = folderRules[folder.id]
                                    if (rule != null && rule.hasDynamicFilter) formatFolderRuleSummary(rule) else ""
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                                    .toggleable(
                                        value = checked,
                                        role = Role.Checkbox,
                                        onValueChange = { onToggleFolder(folder.id) },
                                    )
                                    .padding(vertical = MaodouDesign.Spacing.xxs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = checked, onCheckedChange = null)
                                Spacer(Modifier.width(MaodouDesign.Spacing.sm))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = folder.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (badgeText.isNotEmpty()) {
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (status == ChatFolderMembership.EXCLUDED) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(android.R.string.ok),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = if (!isSecret && belongsToAny) {
            {
                TextButton(onClick = onRemoveFromAll) {
                    Text(
                        text = stringResource(R.string.chat_folder_remove_from_all),
                        color = palette.textSecondary,
                    )
                }
            }
        } else {
            null
        },
    )
}
