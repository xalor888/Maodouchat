package com.maodouchat.ui.screen.settings

import android.annotation.SuppressLint
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.core.session.SensitiveAction
import com.maodouchat.security.SensitiveActionGate
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouListButton
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MaodouchatTheme
import com.maodouchat.ui.theme.MotionTokens

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun SettingsScreen(
    onLogout: () -> Unit = {},
    onBack: () -> Unit = {},
    onOpenAccountSecurity: () -> Unit = {},
    onOpenMyReports: () -> Unit = {},
    onOpenBlockedUsers: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onOpenGeneral: () -> Unit = {},
    onOpenAiPrivacy: () -> Unit = {},
    onOpenAgent: () -> Unit = {},
    onOpenModeration: () -> Unit = {},
    onOpenMyQrCode: () -> Unit = {},
    onOpenStarredMessages: () -> Unit = {},
    onOpenMyPosts: () -> Unit = {},
    onOpenServer: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val motion = LocalMotionSettings.current
    val scrollState = rememberScrollState()
    var animPlayed by rememberSaveable { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val sensitiveAuthTitle = stringResource(R.string.sensitive_auth_title)
    val sensitiveAuthLogout = stringResource(R.string.sensitive_auth_logout)
    val sensitiveAuthFailed = stringResource(R.string.sensitive_auth_failed)

    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? -> uri?.let { viewModel.uploadAvatar(it) } }

    LaunchedEffect(Unit) { animPlayed = true }
    LaunchedEffect(state.isLoggedOut) { if (state.isLoggedOut) onLogout() }
    LaunchedEffect(state.successMessage) {
        state.successMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearSuccessMessage()
        }
    }
    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Short)
            viewModel.clearErrorMessage()
        }
    }

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.settings_title),
                scrollState = scrollState,
                largeTitle = true,
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = FloatingBottomBarContentPadding),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                // D1：底部留白必须落在**滚动容器外层**（padding 在 verticalScroll 之前）。
                // 此前是滚动内容里放 `Spacer(height = 128.dp + 48.dp)`——Spacer 自己也在滚动内容里，
                // 滚到底时被一起滚出视口，留白等于不存在，「About」行被悬浮底栏压住。
                .padding(
                    top = innerPadding.calculateTopPadding() + MaodouDesign.Spacing.xs,
                    bottom = FloatingBottomBarContentPadding + MaodouDesign.Spacing.md,
                )
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
        ) {
            AnimatedVisibility(
                visible = animPlayed,
                enter = fadeIn(tween(motion.duration(MotionTokens.Emphasized))),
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
                    onEditNameChange = { viewModel.onEditNameChange(it) },
                    onStartEdit = { viewModel.startEditing() },
                    onSaveEdit = { viewModel.saveProfile() },
                    onCancelEdit = { viewModel.cancelEditing() },
                    onChangeAvatar = {
                        avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onRemoveAvatar = viewModel::removeAvatar,
                    onOpenMyQr = onOpenMyQrCode,
                    onEditStatus = { viewModel.openStatusEditor() },
                    onSetUsername = { viewModel.openUsernameEditor() },
                )
            }

            // Account, collections & safety (keeps SettingsScreenUiTest targets immediately visible)
            SettingsGroup {
                SettingsItem(icon = Icons.Outlined.Security, title = stringResource(R.string.settings_account_security), onClick = onOpenAccountSecurity)
                SettingsItem(icon = Icons.Outlined.QrCode, title = stringResource(R.string.profile_my_qr), onClick = onOpenMyQrCode)
                SettingsItem(icon = Icons.Outlined.StarOutline, title = stringResource(R.string.settings_starred_messages), onClick = onOpenStarredMessages)
                SettingsItem(icon = Icons.AutoMirrored.Outlined.Article, title = stringResource(R.string.settings_my_posts), onClick = onOpenMyPosts)
                SettingsItem(icon = Icons.Outlined.Flag, title = stringResource(R.string.settings_my_reports), onClick = onOpenMyReports)
                SettingsItem(icon = Icons.Outlined.Block, title = stringResource(R.string.settings_blocked_users), onClick = onOpenBlockedUsers)
            }

            // Preferences & AI
            SettingsGroup {
                SettingsItem(icon = Icons.Outlined.Notifications, title = stringResource(R.string.settings_notifications), onClick = onOpenNotifications)
                SettingsItem(icon = Icons.Outlined.PrivacyTip, title = stringResource(R.string.settings_privacy), onClick = { viewModel.openPrivacy() })
                SettingsItem(icon = Icons.Outlined.VerifiedUser, title = stringResource(R.string.settings_ai_privacy), onClick = onOpenAiPrivacy)
                if (com.maodouchat.ai.AiEntryPolicy.shouldShowGlobalAiEntry(context)) {
                    SettingsItem(icon = Icons.Outlined.AutoAwesome, title = stringResource(R.string.agent_title), onClick = onOpenAgent)
                }
                if (state.isModerator) {
                    SettingsItem(icon = Icons.Outlined.Security, title = stringResource(R.string.settings_moderation), onClick = onOpenModeration)
                }
                SettingsItem(icon = Icons.Outlined.Brightness6, title = stringResource(R.string.settings_general), onClick = onOpenGeneral)
            }

            // Connection & app info
            SettingsGroup {
                SettingsItem(
                    icon = Icons.Outlined.Public,
                    title = stringResource(R.string.settings_server),
                    subtitle = stringResource(R.string.settings_server_subtitle),
                    onClick = onOpenServer,
                )
                SettingsItem(
                    icon = Icons.Outlined.Share,
                    title = stringResource(R.string.settings_share_profile),
                    onClick = {
                        val url = state.publicProfileUrl ?: com.maodouchat.network.ApiConfig.BASE_URL.trimEnd('/')
                        val sendIntent = android.content.Intent().apply {
                            action = android.content.Intent.ACTION_SEND
                            putExtra(
                                android.content.Intent.EXTRA_TEXT,
                                context.getString(R.string.public_profile_share_text, state.userName, url)
                            )
                            type = "text/plain"
                        }
                        context.startActivity(
                            android.content.Intent.createChooser(sendIntent, context.getString(R.string.common_share))
                        )
                    },
                )
                SettingsItem(icon = Icons.Outlined.Article, title = stringResource(R.string.about_title), onClick = onOpenAbout)
            }

            // Sign out button card
            MaodouListCard(modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal)) {
                MaodouListButton(
                    text = stringResource(R.string.settings_logout),
                    destructive = true,
                    centered = true,
                    onClick = { showLogoutConfirm = true },
                )
            }
        }
    }

    if (showLogoutConfirm) {
        MaodouDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = stringResource(R.string.settings_logout),
            message = stringResource(R.string.settings_logout_message),
            confirmButton = {
                TextButton(onClick = {
                    showLogoutConfirm = false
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
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }) {
                    Text(stringResource(R.string.settings_logout_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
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
            onUnblock = viewModel::unblockUser,
            onRefresh = viewModel::loadBlockedUsers,
            onDismiss = viewModel::closeBlockedUsers,
        )
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun SettingsScreenPreview() { MaodouchatTheme { SettingsScreen() } }
