package com.maodouchat.ui.screen.settings

import android.annotation.SuppressLint
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.ViewQuilt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MaodouchatTheme

/**
 * 「通用」页 — 外观主题 + 聊天视觉 + 消息与媒体 + 存储与工具
 */
@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun GeneralSettingsScreen(
    onBack: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenWatermarkForensic: () -> Unit = {},
    onOpenDeveloperBots: () -> Unit = {},
    onOpenThemeEditor: () -> Unit = {},
    onOpenThemeWorkbench: () -> Unit = {},
    viewModel: GeneralSettingsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    var showClearConfirm by remember { mutableStateOf(false) }
    var showRotateWatermarkConfirm by remember { mutableStateOf(false) }
    var showRevokeWatermarkConfirm by remember { mutableStateOf(false) }
    var enterToSend by remember { mutableStateOf(com.maodouchat.util.ComposerPreferences.enterToSend(context)) }
    var customWallpaperUri by remember {
        mutableStateOf(com.maodouchat.util.ChatAppearancePreferences.getCustomWallpaperUri(context))
    }

    LaunchedEffect(state.infoMessage) {
        val message = state.infoMessage ?: return@LaunchedEffect
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        viewModel.consumeInfoMessage()
    }

    val customWallpaperPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val stored = com.maodouchat.util.ChatAppearancePreferences.persistCustomWallpaper(context, uri.toString())
            if (stored != null) {
                customWallpaperUri = stored
                Toast.makeText(context, context.getString(R.string.general_custom_wallpaper_set), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, context.getString(R.string.general_custom_wallpaper_set_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val floatingDockOn by com.maodouchat.util.ChromePreferences.floatingDock.collectAsStateWithLifecycle()
    val serverIdentity by com.maodouchat.network.ServerIdentity.current.collectAsStateWithLifecycle()
    val isDefaultTheme = true

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.settings_general),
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
                    // 二级页需避开系统导航栏。
                    bottom = rememberSecondaryScreenBottomPadding(),
                ),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.lg),
        ) {
            // 分组标题与卡内首行标题重复（Theme / Theme）→ 去掉分组标题，保留卡内标题。
            MaodouListSection(
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                ThemeRow(currentTheme = state.themeMode, onThemeChange = viewModel::setThemeMode)
                AccentColorRow(current = state.accentColor, onChange = viewModel::setAccentColor)
                SwitchRow(
                    title = stringResource(R.string.general_floating_dock),
                    subtitle = stringResource(R.string.general_floating_dock_subtitle),
                    checked = if (isDefaultTheme) floatingDockOn else false,
                    enabled = isDefaultTheme,
                    onCheckedChange = { com.maodouchat.util.ChromePreferences.setFloatingDockEnabled(context, it) },
                )
                MaodouListRow(
                    title = stringResource(R.string.theme_editor_title),
                    subtitle = stringResource(R.string.theme_editor_hint),
                    leadingIcon = Icons.Outlined.Palette,
                    onClick = onOpenThemeEditor,
                )
                MaodouListRow(
                    title = stringResource(R.string.settings_theme_workbench_title),
                    subtitle = stringResource(R.string.settings_theme_workbench_subtitle),
                    leadingIcon = Icons.Outlined.ViewQuilt,
                    onClick = onOpenThemeWorkbench,
                )
            }

            // 分组标题与卡内首行标题重复（Chat wallpaper / Chat wallpaper）→ 去掉分组标题。
            ChatAppearanceSection(
                state = state,
                viewModel = viewModel,
                context = context,
                customWallpaperUri = customWallpaperUri,
                onPickCustomWallpaper = {
                    customWallpaperPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onClearCustomWallpaper = {
                    com.maodouchat.util.ChatAppearancePreferences.clearCustomWallpaperUri(context)
                    customWallpaperUri = null
                    Toast.makeText(context, context.getString(R.string.general_custom_wallpaper_cleared), Toast.LENGTH_SHORT).show()
                },
            )

            // 分组标题与卡内首行标题重复（Language / Language）→ 同上。
            MaodouListSection(
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                LanguageRow(
                    currentLanguage = state.languageMode,
                    onLanguageChange = { mode ->
                        viewModel.setLanguageMode(mode)
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            context.findActivity()?.recreate()
                        }
                    },
                )
                LinkPreviewSwitchRow(
                    enabled = state.linkPreviewEnabled,
                    onEnabledChange = viewModel::setLinkPreviewEnabled,
                )
                TextWatermarkSwitchRow(
                    enabled = state.textWatermarkEnabled,
                    onEnabledChange = viewModel::setTextWatermarkEnabled,
                )
                MaodouListRow(
                    title = stringResource(R.string.general_watermark_rotate_title),
                    subtitle = state.watermarkKeyId?.let { kid ->
                        stringResource(R.string.general_watermark_rotate_subtitle, kid)
                    } ?: stringResource(R.string.general_watermark_rotate_subtitle_empty),
                    leadingIcon = Icons.Outlined.Sync,
                    enabled = !state.watermarkKeyBusy,
                    onClick = { showRotateWatermarkConfirm = true },
                )
                MaodouListRow(
                    title = stringResource(R.string.general_watermark_revoke_title),
                    subtitle = stringResource(R.string.general_watermark_revoke_subtitle),
                    leadingIcon = Icons.Outlined.Block,
                    destructive = true,
                    enabled = state.watermarkKeyId != null && !state.watermarkKeyBusy,
                    onClick = { showRevokeWatermarkConfirm = true },
                )
                UnreadPrioritySwitchRow(
                    enabled = state.unreadPriorityEnabled,
                    onEnabledChange = viewModel::setUnreadPriorityEnabled,
                )
                EnterToSendSwitchRow(
                    enabled = enterToSend,
                    onEnabledChange = { next ->
                        com.maodouchat.util.ComposerPreferences.setEnterToSend(context, next)
                        enterToSend = com.maodouchat.util.ComposerPreferences.enterToSend(context)
                    },
                )
                MediaAutoDownloadRow(
                    currentMode = state.mediaAutoDownloadMode,
                    onModeChange = viewModel::setMediaAutoDownloadMode,
                )
            }

            // 分组标题与卡内首行标题重复（Clear cache / Clear cache）→ 同上。
            MaodouListSection(
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                MaodouListRow(
                    title = stringResource(R.string.general_clear_cache),
                    subtitle = stringResource(R.string.general_cache_summary, state.cacheSizeText),
                    leadingIcon = Icons.Outlined.DeleteOutline,
                    onClick = { showClearConfirm = true },
                )
                MaodouListRow(
                    title = stringResource(R.string.watermark_forensic_entry),
                    subtitle = stringResource(R.string.watermark_forensic_desc),
                    leadingIcon = Icons.Outlined.Security,
                    onClick = onOpenWatermarkForensic,
                )
                // lite 档自托管实例**没有** /api/bots 路由面 —— 能力位说不可用就不渲染入口，
                // 否则用户点进去只能拿到 404（Round 310 记录的落差，此处按服务端 features 隐藏）。
                if (shouldShowBotEntry(serverIdentity)) {
                    MaodouListRow(
                        title = stringResource(R.string.developer_bots_entry),
                        subtitle = stringResource(R.string.developer_bots_desc),
                        leadingIcon = Icons.Outlined.SmartToy,
                        onClick = onOpenDeveloperBots,
                    )
                }
                MaodouListRow(
                    title = stringResource(R.string.general_about),
                    subtitle = stringResource(R.string.general_about_summary),
                    leadingIcon = Icons.Outlined.Info,
                    onClick = onOpenAbout,
                )
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        }
    }

    if (showClearConfirm) {
        MaodouDialog(
            onDismissRequest = { showClearConfirm = false },
            title = stringResource(R.string.general_clear_cache),
            message = stringResource(R.string.general_clear_cache_message),
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    viewModel.clearCache()
                }) {
                    Text(stringResource(R.string.common_clear), color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            },
        )
    }

    if (showRotateWatermarkConfirm) {
        MaodouDialog(
            onDismissRequest = { showRotateWatermarkConfirm = false },
            title = stringResource(R.string.general_watermark_rotate_confirm_title),
            message = stringResource(R.string.general_watermark_rotate_confirm_message),
            confirmButton = {
                TextButton(onClick = {
                    showRotateWatermarkConfirm = false
                    viewModel.rotateWatermarkKey()
                }) {
                    Text(
                        stringResource(R.string.general_watermark_rotate_confirm_action),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showRotateWatermarkConfirm = false }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            },
        )
    }

    val activeWatermarkKeyId = state.watermarkKeyId
    if (showRevokeWatermarkConfirm && activeWatermarkKeyId != null) {
        MaodouDialog(
            onDismissRequest = { showRevokeWatermarkConfirm = false },
            title = stringResource(R.string.general_watermark_revoke_confirm_title),
            message = stringResource(R.string.general_watermark_revoke_confirm_message, activeWatermarkKeyId),
            confirmButton = {
                TextButton(onClick = {
                    showRevokeWatermarkConfirm = false
                    viewModel.revokeActiveWatermarkKey()
                }) {
                    Text(
                        stringResource(R.string.general_watermark_revoke_confirm_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showRevokeWatermarkConfirm = false }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            },
        )
    }
}

@Composable
@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
private fun SettingsSubScreensPreview() {
    MaodouchatTheme { GeneralSettingsScreen(onBack = {}) }
}

/**
 * 「我的机器人」入口是否展示。
 *
 * 抽成纯函数是为了**能被单测钉住**：真正的判断只有一行，但它决定"lite 用户会不会点进 404"，
 * 埋在 Composable 里就只能靠人眼保证。语义：服务端明确说不可用（false）才隐藏；
 * `null`（还没拉到 `/api/server/info`）或旧服务端缺字段（默认 true）都**照常展示**，
 * 宁可显示后 404，也不要因为一次网络失败把功能藏起来。
 */
internal fun shouldShowBotEntry(info: com.maodouchat.core.model.ServerInfo?): Boolean =
    info?.botFeaturesAvailable != false
