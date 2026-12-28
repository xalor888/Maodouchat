package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.UserDto
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun BlockedUsersDialog(
    blockedUsers: List<UserDto>,
    isLoading: Boolean,
    isUpdating: Boolean,
    errorMessage: String?,
    onUnblock: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(blockedUsers, query) {
        filterBlockedDialogUsers(blockedUsers, query)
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
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            when {
                isLoading -> {
                    PrivacyDialogLoadingRow(message = stringResource(R.string.blocked_loading))
                }
                blockedUsers.isEmpty() -> if (errorMessage.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.blocked_empty),
                        color = LocalChatPalette.current.textSecondary,
                    )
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
                        Text(
                            text = stringResource(R.string.blocked_search_empty),
                            color = LocalChatPalette.current.textSecondary,
                        )
                    } else {
                        filtered.forEach { user ->
                            PrivacyUserIdentityRow(
                                user = user,
                                subtitle = listOfNotNull(
                                    user.id,
                                    user.status.takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                trailing = {
                                    TextButton(
                                        enabled = !isUpdating,
                                        onClick = { onUnblock(user.id) },
                                    ) {
                                        Text(stringResource(R.string.blocked_unblock))
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
