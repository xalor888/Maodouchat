package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.maodouchat.R
import com.maodouchat.network.api.ChannelPostCommentApiClient
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

private const val COMMENT_INPUT_MAX_LINES = 4

@Composable
internal fun ChannelCommentsComposer(
    uiState: ChannelCommentsUiState,
    overLimit: Boolean,
    onDraftChange: (String) -> Unit,
    onCancelEdit: () -> Unit,
    onSubmit: () -> Unit,
    onSubmitEdit: () -> Unit,
) {
    val palette = LocalChatPalette.current
    val inlineErrorText = when {
        uiState.inputError == ChannelCommentInputError.EMPTY ->
            stringResource(R.string.channel_comments_error_empty)
        uiState.inputError == ChannelCommentInputError.TOO_LONG ->
            pluralStringResource(
                R.plurals.channel_comments_error_too_long,
                ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
                ChannelPostCommentApiClient.MAX_COMMENT_LENGTH,
            )
        uiState.submitError != null -> channelCommentErrorText(uiState.submitError)
        uiState.deleteError != null -> channelCommentErrorText(uiState.deleteError)
        else -> null
    }
    if (inlineErrorText != null) {
        Text(
            text = inlineErrorText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (uiState.isEditing) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.channel_comments_editing),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            TextButton(
                onClick = onCancelEdit,
                enabled = !uiState.isSubmitting,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        OutlinedTextField(
            value = uiState.draft,
            onValueChange = onDraftChange,
            modifier = Modifier.weight(1f),
            enabled = !uiState.isSubmitting && !uiState.isAccessBlocked,
            maxLines = COMMENT_INPUT_MAX_LINES,
            isError = uiState.inputError != null || overLimit,
            placeholder = {
                Text(stringResource(R.string.channel_comments_input_hint))
            },
            supportingText = {
                Text(
                    text = "${uiState.draft.length}/${ChannelPostCommentApiClient.MAX_COMMENT_LENGTH}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (overLimit) {
                        MaterialTheme.colorScheme.error
                    } else {
                        palette.textSecondary
                    },
                )
            },
            keyboardOptions = KeyboardOptions(
                imeAction = if (uiState.isEditing) ImeAction.Done else ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(
                onSend = { onSubmit() },
                onDone = { onSubmitEdit() },
            ),
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        if (uiState.isEditing) {
            TextButton(
                onClick = onSubmitEdit,
                enabled = !uiState.isSubmitting && !uiState.isAccessBlocked,
                modifier = Modifier
                    .padding(bottom = MaodouDesign.Spacing.sm)
                    .heightIn(min = MaodouDesign.Size.minTouchTarget),
            ) {
                if (uiState.isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(MaodouDesign.Size.iconDense),
                        strokeWidth = MaodouDesign.Stroke.actionIndicator,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.common_save),
                        color = if (!uiState.isAccessBlocked && uiState.draft.isNotBlank() && !overLimit) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            palette.textSecondary
                        },
                    )
                }
            }
        } else {
            IconButton(
                onClick = onSubmit,
                enabled = !uiState.isSubmitting && !uiState.isAccessBlocked,
                modifier = Modifier
                    .padding(bottom = MaodouDesign.Spacing.sm)
                    .size(MaodouDesign.Size.minTouchTarget),
            ) {
                if (uiState.isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(MaodouDesign.Size.iconDense),
                        strokeWidth = MaodouDesign.Stroke.actionIndicator,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Send,
                        contentDescription = stringResource(R.string.chat_send),
                        tint = if (!uiState.isAccessBlocked && uiState.draft.isNotBlank() && !overLimit) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            palette.textSecondary
                        },
                    )
                }
            }
        }
    }
}
