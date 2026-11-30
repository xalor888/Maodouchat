package com.maodouchat.ui.screen.settings

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.MainActivity
import com.maodouchat.R
import com.maodouchat.core.session.SensitiveAction
import com.maodouchat.security.AppLockManager
import com.maodouchat.security.ScreenSecureManager
import com.maodouchat.security.SensitiveActionGate
import com.maodouchat.security.findActivity
import com.maodouchat.ui.component.mochi.MaodouChip
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.component.mochi.MaodouListSwitchRow
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.RuntimeFlags

/** 应用锁分区：应用锁开关/超时、敏感操作门禁、防截屏（整行可点 + 48dp 芯片触控区）。 */
@Composable
internal fun AccountSecurityAppLockSection(
    userId: String,
    appLockEnabled: Boolean,
    onAppLockEnabledChange: (Boolean) -> Unit,
    viewModel: SettingsViewModel = viewModel()
) {
    val context = LocalContext.current
    val appLockUnavailableMsg = stringResource(R.string.settings_app_lock_unavailable)
    var appLockTimeout by remember(userId) { mutableLongStateOf(AppLockManager.getTimeoutMinutes(context)) }
    val appLockRuntimeOn = remember { RuntimeFlags.isEnabled(context, RuntimeFlags.APP_LOCK) }
    var appLockError by remember(userId) { mutableStateOf<String?>(null) }
    var sensitiveGateEnabled by remember(userId) { mutableStateOf(SensitiveActionGate.isEnabled(context)) }
    var screenSecureEnabled by remember(userId) { mutableStateOf(ScreenSecureManager.isEnabled(context)) }

    val sensitiveAuthTitle = stringResource(R.string.sensitive_auth_title)
    val sensitiveAuthDisableLock = stringResource(R.string.sensitive_auth_disable_app_lock)
    val sensitiveAuthFailed = stringResource(R.string.sensitive_auth_failed)

    MaodouListSection(
        header = stringResource(R.string.security_section_lock),
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
    ) {
        MaodouListSwitchRow(
            title = stringResource(R.string.settings_app_lock),
            subtitle = stringResource(R.string.settings_app_lock_subtitle),
            leadingIcon = Icons.Outlined.Lock,
            checked = appLockEnabled,
            onCheckedChange = { enabled ->
                if (!enabled && appLockEnabled) {
                    SensitiveActionGate.confirm(
                        context = context,
                        action = SensitiveAction.DISABLE_APP_LOCK,
                        title = sensitiveAuthTitle,
                        subtitle = sensitiveAuthDisableLock,
                        onSuccess = {
                            val changed = AppLockManager.setEnabled(context, false)
                            if (changed) {
                                onAppLockEnabledChange(false)
                                appLockError = null
                            } else {
                                onAppLockEnabledChange(AppLockManager.isEnabled(context))
                                appLockError = appLockUnavailableMsg
                            }
                        },
                        onFailure = { msg ->
                            Toast.makeText(
                                context,
                                msg?.takeIf { it.isNotBlank() } ?: sensitiveAuthFailed,
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                } else {
                    if (!appLockRuntimeOn && enabled) {
                        onAppLockEnabledChange(false)
                        return@MaodouListSwitchRow
                    }
                    val changed = AppLockManager.setEnabled(context, enabled)
                    if (changed) {
                        onAppLockEnabledChange(enabled)
                        appLockError = null
                        if (enabled) {
                            sensitiveGateEnabled = SensitiveActionGate.isEnabled(context)
                        }
                    } else {
                        onAppLockEnabledChange(AppLockManager.isEnabled(context))
                        appLockError = appLockUnavailableMsg
                    }
                }
            },
        )
        appLockError?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.xs),
            )
        }
        SettingsStateCaption(
            text = stringResource(
                if (appLockEnabled) R.string.settings_app_lock_state_on else R.string.settings_app_lock_state_off,
            ),
            highlight = appLockEnabled,
        )
        if (appLockEnabled) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            ) {
                Text(
                    stringResource(R.string.settings_app_lock_timeout),
                    style = MaterialTheme.typography.labelLarge,
                    color = LocalChatPalette.current.textSecondary,
                )
                val timeoutOptions = listOf(
                    1L to R.string.settings_app_lock_timeout_1min,
                    2L to R.string.settings_app_lock_timeout_2min,
                    5L to R.string.settings_app_lock_timeout_5min,
                    10L to R.string.settings_app_lock_timeout_10min,
                    15L to R.string.settings_app_lock_timeout_15min,
                    30L to R.string.settings_app_lock_timeout_30min,
                    60L to R.string.settings_app_lock_timeout_60min,
                    120L to R.string.settings_app_lock_timeout_120min,
                    240L to R.string.settings_app_lock_timeout_240min,
                    360L to R.string.settings_app_lock_timeout_360min,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                ) {
                    timeoutOptions.forEach { (minutes, label) ->
                        MaodouChip(
                            label = stringResource(label),
                            selected = appLockTimeout == minutes,
                            onClick = {
                                appLockTimeout = minutes
                                AppLockManager.setTimeoutMinutes(context, minutes)
                                viewModel.pushSecurityClientPrefs(appLockTimeoutMinutes = minutes)
                            },
                        )
                    }
                }
            }
            MaodouListSwitchRow(
                title = stringResource(R.string.settings_sensitive_gate),
                subtitle = stringResource(R.string.settings_sensitive_gate_subtitle),
                checked = sensitiveGateEnabled,
                onCheckedChange = { enabled ->
                    SensitiveActionGate.setEnabled(context, enabled)
                    sensitiveGateEnabled = enabled
                    viewModel.pushSecurityClientPrefs(sensitiveGateEnabled = enabled)
                },
            )
        }
        MaodouListSwitchRow(
            title = stringResource(R.string.settings_screen_secure),
            subtitle = stringResource(R.string.settings_screen_secure_subtitle),
            leadingIcon = Icons.Outlined.Security,
            checked = screenSecureEnabled,
            onCheckedChange = { enabled ->
                ScreenSecureManager.setEnabled(context, enabled)
                screenSecureEnabled = enabled
                viewModel.pushSecurityClientPrefs(screenSecureEnabled = enabled)
                (context.findActivity() as? MainActivity)
                    ?.notifyScreenSecurePreferenceChanged()
            },
        )
        SettingsStateCaption(
            text = stringResource(
                if (screenSecureEnabled) R.string.settings_screen_secure_state_on else R.string.settings_screen_secure_state_off,
            ),
            highlight = screenSecureEnabled,
        )
    }
}
