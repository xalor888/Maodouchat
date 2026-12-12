package com.maodouchat.ui.screen.ai

import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentMessageEditor
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AgentToolStatusCard(message: AgentChatMessage) {
    val context = LocalContext.current
    val canDelete = MaodouAgentService.ballState.value != BallState.RUNNING &&
        MaodouAgentService.ballState.value != BallState.PENDING_APPROVAL
    var confirming by remember { mutableStateOf(false) }
    val deleteLabel = stringResource(R.string.ai_message_delete)
    val deletedToast = stringResource(R.string.ai_message_deleted)
    val busyToast = stringResource(R.string.ai_message_delete_busy)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.control),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier
                .padding(vertical = MaodouDesign.Spacing.xxs)
                .then(
                    if (canDelete) {
                        Modifier.combinedClickable(
                            onClick = {},
                            onLongClickLabel = deleteLabel,
                            onLongClick = { confirming = true }
                        )
                    } else {
                        Modifier
                    }
                )
        ) {
            Text(
                text = stringResource(
                    R.string.ai_tool_running,
                    message.toolName ?: stringResource(R.string.ai_tool_internal),
                    message.content.take(80)
                ),
                style = MaterialTheme.typography.labelSmall,
                color = LocalChatPalette.current.textSecondary,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.xs)
            )
        }
    }
    if (confirming) {
        AgentMessageDeleteDialog(
            onDismiss = { confirming = false },
            onConfirm = {
                confirming = false
                val deleted = MaodouAgentMessageEditor.deleteMessage(context, message)
                Toast.makeText(context, if (deleted) deletedToast else busyToast, Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AgentMessageRow(message: AgentChatMessage) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    // 在组合作用域里读资源：lint 的 LocalContextGetResourceValueCall 禁止在回调里 getString
    val copiedMessage = stringResource(R.string.ai_copied)
    val deleteLabel = stringResource(R.string.ai_message_delete)
    val deletedToast = stringResource(R.string.ai_message_deleted)
    val busyToast = stringResource(R.string.ai_message_delete_busy)
    val canDelete = MaodouAgentService.ballState.value != BallState.RUNNING &&
        MaodouAgentService.ballState.value != BallState.PENDING_APPROVAL
    var confirming by remember { mutableStateOf(false) }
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
            modifier = Modifier
                .widthIn(max = MaodouDesign.Size.agentMessageMaxWidth)
                .then(
                    if (canDelete) {
                        Modifier.combinedClickable(
                            onClick = {},
                            onLongClickLabel = deleteLabel,
                            onLongClick = { confirming = true }
                        )
                    } else {
                        Modifier
                    }
                )
        ) {
            Column(modifier = Modifier.padding(MaodouDesign.Spacing.md)) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    lineHeight = 22.sp
                )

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
    if (confirming) {
        AgentMessageDeleteDialog(
            onDismiss = { confirming = false },
            onConfirm = {
                confirming = false
                val deleted = MaodouAgentMessageEditor.deleteMessage(context, message)
                Toast.makeText(context, if (deleted) deletedToast else busyToast, Toast.LENGTH_SHORT).show()
            }
        )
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
            val cursorAlpha by rememberInfiniteTransition(label = "streamCursor").animateFloat(
                initialValue = 0.15f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 600, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "streamCursorAlpha"
            )
            val body = MaterialTheme.colorScheme.onSurface
            Column(modifier = Modifier.padding(MaodouDesign.Spacing.md)) {
                Text(
                    text = buildAnnotatedString {
                        append(text)
                        withStyle(SpanStyle(color = body.copy(alpha = cursorAlpha))) {
                            append(StreamingCursor)
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = body,
                    lineHeight = 22.sp
                )
            }
        }
    }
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

/**
 * 流式输出的尾巴光标。
 *
 * 之前流式气泡只是纯文本，网络卡顿时与「已完成但内容很短」不可区分。这里用一个静态
 * `▍` 字符做视觉锚点：不额外起动画（每帧重组的成本在长回答上很明显），靠文本本身
 * 表达「后面还会继续」。
 */
private const val StreamingCursor = "▍"
