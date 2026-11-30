package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.ServerChangeResult
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.theme.Error
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ServerSettingsScreen(
    onBack: () -> Unit = {},
    onServerChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val currentBase = remember { com.maodouchat.network.ApiConfig.BASE_URL }
    var input by remember { mutableStateOf(currentBase) }
    var result by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var pendingSwitchUrl by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val serverSavedText = stringResource(R.string.settings_server_saved)
    val serverTestingText = stringResource(R.string.settings_server_testing)
    val serverTestSuccessText = stringResource(R.string.settings_server_test_success)
    val serverTestFailedText = stringResource(R.string.settings_server_test_failed)
    val serverResetDoneText = stringResource(R.string.settings_server_reset_done)

    val applyServerSwitch: (String) -> Unit = { url ->
        isWorking = true
        result = serverTestingText
        scope.launch {
            when (val change = com.maodouchat.network.ApiConfig.switchServer(url, context)) {
                is ServerChangeResult.Failed -> {
                    result = change.message
                }
                ServerChangeResult.Unchanged -> {
                    result = serverTestSuccessText
                }
                ServerChangeResult.Changed -> {
                    result = serverSavedText
                    com.maodouchat.network.ServerSwitchEffects.applyAfterServerChanged()
                    com.maodouchat.slim.OnDemandStickerStore.invalidateServerState()
                    com.maodouchat.network.ServerIdentity.refreshAsync()
                    onServerChanged()
                }
            }
            isWorking = false
        }
    }

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.settings_server),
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
                    // D4：二级页无悬浮底栏，但内容仍需避开系统导航栏。
                    bottom = rememberSecondaryScreenBottomPadding(),
                ),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.lg),
        ) {
            if (com.maodouchat.network.ApiConfig.isUsingRuntimeServer) {
                ThirdPartyServerCard()
            }

            // 分组标题与卡内首行标题重复（Current server / Current server）→ 去掉分组标题。
            MaodouListSection(
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                Text(
                    text = stringResource(R.string.settings_server_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalChatPalette.current.textSecondary,
                    modifier = Modifier.padding(MaodouDesign.Spacing.lg),
                )
                MaodouListRow(
                    title = stringResource(R.string.settings_server_current),
                    value = currentBase,
                    chevron = false,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(R.string.settings_server_input_label)) },
                    placeholder = { Text("https://chat.example.com") },
                    singleLine = true,
                    shape = MaodouDesign.DesignShapes.control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(MaodouDesign.Spacing.lg),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact),
            ) {
                MaodouButton(
                    onClick = {
                        if (isWorking) return@MaodouButton
                        isWorking = true
                        result = serverTestingText
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                com.maodouchat.network.ApiConfig.testConnection(input)
                            }
                            result = if (ok) serverTestSuccessText else serverTestFailedText
                            isWorking = false
                        }
                    },
                    enabled = !isWorking,
                    style = MaodouButtonStyle.Outlined,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.settings_server_test))
                }

                MaodouButton(
                    onClick = {
                        if (isWorking) return@MaodouButton
                        val validationError = com.maodouchat.network.ApiConfig.validateServerAddress(input, context)
                        if (validationError != null) {
                            result = validationError
                            return@MaodouButton
                        }
                        isWorking = true
                        result = serverTestingText
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                com.maodouchat.network.ApiConfig.testConnection(input)
                            }
                            if (!ok) {
                                result = serverTestFailedText
                                isWorking = false
                            } else {
                                isWorking = false
                                val normalizedInput =
                                    com.maodouchat.domain.messaging.ServerUrlNormalizationPolicy.normalizeBaseUrl(input)
                                val normalizedCurrent =
                                    com.maodouchat.domain.messaging.ServerUrlNormalizationPolicy.normalizeBaseUrl(currentBase)
                                if (normalizedInput == normalizedCurrent) {
                                    result = serverTestSuccessText
                                } else {
                                    result = null
                                    pendingSwitchUrl = input
                                }
                            }
                        }
                    },
                    enabled = !isWorking,
                    style = MaodouButtonStyle.Filled,
                    modifier = Modifier.weight(1.4f),
                ) {
                    Text(stringResource(R.string.settings_server_save))
                }
            }

            Text(
                text = result ?: stringResource(R.string.settings_server_ws_hint),
                style = MaterialTheme.typography.bodySmall,
                color = result?.let {
                    if (it == serverSavedText || it == serverTestSuccessText || it == serverTestingText) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Error
                    }
                } ?: LocalChatPalette.current.textSecondary,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            )

            MaodouListCard(modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal)) {
                MaodouListRow(
                    title = stringResource(R.string.settings_server_reset),
                    subtitle = stringResource(R.string.settings_server_reset_subtitle),
                    leadingIcon = Icons.Outlined.RestartAlt,
                    onClick = { showResetConfirm = true },
                )
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        }
    }

    pendingSwitchUrl?.let { url ->
        MaodouDialog(
            onDismissRequest = { if (!isWorking) pendingSwitchUrl = null },
            title = stringResource(R.string.settings_server_switch_confirm_title),
            message = stringResource(R.string.settings_server_switch_confirm_message),
            confirmButton = {
                TextButton(
                    enabled = !isWorking,
                    onClick = {
                        pendingSwitchUrl = null
                        applyServerSwitch(url)
                    },
                ) {
                    Text(
                        stringResource(R.string.settings_server_switch_confirm_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !isWorking, onClick = { pendingSwitchUrl = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (showResetConfirm) {
        MaodouDialog(
            onDismissRequest = { showResetConfirm = false },
            title = stringResource(R.string.settings_server_reset),
            message = stringResource(R.string.settings_server_reset_confirm),
            confirmButton = {
                TextButton(enabled = !isWorking, onClick = {
                    showResetConfirm = false
                    isWorking = true
                    scope.launch {
                        when (val change = com.maodouchat.network.ApiConfig.resetToDefault(context)) {
                            is ServerChangeResult.Failed -> {
                                result = change.message
                            }
                            ServerChangeResult.Unchanged -> {
                                input = com.maodouchat.network.ApiConfig.BASE_URL
                                result = serverResetDoneText
                            }
                            ServerChangeResult.Changed -> {
                                input = com.maodouchat.network.ApiConfig.BASE_URL
                                result = serverResetDoneText
                                com.maodouchat.network.ServerSwitchEffects.applyAfterServerChanged()
                                com.maodouchat.slim.OnDemandStickerStore.invalidateServerState()
                                com.maodouchat.network.ServerIdentity.clear()
                                onServerChanged()
                            }
                        }
                        isWorking = false
                    }
                }) {
                    Text(stringResource(R.string.common_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}
