package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.PendingAgentApproval
import com.maodouchat.ui.component.LinearActionButton
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun AgentApprovalCard(
    pending: PendingAgentApproval,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(MaodouDesign.Spacing.md),
        shape = RoundedCornerShape(MaodouDesign.Radius.card),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 4.dp,
        border = BorderStroke(
            MaodouDesign.Stroke.border,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        ),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                )
                Spacer(Modifier.width(MaodouDesign.Spacing.sm))
                Text(
                    stringResource(R.string.agent_approval_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(MaodouDesign.Spacing.compact))

            // 「要执行什么」：工具名 + 参数 JSON。此前只展示 preview 一句话，
            // 用户看不出到底调用哪个工具、传了什么参数——审批卡片的核心信息缺了。
            ApprovalFieldLabel(stringResource(R.string.ai_approval_operation))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = MaodouDesign.Size.approvalPreviewMaxHeight)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = pending.preview.ifBlank { stringResource(R.string.ai_approval_no_preview) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (pending.restoredFromDisk) {
                    Spacer(Modifier.height(MaodouDesign.Spacing.sm))
                    Text(
                        text = stringResource(R.string.ai_approval_restored_notice),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            Spacer(Modifier.height(MaodouDesign.Spacing.sm))
            ApprovalFieldLabel(stringResource(R.string.ai_approval_tool, pending.call.name))
            if (pending.call.argumentsJson.isNotBlank()) {
                Spacer(Modifier.height(MaodouDesign.Spacing.xs))
                Text(
                    text = stringResource(R.string.ai_approval_arguments),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalChatPalette.current.textSecondary
                )
                Spacer(Modifier.height(MaodouDesign.Spacing.xs))
                Surface(
                    shape = RoundedCornerShape(MaodouDesign.Radius.sm),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = MaodouDesign.Size.approvalArgsMaxHeight)
                ) {
                    Text(
                        text = pending.call.argumentsJson,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.sm)
                    )
                }
            }
            Spacer(Modifier.height(MaodouDesign.Spacing.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LinearActionButton(
                    text = stringResource(R.string.agent_reject),
                    onClick = onReject,
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm)
                )
                Spacer(Modifier.width(MaodouDesign.Spacing.sm))
                LinearActionButton(
                    text = stringResource(R.string.agent_approve),
                    onClick = onApprove,
                    enabled = !pending.restoredFromDisk,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm)
                )
            }
        }
    }
}

/** 审批卡片里的小节标签：统一字重/字色，避免每个字段各写一套样式。 */
@Composable
private fun ApprovalFieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary
    )
}
