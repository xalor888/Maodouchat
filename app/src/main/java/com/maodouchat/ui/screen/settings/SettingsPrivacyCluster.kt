package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.conversation.ExploreVisibilityOption
import com.maodouchat.domain.conversation.exploreVisibilityOption
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouSwitchVisualOnly
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun PrivacyDialog(
    showOnline: Boolean,
    onlineVisibility: String,
    showStatus: Boolean,
    searchable: Boolean,
    defaultPostVisibility: String,
    visibilityOptions: List<Pair<String, String>>,
    isSaving: Boolean,
    onShowOnlineChange: (Boolean) -> Unit,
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

    MaodouDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = stringResource(R.string.settings_privacy),
        confirmButton = {
            MaodouButton(onClick = onSave, enabled = !isSaving, style = MaodouButtonStyle.Filled) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(MaodouDesign.Size.iconDense),
                        strokeWidth = MaodouDesign.Stroke.emphasis,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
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
                // D2：等宽分段控件，三段固定 1/3 宽 + 单行省略，避免「Nobod / y」断行与按钮不等宽
                SettingsSegmentedRow(
                    selectedIndex = selectedOnlineIdx,
                    onSelect = { idx -> onOnlineVisibilityChange(onlineOptions[idx].first) },
                    options = onlineOptions.map { it.second },
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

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
}

@Composable
private fun PrivacySwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
        }
        Spacer(Modifier.width(MaodouDesign.Spacing.sm))
        MaodouSwitchVisualOnly(checked = checked, enabled = enabled)
    }
}

@Composable
internal fun BlockedUsersDialog(
    blockedUsers: List<UserDto>,
    isLoading: Boolean,
    isUpdating: Boolean,
    errorMessage: String?,
    onUnblock: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = androidx.compose.runtime.remember(blockedUsers, query) {
        val q = query.trim()
        if (q.isEmpty()) blockedUsers
        else blockedUsers.filter { user ->
            user.name.contains(q, ignoreCase = true) ||
                user.id.contains(q, ignoreCase = true) ||
                user.status.contains(q, ignoreCase = true)
        }
    }
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_blocked_users),
        confirmButton = {
            TextButton(onClick = onRefresh, enabled = !isLoading && !isUpdating) {
                Text(stringResource(R.string.common_refresh))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isUpdating) {
                Text(stringResource(R.string.common_done))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            when {
                isLoading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconDense), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                        Text(stringResource(R.string.blocked_loading), color = LocalChatPalette.current.textSecondary)
                    }
                }
                blockedUsers.isEmpty() -> if (errorMessage.isNullOrBlank()) {
                    Text(stringResource(R.string.blocked_empty), color = LocalChatPalette.current.textSecondary)
                }
                else -> {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        shape = MaodouDesign.DesignShapes.control,
                        placeholder = { Text(stringResource(R.string.blocked_search_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (filtered.isEmpty()) {
                        Text(stringResource(R.string.blocked_search_empty), color = LocalChatPalette.current.textSecondary)
                    } else {
                        filtered.forEach { user ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Avatar(name = user.name, avatarUrl = user.avatar, size = AvatarSize.SM, isOnline = user.isOnline)
                                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(user.name.ifBlank { user.id }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        listOfNotNull(user.id, user.status.takeIf { it.isNotBlank() }).joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LocalChatPalette.current.textHint,
                                    )
                                }
                                TextButton(enabled = !isUpdating, onClick = { onUnblock(user.id) }) {
                                    Text(stringResource(R.string.blocked_unblock))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun privacyVisibilityLabel(value: String): String = when (exploreVisibilityOption(value)) {
    ExploreVisibilityOption.Contacts -> stringResource(R.string.explore_visibility_contacts)
    ExploreVisibilityOption.Private -> stringResource(R.string.explore_visibility_private)
    ExploreVisibilityOption.Public -> stringResource(R.string.explore_visibility_public)
}
