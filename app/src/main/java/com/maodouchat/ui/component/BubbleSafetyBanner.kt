package com.maodouchat.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalSentBubbleContent
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.OnSurface
import com.maodouchat.ui.theme.Error

/**
 * 气泡下方的安全提示条（`TextBubble` 里 `safetyWarning != null` 时才调用）。
 *
 * 第 11 轮从 `TextMessageBubble.kt` 抽出来：那个文件已经顶到热点棘轮上限，
 * 而这块只有「有安全提示」的消息才会组合（条件调用），抽走不改变普通消息的成本。
 */
@Composable
internal fun BubbleSafetyBanner(
    safetyWarning: String,
    isOwnMessage: Boolean,
    onDismissSafety: (() -> Unit)?,
    maxWidth: Dp,
) {
    val dismissInteractionSource = remember { MutableInteractionSource() }
    val dismissPressed by dismissInteractionSource.collectIsPressedAsState()
    val dismissScale by animateFloatAsState(
        targetValue = if (dismissPressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 480f),
        label = "safetyDismissScale"
    )
    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .widthIn(max = maxWidth)
            .clip(RoundedCornerShape(MaodouDesign.Radius.bubbleCard))
            .background(Error.copy(alpha = if (isOwnMessage) 0.18f else 0.10f))
            .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.micro)
    ) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator)
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tight))
        Column(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = safetyWarning,
                style = MaterialTheme.typography.bodySmall,
                color = if (isOwnMessage) LocalSentBubbleContent.current else OnSurface
            )
            if (onDismissSafety != null) {
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                Text(
                    text = stringResource(R.string.chat_safety_dismiss),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .graphicsLayer { scaleX = dismissScale; scaleY = dismissScale }
                        .clickable(
                            interactionSource = dismissInteractionSource,
                            indication = ripple(),
                            onClick = onDismissSafety
                        )
                )
            }
        }
    }
}
