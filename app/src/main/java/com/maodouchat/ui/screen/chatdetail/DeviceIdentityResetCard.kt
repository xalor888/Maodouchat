package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.crypto.SignalIdentityResetCoordinator
import com.maodouchat.crypto.SignalProtocolAccess
import com.maodouchat.core.model.UserFacingErrorPolicy
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.launch

/**
 * 单设备重装后的死锁出口。
 *
 * 本机 PENDING 且没有其它 CONFIRMED 设备时，用户无法自助批准、旧设备也删不掉，
 * 只能在密码二次确认后显式重置身份。服务端清空全部设备/密钥后，本机重新注册成为首设备。
 */
@Composable
internal fun DeviceIdentityResetBanner() {
    val protocol = SignalProtocolAccess.protocol
    val required by SignalIdentityResetCoordinator
        .deviceResetRequiredFlow(protocol)
        .collectAsStateWithLifecycle()
    if (!required) return

    var showConfirm by remember { mutableStateOf(false) }
    val palette = LocalChatPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.error.copy(alpha = 0.10f))
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact)
    ) {
        Icon(
            Icons.Outlined.Security,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(MaodouDesign.Size.iconCompact),
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.device_reset_required_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                text = stringResource(R.string.device_reset_required_body),
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
            )
        }
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        MaodouButton(
            onClick = { showConfirm = true },
            style = MaodouButtonStyle.Outlined,
        ) {
            Text(stringResource(R.string.device_reset_action))
        }
    }

    if (showConfirm) {
        DeviceIdentityResetDialog(onDismiss = { showConfirm = false })
    }
}

@Composable
private fun DeviceIdentityResetDialog(onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val failedText = stringResource(R.string.device_reset_failed)

    MaodouDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = stringResource(R.string.device_reset_confirm_title),
        message = stringResource(R.string.device_reset_confirm_body),
        confirmButton = {
            MaodouButton(
                onClick = {
                    if (isSubmitting) return@MaodouButton
                    val session = CurrentSession.snapshot()
                    val token = session.token.orEmpty()
                    val userId = session.userId.orEmpty()
                    if (password.isBlank() || token.isBlank() || userId.isBlank()) {
                        errorText = null
                        return@MaodouButton
                    }
                    isSubmitting = true
                    errorText = null
                    scope.launch {
                        val result = SignalIdentityResetCoordinator.reset(
                            protocol = SignalProtocolAccess.protocol,
                            token = token,
                            password = password,
                            userId = userId,
                        )
                        isSubmitting = false
                        if (result.isSuccess) {
                            onDismiss()
                        } else {
                            errorText = UserFacingErrorPolicy.resolve(
                                error = result.exceptionOrNull(),
                                fallback = failedText
                            )
                        }
                    }
                },
                style = MaodouButtonStyle.Destructive,
                enabled = !isSubmitting && password.isNotBlank(),
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                        strokeWidth = MaodouDesign.Stroke.actionIndicator,
                        color = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    Text(stringResource(R.string.device_reset_confirm_action))
                }
            }
        },
        dismissButton = {
            MaodouButton(
                onClick = onDismiss,
                style = MaodouButtonStyle.Text,
                enabled = !isSubmitting,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.device_reset_password_label)) },
                singleLine = true,
                enabled = !isSubmitting,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            errorText?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
