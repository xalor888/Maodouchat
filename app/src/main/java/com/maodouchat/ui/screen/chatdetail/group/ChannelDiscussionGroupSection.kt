package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.data.repository.ChannelSettingsRepository
import com.maodouchat.domain.groups.ChannelDiscussionCandidate
import com.maodouchat.domain.groups.ChannelDiscussionErrorKind
import com.maodouchat.domain.groups.ChannelSettingsPolicy
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.launch

@Composable
internal fun ChannelDiscussionGroupSection(
    chatId: String,
    isOwner: Boolean,
    enabled: Boolean,
) {
    val scope = rememberCoroutineScope()
    val repository = remember { ChannelSettingsRepository() }
    val actionState = remember(chatId) { ChannelSettingsActionState() }
    val pickerLoadFailedMessage = stringResource(R.string.channel_discussion_picker_load_failed)
    val loadFailedMessage = stringResource(R.string.channel_discussion_load_failed)
    val boundSuccessMessage = stringResource(R.string.channel_discussion_bound_success)
    val unboundSuccessMessage = stringResource(R.string.channel_discussion_unbound_success)
    val errorMessages = ChannelDiscussionErrorKind.entries.associateWith { kind ->
        stringResource(kind.messageRes())
    }

    var loadingBinding by remember(chatId) { mutableStateOf(true) }
    var boundGroupId by remember(chatId) { mutableStateOf<String?>(null) }
    var candidates by remember(chatId) { mutableStateOf<List<ChannelDiscussionCandidate>>(emptyList()) }
    var loadingCandidates by remember(chatId) { mutableStateOf(false) }
    var candidatesError by remember(chatId) { mutableStateOf<String?>(null) }
    var showPicker by rememberSaveable(chatId) { mutableStateOf(false) }
    var showUnbindConfirm by rememberSaveable(chatId) { mutableStateOf(false) }

    suspend fun refreshCandidates() {
        loadingCandidates = true
        candidatesError = null
        try {
            runCancellableResult { repository.listDiscussionCandidates(channelId = chatId) }
                .onSuccess { list -> candidates = list }
                .onFailure {
                    candidatesError = pickerLoadFailedMessage
                }
        } finally {
            loadingCandidates = false
        }
    }

    fun submitDiscussionMutation(
        action: suspend () -> Result<String?>,
        successMessage: String,
        onClose: () -> Unit,
    ) {
        actionState.launch(
            scope = scope,
            block = action,
            onSuccess = { nextGroupId ->
                boundGroupId = nextGroupId
                onClose()
                actionState.statusMessage = successMessage
            },
            onFailure = { failure ->
                onClose()
                actionState.errorMessage =
                    errorMessages.getValue(ChannelSettingsPolicy.classifyDiscussionError(failure))
            },
        )
    }

    LaunchedEffect(chatId) {
        loadingBinding = true
        actionState.errorMessage = null
        try {
            runCancellableResult { repository.getDiscussionBinding(channelId = chatId) }
                .onSuccess { binding ->
                    boundGroupId = binding.groupId
                    if (binding.groupId != null && candidates.isEmpty()) {
                        refreshCandidates()
                    }
                }
                .onFailure {
                    actionState.errorMessage = loadFailedMessage
                }
        } finally {
            loadingBinding = false
        }
    }

    val boundGroupLabel = boundGroupId?.let { gid ->
        candidates.firstOrNull { it.chatId == gid }?.title ?: gid
    }

    if (showPicker) {
        ChannelDiscussionPickerDialog(
            candidates = candidates,
            loading = loadingCandidates,
            errorMessage = candidatesError,
            boundGroupId = boundGroupId,
            saving = actionState.isBusy,
            onDismiss = { if (!actionState.isBusy) showPicker = false },
            onSelect = { candidate ->
                submitDiscussionMutation(
                    action = {
                        repository.bindDiscussionGroup(channelId = chatId, groupId = candidate.chatId)
                            .map { it.groupId }
                    },
                    successMessage = boundSuccessMessage,
                    onClose = { showPicker = false },
                )
            },
        )
    }

    if (showUnbindConfirm) {
        ChannelDiscussionUnbindDialog(
            saving = actionState.isBusy,
            onDismiss = { if (!actionState.isBusy) showUnbindConfirm = false },
            onConfirm = {
                submitDiscussionMutation(
                    action = { repository.unbindDiscussionGroup(channelId = chatId).map { null } },
                    successMessage = unboundSuccessMessage,
                    onClose = { showUnbindConfirm = false },
                )
            },
        )
    }

    ChannelDiscussionGroupCard(
        loading = loadingBinding,
        boundGroupLabel = boundGroupLabel,
        isOwner = isOwner,
        enabled = enabled && !actionState.isBusy,
        statusMessage = actionState.statusMessage,
        errorMessage = actionState.errorMessage,
        onOpenPicker = {
            showPicker = true
            scope.launch { refreshCandidates() }
        },
        onRequestUnbind = { showUnbindConfirm = true },
    )
}

