package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
        subtitle = subtitle,
        value = value,
        statusText = statusText,
        leadingIcon = icon,
        leadingIconTint = if (isDestructive) MaterialTheme.colorScheme.error else iconTint,
        destructive = isDestructive,
        chevron = !isDestructive,
        onClick = onClick,
    )
}
