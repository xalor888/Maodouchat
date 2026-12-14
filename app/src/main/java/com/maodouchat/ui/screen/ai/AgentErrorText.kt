package com.maodouchat.ui.screen.ai

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy

@Composable
internal fun agentErrorMessage(): String? =
    MaodouAgentService.errorMessage.value?.let {
        stringResource(AgentErrorPresentationPolicy.classify(it).messageRes())
    }

/** 模型失败横幅；只显示分类后的本地化文案，不显示上游原始响应。 */
@Composable
internal fun AgentErrorBanner(message: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(
                horizontal = com.maodouchat.ui.theme.MaodouDesign.Spacing.lg,
                vertical = com.maodouchat.ui.theme.MaodouDesign.Spacing.tight,
            ),
        )
    }
}

/**
 * Mine-only mapping from a classified model failure to a localized banner.
 * Raw provider bodies stay in logs; the banner never renders them.
 */
@StringRes
internal fun AgentErrorPresentationPolicy.Kind.messageRes(): Int = when (this) {
    AgentErrorPresentationPolicy.Kind.DISABLED -> R.string.agent_error_disabled
    AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING -> R.string.agent_error_provider_missing
    AgentErrorPresentationPolicy.Kind.AUTH -> R.string.agent_error_auth
    AgentErrorPresentationPolicy.Kind.CONTENT_TOO_LONG -> R.string.agent_error_content_too_long
    AgentErrorPresentationPolicy.Kind.QUOTA -> R.string.agent_error_quota
    AgentErrorPresentationPolicy.Kind.RATE_LIMITED -> R.string.agent_error_rate_limited
    AgentErrorPresentationPolicy.Kind.TIMEOUT -> R.string.agent_error_timeout
    AgentErrorPresentationPolicy.Kind.NETWORK -> R.string.agent_error_network
    AgentErrorPresentationPolicy.Kind.SERVER -> R.string.agent_error_server
    AgentErrorPresentationPolicy.Kind.UPSTREAM -> R.string.agent_error_upstream
    AgentErrorPresentationPolicy.Kind.UNKNOWN -> R.string.agent_error_unknown
}
