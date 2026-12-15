package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.ViewQuilt
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.messaging.ChatFontScale
import com.maodouchat.domain.messaging.ChatWallpaperPreset
import com.maodouchat.domain.messaging.formatDndTime
import com.maodouchat.notification.NotificationPreferences
import com.maodouchat.ui.theme.ACCENT_OPTIONS
import com.maodouchat.ui.theme.GlassSurface
import com.maodouchat.ui.theme.LocalDarkTheme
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
        blurRadius = MaodouDesign.Spacing.sm,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(MaodouDesign.Size.settingsSectionHeaderHeight)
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
 * 外观分组：主题模式 / 聊天背景 / 气泡圆角 / 聊天字体 / 强调色，全部走真实偏好对象。
 *
 * 主题与强调色写 `ThemePreferences`（应用主题经 StateFlow 即时反应），
 * 聊天外观读 `ChatAppearancePreferences`，均为现有生效面，不新建逻辑。
 */
@Composable
internal fun AppearanceSection(
    onOpenGeneral: () -> Unit,
) {
    val context = LocalContext.current
    val themeMode by com.maodouchat.util.ThemePreferences.mode.collectAsState()
    val accent by com.maodouchat.util.ThemePreferences.accent.collectAsState()
    val appearanceVersion by com.maodouchat.util.ChatAppearancePreferences.appearanceVersion.collectAsState()
    val wallpaper = remember(context, appearanceVersion) {
        com.maodouchat.util.ChatAppearancePreferences.getWallpaper(context)
    }
    val bubbleShape = remember(context, appearanceVersion) {
        com.maodouchat.util.ChatAppearancePreferences.getBubbleShape(context)
    }
    val fontScale = remember(context, appearanceVersion) {
        com.maodouchat.util.ChatAppearancePreferences.getFontScale(context)
    }

    SettingsGroup {
        SettingsItem(
            icon = Icons.Outlined.Brightness6,
            title = stringResource(R.string.general_theme_title),
            value = themeModeLabel(themeMode),
            onClick = {
                com.maodouchat.util.ThemePreferences.setMode(context, nextThemeMode(themeMode))
            },
        )
        SettingsItem(
            icon = Icons.Outlined.Image,
            title = stringResource(R.string.general_chat_wallpaper_title),
            value = wallpaperLabel(wallpaper),
            onClick = onOpenGeneral,
        )
        SettingsItem(
            icon = Icons.Outlined.ViewQuilt,
            title = stringResource(R.string.general_bubble_shape_title),
            value = bubbleShapeLabel(bubbleShape),
            onClick = onOpenGeneral,
        )
        SettingsItem(
            icon = Icons.Outlined.TextFields,
            title = stringResource(R.string.general_chat_font_title),
            value = fontScaleLabel(fontScale),
            onClick = onOpenGeneral,
        )
        AccentColorInlineRow(current = accent) { id ->
            com.maodouchat.util.ThemePreferences.setAccent(context, id)
        }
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
    val prefs = remember(context) { readNotificationSnapshot(context) }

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
            },
        )
        SettingsSwitchItem(
            icon = Icons.Outlined.Vibration,
            title = stringResource(R.string.notifications_vibration_title),
            subtitle = stringResource(R.string.notifications_vibration_subtitle),
            checked = prefs.vibrationEnabled,
            onCheckedChange = { enabled ->
                NotificationPreferences.setVibrationEnabled(context, enabled)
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

/**
 * 安全与隐私分组：应用锁 / 密聊 / 阅后即焚 / 数据导出。
 *
 * PIN/应用锁、密聊、阅后即焚的既有逻辑在安全中心页，这里只做入口对齐（不重复实现）；
 * 全局数据导出无既有后端，入口对齐到安全中心，不伪造状态。
 */
@Composable
private fun AccentColorInlineRow(
    current: String,
    onChange: (String) -> Unit,
) {
    val isDark = LocalDarkTheme.current
    SettingsItem(
        icon = Icons.Outlined.Draw,
        title = stringResource(R.string.general_accent_title),
        showChevron = false,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AccentBall(
                    label = stringResource(R.string.general_accent_default_short),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    selected = current == "none",
                    onClick = { onChange("none") },
                )
                ACCENT_OPTIONS.forEach { option ->
                    Spacer(Modifier.size(MaodouDesign.Spacing.xs))
                    val color = if (isDark) option.dark else option.light
                    AccentBall(
                        label = null,
                        color = color,
                        selected = current == option.id,
                        onClick = { onChange(option.id) },
                    )
                }
            }
        },
        onClick = { },
    )
}

/** 强调色球：有文字时显示文字，无文字时只显示色块；选中态加主题色描边。 */
@Composable
private fun AccentBall(
    label: String?,
    color: androidx.compose.ui.graphics.Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(MaodouDesign.Size.listRowIcon)
            .clip(MaodouDesign.DesignShapes.control)
            .background(color)
            .border(
                width = if (selected) MaodouDesign.Stroke.emphasis else MaodouDesign.Stroke.thin,
                color = if (selected) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.outlineVariant,
                shape = MaodouDesign.DesignShapes.control,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        label?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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

private fun bubbleShapeLabel(shape: String): String = when (shape) {
    "tg" -> "TG 全圆角"
    "round" -> "大圆角"
    else -> "经典尾角"
}

private fun fontScaleLabel(scale: ChatFontScale): String = when (scale.id) {
    "small" -> "小"
    "large" -> "大"
    "xlarge" -> "更大"
    "xxlarge" -> "最大"
    else -> "标准"
}

private fun wallpaperLabel(preset: ChatWallpaperPreset): String = when (preset.id) {
    "mint" -> "薄荷绿"
    "lavender" -> "薰衣草"
    "sand" -> "沙色"
    "night" -> "夜色"
    "rose" -> "玫瑰"
    "sky" -> "天空蓝"
    "slate" -> "石板灰"
    "peach" -> "蜜桃"
    else -> "默认"
}
