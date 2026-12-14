package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.maodouchat.R
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 失败横幅：可重试的失败给出「重试」按钮，不可重试的明说重试没用。
 *
 * 配置类错误（未开启 / 未配置 / Key 无效）优先给「去配置」入口，第一次使用
 * 不必自己猜设置藏在哪；其余按 AgentFailureRetryPolicy 的可重试性展示。
 */
@Composable
internal fun AgentErrorBanner(
    message: String,
    reason: String,
    retryable: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
) {
    val offersSettings = onOpenSettings != null &&
        AgentErrorPresentationPolicy.offersSettingsAction(
            AgentErrorPresentationPolicy.classify(message)
        )
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = MaodouDesign.Spacing.lg,
                    end = MaodouDesign.Spacing.sm,
                    top = MaodouDesign.Spacing.tight,
                    bottom = MaodouDesign.Spacing.tight
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)
        ) {
            val detail = reason.ifBlank { message }.trimEnd('.', '。', '！', '!')
            Text(
                text = if (retryable) {
                    stringResource(R.string.agent_error_retry_hint, detail)
                } else {
                    stringResource(R.string.agent_error_no_retry_hint, detail)
                },
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = message }
            )
            if (offersSettings) {
                TextButton(onClick = onOpenSettings) {
                    Text(stringResource(R.string.ai_setup_needed_action))
                }
            } else if (retryable) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.semantics {
                        contentDescription = "agent_error_retry"
                    }
                ) {
                    Text(stringResource(R.string.agent_error_retry))
                }
            }
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_close))
            }
        }
    }
}
