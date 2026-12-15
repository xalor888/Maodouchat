package com.maodouchat.ui.screen.settings

import android.annotation.SuppressLint
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MaodouchatTheme
import com.maodouchat.ui.theme.MotionTokens

/** 设置一级页列表探针：Compose 测试滚动与断言用。 */
internal const val SettingsScreenListTestTag = "settingsScreenList"

/**
 * 设置一级页。分组：外观 / 通知 / 安全与隐私 / 聊天与存储 / 关于。
 *
 * 分组标题吸顶，复用 [SettingsSectionHeader]（Liquid Glass）；分组可折叠，顶部有搜索入口。
 * 外观与通知区的开关全部读写真实偏好对象，状态与实际生效一致。
 */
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
    onOpenProfile: () -> Unit = {},
    onOpenStarredMessages: () -> Unit = {},
    onOpenMyPosts: () -> Unit = {},
    onOpenServer: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val motion = LocalMotionSettings.current
    val listState = rememberLazyListState()
    val floatingDockOn by com.maodouchat.util.ChromePreferences.floatingDock.collectAsState()
    var animPlayed by rememberSaveable { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    val snackbarHostState = remember { SnackbarHostState() }
    val searchHint = stringResource(R.string.settings_search_hint)

    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? -> uri?.let { viewModel.uploadAvatar(it) } }

    LaunchedEffect(Unit) { animPlayed = true }
    LaunchedEffect(state.isLoggedOut) { if (state.isLoggedOut) onLogout() }
    LaunchedEffect(state.successMessage) {
        state.successMessage?.let { snackbarHostState.showSnackbar(it); viewModel.clearSuccessMessage() }
    }
    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let { snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Short); viewModel.clearErrorMessage() }
    }

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.settings_title),
                listState = listState,
                largeTitle = true,
                actions = {
                    IconButton(onClick = {
                        searchActive = !searchActive
                        if (!searchActive) searchQuery = ""
                    }) {
                        Icon(
                            imageVector = if (searchActive) Icons.Outlined.Close else Icons.Outlined.Search,
                            contentDescription = searchHint,
                        )
                    }
                },
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = rememberSettingsBottomPadding(floatingDockOn)),
            )
        },
    ) { innerPadding ->
        val bottomInset = rememberSettingsBottomPadding(floatingDockOn)
        SettingsHomeList(
            listState = listState,
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + MaodouDesign.Spacing.xs,
                bottom = bottomInset,
            ),
            state = state,
            animPlayed = animPlayed,
            motionDuration = motion.duration(MotionTokens.Emphasized),
            searchActive = searchActive,
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            collapsed = collapsed,
            serverSubtitle = stringResource(R.string.settings_server_subtitle),
            showAgent = com.maodouchat.ai.AiEntryPolicy.shouldShowGlobalAiEntry(context),
            onAvatarPicker = {
                avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onStartEdit = viewModel::startEditing,
            onSaveEdit = viewModel::saveProfile,
            onCancelEdit = viewModel::cancelEditing,
            onEditNameChange = viewModel::onEditNameChange,
            onRemoveAvatar = viewModel::removeAvatar,
            onEditStatus = viewModel::openStatusEditor,
            onSetUsername = viewModel::openUsernameEditor,
            onOpenMyQrCode = onOpenMyQrCode,
            onOpenProfile = onOpenProfile,
            onOpenAccountSecurity = onOpenAccountSecurity,
            onOpenMyReports = onOpenMyReports,
            onOpenBlockedUsers = onOpenBlockedUsers,
            onOpenNotifications = onOpenNotifications,
            onOpenGeneral = onOpenGeneral,
            onOpenAiPrivacy = onOpenAiPrivacy,
            onOpenAgent = onOpenAgent,
            onOpenModeration = onOpenModeration,
            onOpenStarredMessages = onOpenStarredMessages,
            onOpenMyPosts = onOpenMyPosts,
            onOpenServer = onOpenServer,
            onOpenAbout = onOpenAbout,
            onOpenPrivacy = viewModel::openPrivacy,
            onLogoutRequested = { showLogoutConfirm = true },
        )
    }

    SettingsScreenDialogs(
        state = state,
        viewModel = viewModel,
        context = context,
        showLogoutConfirm = showLogoutConfirm,
        onDismissLogout = { showLogoutConfirm = false },
        sensitiveAuthTitle = stringResource(R.string.sensitive_auth_title),
        sensitiveAuthLogout = stringResource(R.string.sensitive_auth_logout),
        sensitiveAuthFailed = stringResource(R.string.sensitive_auth_failed),
    )
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun SettingsScreenPreview() { MaodouchatTheme { SettingsScreen() } }
