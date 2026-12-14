package com.maodouchat.ui.screen.ai

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentMessageEditor
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCardPolicy
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 工具调用卡片：工具名 + 状态图标 + 参数 + 结果预览。
 *
 * 之前 tool 行只有一行灰字「工具执行：名字（前 80 字）」，成功/失败/被拒绝
 * 长得一模一样，参数也不展示。这里把三者分开配色并给出可读的参数与结果。
 */
@Composable
internal fun AgentToolCallRow(message: AgentChatMessage) {
    AgentToolCallCard(
        message = message,
        argumentsJson = MaodouAgentService.argumentsFor(message.toolCallId)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AgentToolCallCard(
    message: AgentChatMessage,
    argumentsJson: String = ""
) {
    val context = LocalContext.current
    val canDelete = MaodouAgentService.ballState.value != BallState.RUNNING &&
        MaodouAgentService.ballState.value != BallState.PENDING_APPROVAL
    var confirming by remember { mutableStateOf(false) }
    val deleteLabel = stringResource(R.string.ai_message_delete)
    val deletedToast = stringResource(R.string.ai_message_deleted)
    val busyToast = stringResource(R.string.ai_message_delete_busy)
    val status = AgentToolCardPolicy.statusOf(message)
    val labelRes = AgentToolLabelRes.of(message.toolName)
    val toolLabel = if (labelRes != 0) {
        stringResource(labelRes)
    } else {
        AgentToolCardPolicy.toolLabel(message).ifBlank { stringResource(R.string.ai_tool_internal) }
    }
    val accent = when (status) {
        AgentToolCardPolicy.Status.SUCCESS -> MaterialTheme.colorScheme.primary
        AgentToolCardPolicy.Status.FAILURE -> MaterialTheme.colorScheme.error
        AgentToolCardPolicy.Status.REJECTED -> LocalChatPalette.current.textSecondary
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        AgentAssistantAvatar()
        Spacer(Modifier.width(MaodouDesign.Spacing.sm))
        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.control),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier
                .weight(1f, fill = false)
                .widthIn(max = MaodouDesign.Size.agentMessageMaxWidth)
                .then(
                    if (canDelete) {
                        Modifier.combinedClickable(
                            onClick = {},
                            onLongClickLabel = deleteLabel,
                            onLongClick = { confirming = true },
                        )
                    } else {
                        Modifier
                    }
                )
        ) {
            Column(modifier = Modifier.padding(MaodouDesign.Spacing.md)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = statusIcon(status),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall)
                    )
                    Spacer(Modifier.width(MaodouDesign.Spacing.tight))
                    Text(
                        text = toolLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(MaodouDesign.Spacing.sm))
                    Text(
                        text = stringResource(statusLabel(status)),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                }

                val args = AgentToolCardPolicy.argumentsSummary(argumentsJson)
                if (args.isNotBlank()) {
                    Spacer(Modifier.size(MaodouDesign.Spacing.tight))
                    Text(
                        text = args,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = LocalChatPalette.current.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.size(MaodouDesign.Spacing.tight))
                Text(
                    // 宿主工具的 Error: 回执是给模型看的，英文原文不进气泡。
                    text = if (status == AgentToolCardPolicy.Status.FAILURE) {
                        stringResource(R.string.ai_tool_failed, toolLabel)
                    } else {
                        AgentToolCardPolicy.resultPreview(message)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status == AgentToolCardPolicy.Status.FAILURE) accent else MaterialTheme.colorScheme.onSurface,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )

                if (AgentToolCardPolicy.showRetry(message)) {
                    Spacer(Modifier.size(MaodouDesign.Spacing.tight))
                    Text(
                        text = stringResource(R.string.ai_tool_retry_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatPalette.current.textHint
                    )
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

private fun statusIcon(status: AgentToolCardPolicy.Status) = when (status) {
    AgentToolCardPolicy.Status.SUCCESS -> Icons.Outlined.CheckCircle
    AgentToolCardPolicy.Status.FAILURE -> Icons.Outlined.ErrorOutline
    AgentToolCardPolicy.Status.REJECTED -> Icons.Outlined.Cancel
}

private fun statusLabel(status: AgentToolCardPolicy.Status) = when (status) {
    AgentToolCardPolicy.Status.SUCCESS -> R.string.ai_tool_status_success
    AgentToolCardPolicy.Status.FAILURE -> R.string.ai_tool_status_failure
    AgentToolCardPolicy.Status.REJECTED -> R.string.ai_tool_status_rejected
}
