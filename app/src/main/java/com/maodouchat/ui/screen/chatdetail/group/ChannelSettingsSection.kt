package com.maodouchat.ui.screen.chatdetail.group

import android.content.Intent
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.data.repository.ChannelSettingsRepository
import com.maodouchat.domain.groups.ChannelDiscussionCandidate
import com.maodouchat.domain.groups.ChannelDiscussionErrorKind
import com.maodouchat.domain.groups.ChannelSettingsPolicy
import com.maodouchat.domain.groups.ChannelUsernameErrorKind
import com.maodouchat.network.ApiConfig
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.ChannelUsernamePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ChannelUsernameSection(
    chatId: String,
    channelName: String,
    enabled: Boolean,
    onOpenPublicChannel: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { ChannelSettingsRepository() }

    var savedUsername by remember(chatId) {
        mutableStateOf(ChannelUsernamePreferences.getUsername(context, chatId))
    }
    var draft by rememberSaveable(chatId) { mutableStateOf(savedUsername.orEmpty()) }
    var saving by remember(chatId) { mutableStateOf(false) }
    var statusMessage by remember(chatId) { mutableStateOf<String?>(null) }
    var errorMessage by remember(chatId) { mutableStateOf<String?>(null) }

    val savedText = stringResource(R.string.channel_username_saved)
    val clearedText = stringResource(R.string.channel_username_cleared)
    val copiedText = stringResource(R.string.public_channel_link_copied)
    val shareChooserText = stringResource(R.string.public_channel_share_chooser)
    val errInvalid = stringResource(R.string.channel_username_invalid)
    val errDisabled = stringResource(R.string.channel_username_disabled)
    val errTaken = stringResource(R.string.channel_username_taken)
    val errPermission = stringResource(R.string.channel_username_permission_denied)
    val errNotMember = stringResource(R.string.channel_username_not_member)
    val errNotFound = stringResource(R.string.channel_username_not_found)
    val errNetwork = stringResource(R.string.channel_username_network_error)
    val errUnknown = stringResource(R.string.channel_username_save_failed)

    val publicLink = savedUsername?.let { username ->
        ChannelSettingsPolicy.buildPublicChannelLink(ApiConfig.BASE_URL, username)
    }
    val shareText = if (publicLink != null) {
        stringResource(
            R.string.public_channel_share_text,
            channelName.ifBlank { savedUsername.orEmpty() },
            publicLink,
        )
    } else {
        ""
    }

    fun resolveError(failure: Throwable): String = when (ChannelSettingsPolicy.classifyUsernameError(failure)) {
        ChannelUsernameErrorKind.INVALID -> errInvalid
        ChannelUsernameErrorKind.CHANNELS_DISABLED -> errDisabled
        ChannelUsernameErrorKind.TAKEN -> errTaken
        ChannelUsernameErrorKind.PERMISSION_DENIED -> errPermission
        ChannelUsernameErrorKind.NOT_MEMBER -> errNotMember
        ChannelUsernameErrorKind.NOT_FOUND -> errNotFound
        ChannelUsernameErrorKind.NETWORK -> errNetwork
        ChannelUsernameErrorKind.UNKNOWN -> errUnknown
    }

    fun submitUsername(target: String?) {
        if (saving) return
        saving = true
        statusMessage = null
        errorMessage = null
        scope.launch {
            try {
                repository.updateUsername(chatId = chatId, username = target)
                    .onSuccess { confirmed ->
                        ChannelUsernamePreferences.setUsername(context, chatId, confirmed)
                        savedUsername = confirmed
                        draft = confirmed.orEmpty()
                        statusMessage = if (confirmed == null) clearedText else savedText
                    }
                    .onFailure { failure ->
                        errorMessage = resolveError(failure)
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                errorMessage = resolveError(failure)
            } finally {
                saving = false
            }
        }
    }

    ChannelUsernameCard(
        draft = draft,
        savedUsername = savedUsername,
        publicLink = publicLink,
        enabled = enabled && !saving,
        saving = saving,
        statusMessage = statusMessage,
        errorMessage = errorMessage,
        onDraftChange = { input ->
            draft = input.take(64)
            errorMessage = null
            statusMessage = null
        },
        onSave = {
            val normalized = ChannelSettingsPolicy.normalizeUsernameDraft(draft)
            if (!ChannelSettingsPolicy.isValidUsernameOrClear(normalized)) {
                errorMessage = errInvalid
                return@ChannelUsernameCard
            }
            submitUsername(normalized.ifEmpty { null })
        },
        onClear = { submitUsername(null) },
        onCopyLink = {
            val link = publicLink ?: return@ChannelUsernameCard
            SensitiveClipboard.copyNonSensitive(
                context = context,
                label = copiedText,
                text = link,
                reason = SensitiveClipboard.NonSensitiveReason.PROFILE_LINK,
            )
            statusMessage = copiedText
            errorMessage = null
        },
        onShareLink = {
            if (publicLink == null) return@ChannelUsernameCard
            val sendIntent = Intent().apply {
                action = Intent.ACTION_SEND
                putExtra(Intent.EXTRA_TEXT, shareText)
                type = "text/plain"
            }
            context.startActivity(Intent.createChooser(sendIntent, shareChooserText))
        },
        onPreview = {
            savedUsername?.let(onOpenPublicChannel)
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelUsernameCard(
    draft: String,
    savedUsername: String?,
    publicLink: String?,
    enabled: Boolean,
    saving: Boolean,
    statusMessage: String?,
    errorMessage: String?,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit,
    onCopyLink: () -> Unit,
    onShareLink: () -> Unit,
    onPreview: () -> Unit,
) {
    val normalizedDraft = ChannelSettingsPolicy.normalizeUsernameDraft(draft)
    val draftValid = ChannelSettingsPolicy.isValidUsernameOrClear(normalizedDraft)
    val canSave = enabled && draftValid && normalizedDraft != savedUsername.orEmpty()

    Column(
        modifier = Modifier
            .groupSettingsSurface(isTop = true, isBottom = true)
            .padding(
                horizontal = MaodouDesign.Group.itemHorizontal,
                vertical = MaodouDesign.Group.itemVertical,
            ),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = draft,
                onValueChange = onDraftChange,
                enabled = enabled,
                singleLine = true,
                isError = draft.isNotBlank() && !draftValid,
                prefix = { Text("@") },
                label = { Text(stringResource(R.string.channel_username_input_label)) },
                modifier = Modifier.weight(1f),
                colors = groupTextFieldColors(),
                shape = MaodouDesign.DesignShapes.chip,
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
            Button(onClick = onSave, enabled = canSave) {
                Text(stringResource(R.string.common_save))
            }
        }
        Text(
            text = stringResource(R.string.channel_username_hint),
            style = MaterialTheme.typography.labelSmall,
            color = LocalChatPalette.current.textHint,
        )
        if (draft.isNotBlank() && !draftValid) {
            Text(
                text = stringResource(R.string.channel_username_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (savedUsername != null && publicLink != null) {
            Text(
                text = publicLink,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
            ) {
                TextButton(onClick = onCopyLink, enabled = !saving) {
                    Text(stringResource(R.string.public_channel_copy_link))
                }
                TextButton(onClick = onShareLink, enabled = !saving) {
                    Text(stringResource(R.string.public_channel_share))
                }
                TextButton(onClick = onPreview, enabled = !saving) {
                    Text(stringResource(R.string.channel_username_preview_action))
                }
                TextButton(onClick = onClear, enabled = enabled) {
                    Text(
                        stringResource(R.string.channel_username_clear_action),
                        color = LocalChatPalette.current.unreadRed,
                    )
                }
            }
        }
        statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        errorMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
internal fun ChannelDiscussionGroupSection(
    chatId: String,
    isOwner: Boolean,
    enabled: Boolean,
) {
    val scope = rememberCoroutineScope()
    val repository = remember { ChannelSettingsRepository() }

    var loadingBinding by remember(chatId) { mutableStateOf(true) }
    var boundGroupId by remember(chatId) { mutableStateOf<String?>(null) }
    var candidates by remember(chatId) { mutableStateOf<List<ChannelDiscussionCandidate>>(emptyList()) }
    var loadingCandidates by remember(chatId) { mutableStateOf(false) }
    var candidatesError by remember(chatId) { mutableStateOf<String?>(null) }
    var mutating by remember(chatId) { mutableStateOf(false) }
    var statusMessage by remember(chatId) { mutableStateOf<String?>(null) }
    var errorMessage by remember(chatId) { mutableStateOf<String?>(null) }
    var showPicker by rememberSaveable(chatId) { mutableStateOf(false) }
    var showUnbindConfirm by rememberSaveable(chatId) { mutableStateOf(false) }

    val loadFailedText = stringResource(R.string.channel_discussion_load_failed)
    val candidatesLoadFailedText = stringResource(R.string.channel_discussion_picker_load_failed)
    val boundSuccessText = stringResource(R.string.channel_discussion_bound_success)
    val unboundSuccessText = stringResource(R.string.channel_discussion_unbound_success)
    val errChannelNotFound = stringResource(R.string.channel_discussion_error_channel_not_found)
    val errNotChannel = stringResource(R.string.channel_discussion_error_not_channel)
    val errOwnerRequired = stringResource(R.string.channel_discussion_error_owner_required)
    val errGroupNotFound = stringResource(R.string.channel_discussion_error_group_not_found)
    val errInvalidGroup = stringResource(R.string.channel_discussion_error_invalid_group)
    val errGroupAdmin = stringResource(R.string.channel_discussion_error_group_admin_required)
    val errNetwork = stringResource(R.string.channel_discussion_error_network)
    val errUnknown = stringResource(R.string.channel_discussion_error_failed)

    fun resolveDiscussionError(failure: Throwable): String =
        when (ChannelSettingsPolicy.classifyDiscussionError(failure)) {
            ChannelDiscussionErrorKind.CHANNEL_NOT_FOUND -> errChannelNotFound
            ChannelDiscussionErrorKind.NOT_A_CHANNEL -> errNotChannel
            ChannelDiscussionErrorKind.OWNER_REQUIRED -> errOwnerRequired
            ChannelDiscussionErrorKind.GROUP_NOT_FOUND -> errGroupNotFound
            ChannelDiscussionErrorKind.INVALID_GROUP -> errInvalidGroup
            ChannelDiscussionErrorKind.GROUP_ADMIN_REQUIRED -> errGroupAdmin
            ChannelDiscussionErrorKind.NETWORK -> errNetwork
            ChannelDiscussionErrorKind.UNKNOWN -> errUnknown
        }

    suspend fun refreshCandidates() {
        loadingCandidates = true
        candidatesError = null
        try {
            repository.listDiscussionCandidates(channelId = chatId)
                .onSuccess { list -> candidates = list }
                .onFailure { candidatesError = candidatesLoadFailedText }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            candidatesError = candidatesLoadFailedText
        } finally {
            loadingCandidates = false
        }
    }

    LaunchedEffect(chatId) {
        loadingBinding = true
        errorMessage = null
        try {
            repository.getDiscussionBinding(channelId = chatId)
                .onSuccess { binding ->
                    boundGroupId = binding.groupId
                    if (binding.groupId != null && candidates.isEmpty()) {
                        refreshCandidates()
                    }
                }
                .onFailure { errorMessage = loadFailedText }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            errorMessage = loadFailedText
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
            saving = mutating,
            onDismiss = { if (!mutating) showPicker = false },
            onSelect = { candidate ->
                if (mutating) return@ChannelDiscussionPickerDialog
                mutating = true
                statusMessage = null
                errorMessage = null
                scope.launch {
                    try {
                        repository.bindDiscussionGroup(channelId = chatId, groupId = candidate.chatId)
                            .onSuccess { binding ->
                                boundGroupId = binding.groupId
                                showPicker = false
                                statusMessage = boundSuccessText
                            }
                            .onFailure { failure ->
                                showPicker = false
                                errorMessage = resolveDiscussionError(failure)
                            }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        showPicker = false
                        errorMessage = resolveDiscussionError(failure)
                    } finally {
                        mutating = false
                    }
                }
            },
        )
    }

    if (showUnbindConfirm) {
        ChannelDiscussionUnbindDialog(
            saving = mutating,
            onDismiss = { if (!mutating) showUnbindConfirm = false },
            onConfirm = {
                if (mutating) return@ChannelDiscussionUnbindDialog
                mutating = true
                statusMessage = null
                errorMessage = null
                scope.launch {
                    try {
                        repository.unbindDiscussionGroup(channelId = chatId)
                            .onSuccess {
                                boundGroupId = null
                                showUnbindConfirm = false
                                statusMessage = unboundSuccessText
                            }
                            .onFailure { failure ->
                                showUnbindConfirm = false
                                errorMessage = resolveDiscussionError(failure)
                            }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        showUnbindConfirm = false
                        errorMessage = resolveDiscussionError(failure)
                    } finally {
                        mutating = false
                    }
                }
            },
        )
    }

    ChannelDiscussionGroupCard(
        loading = loadingBinding,
        boundGroupLabel = boundGroupLabel,
        isOwner = isOwner,
        enabled = enabled && !mutating,
        statusMessage = statusMessage,
        errorMessage = errorMessage,
        onOpenPicker = {
            showPicker = true
            scope.launch { refreshCandidates() }
        },
        onRequestUnbind = { showUnbindConfirm = true },
    )
}

@OptIn(ExperimentalLayoutApi::class)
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
        modifier = Modifier
            .groupSettingsSurface(isTop = true, isBottom = true)
            .padding(
                horizontal = MaodouDesign.Group.itemHorizontal,
                vertical = MaodouDesign.Group.itemVertical,
            ),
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
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
            ) {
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
                            color = LocalChatPalette.current.unreadRed,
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
        statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        errorMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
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
                            val isCurrent = candidate.chatId == boundGroupId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !saving) { onSelect(candidate) }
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
                    color = LocalChatPalette.current.unreadRed,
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
