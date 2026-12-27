package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 长按面板单行宽度与最小高度。
 *
 * 几何：TG `ui/ActionBar/ActionBarMenuSubItem.java:61`（`itemHeight = 48`）+
 * `:140`（`onMeasure` 用 `EXACTLY dp(itemHeight)`）。MD 用 48dp 作为下限而不是精确高，
 * 给字号缩放留余量；设备实测单行项就是 48dp（Robolectric 字形度量偏大时量到 52dp，
 * 见 `MessageActionSheetGeometryTest`）。
 */
internal val MessageActionSheetRowModifier: Modifier =
    Modifier.fillMaxWidth().heightIn(min = MaodouDesign.Size.minTouchTarget)

/**
 * 聊天详情长按面板的单行：主标题 + 可选副标题。
 *
 * 副标题对齐 TG `ui/ActionBar/ActionBarMenuSubItem.java:365` 的 13sp
 * （本项目 13sp 即 `typography.bodySmall`），目前在「撤回」行显示剩余分钟。
 */
@Composable
internal fun MessageActionSheetItem(
    label: String,
    onClick: () -> Unit,
    color: Color = MaterialTheme.colorScheme.onSurface,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val labelColor = if (enabled) color else color.copy(alpha = 0.38f)
    val subtitleColor = if (enabled) {
        LocalChatPalette.current.textSecondary
    } else {
        LocalChatPalette.current.textSecondary.copy(alpha = 0.38f)
    }
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = MessageActionSheetRowModifier
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(text = label, color = labelColor)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                )
            }
        }
    }
}
