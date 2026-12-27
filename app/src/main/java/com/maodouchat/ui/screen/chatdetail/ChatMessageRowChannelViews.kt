package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import com.maodouchat.R
import com.maodouchat.ui.theme.MaodouDesign

/** 频道消息气泡下方的去重阅读数脚注（默认 null 时调用点不组合，零额外 scope）。 */
@Composable
internal fun ChatMessageRowChannelViews(
    count: Long,
    isOwn: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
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
        Icon(
            imageVector = Icons.Outlined.Visibility,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
        )
        Text(
            text = pluralStringResource(R.plurals.channel_views_count, count.toInt(), count),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
