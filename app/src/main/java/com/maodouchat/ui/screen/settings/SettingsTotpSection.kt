package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.session.SensitiveAction
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.SensitiveActionGate
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.component.mochi.MaodouStatusChip
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.OnlineGreen
import kotlinx.coroutines.launch

/**
 * 两步验证（TOTP 2FA）设置区。
 * 修复：
 * 1) 合并重复的 LaunchedEffect(userId)，消除并发重复 statusRaw() 请求与忙态竞态；
 * 2) 已开启 TOTP 时同样显示 6 位验证码输入框，使「关闭两步验证」链路真正可用。
 */
@Composable
internal fun SettingsTotpSection(userId: String) {
    val context = LocalContext.current
    val disableTotpTitle = stringResource(R.string.settings_totp_disable)
    var totpEnabled by remember(userId) { mutableStateOf(false) }
    var totpBusy by remember(userId) { mutableStateOf(false) }
    var totpSecret by remember(userId) { mutableStateOf<String?>(null) }
    var totpUri by remember(userId) { mutableStateOf<String?>(null) }
    var totpCodeInput by rememberSaveable(userId) { mutableStateOf("") }
    var totpMessage by remember(userId) { mutableStateOf<String?>(null) }
    val totpScope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current

    val sessionExpiredMessage = stringResource(R.string.error_session_expired)
    val totpLoadFailedMessage = stringResource(R.string.settings_totp_load_failed)
    val totpSetupHint = stringResource(R.string.settings_totp_setup_hint)
    val totpSetupFailedMessage = stringResource(R.string.settings_totp_setup_failed)
    val totpEnabledMessage = stringResource(R.string.settings_totp_enabled)
    val totpConfirmFailedMessage = stringResource(R.string.settings_totp_confirm_failed)
    val totpDisableCodeRequiredMessage = stringResource(R.string.settings_totp_disable_code_required)
    val totpDisabledMessage = stringResource(R.string.settings_totp_disabled)
    val totpDisableFailedMessage = stringResource(R.string.settings_totp_disable_failed)
    val totpSecretCopiedMessage = stringResource(R.string.settings_totp_secret_copied)
    val totpUriCopiedMessage = stringResource(R.string.settings_totp_uri_copied)
    val knownServerErrorStrings = rememberSettingsServerErrorStrings()

    fun isCurrentTotpOwner(expectedUserId: String): Boolean =
        BackgroundSessionGate.mayContinue(expectedUserId = expectedUserId)

    LaunchedEffect(userId) {
        val ownerUserId = userId
        if (ownerUserId.isBlank() || !isCurrentTotpOwner(ownerUserId)) return@LaunchedEffect
        totpBusy = true
        try {
            com.maodouchat.data.repository.TotpNetworkRepository().statusRaw().fold(
                onSuccess = { raw ->
                    if (!isCurrentTotpOwner(ownerUserId)) return@fold
                    runCatching { org.json.JSONObject(raw).optBoolean("enabled", false) }
                        .onSuccess { enabled -> totpEnabled = enabled }
                        .onFailure { totpMessage = totpLoadFailedMessage }
                },
                onFailure = {
                    if (isCurrentTotpOwner(ownerUserId)) totpMessage = SettingsServerErrorText.localize(it.message, totpLoadFailedMessage, knownServerErrorStrings)
                }
            )
        } finally {
            if (isCurrentTotpOwner(ownerUserId)) {
                totpBusy = false
            }
        }
    }

    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
    MaodouListCard(
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
        showDividers = false,
    ) {
        Column(
            modifier = Modifier.padding(MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.settings_totp_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                MaodouStatusChip(
                    text = stringResource(if (totpEnabled) R.string.settings_totp_status_enabled else R.string.settings_totp_status_disabled),
                    containerColor = if (totpEnabled) OnlineGreen.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (totpEnabled) OnlineGreen else LocalChatPalette.current.textSecondary,
                )
            }
            Text(
                stringResource(R.string.settings_totp_desc),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            totpMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }

            totpSecret?.let { secret ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.settings_totp_secret, secret),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        @Suppress("DEPRECATION")
                        clipboardManager.setText(AnnotatedString(secret))
                        totpMessage = totpSecretCopiedMessage
                    }) {
                        Icon(
                            Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.settings_totp_copy_secret),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                totpUri?.let { uri ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            uri,
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalChatPalette.current.textHint,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            @Suppress("DEPRECATION")
                            clipboardManager.setText(AnnotatedString(uri))
                            totpMessage = totpUriCopiedMessage
                        }) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.settings_totp_copy_uri),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            if (totpSecret != null || totpEnabled) {
                OutlinedTextField(
                    value = totpCodeInput,
                    onValueChange = { totpCodeInput = it.filter(Char::isDigit).take(6) },
                    label = { Text(stringResource(R.string.login_totp_label)) },
                    singleLine = true,
                    shape = MaodouDesign.DesignShapes.control,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (totpSecret != null) {
                MaodouButton(
                    onClick = {
                        if (totpBusy) return@MaodouButton
                        val ownerUserId = userId
                        if (!isCurrentTotpOwner(ownerUserId)) {
                            totpMessage = sessionExpiredMessage
                            return@MaodouButton
                        }
                        val code = totpCodeInput
                        totpBusy = true
                        totpScope.launch {
                            try {
                                val result = com.maodouchat.data.repository.TotpNetworkRepository().confirm(code = code)
                                if (!isCurrentTotpOwner(ownerUserId)) return@launch
                                result.onSuccess {
                                    totpEnabled = true
                                    totpSecret = null
                                    totpUri = null
                                    totpCodeInput = ""
                                    totpMessage = totpEnabledMessage
                                }.onFailure {
                                    totpMessage = SettingsServerErrorText.localize(it.message, totpConfirmFailedMessage, knownServerErrorStrings)
                                }
                            } finally {
                                if (isCurrentTotpOwner(ownerUserId)) totpBusy = false
                            }
                        }
                    },
                    enabled = !totpBusy && totpCodeInput.length == 6,
                    style = MaodouButtonStyle.Filled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_totp_confirm_enable))
                }
            }

            if (!totpEnabled) {
                MaodouButton(
                    onClick = {
                        if (totpBusy) return@MaodouButton
                        val ownerUserId = userId
                        if (!isCurrentTotpOwner(ownerUserId)) {
                            totpMessage = sessionExpiredMessage
                            return@MaodouButton
                        }
                        totpBusy = true
                        totpScope.launch {
                            try {
                                val result = com.maodouchat.data.repository.TotpNetworkRepository().setup()
                                if (!isCurrentTotpOwner(ownerUserId)) return@launch
                                result.onSuccess { raw ->
                                    runCatching { org.json.JSONObject(raw) }
                                        .onSuccess { payload ->
                                            val secret = payload.optString("secret").trim()
                                            val uri = payload.optString("otpauthUrl").trim()
                                            if (secret.isBlank() || uri.isBlank()) {
                                                totpSecret = null
                                                totpUri = null
                                                totpMessage = totpSetupFailedMessage
                                            } else {
                                                totpSecret = secret
                                                totpUri = uri
                                                totpMessage = totpSetupHint
                                            }
                                        }
                                        .onFailure { totpMessage = totpSetupFailedMessage }
                                }.onFailure {
                                    totpMessage = SettingsServerErrorText.localize(it.message, totpSetupFailedMessage, knownServerErrorStrings)
                                }
                            } finally {
                                if (isCurrentTotpOwner(ownerUserId)) totpBusy = false
                            }
                        }
                    },
                    enabled = !totpBusy,
                    style = MaodouButtonStyle.Filled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_totp_setup))
                }
            } else {
                MaodouButton(
                    onClick = {
                        if (totpBusy) return@MaodouButton
                        if (totpCodeInput.length != 6) {
                            totpMessage = totpDisableCodeRequiredMessage
                            return@MaodouButton
                        }
                        val ownerUserId = userId
                        if (!isCurrentTotpOwner(ownerUserId)) {
                            totpMessage = sessionExpiredMessage
                            return@MaodouButton
                        }
                        val code = totpCodeInput
                        SensitiveActionGate.confirm(
                            context = context,
                            action = SensitiveAction.DISABLE_TOTP,
                            title = disableTotpTitle,
                            onSuccess = {
                                totpBusy = true
                                totpScope.launch {
                                    try {
                                        val disable = com.maodouchat.data.repository.TotpNetworkRepository().disable(code = code)
                                        if (!isCurrentTotpOwner(ownerUserId)) return@launch
                                        disable.onSuccess {
                                            totpEnabled = false
                                            totpSecret = null
                                            totpUri = null
                                            totpCodeInput = ""
                                            totpMessage = totpDisabledMessage
                                        }.onFailure {
                                            totpMessage = SettingsServerErrorText.localize(it.message, totpDisableFailedMessage, knownServerErrorStrings)
                                        }
                                    } finally {
                                        if (isCurrentTotpOwner(ownerUserId)) totpBusy = false
                                    }
                                }
                            },
                        )
                    },
                    enabled = !totpBusy && totpCodeInput.length == 6,
                    style = MaodouButtonStyle.Destructive,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_totp_disable))
                }
            }
        }
    }
}
