package com.maodouchat.ui.screen.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.ui.screen.settings.ProfileCard
import com.maodouchat.ui.screen.settings.SettingsViewModel
import com.maodouchat.ui.screen.settings.StatusEditorDialog
import com.maodouchat.ui.screen.settings.UsernameEditorDialog
import com.maodouchat.ui.screen.settings.rememberSecondaryScreenBottomPadding
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MaodouchatTheme

/**
 * 个人资料页：头像 / 昵称 / 签名 / 用户名 / 我的二维码。
 *
 * 只消费 `SettingsViewModel` 的现有状态与动作，不新建数据逻辑；
 * 头像、昵称、签名、用户名的编辑沿用设置页同一套偏好与弹窗。
 */
@Composable
fun ProfileScreen(
    onBack: () -> Unit = {},
    onOpenMyQrCode: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()
    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? -> uri?.let { viewModel.uploadAvatar(it) } }

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.profile_screen_title),
                onBack = onBack,
                scrollState = scrollState,
                largeTitle = true,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(
                    top = innerPadding.calculateTopPadding() + MaodouDesign.Spacing.xs,
                    bottom = rememberSecondaryScreenBottomPadding(),
                ),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
        ) {
            ProfileCard(
                name = state.userName,
                userId = state.userId,
                avatarUrl = state.userAvatar,
                status = state.userStatus,
                username = state.userUsername,
                isEditing = state.isEditing,
                editName = state.editName,
                isUploading = state.isUploading,
                isSaving = state.isSaving,
                onEditNameChange = viewModel::onEditNameChange,
                onStartEdit = viewModel::startEditing,
                onSaveEdit = viewModel::saveProfile,
                onCancelEdit = viewModel::cancelEditing,
                onChangeAvatar = {
                    avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onRemoveAvatar = viewModel::removeAvatar,
                onOpenMyQr = onOpenMyQrCode,
                onEditStatus = viewModel::openStatusEditor,
                onSetUsername = viewModel::openUsernameEditor,
            )
            Text(
                text = stringResource(R.string.profile_screen_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            )
        }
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
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun ProfileScreenPreview() { MaodouchatTheme { ProfileScreen() } }
