package com.maodouchat.ui.screen.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.SettingsUiState
import com.maodouchat.core.session.SensitiveAction
import com.maodouchat.security.SensitiveActionGate
import com.maodouchat.ui.component.mochi.MaodouDialog

/**
 * 设置一级页的全部对话框宿主（退出登录确认 / 状态 / 用户名 / 隐私 / 黑名单）。
 *
 * 从 `SettingsScreen.kt` 抽出，目的只是让主屏保持在行数棘轮以内；状态与回调签名逐字不变。
 */
@Composable
internal fun SettingsScreenDialogs(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    context: Context,
    showLogoutConfirm: Boolean,
    onDismissLogout: () -> Unit,
    sensitiveAuthTitle: String,
    sensitiveAuthLogout: String,
    sensitiveAuthFailed: String,
) {
    if (showLogoutConfirm) {
        MaodouDialog(
            onDismissRequest = onDismissLogout,
            title = stringResource(R.string.settings_logout),
            message = stringResource(R.string.settings_logout_message),
            confirmButton = {
                TextButton(onClick = {
                    onDismissLogout()
                    SensitiveActionGate.confirm(
                        context = context,
                        action = SensitiveAction.LOGOUT,
                        title = sensitiveAuthTitle,
                        subtitle = sensitiveAuthLogout,
                        onSuccess = { viewModel.logout() },
                        onFailure = { msg ->
                            Toast.makeText(
                                context,
                                msg?.takeIf { it.isNotBlank() } ?: sensitiveAuthFailed,
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                }) {
                    Text(stringResource(R.string.settings_logout_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissLogout) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (state.showStatusDialog) {
        StatusEditorDialog(
            status = state.editStatus,
            isSaving = state.isSaving,
            errorMessage = state.errorMessage,
            onStatusChange = viewModel::onEditStatusChange,
            onPreset = viewModel::applyStatusPreset,
            onClear = { viewModel.onEditStatusChange("") },
            onDismiss = viewModel::closeStatusEditor,
            onSave = viewModel::saveStatus,
        )
    }

    if (state.showUsernameDialog) {
        UsernameEditorDialog(
            username = state.editUsername,
            isSaving = state.isSaving,
            errorMessage = state.errorMessage,
            onUsernameChange = viewModel::onEditUsernameChange,
            onDismiss = viewModel::closeUsernameEditor,
            onSave = viewModel::saveUsername,
            onClear = { viewModel.onEditUsernameChange("") },
        )
    }

    if (state.showPrivacyDialog) {
        PrivacyDialog(
            showOnline = state.showOnline,
            onlineVisibility = state.onlineVisibility,
            showStatus = state.showStatus,
            searchable = state.searchable,
            defaultPostVisibility = state.defaultPostVisibility,
            visibilityOptions = viewModel.visibilityOptions,
            isSaving = state.isSavingPrivacy,
            onShowOnlineChange = viewModel::onShowOnlineChange,
            onOnlineVisibilityChange = viewModel::onOnlineVisibilityChange,
            onShowStatusChange = viewModel::onShowStatusChange,
            onSearchableChange = viewModel::onSearchableChange,
            onDefaultVisibilityChange = viewModel::onDefaultVisibilityChange,
            onDismiss = viewModel::closePrivacy,
            onSave = viewModel::savePrivacy,
        )
    }
    if (state.showBlockedUsersDialog) {
        BlockedUsersDialog(
            blockedUsers = state.blockedUsers,
            isLoading = state.isLoadingBlockedUsers,
            isUpdating = state.isUpdatingBlockedUsers,
            errorMessage = state.errorMessage,
            onUnblock = viewModel::unblockUser,
            onRefresh = viewModel::loadBlockedUsers,
            onDismiss = viewModel::closeBlockedUsers,
        )
    }
}
