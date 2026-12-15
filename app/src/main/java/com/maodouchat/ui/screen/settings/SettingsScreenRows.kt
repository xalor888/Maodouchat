package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.maodouchat.ui.component.mochi.MaodouLeadingIconTile
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.component.mochi.MaodouListSwitchRow
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun SettingsGroup(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    MaodouListCard(
        modifier = modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
        showDividers = true,
        content = content,
    )
}

@Composable
internal fun SettingsItem(
    icon: ImageVector?,
    title: String,
    modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    subtitle: String? = null,
    statusText: String? = null,
    value: String? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    trailing: (@Composable () -> Unit)? = null,
    showChevron: Boolean = true,
    onClick: () -> Unit,
) {
    val isDestructive = titleColor == MaterialTheme.colorScheme.error
    MaodouListRow(
        title = title,
        modifier = if (subtitle == null) modifier.height(MaodouDesign.Size.settingsRowHeight) else modifier,
        subtitle = subtitle,
        value = value,
        statusText = statusText,
        // Murexide `SettingsCard.kt`：行图标 24×24dp、图标块 28×28dp、圆角 12dp、底色按主题。
        // mochi 封装层的默认是「图标块 32dp / 图标 18dp」（MaodouLeadingIconTile 的默认值），
        // 这里在设置页调用点显式覆盖成 Murexide 的尺寸与圆角。
        leading = icon?.let { vector ->
            {
                MaodouLeadingIconTile(
                    icon = vector,
                    tint = if (isDestructive) MaterialTheme.colorScheme.error else iconTint,
                    size = MaodouDesign.Size.settingsLeadingTileSize,
                    iconSize = MaodouDesign.Size.settingsLeadingIconSize,
                    shape = MaodouDesign.DesignShapes.control,
                )
            }
        },
        destructive = isDestructive,
        chevron = showChevron && trailing == null && !isDestructive,
        trailing = trailing,
        onClick = onClick,
    )
}

/**
 * 设置一级页的开关行：图标 + 标题 + 副标题 + 主题色开关（右侧无箭头）。
 *
 * 与 [SettingsItem] 共用同一套行几何（56dp / 24dp 图标 / 12dp 圆角块），
 * 保证普通行与开关行在连发分组里的高度一致。
 */
@Composable
internal fun SettingsSwitchItem(
    icon: ImageVector?,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
) {
    MaodouListSwitchRow(
        title = title,
        subtitle = subtitle,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        leadingIcon = icon,
        leadingIconTint = iconTint,
        modifier = if (subtitle == null) modifier.height(MaodouDesign.Size.settingsRowHeight) else modifier,
    )
}
