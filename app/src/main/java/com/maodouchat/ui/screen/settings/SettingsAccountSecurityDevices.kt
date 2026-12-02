package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.SettingsUiState
import com.maodouchat.domain.contacts.AccountDeviceFilterPolicy
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Smartphone

/**
 * 「已登录设备」区块（G 从 [AccountSecurityScreen] 拆出，纯搬移，不改判断）。
 *
 * 设备列表带搜索过滤、当前设备确认门槛、逐设备重命名/移除回调。
 */
@Composable
internal fun AccountSecurityDevicesSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onPendingRemove: (Int) -> Unit,
    onRename: (Int, String) -> Unit,
) {
        SettingsDeviceIdentityResetSection()
        // 分组标题与卡内首行标题重复（Signed-in devices）→ 去掉分组标题，保留卡内标题。
        MaodouListSection(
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
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact),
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
                    CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconDense), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.primary)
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
                                onRename = { onRename(device.deviceId, device.deviceName) },
                                onRemove = { onPendingRemove(device.deviceId) },
                                onConfirm = { viewModel.confirmMyDevice(device.deviceId) },
                            )
                        }
                    }
                }
            }
        }
}