@Composable
internal fun ChannelDiscussionGroupCard(
    loading: Boolean,
    boundGroupLabel: String?,
    isOwner: Boolean,
    enabled: Boolean,
    statusMessage: String?,
    errorMessage: String?,
    onOpenPicker: () -> Unit,
    onRequestUnbind: () -> Unit,
) {
    val subtitle = when {
        loading -> stringResource(R.string.channel_discussion_loading)
        boundGroupLabel != null -> stringResource(R.string.channel_discussion_bound_subtitle, boundGroupLabel)
        else -> stringResource(R.string.channel_discussion_unbound)
    }

    Column(
        modifier = Modifier.channelSettingsCard(),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.channel_discussion_row_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = if (boundGroupLabel != null) {
                MaterialTheme.colorScheme.primary
            } else {
                LocalChatPalette.current.textSecondary
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (isOwner) {
            ChannelSettingsActionRow {
                TextButton(onClick = onOpenPicker, enabled = enabled && !loading) {
                    Text(
                        stringResource(
                            if (boundGroupLabel == null) R.string.channel_discussion_link_action
                            else R.string.channel_discussion_change_action,
                        ),
                    )
                }
                if (boundGroupLabel != null) {
                    TextButton(onClick = onRequestUnbind, enabled = enabled && !loading) {
                        Text(
                            stringResource(R.string.channel_discussion_unlink_action),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        } else {
            Text(
                text = stringResource(R.string.channel_discussion_owner_only_hint),
                style = MaterialTheme.typography.labelSmall,
                color = LocalChatPalette.current.textHint,
            )
        }
        ChannelSettingsStatusFeedback(
            statusMessage = statusMessage,
            errorMessage = errorMessage,
        )
    }
}

@Composable
internal fun ChannelDiscussionPickerDialog(
    candidates: List<ChannelDiscussionCandidate>,
    loading: Boolean,
    errorMessage: String?,
    boundGroupId: String?,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSelect: (ChannelDiscussionCandidate) -> Unit,
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.channel_discussion_picker_title),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                Text(
                    text = stringResource(R.string.channel_discussion_picker_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
                when {
                    loading -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                        modifier = Modifier.semantics(mergeDescendants = true) {},
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconCompact))
                        Text(
                            stringResource(R.string.channel_discussion_picker_loading),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    errorMessage != null -> Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    candidates.isEmpty() -> Text(
                        text = stringResource(R.string.channel_discussion_picker_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                    else -> LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = MaodouDesign.Size.qrCode),
                        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
                    ) {
                        items(candidates, key = { it.chatId }) { candidate ->
                            ChannelDiscussionCandidateRow(
                                candidate = candidate,
                                isCurrent = candidate.chatId == boundGroupId,
                                saving = saving,
                                onSelect = { onSelect(candidate) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !saving) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
private fun ChannelDiscussionCandidateRow(
    candidate: ChannelDiscussionCandidate,
    isCurrent: Boolean,
    saving: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !saving, role = Role.Button, onClick = onSelect)
            .semantics { selected = isCurrent }
            .padding(
                horizontal = MaodouDesign.Spacing.sm,
                vertical = MaodouDesign.Spacing.compact,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = candidate.title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isCurrent) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isCurrent) {
            Text(
                text = "✓",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
internal fun ChannelDiscussionUnbindDialog(
    saving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.channel_discussion_unlink_title),
        message = stringResource(R.string.channel_discussion_unlink_message),
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !saving) {
                Text(
                    stringResource(R.string.channel_discussion_unlink_action),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
