package com.maodouchat.ui.screen.settings

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.domain.messaging.NotificationPermissionGuidancePolicy
import com.maodouchat.domain.messaging.formatDndTime
import com.maodouchat.notification.NotificationInfrastructure
import com.maodouchat.notification.NotificationPostPermission
import com.maodouchat.notification.NotificationPreferences
import com.maodouchat.ui.component.mochi.MaodouChip
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 「新消息通知」页 — 推送状态、提醒开关、独立铃声与免打扰时段。
 */
@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun NotificationSettingsScreen(
    onBack: () -> Unit = {},
    viewModel: NotificationSettingsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showDndDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var notificationsGranted by remember { mutableStateOf(NotificationPostPermission.isGranted(context)) }
    LifecycleResumeEffect(context) {
        notificationsGranted = NotificationPostPermission.isGranted(context)
        onPauseOrDispose { }
    }
    val scrollState = rememberScrollState()
    val ringtoneDefault = stringResource(R.string.notifications_ringtone_default)

    var ringtoneUri by remember { mutableStateOf(NotificationPreferences.ringtoneUri(context)) }
    val ringtoneTitle = remember(ringtoneUri) {
        ringtoneUri?.let { uri ->
            runCatching {
                android.media.RingtoneManager.getRingtone(context, uri.toUri())?.getTitle(context)
            }.getOrNull()
        } ?: ringtoneDefault
    }
    val ringtonePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.getParcelableExtra<android.net.Uri>(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI)?.toString()
        ringtoneUri = uri
        NotificationPreferences.setRingtoneUri(context, uri)
        NotificationInfrastructure.ensureChannels(context)
    }

    var groupRingtoneUri by remember { mutableStateOf(NotificationPreferences.groupRingtoneUri(context)) }
    val groupRingtoneTitle = remember(groupRingtoneUri) {
        groupRingtoneUri?.let { uri ->
            runCatching {
                android.media.RingtoneManager.getRingtone(context, uri.toUri())?.getTitle(context)
            }.getOrNull()
        } ?: ringtoneDefault
    }
    val groupRingtonePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.getParcelableExtra<android.net.Uri>(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI)?.toString()
        groupRingtoneUri = uri
        NotificationPreferences.setGroupRingtoneUri(context, uri)
        NotificationInfrastructure.ensureChannels(context)
    }

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.settings_notifications),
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
            if (NotificationPermissionGuidancePolicy.shouldShowBanner(
                    notificationsEnabled = state.enableNotifications,
                    systemPermissionGranted = notificationsGranted,
                )
            ) {
                SettingsNotificationPermissionBanner(
                    onOpenSettings = {
                        runCatching {
                            context.startActivity(NotificationPostPermission.systemSettingsIntent(context))
                        }
                    }
                )
            }
            if (state.isLoading || state.isSaving || state.errorMessage != null || state.infoMessage != null) {
                Text(
                    text = when {
                        state.isLoading -> stringResource(R.string.notifications_syncing)
                        state.isSaving -> stringResource(R.string.notifications_saving)
                        state.errorMessage != null -> state.errorMessage
                        else -> state.infoMessage
                    } ?: "",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.errorMessage != null) MaterialTheme.colorScheme.error else LocalChatPalette.current.textSecondary,
                )
            }

            // 分组标题与卡内首行标题重复（Message channel / Message channel）→ 去掉分组标题。
            MaodouListSection(
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                val pushSubtitle = when {
                    state.pushReady -> stringResource(R.string.notifications_push_ready)
                    state.pushConfigured -> stringResource(R.string.notifications_push_configured_not_ready)
                    else -> stringResource(R.string.notifications_push_missing)
                }
                MaodouListRow(
                    title = stringResource(R.string.notifications_push_channel_title),
                    subtitle = pushSubtitle + "\n" + stringResource(R.string.notifications_push_vendor_note),
                    leadingIcon = Icons.Outlined.Sync,
                    statusText = if (state.pushReady) stringResource(R.string.notifications_push_ready) else null,
                    statusContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    statusContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = { viewModel.refreshPushStatus() },
                )
                SwitchRow(
                    title = stringResource(R.string.notifications_enable_title),
                    subtitle = stringResource(R.string.notifications_enable_subtitle),
                    checked = state.enableNotifications,
                    onCheckedChange = { viewModel.setEnableNotifications(it) },
                )
            }

            // 分组标题与卡内首行标题重复（Message sounds / Message sounds）→ 同上。
            MaodouListSection(
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                SwitchRow(
                    title = stringResource(R.string.notifications_sound_title),
                    subtitle = stringResource(R.string.notifications_sound_subtitle),
                    checked = state.soundEnabled,
                    onCheckedChange = { viewModel.setSoundEnabled(it) },
                    enabled = state.enableNotifications,
                )
                SwitchRow(
                    title = stringResource(R.string.notifications_vibration_title),
                    subtitle = stringResource(R.string.notifications_vibration_subtitle),
                    checked = state.vibrationEnabled,
                    onCheckedChange = { viewModel.setVibrationEnabled(it) },
                    enabled = state.enableNotifications,
                )
                MaodouListRow(
                    title = stringResource(R.string.notifications_test_title),
                    subtitle = stringResource(R.string.notifications_test_subtitle),
                    leadingIcon = Icons.Outlined.NotificationsActive,
                    enabled = state.enableNotifications,
                    onClick = {
                        com.maodouchat.notification.MessageNotificationService.showTestNotification(context)
                        Toast.makeText(context, context.getString(R.string.notifications_test_sent), Toast.LENGTH_SHORT).show()
                    },
                )
                MaodouListRow(
                    title = stringResource(R.string.notifications_ringtone_title),
                    subtitle = ringtoneTitle,
                    leadingIcon = Icons.Outlined.MusicNote,
                    enabled = state.enableNotifications,
                    onClick = {
                        val intent = android.content.Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE, android.media.RingtoneManager.TYPE_NOTIFICATION)
                            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE, context.getString(R.string.notifications_ringtone_title))
                            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            ringtoneUri?.let { putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, it.toUri()) }
                        }
                        ringtonePicker.launch(intent)
                    },
                )
                MaodouListRow(
                    title = stringResource(R.string.notifications_group_ringtone_title),
                    subtitle = groupRingtoneTitle,
                    leadingIcon = Icons.Outlined.MusicNote,
                    enabled = state.enableNotifications,
                    onClick = {
                        val intent = android.content.Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE, android.media.RingtoneManager.TYPE_NOTIFICATION)
                            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE, context.getString(R.string.notifications_group_ringtone_title))
                            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            groupRingtoneUri?.let { putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, it.toUri()) }
                        }
                        groupRingtonePicker.launch(intent)
                    },
                )
                SwitchRow(
                    title = stringResource(R.string.notifications_preview_title),
                    subtitle = stringResource(R.string.notifications_preview_subtitle),
                    checked = state.previewEnabled,
                    onCheckedChange = { viewModel.setPreviewEnabled(it) },
                    enabled = state.enableNotifications,
                )
                SwitchRow(
                    title = stringResource(R.string.notifications_task_reminders_title),
                    subtitle = stringResource(R.string.notifications_task_reminders_subtitle),
                    checked = state.taskRemindersEnabled,
                    onCheckedChange = { viewModel.setTaskRemindersEnabled(it) },
                    enabled = state.enableNotifications,
                )
            }

            // 分组标题与卡内行标题重复（Do not disturb）→ 去掉分组标题，保留行标题。
            MaodouListSection(
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
            ) {
                SwitchRow(
                    title = stringResource(R.string.notifications_dnd_schedule_title),
                    subtitle = stringResource(R.string.notifications_dnd_schedule_subtitle),
                    checked = state.dndEnabled,
                    onCheckedChange = { enabled ->
                        viewModel.setDndSchedule(enabled, state.dndStartMinute, state.dndEndMinute)
                    },
                    enabled = state.enableNotifications,
                )
                MaodouListRow(
                    title = stringResource(R.string.notifications_dnd_title),
                    subtitle = if (state.dndEnabled) {
                        stringResource(
                            R.string.notifications_dnd_schedule_active,
                            formatDndTime(state.dndStartMinute),
                            formatDndTime(state.dndEndMinute),
                        )
                    } else {
                        stringResource(R.string.notifications_dnd_schedule_off)
                    },
                    leadingIcon = if (state.dndEnabled) Icons.Outlined.NotificationsOff else Icons.Outlined.Schedule,
                    enabled = state.enableNotifications,
                    onClick = { showDndDialog = true },
                )
            }
        }
    }

    if (showDndDialog) {
        var startMinute by remember(state.dndStartMinute) { mutableIntStateOf(state.dndStartMinute) }
        var endMinute by remember(state.dndEndMinute) { mutableIntStateOf(state.dndEndMinute) }
        val emptyWindow = startMinute == endMinute
        val activity = LocalContext.current.findActivity()
        val dndPresets = listOf(
            Triple(22 * 60, 7 * 60, R.string.notifications_dnd_preset_night),
            Triple(12 * 60, 14 * 60, R.string.notifications_dnd_preset_noon),
            Triple(0, 8 * 60, R.string.notifications_dnd_preset_sleep),
            Triple(18 * 60, 9 * 60, R.string.notifications_dnd_preset_evening),
            Triple(9 * 60, 18 * 60, R.string.notifications_dnd_preset_workday),
            Triple(14 * 60, 17 * 60, R.string.notifications_dnd_preset_focus),
            Triple(8 * 60, 12 * 60, R.string.notifications_dnd_preset_morning),
            Triple(13 * 60, 15 * 60, R.string.notifications_dnd_preset_siesta),
            Triple(21 * 60, 23 * 60, R.string.notifications_dnd_preset_late_evening),
            Triple(23 * 60, 6 * 60, R.string.notifications_dnd_preset_deep_night),
            Triple(5 * 60, 9 * 60, R.string.notifications_dnd_preset_early_morning),
        )
        MaodouDialog(
            onDismissRequest = { showDndDialog = false },
            title = stringResource(R.string.notifications_dnd_title),
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setDndSchedule(state.dndEnabled, startMinute, endMinute)
                        showDndDialog = false
                    },
                    enabled = !emptyWindow,
                ) {
                    Text(stringResource(R.string.common_save), color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDndDialog = false }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)) {
                Text(
                    stringResource(R.string.notifications_dnd_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
                Text(
                    stringResource(R.string.notifications_dnd_presets),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                ) {
                    dndPresets.forEach { (start, end, labelRes) ->
                        MaodouChip(
                            label = stringResource(labelRes),
                            selected = startMinute == start && endMinute == end,
                            onClick = {
                                startMinute = start
                                endMinute = end
                            },
                        )
                    }
                }
                DndTimeRow(
                    label = stringResource(R.string.notifications_dnd_start_time),
                    minute = startMinute,
                    enabled = true,
                    onPick = {
                        if (activity != null) {
                            android.app.TimePickerDialog(
                                activity,
                                { _, h, m -> startMinute = h * 60 + m },
                                startMinute / 60,
                                startMinute % 60,
                                true,
                            ).show()
                        }
                    },
                )
                DndTimeRow(
                    label = stringResource(R.string.notifications_dnd_end_time),
                    minute = endMinute,
                    enabled = true,
                    onPick = {
                        if (activity != null) {
                            android.app.TimePickerDialog(
                                activity,
                                { _, h, m -> endMinute = h * 60 + m },
                                endMinute / 60,
                                endMinute % 60,
                                true,
                            ).show()
                        }
                    },
                )
                Text(
                    stringResource(R.string.notifications_dnd_overnight_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
                if (emptyWindow) {
                    Text(
                        stringResource(R.string.notifications_dnd_empty_window),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
