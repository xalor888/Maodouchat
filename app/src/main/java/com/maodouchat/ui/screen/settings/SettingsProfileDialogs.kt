package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.contacts.CustomStatusPolicy
import com.maodouchat.domain.contacts.UsernamePolicy
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouChip
import com.maodouchat.ui.component.mochi.MaodouChipGroup
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/** 资料页的编辑对话框。 */
@Composable
internal fun StatusEditorDialog(
    status: String,
    isSaving: Boolean,
    errorMessage: String?,
    onStatusChange: (String) -> Unit,
    onPreset: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    MaodouDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = stringResource(R.string.status_title),
        confirmButton = {
            MaodouButton(onClick = onSave, enabled = !isSaving, style = MaodouButtonStyle.Filled) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconDense), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Text(stringResource(R.string.common_save))
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClear, enabled = !isSaving && status.isNotEmpty()) {
                    Text(stringResource(R.string.status_clear), color = LocalChatPalette.current.textSecondary)
                }
                TextButton(onClick = onDismiss, enabled = !isSaving) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)) {
            Text(stringResource(R.string.status_subtitle), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
            OutlinedTextField(
                value = status,
                onValueChange = onStatusChange,
                placeholder = { Text(stringResource(R.string.status_hint)) },
                singleLine = false,
                maxLines = 3,
                shape = MaodouDesign.DesignShapes.control,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = LocalChatPalette.current.chatInputBackground,
                    unfocusedContainerColor = LocalChatPalette.current.chatInputBackground,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = LocalChatPalette.current.chatInputBorder,
                    cursorColor = MaterialTheme.colorScheme.primary,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                ),
                supportingText = {
                    Text(
                        "${status.length}/${CustomStatusPolicy.MAX_LENGTH}",
                        color = if (status.length > CustomStatusPolicy.MAX_LENGTH - 10) MaterialTheme.colorScheme.error else LocalChatPalette.current.textSecondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.status_presets), style = MaterialTheme.typography.labelLarge, color = LocalChatPalette.current.textSecondary)
            MaodouChipGroup(spacing = MaodouDesign.Spacing.xs) {
                CustomStatusPolicy.PRESETS.forEach { preset ->
                    MaodouChip(
                        label = com.maodouchat.ui.component.localizedCustomStatusLabel(preset),
                        selected = status == preset,
                        onClick = { onPreset(preset) },
                    )
                }
            }
            if (!errorMessage.isNullOrBlank()) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun UsernameEditorDialog(
    username: String,
    isSaving: Boolean,
    errorMessage: String?,
    onUsernameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit
) {
    MaodouDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = stringResource(R.string.settings_username_title),
        confirmButton = {
            TextButton(onClick = onSave, enabled = username.length >= UsernamePolicy.MIN_LENGTH && !isSaving) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.primary)
                } else {
                    Text(stringResource(R.string.common_save))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)) {
            Text(
                stringResource(R.string.settings_username_hint),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            OutlinedTextField(
                value = username,
                onValueChange = onUsernameChange,
                placeholder = { Text(stringResource(R.string.settings_username_placeholder)) },
                singleLine = true,
                leadingIcon = { Text("@", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary) },
                shape = MaodouDesign.DesignShapes.control,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = LocalChatPalette.current.chatInputBackground,
                    unfocusedContainerColor = LocalChatPalette.current.chatInputBackground,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = LocalChatPalette.current.chatInputBorder,
                    cursorColor = MaterialTheme.colorScheme.primary,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                ),
                supportingText = {
                    Text(
                        "${username.length}/${UsernamePolicy.MAX_LENGTH}",
                        color = if (username.length > 45) MaterialTheme.colorScheme.error else LocalChatPalette.current.textSecondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            errorMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text(
                stringResource(
                    R.string.settings_username_profile_url,
                    com.maodouchat.network.ApiConfig.BASE_URL.removePrefix("https://").removePrefix("http://").trimEnd('/') + "/u/" + username,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = if (username.length >= UsernamePolicy.MIN_LENGTH) MaterialTheme.colorScheme.primary else LocalChatPalette.current.textHint,
            )
        }
    }
}
