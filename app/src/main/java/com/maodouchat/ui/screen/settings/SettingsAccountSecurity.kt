package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.Level
import com.maodouchat.core.model.PasswordStrength
import com.maodouchat.core.model.PasswordStrengthResult
import com.maodouchat.core.model.Suggestion
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.Error
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.UnreadRed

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
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.error)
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

@Composable
internal fun ChangePasswordDialog(
    oldPassword: String,
    newPassword: String,
    confirmPassword: String,
    isSaving: Boolean,
    errorMessage: String?,
    onOldChange: (String) -> Unit,
    onNewChange: (String) -> Unit,
    onConfirmChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit
) {
    val strength = PasswordStrength.evaluate(newPassword)
    MaodouDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = stringResource(R.string.account_change_password),
        confirmButton = {
            TextButton(onClick = onSubmit, enabled = !isSaving && strength.level != Level.WEAK) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                } else {
                    Text(stringResource(R.string.common_save), color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
            PasswordField(label = stringResource(R.string.account_old_password), value = oldPassword, onValueChange = onOldChange)
            PasswordField(label = stringResource(R.string.account_new_password), value = newPassword, onValueChange = onNewChange)
            if (newPassword.isNotEmpty()) {
                PasswordStrengthIndicator(strength = strength)
            }
            PasswordField(label = stringResource(R.string.account_confirm_new_password), value = confirmPassword, onValueChange = onConfirmChange)
            if (!errorMessage.isNullOrBlank()) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun PasswordStrengthIndicator(strength: PasswordStrengthResult) {
    val suggestionEnter = stringResource(R.string.password_suggestion_enter)
    val suggestionLength = stringResource(R.string.password_suggestion_length)
    val suggestionDigit = stringResource(R.string.password_suggestion_digit)
    val suggestionLowercase = stringResource(R.string.password_suggestion_lowercase)
    val suggestionUppercase = stringResource(R.string.password_suggestion_uppercase)
    val suggestionLabels = remember(
        suggestionEnter,
        suggestionLength,
        suggestionDigit,
        suggestionLowercase,
        suggestionUppercase,
    ) {
        mapOf(
            Suggestion.ENTER_PASSWORD to suggestionEnter,
            Suggestion.USE_MINIMUM_LENGTH to suggestionLength,
            Suggestion.ADD_DIGIT to suggestionDigit,
            Suggestion.ADD_LOWERCASE to suggestionLowercase,
            Suggestion.ADD_UPPERCASE to suggestionUppercase,
        )
    }
    val (color, label) = when (strength.level) {
        Level.WEAK -> Error to stringResource(R.string.password_strength_weak)
        Level.FAIR -> UnreadRed to stringResource(R.string.password_strength_fair)
        Level.STRONG -> MaterialTheme.colorScheme.primary to stringResource(R.string.password_strength_strong)
        Level.VERY_STRONG -> MaterialTheme.colorScheme.primary to stringResource(R.string.password_strength_very_strong)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.password_strength_label), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
            Text(label, style = MaterialTheme.typography.bodySmall, color = color)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(4) { idx ->
                val filled = idx < strength.score
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .background(if (filled) color else LocalChatPalette.current.chatInputBorder, RoundedCornerShape(2.dp))
                )
            }
        }
        if (strength.suggestions.isNotEmpty() && strength.level != Level.VERY_STRONG) {
            Text(
                stringResource(
                    R.string.password_suggestions,
                    strength.suggestions.joinToString(", ") { suggestion ->
                        suggestionLabels[suggestion] ?: suggestion.name
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textHint,
            )
        }
    }
}

internal fun Suggestion.labelRes(): Int = when (this) {
    Suggestion.ENTER_PASSWORD -> R.string.password_suggestion_enter
    Suggestion.USE_MINIMUM_LENGTH -> R.string.password_suggestion_length
    Suggestion.ADD_DIGIT -> R.string.password_suggestion_digit
    Suggestion.ADD_LOWERCASE -> R.string.password_suggestion_lowercase
    Suggestion.ADD_UPPERCASE -> R.string.password_suggestion_uppercase
}

@Composable
internal fun PasswordField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        shape = MaodouDesign.DesignShapes.control,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = LocalChatPalette.current.chatInputBackground,
            unfocusedContainerColor = LocalChatPalette.current.chatInputBackground,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = LocalChatPalette.current.chatInputBorder,
            cursorColor = MaterialTheme.colorScheme.primary,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}
