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
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MaodouDesign.Size.minTouchTarget)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(text = label, color = color)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
            }
        }
    }
}
