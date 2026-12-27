package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maodouchat.R
import com.maodouchat.domain.messaging.formatDndTime
import com.maodouchat.notification.NotificationPreferences
import com.maodouchat.ui.theme.GlassSurface
import com.maodouchat.ui.theme.MaodouDesign

/** 通知偏好快照：一次性读出，供设置一级页的开关行渲染与回写。 */
private data class NotificationPrefsSnapshot(
    val enableNotifications: Boolean,
    val soundEnabled: Boolean,
    val vibrationEnabled: Boolean,
    val previewEnabled: Boolean,
    val ringtoneEnabled: Boolean,
    val taskRemindersEnabled: Boolean,
    val dndEnabled: Boolean,
    val dndStartMinute: Int,
    val dndEndMinute: Int,
)

/**
 * 设置一级页的分组吸顶标题。
 *
 * 复用现有 `GlassSurface`（Liquid Glass），不新增 blur 逻辑。标题 14sp Medium，
 * 右侧折叠箭头在折叠/展开之间切换；点击整条切换该分组的显隐。
 */
@Composable
internal fun SettingsSectionHeader(
    title: String,
    collapsed: Boolean,
    onToggleCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val arrowLabel = stringResource(
        if (collapsed) R.string.settings_group_expand else R.string.settings_group_collapse
    )
    GlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = MaodouDesign.Spacing.chatListSectionTop)
            .semantics { contentDescription = title },
        shape = RectangleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        borderColor = null,
        blurRadius = MaodouDesign.Glass.blurSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // 48dp 最小触控目标：整条标题可点折叠，须满足无障碍最小触控尺寸。
                .heightIn(min = MaodouDesign.Size.minTouchTarget)
                .padding(
                    start = MaodouDesign.Spacing.screenHorizontal,
                    end = MaodouDesign.Spacing.screenHorizontal,
                )
                .clickable(role = Role.Button, onClick = onToggleCollapse),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (collapsed) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
                contentDescription = arrowLabel,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact),
            )
        }
    }
    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.chatListSectionBottom))
}

/**
 * 外观分组：主题模式切换，直接读写 `ThemePreferences`（应用主题经 StateFlow 即时反应）。
 *
 * 聊天壁纸、气泡圆角、聊天字体、强调色均在「通用」页集中配置，
 * 此处不再铺设重复跳转别名行。
 */
@Composable
internal fun AppearanceSection() {
    val context = LocalContext.current
    val themeMode by com.maodouchat.util.ThemePreferences.mode.collectAsStateWithLifecycle()

    SettingsGroup {
        SettingsItem(
            icon = Icons.Outlined.Brightness6,
            title = stringResource(R.string.general_theme_title),
            value = themeModeLabel(themeMode),
            onClick = {
                com.maodouchat.util.ThemePreferences.setMode(context, nextThemeMode(themeMode))
            },
        )
    }
}

/**
 * 通知分组：聊天通知 / 消息声音 / 震动 / 免打扰时段，全部读写 `NotificationPreferences`
 * （通知服务与 FCM 读取的同一存储），状态与实际生效一致。
 *
 * 「免打扰例外名单」无既有后端 API，不在此伪造状态，记为 follow-up。
 */
