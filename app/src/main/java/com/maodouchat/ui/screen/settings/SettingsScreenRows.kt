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
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    subtitle: String? = null,
    statusText: String? = null,
    value: String? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    val isDestructive = titleColor == MaterialTheme.colorScheme.error
    MaodouListRow(
        title = title,
        // 单行设置行 50dp（TG SettingsActivity.java:1240）；有副标题的行走 Mochi 自适应高度。
        modifier = if (subtitle == null) Modifier.height(MaodouDesign.Size.listRowMinHeight) else Modifier,
        subtitle = subtitle,
        value = value,
        statusText = statusText,
        // TG：SettingsActivity.java:1174 行图标 24×24dp、:1194 图标块 28×28dp。
        // mochi 封装层的默认是「图标块 32dp / 图标 18dp」（MaodouLeadingIconTile 的默认值），
        // 那层正被 Mochi 推广波次改动，这里在设置页调用点显式覆盖成 TG 的尺寸。
        leading = icon?.let { vector ->
            {
                MaodouLeadingIconTile(
                    icon = vector,
                    tint = if (isDestructive) MaterialTheme.colorScheme.error else iconTint,
                    size = MaodouDesign.Size.settingsLeadingTileSize,
                    iconSize = MaodouDesign.Size.settingsLeadingIconSize,
                )
            }
        },
        destructive = isDestructive,
        chevron = !isDestructive,
        onClick = onClick,
    )
}
