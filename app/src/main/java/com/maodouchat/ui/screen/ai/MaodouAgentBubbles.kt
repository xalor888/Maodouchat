package com.maodouchat.ui.screen.ai

import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.navigation.AppLinkOpener
import com.maodouchat.ui.component.MarkdownMessageContent
import com.maodouchat.ui.component.linearPressEffect
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun AgentAssistantAvatar() {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Outlined.AutoAwesome,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(MaodouDesign.Size.iconSmall)
        )
    }
}

@Composable
internal fun AgentToolStatusCard(message: AgentChatMessage) {
    val labelRes = AgentToolLabelRes.of(message.toolName)
    val toolLabel = if (labelRes != 0) {
        stringResource(labelRes)
    } else {
        message.toolName ?: stringResource(R.string.ai_tool_internal)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.control),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.padding(vertical = MaodouDesign.Spacing.xxs)
        ) {
            Text(
                text = stringResource(R.string.ai_tool_running, toolLabel, message.content.take(80)),
                style = MaterialTheme.typography.labelSmall,
                color = LocalChatPalette.current.textSecondary,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.xs)
            )
        }
    }
}

@Composable
internal fun AgentMessageRow(message: AgentChatMessage) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    // 在组合作用域里读资源：lint 的 LocalContextGetResourceValueCall 禁止在回调里 getString
    val copiedMessage = stringResource(R.string.ai_copied)
    val mine = message.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        if (!mine) {
            AgentAssistantAvatar()
            Spacer(Modifier.width(MaodouDesign.Spacing.sm))
        }

        Surface(
            shape = if (mine) {
                RoundedCornerShape(MaodouDesign.Radius.pill, MaodouDesign.Radius.pill, MaodouDesign.Radius.bubbleTail, MaodouDesign.Radius.pill)
            } else {
                RoundedCornerShape(MaodouDesign.Radius.pill, MaodouDesign.Radius.pill, MaodouDesign.Radius.pill, MaodouDesign.Radius.bubbleTail)
            },
            color = if (mine) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
            },
            tonalElevation = if (mine) MaodouDesign.Elevation.card else MaodouDesign.Elevation.subtle,
            modifier = Modifier.widthIn(max = MaodouDesign.Size.agentMessageMaxWidth)
        ) {
            Column(modifier = Modifier.padding(MaodouDesign.Spacing.md)) {
                if (mine) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        lineHeight = 22.sp
                    )
                } else {
                    MarkdownMessageContent(
                        text = message.content,
                        isOwnMessage = false,
                        horizontalCodeScroll = true,
                        onLinkClick = { url -> AppLinkOpener.openUserFacingUrl(context, url) }
                    )
                }

                if (!mine && message.content.isNotBlank()) {
                    Spacer(Modifier.height(MaodouDesign.Spacing.tight))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        // 图标 16dp 是视觉尺寸；触控目标必须 ≥48dp，所以外面包一层透明 48dp Box
                        // （此前直接把 clickable 挂在 16dp 图标上，无障碍审计判过小）。
                        Box(
                            modifier = Modifier
                                .size(MaodouDesign.Size.minTouchTarget)
                                .clip(CircleShape)
                                .linearPressEffect()
                                .clickable {
                                    clipboardManager.setText(AnnotatedString(message.content))
                                    Toast.makeText(context, copiedMessage, Toast.LENGTH_SHORT).show()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.common_copy),
                                tint = LocalChatPalette.current.textHint,
                                modifier = Modifier.size(MaodouDesign.Size.iconSmall)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AgentStreamingBubble(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        AgentAssistantAvatar()
        Spacer(Modifier.width(MaodouDesign.Spacing.sm))
        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.pill, MaodouDesign.Radius.pill, MaodouDesign.Radius.pill, MaodouDesign.Radius.bubbleTail),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
            modifier = Modifier.widthIn(max = MaodouDesign.Size.agentMessageMaxWidth)
        ) {
            // 流式光标：末尾跟一个闪烁的竖条，明确「还在写」而不是「卡住了」。
            // 改前把 alpha 拼进 AnnotatedString 的 SpanStyle：每帧（600ms 往复，60fps）都会
            // 重建整段文本并重新排版。现在文本是纯 String，光标在 draw 阶段按 caret 矩形画，
            // 动画值只在 draw lambda 里读——每帧只重画，不重组、不重排。
            val cursorAlpha = rememberInfiniteTransition(label = "streamCursor").animateFloat(
                initialValue = 0.15f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 600, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "streamCursorAlpha"
            )
            val body = MaterialTheme.colorScheme.onSurface
            var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
            Column(modifier = Modifier.padding(MaodouDesign.Spacing.md)) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = body,
                    lineHeight = 22.sp,
                    onTextLayout = { textLayout = it },
                    modifier = Modifier.drawWithContent {
                        drawContent()
                        val layout = textLayout ?: return@drawWithContent
                        val caret = layout.getCursorRect(text.length)
                        drawRect(
                            color = body.copy(alpha = cursorAlpha.value),
                            topLeft = caret.topLeft,
                            size = Size(MaodouDesign.Size.streamingCursorWidth.toPx(), caret.height)
                        )
                    }
                )
            }
        }
    }
}

/**
 * 流式气泡自己读文本，父级只订阅「是否在流式」。
 *
 * 改前 `MaodouAgentScreen` 直接读 `streamingText.value` 并把它当参数传进来：
 * 每个 token 都让整屏重组（LazyColumn 内容 lambda、所有可见项、key 计算）。
 * 现在读取点下沉到这一个节点，其余部分只在流式开始/结束时重组一次。
 */
@Composable
internal fun AgentStreamingBubbleLive() {
    val text = MaodouAgentService.streamingText.value
    AgentStreamingBubble(text)
}

@Composable
internal fun AgentThinkingIndicator() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        AgentAssistantAvatar()
        Spacer(Modifier.width(MaodouDesign.Spacing.sm))
        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.card),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.padding(vertical = MaodouDesign.Spacing.xs)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(MaodouDesign.Spacing.sm))
                Text(
                    stringResource(R.string.ai_thinking_bubble),
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalChatPalette.current.textSecondary
                )
            }
        }
    }
}