@Composable
internal fun NotificationSection(
    onOpenNotifications: () -> Unit,
) {
    val context = LocalContext.current
    var prefs by remember(context) { mutableStateOf(readNotificationSnapshot(context)) }
    // 从通知子页改完开关返回时，本页可能仍在组合树里：回前台/恢复时重读一次真实存储。
    LifecycleResumeEffect(context) {
        prefs = readNotificationSnapshot(context)
        onPauseOrDispose { }
    }

    SettingsGroup {
        SettingsSwitchItem(
            icon = Icons.Outlined.Notifications,
            title = stringResource(R.string.notifications_enable_title),
            subtitle = stringResource(R.string.notifications_enable_subtitle),
            checked = prefs.enableNotifications,
            onCheckedChange = { enabled ->
                NotificationPreferences.save(
                    context = context,
                    enableNotifications = enabled,
                    soundEnabled = prefs.soundEnabled,
                    previewEnabled = prefs.previewEnabled,
                    ringtoneEnabled = prefs.ringtoneEnabled,
                    dndStartHour = prefs.dndStartMinute / 60,
                    dndEndHour = prefs.dndEndMinute / 60,
                    taskRemindersEnabled = prefs.taskRemindersEnabled,
                    dndEnabled = prefs.dndEnabled,
                    dndStartMinute = prefs.dndStartMinute,
                    dndEndMinute = prefs.dndEndMinute,
                )
                prefs = prefs.copy(enableNotifications = enabled)
            },
        )
        SettingsSwitchItem(
            icon = Icons.Outlined.NotificationsActive,
            title = stringResource(R.string.notifications_sound_title),
            subtitle = stringResource(R.string.notifications_sound_subtitle),
            checked = prefs.soundEnabled,
            onCheckedChange = { enabled ->
                NotificationPreferences.save(
                    context = context,
                    enableNotifications = prefs.enableNotifications,
                    soundEnabled = enabled,
                    previewEnabled = prefs.previewEnabled,
                    ringtoneEnabled = prefs.ringtoneEnabled,
                    dndStartHour = prefs.dndStartMinute / 60,
                    dndEndHour = prefs.dndEndMinute / 60,
                    taskRemindersEnabled = prefs.taskRemindersEnabled,
                    dndEnabled = prefs.dndEnabled,
                    dndStartMinute = prefs.dndStartMinute,
                    dndEndMinute = prefs.dndEndMinute,
                )
                prefs = prefs.copy(soundEnabled = enabled)
            },
        )
        SettingsSwitchItem(
            icon = Icons.Outlined.Vibration,
            title = stringResource(R.string.notifications_vibration_title),
            subtitle = stringResource(R.string.notifications_vibration_subtitle),
            checked = prefs.vibrationEnabled,
            onCheckedChange = { enabled ->
                NotificationPreferences.setVibrationEnabled(context, enabled)
                prefs = prefs.copy(vibrationEnabled = enabled)
            },
        )
        SettingsItem(
            icon = Icons.Outlined.Schedule,
            title = stringResource(R.string.notifications_dnd_title),
            subtitle = if (prefs.dndEnabled) {
                stringResource(
                    R.string.notifications_dnd_schedule_active,
                    formatDndTime(prefs.dndStartMinute),
                    formatDndTime(prefs.dndEndMinute),
                )
            } else {
                stringResource(R.string.notifications_dnd_schedule_off)
            },
            onClick = onOpenNotifications,
        )
    }
}

private fun readNotificationSnapshot(context: android.content.Context): NotificationPrefsSnapshot =
    NotificationPrefsSnapshot(
        enableNotifications = NotificationPreferences.notificationsEnabled(context),
        soundEnabled = NotificationPreferences.soundEnabled(context),
        vibrationEnabled = NotificationPreferences.vibrationEnabled(context),
        previewEnabled = NotificationPreferences.previewEnabled(context),
        ringtoneEnabled = NotificationPreferences.ringtoneEnabled(context),
        taskRemindersEnabled = NotificationPreferences.taskRemindersEnabled(context),
        dndEnabled = NotificationPreferences.dndEnabled(context),
        dndStartMinute = NotificationPreferences.dndStartMinute(context),
        dndEndMinute = NotificationPreferences.dndEndMinute(context),
    )

private fun nextThemeMode(current: String): String = when (current) {
    "light" -> "dark"
    "dark" -> "system"
    else -> "light"
}

private fun themeModeLabel(mode: String): String = when (mode) {
    "light" -> "浅色"
    "dark" -> "深色"
    else -> "跟随系统"
}
