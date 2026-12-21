package com.maodouchat.ui.screen.settings

import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maodouchat.R
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.theme.LocalChatPalette
import kotlinx.coroutines.launch

/**
 * 独立可挂载的「解绑第三方登录」入口。
 *
 * 仅在服务端 OIDC status 返回 `enabled=true` 时显示；点击先弹确认对话框，
 * 确认后经 [OidcUnlinkController] 调用 `POST /api/auth/oidc/unlink`。
 */
@Composable
internal fun AccountSecurityOidcUnlinkSection(
    userId: String,
    controller: OidcUnlinkController = remember(userId) { OidcUnlinkController() },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsStateWithLifecycle()

    val successText = stringResource(R.string.account_oidc_unlink_success)
    val notLinkedText = stringResource(R.string.account_oidc_unlink_not_linked)
    val lastLoginMethodText = stringResource(R.string.account_oidc_unlink_last_login_method)
    val failedText = stringResource(R.string.account_oidc_unlink_failed)

    LaunchedEffect(userId) {
        if (userId.isNotBlank()) {
            controller.loadStatus()
        }
    }

    if (!state.oidcEnabled) return

    SecurityGroup {
        MaodouListRow(
            title = stringResource(R.string.account_oidc_unlink_title),
            subtitle = stringResource(R.string.account_oidc_unlink_subtitle),
            leadingIcon = Icons.Outlined.LinkOff,
            chevron = false,
            enabled = !state.isWorking,
            loading = state.isWorking,
            onClick = { controller.requestUnlink() },
        )
    }

    if (state.showConfirmDialog) {
        MaodouDialog(
            onDismissRequest = { controller.dismissDialog() },
            title = stringResource(R.string.account_oidc_unlink_confirm_title),
            message = stringResource(R.string.account_oidc_unlink_confirm_message),
            confirmButton = {
                TextButton(
                    enabled = !state.isWorking,
                    onClick = {
                        scope.launch {
                            when (val outcome = controller.confirmUnlink()) {
                                is OidcUnlinkOutcome.Completed -> {
                                    val text = when (outcome.message) {
                                        OidcUnlinkMessage.UNLINKED -> successText
                                        OidcUnlinkMessage.NOT_LINKED -> notLinkedText
                                        OidcUnlinkMessage.LAST_LOGIN_METHOD -> lastLoginMethodText
                                        OidcUnlinkMessage.FAILED -> failedText
                                    }
                                    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                                }
                                OidcUnlinkOutcome.Ignored -> Unit
                            }
                        }
                    },
                ) {
                    Text(
                        stringResource(R.string.account_oidc_unlink_confirm_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !state.isWorking,
                    onClick = { controller.dismissDialog() },
                ) {
                    Text(
                        stringResource(R.string.common_cancel),
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
            },
        )
    }
}
