package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun DeleteAccountDialog(
    password: String,
    isDeleting: Boolean,
    errorMessage: String?,
    onPasswordChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit
) {
    MaodouDialog(
        onDismissRequest = { if (!isDeleting) onDismiss() },
        title = stringResource(R.string.account_delete),
        confirmButton = {
            TextButton(onClick = onSubmit, enabled = !isDeleting && password.isNotBlank()) {
                if (isDeleting) {
                    CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.error)
                } else {
                    Text(stringResource(R.string.account_confirm_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isDeleting) {
                Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
            Text(
                stringResource(R.string.account_delete_description),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            PasswordField(label = stringResource(R.string.account_current_password), value = password, onValueChange = onPasswordChange)
            if (!errorMessage.isNullOrBlank()) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
