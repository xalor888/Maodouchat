package com.maodouchat.ui.screen.settings

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.component.mochi.MaodouListSwitchRow
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.Secret2faGatePrefs
import com.maodouchat.util.SecretAutoDestroyPrefs
import com.maodouchat.util.SecretDeviceVerifyPrefs
import com.maodouchat.util.SecretForwardWhitelistPrefs
import com.maodouchat.util.SecretNewDeviceRiskPrefs
import com.maodouchat.util.SecretScreenshotBurnPrefs
import com.maodouchat.util.SecretSessionNoticePrefs
import com.maodouchat.util.SecretSimChangePrefs

/** B2 密聊安全分区（完整行点击开关；if (false) 禁用块原样保留）。 */
@SuppressLint("LocalContextGetResourceValueCall")
@Composable
internal fun AccountSecuritySecretSection(userId: String) {
    val context = LocalContext.current
    var secretScreenshotBurnEnabled by remember(userId) { mutableStateOf(SecretScreenshotBurnPrefs.isEnabled(context)) }
    var secretAutoDestroyEnabled by remember(userId) { mutableStateOf(SecretAutoDestroyPrefs.isEnabled(context)) }
    var secretForwardWhitelistEnabled by remember(userId) { mutableStateOf(SecretForwardWhitelistPrefs.isEnabled(context)) }
    var secretSimChangeEnabled by remember(userId) { mutableStateOf(SecretSimChangePrefs.isEnabled(context)) }
    var secret2faGateEnabled by remember(userId) { mutableStateOf(Secret2faGatePrefs.isEnabled(context)) }
    var secretNewDeviceRiskEnabled by remember(userId) { mutableStateOf(SecretNewDeviceRiskPrefs.isEnabled(context)) }
    var secretDeviceVerifyEnabled by remember(userId) { mutableStateOf(SecretDeviceVerifyPrefs.isEnabled(context)) }
    var secretSessionNoticeEnabled by remember(userId) { mutableStateOf(SecretSessionNoticePrefs.isEnabled(context)) }

    MaodouListSection(
        header = stringResource(R.string.security_section_secret),
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
            Column {
                Text(stringResource(R.string.settings_secret_security), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(stringResource(R.string.settings_secret_security_hint), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
            }
        }
        MaodouListSwitchRow(
            title = stringResource(R.string.secret_screenshot_burn_title),
            subtitle = stringResource(R.string.secret_screenshot_burn_subtitle),
            checked = secretScreenshotBurnEnabled,
            onCheckedChange = { enabled ->
                SecretScreenshotBurnPrefs.setEnabled(context, enabled)
                secretScreenshotBurnEnabled = enabled
                Toast.makeText(
                    context,
                    context.getString(if (enabled) R.string.secret_screenshot_burn_enabled_toast else R.string.secret_screenshot_burn_disabled_toast),
                    Toast.LENGTH_SHORT,
                ).show()
            },
        )
        SettingsStateCaption(
            text = stringResource(
                if (secretScreenshotBurnEnabled) R.string.secret_screenshot_burn_state_on
                else R.string.secret_screenshot_burn_state_off,
            ),
            highlight = secretScreenshotBurnEnabled,
        )
    }
}
