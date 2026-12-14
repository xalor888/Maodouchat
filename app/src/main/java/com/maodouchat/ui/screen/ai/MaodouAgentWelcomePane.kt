package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.maodouchat.R
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.ai.agent.LocalAiProviderStore
import com.maodouchat.domain.messaging.AgentOnboardingPolicy
import com.maodouchat.ui.component.linearPressEffect
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun AgentWelcomePane(
    onPrompt: (String) -> Unit,
    onOpenInbox: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    var configured by remember { mutableStateOf(true) }
    // 从设置页返回时重新检查：用户刚配好端点/Key，回来就能直接提问。
    LifecycleResumeEffect(context) {
        configured = runCatching { LocalAiProviderStore.isConfigured(context) }.getOrDefault(true)
        onPauseOrDispose { }
    }
    val showOnboarding = AgentOnboardingPolicy.shouldShow(
        configured = LocalAiProviderStore.isConfigured(context),
        enabled = AiPrivacyPreferences.userEnabled(context),
        consentAccepted = AiPrivacyPreferences.consentAccepted(context),
    )
    // 建议项是「一条展示文案 + 一条真正发给模型的 query」。展示文案里带 emoji 前缀，
    // 但 query 不该把 emoji 也发过去，所以两者分开列而不是 substringAfter(" ")。
    val suggestions = listOf(
        R.string.ai_welcome_suggestion_summary to R.string.ai_query_summary,
        R.string.ai_welcome_suggestion_polish to R.string.ai_query_polish,
        R.string.ai_welcome_suggestion_files to R.string.ai_query_files,
        R.string.ai_welcome_suggestion_privacy to R.string.ai_query_privacy
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MaodouDesign.Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
                .border(
                    1.5.dp,
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.SmartToy,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp)
            )
        }

        Spacer(Modifier.height(MaodouDesign.Spacing.lg))

        Text(
            text = stringResource(R.string.ai_welcome_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(Modifier.height(MaodouDesign.Spacing.tight))

        Text(
            text = stringResource(R.string.ai_welcome_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalChatPalette.current.textSecondary,
            modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md),
            lineHeight = 20.sp
        )

        if (!configured) {
            Spacer(Modifier.height(MaodouDesign.Spacing.lg))
            Surface(
                shape = RoundedCornerShape(MaodouDesign.Radius.md),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = MaodouDesign.Spacing.lg,
                        vertical = MaodouDesign.Spacing.md
                    )
                ) {
                    Text(
                        text = stringResource(R.string.ai_setup_needed_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = stringResource(R.string.ai_setup_needed_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    TextButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.ai_setup_needed_action))
                    }
                }
            }
        }

        Spacer(Modifier.height(MaodouDesign.Spacing.xl))

        if (showOnboarding) {
            Surface(
                shape = RoundedCornerShape(MaodouDesign.Radius.md),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg)) {
                    Text(
                        text = stringResource(R.string.agent_onboarding_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.height(MaodouDesign.Spacing.tight))
                    Text(
                        text = stringResource(R.string.agent_onboarding_step1),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = stringResource(R.string.agent_onboarding_step2),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = stringResource(R.string.agent_onboarding_step3),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    TextButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.agent_onboarding_open_settings))
                    }
                }
            }
            Spacer(Modifier.height(MaodouDesign.Spacing.xl))
        }

        Spacer(Modifier.height(MaodouDesign.Spacing.xl))

        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.md),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            onClick = onOpenInbox,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = MaodouDesign.Spacing.lg,
                    vertical = MaodouDesign.Spacing.md
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                )
                Spacer(Modifier.width(MaodouDesign.Spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ai_inbox_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.ai_inbox_entry_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary
                    )
                }
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        Spacer(Modifier.height(MaodouDesign.Spacing.md))

        if (showOnboarding) {
            Surface(
                shape = RoundedCornerShape(MaodouDesign.Radius.md),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg)) {
                    Text(
                        text = stringResource(R.string.agent_onboarding_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.height(MaodouDesign.Spacing.tight))
                    Text(
                        text = stringResource(R.string.agent_onboarding_step1),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = stringResource(R.string.agent_onboarding_step2),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = stringResource(R.string.agent_onboarding_step3),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    TextButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.agent_onboarding_open_settings))
                    }
                }
            }
            Spacer(Modifier.height(MaodouDesign.Spacing.xl))
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
        ) {
            suggestions.forEach { (promptRes, queryRes) ->
                val prompt = stringResource(promptRes)
                val query = stringResource(queryRes)
                Surface(
                    shape = RoundedCornerShape(MaodouDesign.Radius.md),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(
                        MaodouDesign.Stroke.border,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .linearPressEffect()
                        .clickable { onPrompt(query) }
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md)
                    )
                }
            }
        }
    }
}
