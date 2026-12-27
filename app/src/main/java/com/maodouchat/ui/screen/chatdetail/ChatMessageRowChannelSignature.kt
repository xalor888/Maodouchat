package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.ui.theme.MaodouDesign

/** Optional author signature footnote beneath channel posts (skipped when null or blank). */
@Composable
internal fun ChatMessageRowChannelSignature(
    signature: String,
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
            imageVector = Icons.Outlined.Edit,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
        )
        Text(
            text = signature,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
