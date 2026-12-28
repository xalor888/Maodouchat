package com.maodouchat.ui.screen.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.maodouchat.R
import com.maodouchat.domain.messaging.AiProviderFormPolicy
import com.maodouchat.domain.messaging.LocalAiProtocol
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun AiPrivacyProviderSection(
    draft: AiProviderFormDraft,
    showOpenAgent: Boolean,
    onDraftChange: (AiProviderFormDraft) -> Unit,
    onSave: () -> Unit,
    onOpenAgent: () -> Unit,
) {
    val numericKeyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
    SecurityGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
        ) {
            Text(
                text = stringResource(R.string.agent_provider_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
            Text(
                text = stringResource(R.string.agent_provider_hint),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            Text(
                text = stringResource(R.string.agent_provider_protocol),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                LocalAiProtocol.entries.forEach { protocol ->
                    FilterChip(
                        selected = draft.protocol == protocol,
                        onClick = { onDraftChange(draft.copy(protocol = protocol)) },
                        label = { Text(stringResource(protocolLabelRes(protocol))) },
                        modifier = Modifier.padding(end = MaodouDesign.Spacing.sm),
                    )
                }
            }
            AiProviderTextField(
                value = draft.name,
                onValueChange = { onDraftChange(draft.copy(name = AiProviderFormPolicy.clipName(it))) },
                labelRes = R.string.agent_provider_name,
            )
            AiProviderTextField(
                value = draft.baseUrl,
                onValueChange = { onDraftChange(draft.copy(baseUrl = AiProviderFormPolicy.clipBaseUrl(it))) },
                labelRes = R.string.agent_provider_base_url,
            )
            AiProviderTextField(
                value = draft.model,
                onValueChange = { onDraftChange(draft.copy(model = AiProviderFormPolicy.clipModel(it))) },
                labelRes = R.string.agent_provider_model,
            )
            AiProviderTextField(
                value = draft.apiKey,
                onValueChange = { onDraftChange(draft.copy(apiKey = AiProviderFormPolicy.clipApiKey(it))) },
                labelRes = R.string.agent_provider_api_key,
                visualTransformation = PasswordVisualTransformation(),
            )
            if (draft.protocol != LocalAiProtocol.ANTHROPIC_MESSAGES) {
                AiProviderTextField(
                    value = draft.organization,
                    onValueChange = {
                        onDraftChange(draft.copy(organization = AiProviderFormPolicy.clipOrganization(it)))
                    },
                    labelRes = R.string.agent_provider_organization,
                )
            } else {
                AiProviderTextField(
                    value = draft.anthropicVersion,
                    onValueChange = {
                        onDraftChange(draft.copy(anthropicVersion = AiProviderFormPolicy.clipAnthropicVersion(it)))
                    },
                    labelRes = R.string.agent_provider_anthropic_version,
                )
            }
            AiProviderTextField(
                value = draft.extraHeadersJson,
                onValueChange = {
                    onDraftChange(draft.copy(extraHeadersJson = AiProviderFormPolicy.clipExtraHeaders(it)))
                },
                labelRes = R.string.agent_provider_extra_headers,
                singleLine = false,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            Text(
                text = stringResource(R.string.agent_provider_context_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
            AiProviderTextField(
                value = draft.contextWindowTokens,
                onValueChange = {
                    onDraftChange(draft.copy(contextWindowTokens = AiProviderFormPolicy.clipContextWindow(it)))
                },
                labelRes = R.string.agent_provider_context_window,
                keyboardOptions = numericKeyboard,
                addTopSpacing = false,
            )
            AiProviderTextField(
                value = draft.historyMessageLimit,
                onValueChange = {
                    onDraftChange(draft.copy(historyMessageLimit = AiProviderFormPolicy.clipHistoryLimit(it)))
                },
                labelRes = R.string.agent_provider_history_limit,
                keyboardOptions = numericKeyboard,
            )
            AiProviderTextField(
                value = draft.maxTokens,
                onValueChange = {
                    onDraftChange(draft.copy(maxTokens = AiProviderFormPolicy.clipMaxTokens(it)))
                },
                labelRes = R.string.agent_provider_max_tokens,
                keyboardOptions = numericKeyboard,
            )
            AiProviderTextField(
                value = draft.temperature,
                onValueChange = {
                    onDraftChange(draft.copy(temperature = AiProviderFormPolicy.clipTemperature(it)))
                },
                labelRes = R.string.agent_provider_temperature,
            )
            AiProviderTextField(
                value = draft.topP,
                onValueChange = { onDraftChange(draft.copy(topP = AiProviderFormPolicy.clipTopP(it))) },
                labelRes = R.string.agent_provider_top_p,
            )
            AiProviderTextField(
                value = draft.timeoutSeconds,
                onValueChange = {
                    onDraftChange(draft.copy(timeoutSeconds = AiProviderFormPolicy.clipTimeout(it)))
                },
                labelRes = R.string.agent_provider_timeout,
                keyboardOptions = numericKeyboard,
            )
            SwitchRow(
                title = stringResource(R.string.agent_provider_stream),
                subtitle = stringResource(R.string.agent_provider_stream_hint),
                checked = draft.stream,
                onCheckedChange = { onDraftChange(draft.copy(stream = it)) },
            )
            HorizontalDividerLite()
            SwitchRow(
                title = stringResource(R.string.agent_provider_supports_vision),
                subtitle = stringResource(R.string.agent_provider_supports_vision_hint),
                checked = draft.supportsVision,
                onCheckedChange = { onDraftChange(draft.copy(supportsVision = it)) },
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            Row {
                TextButton(onClick = onSave) {
                    Text(stringResource(R.string.agent_provider_save))
                }
                if (showOpenAgent) {
                    TextButton(onClick = onOpenAgent) {
                        Text(stringResource(R.string.agent_open))
                    }
                }
            }
        }
    }
}

@Composable
private fun AiProviderTextField(
    value: String,
    onValueChange: (String) -> Unit,
    @StringRes labelRes: Int,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    addTopSpacing: Boolean = true,
) {
    if (addTopSpacing) {
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(labelRes)) },
        singleLine = singleLine,
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        modifier = Modifier.fillMaxWidth(),
    )
}

@StringRes
private fun protocolLabelRes(protocol: LocalAiProtocol): Int = when (protocol) {
    LocalAiProtocol.OPENAI_CHAT_COMPLETIONS -> R.string.agent_protocol_chat_completions
    LocalAiProtocol.OPENAI_RESPONSES -> R.string.agent_protocol_responses
    LocalAiProtocol.ANTHROPIC_MESSAGES -> R.string.agent_protocol_anthropic
}
