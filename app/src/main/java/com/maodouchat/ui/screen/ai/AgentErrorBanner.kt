package com.maodouchat.ui.screen.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 模型调用失败的横幅。可配置类错误（未开启 / 未配置 / Key 无效）直接给
 * 「去配置」入口，第一次使用不必自己猜设置藏在哪。
 */
@Composable
internal fun AgentErrorBanner(onOpenSettings: () -> Unit) {
    val message = agentErrorMessage()
    val kind = AgentErrorPresentationPolicy.classify(MaodouAgentService.errorMessage.value)
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(
                    start = MaodouDesign.Spacing.lg,
                    end = MaodouDesign.Spacing.sm,
                    top = MaodouDesign.Spacing.sm,
                    bottom = MaodouDesign.Spacing.sm
                )
            ) {
                Text(
                    text = message.orEmpty(),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                if (AgentErrorPresentationPolicy.offersSettingsAction(kind)) {
                    TextButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.ai_setup_needed_action))
                    }
                }
            }
        }
    }
}
