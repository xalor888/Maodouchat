package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.maodouchat.R
import com.maodouchat.domain.conversation.ExploreVisibilityOption
import com.maodouchat.domain.conversation.exploreVisibilityOption
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouSwitchVisualOnly
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun PrivacyDialog(
    onlineVisibility: String,
    showStatus: Boolean,
    searchable: Boolean,
    defaultPostVisibility: String,
    visibilityOptions: List<Pair<String, String>>,
    isSaving: Boolean,
    onOnlineVisibilityChange: (String) -> Unit,
    onShowStatusChange: (Boolean) -> Unit,
    onSearchableChange: (Boolean) -> Unit,
    onDefaultVisibilityChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    val onlineOptions = listOf(
        "everyone" to stringResource(R.string.privacy_online_everyone),
        "contacts" to stringResource(R.string.privacy_online_contacts),
        "nobody" to stringResource(R.string.privacy_online_nobody),
    )
    val selectedOnlineIdx = onlineOptions.indexOfFirst { it.first == onlineVisibility }.coerceAtLeast(0)
    val selectedPostIdx = visibilityOptions.indexOfFirst { it.first == defaultPostVisibility }.coerceAtLeast(0)
    var showPresenceExceptions by remember { mutableStateOf(false) }

    MaodouDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = stringResource(R.string.settings_privacy),
        confirmButton = {
            PrivacyDialogSaveButton(
                isSaving = isSaving,
                enabled = !isSaving,
                onClick = onSave,
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)) {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)) {
                Text(
                    stringResource(R.string.privacy_show_online_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    stringResource(R.string.privacy_online_visibility_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
                SettingsSegmentedRow(
                    selectedIndex = selectedOnlineIdx,
                    onSelect = { idx -> onOnlineVisibilityChange(onlineOptions[idx].first) },
                    options = onlineOptions.map { it.second },
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            PresenceExceptionsEntryRow(
                enabled = !isSaving,
                onClick = { showPresenceExceptions = true },
            )

            PrivacySwitchRow(
                title = stringResource(R.string.privacy_show_status_title),
                subtitle = stringResource(R.string.privacy_show_status_subtitle),
                checked = showStatus,
                enabled = !isSaving,
                onCheckedChange = onShowStatusChange,
            )
            PrivacySwitchRow(
                title = stringResource(R.string.privacy_searchable_title),
                subtitle = stringResource(R.string.privacy_searchable_subtitle),
                checked = searchable,
                enabled = !isSaving,
                onCheckedChange = onSearchableChange,
            )

            if (visibilityOptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                    Text(
                        stringResource(R.string.privacy_default_post_visibility),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    SettingsSegmentedRow(
                        selectedIndex = selectedPostIdx,
                        onSelect = { idx -> onDefaultVisibilityChange(visibilityOptions[idx].first) },
                        options = visibilityOptions.map { privacyVisibilityLabel(it.first) },
                        enabled = !isSaving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (showPresenceExceptions) {
        PresenceExceptionsDialog(
            onDismiss = { showPresenceExceptions = false },
        )
    }
}

@Composable
private fun PresenceExceptionsEntryRow(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    PrivacyDialogRow(
        title = stringResource(R.string.privacy_presence_exceptions_title),
        subtitle = stringResource(R.string.privacy_presence_exceptions_subtitle),
        modifier = Modifier
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.ArrowForwardIos,
            contentDescription = null,
            tint = LocalChatPalette.current.textSecondary,
            modifier = Modifier.size(MaodouDesign.Size.iconSmall),
        )
    }
}

@Composable
private fun PrivacySwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    PrivacyDialogRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    ) {
        MaodouSwitchVisualOnly(checked = checked, enabled = enabled)
    }
}

@Composable
private fun privacyVisibilityLabel(value: String): String = when (exploreVisibilityOption(value)) {
    ExploreVisibilityOption.Contacts -> stringResource(R.string.explore_visibility_contacts)
    ExploreVisibilityOption.Private -> stringResource(R.string.explore_visibility_private)
    ExploreVisibilityOption.Public -> stringResource(R.string.explore_visibility_public)
}
