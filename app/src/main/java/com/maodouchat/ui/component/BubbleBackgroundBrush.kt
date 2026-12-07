package com.maodouchat.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import com.maodouchat.theme.ChatBubbleColorPalette
import com.maodouchat.theme.ChatPalette
import com.maodouchat.ui.theme.LocalChatBubbleColor

/**
 * 媒体/语音气泡的背景画笔。
 *
 * 改前 `.background(Brush.linearGradient(...), shape)` 直接写在 Modifier 链里：每次重组都
 * 新建一个 Brush（含一个颜色 List；自己那侧还要做一次 HSV 提亮换算）。滚动时每帧一次。
 * 画笔只取决于「自己/对方」与当前气泡配色，按这两个输入缓存即可。
 */
@Composable
internal fun rememberBubbleBackgroundBrush(isOwnMessage: Boolean, palette: ChatPalette): Brush {
    val ownColor = LocalChatBubbleColor.current
    return remember(isOwnMessage, ownColor, palette) {
        if (isOwnMessage) {
            Brush.linearGradient(ChatBubbleColorPalette.gradient(ownColor))
        } else {
            Brush.linearGradient(listOf(palette.chatBubbleReceived, palette.chatBubbleReceived))
        }
    }
}

/**
 * 语音气泡的表面 Modifier：固定宽 240dp + 渐变背景 + 对方侧的边框 + 内边距。
 *
 * 从 `MediaVoiceBubble` 抽出来，避免那个已经是热点文件的行继续增长；
 * 形状与画笔都在这里按输入缓存，重组时只重建 Modifier 链本身。
 */
@Composable
internal fun Modifier.rememberVoiceBubbleSurface(
    isOwnMessage: Boolean,
    palette: ChatPalette,
    onBoundsMeasured: ((androidx.compose.ui.unit.IntOffset, androidx.compose.ui.unit.IntSize) -> Unit)?,
): androidx.compose.ui.Modifier {
    val shape = resolveBubbleShape(isOwnMessage, LocalBubbleGroupEdge.current)
    val brush = rememberBubbleBackgroundBrush(isOwnMessage, palette)
    return this
        .captureBubbleBounds(onBoundsMeasured)
        .width(com.maodouchat.ui.theme.MaodouDesign.Size.voiceBubbleWidth)
        .background(brush, shape)
        .then(
            if (!isOwnMessage) {
                androidx.compose.ui.Modifier.border(
                    com.maodouchat.ui.theme.MaodouDesign.Stroke.bubbleBorder,
                    palette.chatBubbleReceivedBorder,
                    shape,
                )
            } else {
                androidx.compose.ui.Modifier
            }
        )
        .padding(
            horizontal = com.maodouchat.ui.theme.MaodouDesign.Spacing.rowGutter,
            vertical = com.maodouchat.ui.theme.MaodouDesign.Spacing.compact,
        )
}
