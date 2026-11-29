package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.domain.contacts.AccountDeviceFilterPolicy
import com.maodouchat.security.AppLockManager
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 安全中心：设备列表、E2EE 状态、应用锁、两步验证与账号操作。
 * 修复：补齐 GlassTopBar + 返回按钮（此前 onBack 参数未接线且无顶部导航栏）。
 */
@Composable
fun AccountSecurityScreen(
    onBack: () -> Unit = {},
    onOpenMyQrCode: () -> Unit = {},
    onLogout: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    var oldPassword by rememberSaveable(state.userId) { mutableStateOf("") }
    var newPassword by rememberSaveable(state.userId) { mutableStateOf("") }
    var confirmPassword by rememberSaveable(state.userId) { mutableStateOf("") }
    var showChangeDialog by remember(state.userId) { mutableStateOf(false) }
    var pendingRemoveDeviceId by remember(state.userId) { mutableStateOf<Int?>(null) }
    var renameDeviceId by remember(state.userId) { mutableStateOf<Int?>(null) }
    var renameDraft by rememberSaveable(state.userId) { mutableStateOf("") }
    var showDeleteAccountDialog by remember(state.userId) { mutableStateOf(false) }
    var deletePassword by rememberSaveable(state.userId) { mutableStateOf("") }
    var showLogoutAllConfirm by remember(state.userId) { mutableStateOf(false) }
    var showTotpSetupDialog by remember(state.userId) { mutableStateOf(false) }

    val e2eeReady = remember(state.userId) {
        val userId = state.userId
        userId.isNotBlank() && runCatching {
            com.maodouchat.security.SignalIdentityAccess.isInitializedFor(userId)
        }.getOrDefault(false)
    }
    val localFingerprint = remember(e2eeReady, state.userId) {
        if (!e2eeReady) null
        else runCatching { com.maodouchat.security.SignalIdentityAccess.localIdentityFingerprint() }.getOrNull()
    }
    val confirmedDeviceCount = state.devices.count { it.status == "CONFIRMED" }
    var appLockEnabled by remember(state.userId) { mutableStateOf(AppLockManager.isEnabled(context)) }

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.settings_account_security),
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
                    bottom = MaodouDesign.Spacing.xxl,
                ),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.lg),
        ) {
            SecurityStatusCard(
                e2eeReady = e2eeReady,
                appLockOn = appLockEnabled,
                confirmedDeviceCount = confirmedDeviceCount,
                fingerprint = localFingerprint,
            )

            MaodouListSection(
                header = stringResource(R.string.security_section_about),
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
                ) {
                    Text(
                        stringResource(R.string.security_scope_title),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    Text(
                        stringResource(R.string.security_scope_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
            }

            MaodouListSection(
                header = stringResource(R.string.security_section_account),
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                InfoRow(label = stringResource(R.string.account_id_label), value = state.userId.ifBlank { "—" })
                InfoRow(label = stringResource(R.string.account_nickname), value = state.userName.ifBlank { "—" })
                InfoRow(
                    label = stringResource(R.string.account_status),
                    value = if (state.userStatus.isBlank()) stringResource(R.string.account_not_set) else state.userStatus,
                )
            }

            SecurityGroup {
                MaodouListRow(
                    title = stringResource(R.string.account_change_password),
                    subtitle = stringResource(R.string.account_password_hint),
                    leadingIcon = Icons.Outlined.Key,
                    onClick = { showChangeDialog = true },
                )
                MaodouListRow(
                    title = stringResource(R.string.account_qr),
                    subtitle = stringResource(R.string.account_qr_hint),
                    leadingIcon = Icons.Outlined.QrCode,
                    onClick = onOpenMyQrCode,
                )
                MaodouListRow(
                    title = stringResource(R.string.settings_two_factor),
                    subtitle = stringResource(R.string.settings_two_factor_hint),
                    leadingIcon = Icons.Outlined.Security,
                    onClick = { showTotpSetupDialog = true },
                )
            }
            if (showTotpSetupDialog) {
                TotpSetupDialog(
                    context = context,
                    onDismiss = { showTotpSetupDialog = false },
                )
            }

            MaodouListSection(
                header = stringResource(R.string.security_section_devices),
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.Smartphone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.account_devices), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(stringResource(R.string.account_devices_hint), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
                    }
                    IconButton(onClick = viewModel::loadMyDevices, enabled = !state.isLoadingDevices) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.account_refresh_devices),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                when {
                    state.isLoadingDevices -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.lg),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                            Text(stringResource(R.string.account_loading_devices), color = LocalChatPalette.current.textSecondary, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    state.devices.isEmpty() -> {
                        Text(
                            stringResource(R.string.account_no_devices),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.lg),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalChatPalette.current.textSecondary,
                        )
                    }
                    else -> {
                        var deviceSearch by rememberSaveable(state.userId) { mutableStateOf("") }
                        val filteredDevices = remember(state.devices, deviceSearch) {
                            AccountDeviceFilterPolicy.filter(state.devices, deviceSearch)
                        }
                        if (state.devices.size >= 4) {
                            OutlinedTextField(
                                value = deviceSearch,
                                onValueChange = { deviceSearch = it.take(120) },
                                singleLine = true,
                                shape = MaodouDesign.DesignShapes.control,
                                placeholder = { Text(stringResource(R.string.account_devices_search_hint)) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
                            )
                        }
                        if (filteredDevices.isEmpty()) {
                            Text(
                                stringResource(R.string.account_devices_search_empty),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.lg),
                                style = MaterialTheme.typography.bodyMedium,
                                color = LocalChatPalette.current.textSecondary,
                            )
                        } else {
                            val currentDeviceConfirmed = state.devices.any {
                                (it.isCurrent || it.deviceId == state.currentDeviceId) && it.status == "CONFIRMED"
                            }
                            val isDeviceMutationInProgress = state.removingDeviceId != null ||
                                state.renamingDeviceId != null ||
                                state.confirmingDeviceId != null
                            filteredDevices.forEach { device ->
                                DeviceRow(
                                    device = device,
                                    currentDeviceId = state.currentDeviceId,
                                    isRemoving = state.removingDeviceId == device.deviceId,
                                    isRenaming = state.renamingDeviceId == device.deviceId,
                                    isConfirming = state.confirmingDeviceId == device.deviceId,
                                    isMutationInProgress = isDeviceMutationInProgress,
                                    canConfirm = currentDeviceConfirmed && device.deviceId != state.currentDeviceId,
                                    onRename = {
                                        renameDeviceId = device.deviceId
                                        renameDraft = device.deviceName
                                    },
                                    onRemove = { pendingRemoveDeviceId = device.deviceId },
                                    onConfirm = { viewModel.confirmMyDevice(device.deviceId) },
                                )
                            }
                        }
                    }
                }
            }

            MaodouListSection(
                header = stringResource(R.string.security_section_danger),
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                MaodouListRow(
                    title = stringResource(R.string.account_logout_all),
                    subtitle = stringResource(R.string.account_logout_all_subtitle),
                    leadingIcon = Icons.Outlined.Warning,
                    destructive = true,
                    chevron = false,
                    enabled = !state.isLoggingOutAll,
                    loading = state.isLoggingOutAll,
                    onClick = { showLogoutAllConfirm = true },
                )
                MaodouListRow(
                    title = stringResource(R.string.account_delete),
                    subtitle = stringResource(R.string.account_delete_subtitle),
                    leadingIcon = Icons.Outlined.DeleteOutline,
                    destructive = true,
                    chevron = false,
                    onClick = { showDeleteAccountDialog = true },
                )
            }

            AccountSecurityAppLockSection(
                userId = state.userId,
                appLockEnabled = appLockEnabled,
                onAppLockEnabledChange = { appLockEnabled = it },
            )

            AccountSecuritySecretSection(userId = state.userId)

            SettingsTotpSection(userId = state.userId)
        }
    }

    AccountSecurityDialogs(
        state = state,
        viewModel = viewModel,
        showChangeDialog = showChangeDialog,
        onShowChangeDialogChange = { showChangeDialog = it },
        oldPassword = oldPassword,
        onOldPasswordChange = { oldPassword = it },
        newPassword = newPassword,
        onNewPasswordChange = { newPassword = it },
        confirmPassword = confirmPassword,
        onConfirmPasswordChange = { confirmPassword = it },
        showLogoutAllConfirm = showLogoutAllConfirm,
        onShowLogoutAllConfirmChange = { showLogoutAllConfirm = it },
        showDeleteAccountDialog = showDeleteAccountDialog,
        onShowDeleteAccountDialogChange = { showDeleteAccountDialog = it },
        deletePassword = deletePassword,
        onDeletePasswordChange = { deletePassword = it },
        pendingRemoveDeviceId = pendingRemoveDeviceId,
        onPendingRemoveDeviceIdChange = { pendingRemoveDeviceId = it },
        renameDeviceId = renameDeviceId,
        onRenameDeviceIdChange = { renameDeviceId = it },
        renameDraft = renameDraft,
        onRenameDraftChange = { renameDraft = it },
    )
}
