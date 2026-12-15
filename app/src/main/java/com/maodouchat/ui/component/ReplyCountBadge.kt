package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalSentBubbleContentSecondary
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 回复话题串·回复数徽章：气泡时间戳行附近的小圆点，显示该根消息的直接回复条数。
 *
 * 0 条不渲染（调用方负责判空）。颜色与时间戳次级文字同源，保持气泡内视觉一致。
 */
@Composable
internal fun ReplyCountBadge(
    count: Int,
    isOwnMessage: Boolean,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return
    val textColor = if (isOwnMessage) LocalSentBubbleContentSecondary.current else LocalChatPalette.current.textHint
    val description = pluralStringResource(R.plurals.chat_reply_count, count, count)
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(textColor.copy(alpha = 0.16f))
            .padding(horizontal = MaodouDesign.Spacing.dense, vertical = MaodouDesign.Spacing.bubbleBadgeInset)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
