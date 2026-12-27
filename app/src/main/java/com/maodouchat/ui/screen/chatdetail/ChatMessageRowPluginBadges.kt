package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.core.model.MessagePluginBadge
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 聊天气泡下方声明式插件徽标的 UI 渲染模型（留在 app UI 层，不放入 `com.maodouchat.plugin`）。
 */
@Immutable
internal data class PluginBadgeUi(
    val id: String,
    val text: String,
    val color: Int? = null,
)

internal fun MessagePluginBadge.toPluginBadgeUi(): PluginBadgeUi = PluginBadgeUi(
    id = id,
    text = text,
    color = color,
)

/**
 * 气泡下方的声明式插件装饰徽标行（空列表时调用点不组合，零额外 scope）。
 *
 * 对齐口径与 [ChatMessageRowChannelViews] 保持一致：他人消息左对齐避开头像位，
 * 自己消息右对齐贴近气泡尾缘；使用主题色板文本保障插件自定义色值下的可读对比度。
 */
@Composable
internal fun ChatMessageRowPluginBadges(
    badges: List<PluginBadgeUi>,
    isOwn: Boolean,
) {
    if (badges.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(
            MaodouDesign.Spacing.xxs,
            if (isOwn) Alignment.End else Alignment.Start,
        ),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
        modifier = if (isOwn) {
            Modifier.padding(
                top = MaodouDesign.Spacing.xxs,
                end = MaodouDesign.Spacing.rowGutter,
            )
        } else {
            Modifier.padding(
                top = MaodouDesign.Spacing.xxs,
                start = MaodouDesign.Size.composerButton,
            )
        },
    ) {
        badges.forEach { badge ->
            PluginBadgeChip(badge)
        }
    }
}

@Composable
private fun PluginBadgeChip(badge: PluginBadgeUi) {
    val accentColor = badge.color?.let { Color(it) }
    val containerColor = accentColor?.copy(alpha = 0.14f)
        ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    val borderColor = accentColor?.copy(alpha = 0.35f)
        ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
        modifier = Modifier
            .clip(MaodouDesign.DesignShapes.full)
            .background(containerColor)
            .border(
                width = MaodouDesign.Stroke.hairline,
                color = borderColor,
                shape = MaodouDesign.DesignShapes.full,
            )
            .padding(
                horizontal = MaodouDesign.Spacing.tight,
                vertical = MaodouDesign.Spacing.xxs,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = badge.text
            },
    ) {
        if (accentColor != null) {
            Box(
                modifier = Modifier
                    .size(MaodouDesign.Spacing.tight)
                    .clip(CircleShape)
                    .background(accentColor),
            )
        }
        Text(
            text = badge.text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
