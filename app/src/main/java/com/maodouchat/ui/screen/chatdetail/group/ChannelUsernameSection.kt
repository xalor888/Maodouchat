package com.maodouchat.ui.screen.chatdetail.group

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.data.repository.ChannelSettingsRepository
import com.maodouchat.domain.groups.ChannelSettingsPolicy
import com.maodouchat.domain.groups.ChannelUsernameErrorKind
import com.maodouchat.network.ApiConfig
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.ChannelUsernamePreferences

private const val MAX_USERNAME_DRAFT_LENGTH = 64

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
    val actionState = remember(chatId) { ChannelSettingsActionState() }
    val usernameClearedMessage = stringResource(R.string.channel_username_cleared)
    val usernameSavedMessage = stringResource(R.string.channel_username_saved)
    val usernameInvalidMessage = stringResource(R.string.channel_username_invalid)
    val errorMessages = ChannelUsernameErrorKind.entries.associateWith { kind ->
        stringResource(kind.messageRes())
    }

    var savedUsername by remember(chatId) {
        mutableStateOf(ChannelUsernamePreferences.getUsername(context, chatId))
    }
    var draft by rememberSaveable(chatId) { mutableStateOf(savedUsername.orEmpty()) }

    val publicLink = savedUsername?.let { username ->
        ChannelSettingsPolicy.buildPublicChannelLink(ApiConfig.BASE_URL, username)
    }

    fun submitUsername(target: String?) {
        actionState.launch(
            scope = scope,
            block = { repository.updateUsername(chatId = chatId, username = target) },
            onSuccess = { confirmed ->
                ChannelUsernamePreferences.setUsername(context, chatId, confirmed)
                savedUsername = confirmed
                draft = confirmed.orEmpty()
                actionState.showStatus(
                    if (confirmed == null) usernameClearedMessage else usernameSavedMessage,
                )
            },
            onFailure = { failure ->
                actionState.showError(
                    errorMessages.getValue(ChannelSettingsPolicy.classifyUsernameError(failure)),
                )
            },
        )
    }

    ChannelUsernameCard(
        draft = draft,
        savedUsername = savedUsername,
        publicLink = publicLink,
        enabled = enabled && !actionState.isBusy,
        saving = actionState.isBusy,
        statusMessage = actionState.statusMessage,
        errorMessage = actionState.errorMessage,
        onDraftChange = { input ->
            draft = input.take(MAX_USERNAME_DRAFT_LENGTH)
            actionState.clearMessages()
        },
        onSave = {
            val normalized = ChannelSettingsPolicy.normalizeUsernameDraft(draft)
            if (!ChannelSettingsPolicy.isValidUsernameOrClear(normalized)) {
                actionState.showError(usernameInvalidMessage)
                return@ChannelUsernameCard
            }
            submitUsername(normalized.ifEmpty { null })
        },
        onClear = { submitUsername(null) },
        onCopyLink = {
            val link = publicLink ?: return@ChannelUsernameCard
            val copiedText = copyPublicChannelLink(context, link)
            actionState.showStatus(copiedText)
        },
        onShareLink = {
            val link = publicLink ?: return@ChannelUsernameCard
            sharePublicChannelLink(
                context = context,
                channelName = channelName,
                savedUsername = savedUsername,
                publicLink = link,
            )
        },
        onPreview = {
            savedUsername?.let(onOpenPublicChannel)
        },
    )
}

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
    val showDraftError = draft.isNotBlank() && !draftValid
    val canSave = enabled && draftValid && normalizedDraft != savedUsername.orEmpty()

    Column(
        modifier = Modifier.channelSettingsCard(),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = draft,
                onValueChange = onDraftChange,
                enabled = enabled,
                singleLine = true,
                isError = showDraftError,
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
        if (showDraftError) {
            Text(
                text = stringResource(R.string.channel_username_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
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
            ChannelSettingsActionRow {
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
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        ChannelSettingsStatusFeedback(
            statusMessage = statusMessage,
            errorMessage = errorMessage,
        )
    }
}

private fun copyPublicChannelLink(context: Context, publicLink: String): String {
    val copiedText = context.getString(R.string.public_channel_link_copied)
    SensitiveClipboard.copyNonSensitive(
        context = context,
        label = copiedText,
        text = publicLink,
        reason = SensitiveClipboard.NonSensitiveReason.PROFILE_LINK,
    )
    return copiedText
}

private fun sharePublicChannelLink(
    context: Context,
    channelName: String,
    savedUsername: String?,
    publicLink: String,
) {
    val shareText = context.getString(
        R.string.public_channel_share_text,
        channelName.ifBlank { savedUsername.orEmpty() },
        publicLink,
    )
    val sendIntent = Intent().apply {
        action = Intent.ACTION_SEND
        putExtra(Intent.EXTRA_TEXT, shareText)
        type = "text/plain"
    }
    context.startActivity(
        Intent.createChooser(sendIntent, context.getString(R.string.public_channel_share_chooser)),
    )
}
