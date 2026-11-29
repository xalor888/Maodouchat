package com.maodouchat.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import com.maodouchat.ui.component.mochi.MaodouListSwitchRow
import androidx.compose.material3.MaterialTheme

/**
 * 标题 + 副标题 + Mochi 开关整行（通知/通用/AI/安全页共用）。
 */
@Composable
internal fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
) {
    MaodouListSwitchRow(
        title = title,
        subtitle = subtitle.takeIf { it.isNotBlank() },
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        leadingIcon = icon,
        leadingIconTint = iconTint,
        modifier = modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        },
    )
}
