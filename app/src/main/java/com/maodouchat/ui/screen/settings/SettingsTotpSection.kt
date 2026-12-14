package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maodouchat.R
import com.maodouchat.core.session.SensitiveAction
import com.maodouchat.domain.messaging.TotpActionPolicy
import com.maodouchat.domain.messaging.TotpCodeStatus
import com.maodouchat.domain.messaging.TotpState
import com.maodouchat.security.SensitiveActionGate
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.security.totp.TotpDisableResult
import com.maodouchat.security.totp.TotpSettingsController
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.component.mochi.MaodouStatusChip
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.OnlineGreen
import kotlinx.coroutines.launch
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * 两步验证（TOTP 2FA）唯一设置入口。
 *
 * P1-SEC-03：旧 TotpSetupDialog 与本节两套状态互相打架；现在全部动作走
 * [TotpSettingsController] → [com.maodouchat.security.totp.TotpCoordinator]，
 * 禁用 2FA 固定「6 位码校验 → SensitiveActionGate → 网络」。
 */
@Composable
internal fun SettingsTotpSection(userId: String) {
    val context = LocalContext.current
    val controller = remember(userId) { TotpSettingsController.create() }
    val state by controller.state.collectAsStateWithLifecycle()
    var codeInput by rememberSaveable(userId) { mutableStateOf("") }
    var message by remember(userId) { mutableStateOf<String?>(null) }
    var working by remember(userId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val knownServerErrors = rememberSettingsServerErrorStrings()

    val setup = state as? TotpState.SetupReady
    val enabled = state as? TotpState.Enabled
    val busy = working ||
        state is TotpState.Loading ||
        setup?.isConfirming == true ||
        enabled?.isWorking == true
    val stateError = when (val current = state) {
        is TotpState.Error -> current.message
        is TotpState.SetupReady -> current.error
        is TotpState.Enabled -> current.error
        else -> null
    }
    val displayMessage = message ?: stateError
    val codeComplete = TotpActionPolicy.codeStatus(codeInput) == TotpCodeStatus.COMPLETE

    val loadFailed = stringResource(R.string.settings_totp_load_failed)
    val setupHint = stringResource(R.string.settings_totp_setup_hint)
    val setupFailed = stringResource(R.string.settings_totp_setup_failed)
    val enabledMessage = stringResource(R.string.settings_totp_enabled)
    val confirmFailed = stringResource(R.string.settings_totp_confirm_failed)
    val disableCodeRequired = stringResource(R.string.settings_totp_disable_code_required)
    val disabledMessage = stringResource(R.string.settings_totp_disabled)
    val disableFailed = stringResource(R.string.settings_totp_disable_failed)
    val codesRegenerated = stringResource(R.string.settings_totp_codes_regenerated)
    val codesCopied = stringResource(R.string.settings_totp_codes_copied)
    val regenerateFailed = stringResource(R.string.settings_totp_regenerate_failed)
    val totpTitleLabel = stringResource(R.string.settings_totp_title)
    val recoveryCodesLabel = stringResource(R.string.totp_backup_codes_title)
    val secretCopied = stringResource(R.string.settings_totp_secret_copied)
    val uriCopied = stringResource(R.string.settings_totp_uri_copied)
    val disableTitle = stringResource(R.string.settings_totp_disable)

    LaunchedEffect(userId) {
        if (userId.isBlank()) return@LaunchedEffect
        working = true
        controller.loadStatus()
            .onFailure { message = SettingsServerErrorText.localize(it, loadFailed, knownServerErrors) }
        working = false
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
                    text = stringResource(
                        if (enabled != null) R.string.settings_totp_status_enabled
                        else R.string.settings_totp_status_disabled
                    ),
                    containerColor = if (enabled != null) {
                        OnlineGreen.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (enabled != null) OnlineGreen else LocalChatPalette.current.textSecondary,
                )
            }
            Text(
                stringResource(R.string.settings_totp_desc),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            displayMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }

            setup?.let { ready ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.settings_totp_secret, ready.secret),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        SensitiveClipboard.copySensitive(
                            context = context,
                            label = totpTitleLabel,
                            text = ready.secret,
                        )
                        message = secretCopied
                    }) {
                        Icon(
                            Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.settings_totp_copy_secret),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                ready.otpauthUrl?.let { uri ->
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
                            SensitiveClipboard.copySensitive(
                                context = context,
                                label = totpTitleLabel,
                                text = uri,
                            )
                            message = uriCopied
                        }) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.settings_totp_copy_uri),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                Text(
                    setupHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
            }

            if (setup != null || enabled != null) {
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = { codeInput = TotpActionPolicy.normalizeCode(it) },
                    label = { Text(stringResource(R.string.login_totp_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    shape = MaodouDesign.DesignShapes.control,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (setup != null) {
                MaodouButton(
                    onClick = {
                        if (busy) return@MaodouButton
                        working = true
                        scope.launch {
                            controller.confirmSetup(codeInput)
                                .onSuccess {
                                    codeInput = ""
                                    message = enabledMessage
                                }
                                .onFailure {
                                    message = SettingsServerErrorText.localize(it, confirmFailed, knownServerErrors)
                                }
                            working = false
                        }
                    },
                    enabled = !busy && codeComplete,
                    style = MaodouButtonStyle.Filled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_totp_confirm_enable))
                }
            }

            if (enabled == null && setup == null) {
                MaodouButton(
                    onClick = {
                        if (busy) return@MaodouButton
                        working = true
                        scope.launch {
                            controller.startSetup()
                                .onSuccess { message = setupHint }
                                .onFailure {
                                    message = SettingsServerErrorText.localize(it, setupFailed, knownServerErrors)
                                }
                            working = false
                        }
                    },
                    enabled = !busy,
                    style = MaodouButtonStyle.Filled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_totp_setup))
                }
            }

            if (enabled != null) {
                enabled.recoveryCodes.takeIf { it.isNotEmpty() }?.let { codes ->
                    Text(
                        stringResource(R.string.totp_backup_codes_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        stringResource(R.string.totp_backup_codes_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                    codes.forEach { code ->
                        Text(
                            code,
                            style = MaterialTheme.typography.bodyLarge,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    MaodouButton(
                        onClick = {
                            SensitiveClipboard.copySensitive(
                                context = context,
                                label = recoveryCodesLabel,
                                text = codes.joinToString("\n"),
                            )
                            message = codesCopied
                        },
                        style = MaodouButtonStyle.Text,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.common_copy))
                    }
                }
                MaodouButton(
                    onClick = {
                        if (busy) return@MaodouButton
                        working = true
                        scope.launch {
                            controller.regenerateCodes(codeInput)
                                .onSuccess {
                                    codeInput = ""
                                    message = codesRegenerated
                                }
                                .onFailure {
                                    message = SettingsServerErrorText.localize(it, regenerateFailed, knownServerErrors)
                                }
                            working = false
                        }
                    },
                    enabled = !busy && codeComplete,
                    style = MaodouButtonStyle.Tonal,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.totp_regenerate_codes))
                }
                MaodouButton(
                    onClick = {
                        if (busy) return@MaodouButton
                        if (!codeComplete) {
                            message = disableCodeRequired
                            return@MaodouButton
                        }
                        working = true
                        scope.launch {
                            val gate: suspend () -> Boolean = {
                                suspendCancellableCoroutine { continuation ->
                                    SensitiveActionGate.confirm(
                                        context = context,
                                        action = SensitiveAction.DISABLE_TOTP,
                                        title = disableTitle,
                                        onSuccess = { if (continuation.isActive) continuation.resume(true) },
                                        onFailure = { if (continuation.isActive) continuation.resume(false) },
                                    )
                                }
                            }
                            when (val result = controller.disable(codeInput, gate)) {
                                TotpDisableResult.Disabled -> {
                                    codeInput = ""
                                    message = disabledMessage
                                }
                                TotpDisableResult.CodeRequired -> message = disableCodeRequired
                                TotpDisableResult.SensitiveActionDenied -> Unit
                                is TotpDisableResult.Failed -> {
                                    message = SettingsServerErrorText.localize(
                                        result.error,
                                        disableFailed,
                                        knownServerErrors,
                                    )
                                }
                            }
                            working = false
                        }
                    },
                    enabled = !busy && codeComplete,
                    style = MaodouButtonStyle.Destructive,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_totp_disable))
                }
            }
        }
    }
}
