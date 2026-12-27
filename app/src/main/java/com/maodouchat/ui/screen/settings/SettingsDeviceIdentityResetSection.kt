package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.maodouchat.R
import com.maodouchat.crypto.SignalIdentityResetCoordinator
import com.maodouchat.crypto.SignalProtocolAccess
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.launch

/**
 * 安全中心里的设备身份重置入口。
 *
 * 聊天详情已验证同一状态流；设置页此前没有入口，本机 PENDING 且无其它 CONFIRMED
 * 设备的用户从设置进来时无法自助恢复。只在死锁状态出现，避免日常误触。
 */
@Composable
internal fun SettingsDeviceIdentityResetSection() {
    val required by SignalIdentityResetCoordinator
        .deviceResetRequiredFlow(SignalProtocolAccess.protocol)
        .collectAsStateWithLifecycle()
    if (!required) return

    var showConfirm by remember { mutableStateOf(false) }
    MaodouListSection(
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
    ) {
        MaodouListRow(
            title = stringResource(R.string.device_reset_required_title),
            subtitle = stringResource(R.string.device_reset_required_body),
            leadingIcon = Icons.Outlined.Security,
            destructive = true,
            chevron = false,
            onClick = { showConfirm = true },
        )
    }

    if (showConfirm) {
        SettingsDeviceIdentityResetDialog(onDismiss = { showConfirm = false })
    }
}

@Composable
private fun SettingsDeviceIdentityResetDialog(onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val fallback = stringResource(R.string.device_reset_failed)
    val knownStrings = rememberSettingsServerErrorStrings()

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
                        errorText = fallback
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
                            errorText = SettingsServerErrorText.localize(
                                error = result.exceptionOrNull(),
                                fallback = fallback,
                                knownStrings = knownStrings,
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
                        strokeWidth = MaodouDesign.Stroke.emphasis,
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
