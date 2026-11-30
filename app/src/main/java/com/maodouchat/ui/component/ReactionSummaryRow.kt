package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ReactionSummaryPolicy
import com.maodouchat.ui.theme.LocalChatPalette

@Composable
internal fun ReactionSummaryRow(
    message: Message,
    currentUserId: String?,
    isOwnMessage: Boolean,
    onReactionClick: ((String) -> Unit)? = null
) {
    val palette = LocalChatPalette.current
    val tokens = rememberBubblePaletteColors(isOwnMessage = isOwnMessage)
    if (message.reactions.isEmpty()) return
    val summary = remember(message.reactions, currentUserId) {
        ReactionSummaryPolicy.summarize(message.reactions, currentUserId)
    }
    val visible = summary.visible
    val overflow = summary.overflow
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(top = 4.dp)
    ) {
        visible.forEach { group ->
            val reactedByMe = group.reactedByMe
            Text(
                text = "${group.emoji} ${group.reactions.size}",
                style = MaterialTheme.typography.labelMedium,
                color = if (reactedByMe) tokens.accentColor else tokens.primaryText,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        when {
                            reactedByMe -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            isOwnMessage -> tokens.chipBackground
                            else -> palette.chatInputBackground
                        }
                    )
                    .then(
                        if (onReactionClick != null) {
                            Modifier.clickable { onReactionClick(group.emoji) }
                        } else {
                            Modifier
                        }
                    )
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
        if (overflow > 0) {
            Text(
                text = "+$overflow",
                style = MaterialTheme.typography.labelMedium,
                color = tokens.secondaryText,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isOwnMessage) tokens.chipBackground
                        else palette.chatInputBackground
                    )
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}
