package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalSentBubbleContent
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.Primary

/** 文本气泡翻译卡片：转圈进度占位 + 译文正文。从 TextMessageBubble 抽出以控制热点行数。 */
@Composable
internal fun TextBubbleTranslationRow(
    isOwnMessage: Boolean,
    isTranslating: Boolean,
    translationText: String?,
    bubbleMaxWidth: Dp,
) {
    val palette = LocalChatPalette.current
    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .widthIn(max = bubbleMaxWidth)
            .clip(RoundedCornerShape(MaodouDesign.Radius.bubbleCard))
            .background(if (isOwnMessage) LocalChatBubbleColor.current.copy(alpha = 0.58f) else palette.chatInputBackground)
            .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.micro)
    ) {
        // 稳定尺寸：翻译进度占位恒为 20dp（14dp 转圈 + 6dp 间距），翻译开始/结束时气泡宽度不再跳变
        Box(Modifier.width(MaodouDesign.Size.iconCompact), contentAlignment = Alignment.CenterStart) {
            if (isTranslating) CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator), strokeWidth = MaodouDesign.Stroke.actionIndicator, color = if (isOwnMessage) LocalSentBubbleContent.current else Primary)
        }
        Text(
            text = translationText?.takeIf { it.isNotBlank() } ?: stringResource(R.string.chat_translating),
            style = MaterialTheme.typography.bodySmall,
            color = if (isOwnMessage) LocalSentBubbleContent.current else MaterialTheme.colorScheme.onSurface
        )
    }
}
