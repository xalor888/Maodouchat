package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.maodouchat.domain.messaging.AiWritingStylePolicy
import com.maodouchat.domain.messaging.AiAuditLogFilterPolicy
import com.maodouchat.domain.messaging.AiProviderFormPolicy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import android.widget.Toast
import com.maodouchat.domain.messaging.LocalAiProtocol
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.Error
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalChatPalette
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 「AI 与隐私」页 — 聊天内 AI 开关 + 本机授权 + 调用审计
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiPrivacySettingsScreen(
    onBack: () -> Unit = {},
    onOpenAgent: () -> Unit = {},
    viewModel: AiPrivacySettingsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showResetConsentDialog by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var imageOcrEnabled by remember { mutableStateOf(com.maodouchat.ai.ImageOcrPreferences.isEnabled(context)) }
    var autoTranslateEnabled by remember { mutableStateOf(com.maodouchat.ai.AiPrivacyPreferences.autoTranslateIncoming(context)) }
    var providerName by remember {
        mutableStateOf(com.maodouchat.ai.agent.LocalAiProviderStore.activeProvider(context)?.name.orEmpty())
    }
    var providerBaseUrl by remember {
        mutableStateOf(com.maodouchat.ai.agent.LocalAiProviderStore.activeProvider(context)?.baseUrl.orEmpty())
    }
    var providerModel by remember {
        mutableStateOf(com.maodouchat.ai.agent.LocalAiProviderStore.activeProvider(context)?.model.orEmpty())
    }
    var providerApiKey by remember {
        mutableStateOf(com.maodouchat.ai.agent.LocalAiProviderStore.activeProvider(context)?.apiKey.orEmpty())
    }
    val activeProvider = remember { com.maodouchat.ai.agent.LocalAiProviderStore.activeProvider(context) }
    var providerProtocol by remember {
        mutableStateOf(activeProvider?.protocol ?: LocalAiProtocol.OPENAI_CHAT_COMPLETIONS)
    }
    var providerOrg by remember { mutableStateOf(activeProvider?.organization.orEmpty()) }
    var providerAnthropicVersion by remember {
        mutableStateOf(activeProvider?.anthropicVersion?.ifBlank { "2023-06-01" } ?: "2023-06-01")
    }
    var providerExtraHeaders by remember { mutableStateOf(activeProvider?.extraHeadersJson?.ifBlank { "{}" } ?: "{}") }
    var providerTemperature by remember { mutableStateOf(activeProvider?.temperature?.toString().orEmpty()) }
    var providerTopP by remember { mutableStateOf(activeProvider?.topP?.toString().orEmpty()) }
    var providerMaxTokens by remember { mutableStateOf((activeProvider?.maxTokens ?: 4096).toString()) }
    var providerContextWindow by remember { mutableStateOf((activeProvider?.contextWindowTokens ?: 128000).toString()) }
    var providerHistoryLimit by remember { mutableStateOf((activeProvider?.historyMessageLimit ?: 24).toString()) }
    var providerTimeout by remember { mutableStateOf((activeProvider?.timeoutSeconds ?: 120).toString()) }
    var providerStream by remember { mutableStateOf(activeProvider?.stream ?: true) }
    var providerSupportsVision by remember { mutableStateOf(activeProvider?.supportsVision ?: false) }

    val scrollState = rememberScrollState()
    GlassScaffold(topBar = {
        GlassTopBar(
            title = stringResource(R.string.settings_ai_privacy),
            onBack = onBack,
            scrollState = scrollState,
            largeTitle = false,
        )
    }) { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    // D4：二级页无悬浮底栏，底部留白要算上系统导航栏 inset。
                    bottom = rememberSecondaryScreenBottomPadding(),
                )
                .verticalScroll(scrollState)
                .imePadding(),
        ) {
            val providerConfigured = com.maodouchat.ai.agent.LocalAiProviderStore.isConfigured(context)
            val allAiReady = com.maodouchat.domain.messaging.AiSettingsReadinessPolicy.isReady(state.userEnabled, state.aiConsentAccepted, providerConfigured) && autoTranslateEnabled && imageOcrEnabled
            Surface(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
                shape = RoundedCornerShape(MaodouDesign.Radius.card),
                color = if (allAiReady) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                tonalElevation = MaodouDesign.Elevation.card
            ) {
                Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)
                    ) {
                        Icon(
                            Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(MaodouDesign.Size.iconMedium)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.ai_privacy_enable_all_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
                            Text(
                                text = stringResource(if (providerConfigured) R.string.ai_privacy_enable_all_subtitle else R.string.ai_privacy_enable_all_subtitle_provider_missing),
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalChatPalette.current.textSecondary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                    Button(
                        onClick = {
                            viewModel.enableAllDefaults()
                            imageOcrEnabled = true
                            com.maodouchat.ai.ImageOcrPreferences.setEnabled(context, true)
                            autoTranslateEnabled = true
                            com.maodouchat.ai.AiPrivacyPreferences.setAutoTranslateIncoming(context, true)
                            // U02 延伸：OCR 索引触发收进非 ui 的 ImageOcrIndexing。
                            com.maodouchat.ai.ImageOcrIndexing.runOnceAsync()
                        },
                        enabled = !state.isSaving,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(MaodouDesign.Radius.control)
                    ) {
                        Text(
                            text = if (allAiReady) stringResource(R.string.ai_privacy_enable_all_active)
                            else stringResource(R.string.ai_privacy_enable_all_btn)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            SecurityGroup {
                // 总开关：与聊天内主入口 / 长按场景入口配套（M5-1）
                SwitchRow(
                    title = stringResource(R.string.ai_privacy_global),
                    subtitle = if (state.userEnabled) {
                        stringResource(R.string.ai_privacy_global_enabled_hint)
                    } else {
                        stringResource(R.string.ai_privacy_global_disabled_hint)
                    },
                    checked = state.userEnabled,
                    enabled = !state.isSaving && !state.isLoading,
                    onCheckedChange = { viewModel.setUserAiEnabled(it) }
                )
                HorizontalDividerLite()
                SwitchRow(
                    title = stringResource(R.string.ai_privacy_local_consent),
                    subtitle = stringResource(R.string.ai_privacy_local_consent_hint),
                    checked = state.aiConsentAccepted,
                    enabled = !state.isSaving,
                    onCheckedChange = { viewModel.setAiConsentAccepted(it) }
                )
                HorizontalDividerLite()
                SwitchRow(
                    title = stringResource(R.string.ai_privacy_auto_translate),
                    subtitle = stringResource(R.string.ai_privacy_auto_translate_hint),
                    checked = autoTranslateEnabled,
                    enabled = !state.isSaving,
                    onCheckedChange = { enabled ->
                        autoTranslateEnabled = enabled
                        com.maodouchat.ai.AiPrivacyPreferences.setAutoTranslateIncoming(context, enabled)
                    }
                )
                HorizontalDividerLite()
                SwitchRow(
                    title = stringResource(R.string.ai_privacy_local_safety),
                    subtitle = stringResource(R.string.ai_privacy_local_safety_hint),
                    checked = state.localSafetyEnabled,
                    enabled = !state.isSaving,
                    onCheckedChange = { viewModel.setLocalSafetyEnabled(it) }
                )
                HorizontalDividerLite()
                // 自动图片 OCR：识别图内文字并写入搜索索引（本机开关，默认开）
                SwitchRow(
                    title = stringResource(R.string.ai_privacy_image_ocr),
                    subtitle = stringResource(R.string.ai_privacy_image_ocr_hint),
                    checked = imageOcrEnabled,
                    enabled = !state.isSaving,
                    onCheckedChange = { enabled ->
                        imageOcrEnabled = enabled
                        com.maodouchat.ai.ImageOcrPreferences.setEnabled(context, enabled)
                        if (enabled) {
                            // 开启后立即扫描一轮，让已有图片尽快可被搜索
                            // U02 延伸：OCR 索引触发收进非 ui 的 ImageOcrIndexing。
                            com.maodouchat.ai.ImageOcrIndexing.runOnceAsync()
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            SecurityGroup {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md)) {
                    Text(
                        stringResource(R.string.agent_provider_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                    Text(
                        stringResource(R.string.agent_provider_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    Text(
                        stringResource(R.string.agent_provider_protocol),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        LocalAiProtocol.entries.forEach { proto ->
                            val label = when (proto) {
                                LocalAiProtocol.OPENAI_CHAT_COMPLETIONS ->
                                    stringResource(R.string.agent_protocol_chat_completions)
                                LocalAiProtocol.OPENAI_RESPONSES ->
                                    stringResource(R.string.agent_protocol_responses)
                                LocalAiProtocol.ANTHROPIC_MESSAGES ->
                                    stringResource(R.string.agent_protocol_anthropic)
                            }
                            FilterChip(
                                selected = providerProtocol == proto,
                                onClick = { providerProtocol = proto },
                                label = { Text(label) },
                                modifier = Modifier.padding(end = MaodouDesign.Spacing.sm)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerName,
                        onValueChange = { providerName = AiProviderFormPolicy.clipName(it) },
                        label = { Text(stringResource(R.string.agent_provider_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerBaseUrl,
                        onValueChange = { providerBaseUrl = AiProviderFormPolicy.clipBaseUrl(it) },
                        label = { Text(stringResource(R.string.agent_provider_base_url)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerModel,
                        onValueChange = { providerModel = AiProviderFormPolicy.clipModel(it) },
                        label = { Text(stringResource(R.string.agent_provider_model)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerApiKey,
                        onValueChange = { providerApiKey = AiProviderFormPolicy.clipApiKey(it) },
                        label = { Text(stringResource(R.string.agent_provider_api_key)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (providerProtocol != LocalAiProtocol.ANTHROPIC_MESSAGES) {
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                        OutlinedTextField(
                            value = providerOrg,
                            onValueChange = { providerOrg = AiProviderFormPolicy.clipOrganization(it) },
                            label = { Text(stringResource(R.string.agent_provider_organization)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                        OutlinedTextField(
                            value = providerAnthropicVersion,
                            onValueChange = { providerAnthropicVersion = AiProviderFormPolicy.clipAnthropicVersion(it) },
                            label = { Text(stringResource(R.string.agent_provider_anthropic_version)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerExtraHeaders,
                        onValueChange = { providerExtraHeaders = AiProviderFormPolicy.clipExtraHeaders(it) },
                        label = { Text(stringResource(R.string.agent_provider_extra_headers)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    Text(
                        stringResource(R.string.agent_provider_context_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
                    OutlinedTextField(
                        value = providerContextWindow,
                        onValueChange = { providerContextWindow = AiProviderFormPolicy.clipContextWindow(it) },
                        label = { Text(stringResource(R.string.agent_provider_context_window)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerHistoryLimit,
                        onValueChange = { providerHistoryLimit = AiProviderFormPolicy.clipHistoryLimit(it) },
                        label = { Text(stringResource(R.string.agent_provider_history_limit)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerMaxTokens,
                        onValueChange = { providerMaxTokens = AiProviderFormPolicy.clipMaxTokens(it) },
                        label = { Text(stringResource(R.string.agent_provider_max_tokens)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerTemperature,
                        onValueChange = { providerTemperature = AiProviderFormPolicy.clipTemperature(it) },
                        label = { Text(stringResource(R.string.agent_provider_temperature)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerTopP,
                        onValueChange = { providerTopP = AiProviderFormPolicy.clipTopP(it) },
                        label = { Text(stringResource(R.string.agent_provider_top_p)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    OutlinedTextField(
                        value = providerTimeout,
                        onValueChange = { providerTimeout = AiProviderFormPolicy.clipTimeout(it) },
                        label = { Text(stringResource(R.string.agent_provider_timeout)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    SwitchRow(
                        title = stringResource(R.string.agent_provider_stream),
                        subtitle = stringResource(R.string.agent_provider_stream_hint),
                        checked = providerStream,
                        onCheckedChange = { providerStream = it }
                    )
                    HorizontalDividerLite()
                    SwitchRow(
                        title = stringResource(R.string.agent_provider_supports_vision),
                        subtitle = stringResource(R.string.agent_provider_supports_vision_hint),
                        checked = providerSupportsVision,
                        onCheckedChange = { providerSupportsVision = it }
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    Row {
                        TextButton(
                            onClick = {
                                val current = com.maodouchat.ai.agent.LocalAiProviderStore.activeProvider(context)
                                    ?: com.maodouchat.ai.agent.LocalAiProviderStore.newProviderDraft(providerProtocol)
                                com.maodouchat.ai.agent.LocalAiProviderStore.upsertProvider(
                                    context,
                                    current.copy(
                                        name = AiProviderFormPolicy.normalizeName(providerName, current.name),
                                        baseUrl = AiProviderFormPolicy.normalizeBaseUrl(providerBaseUrl),
                                        model = providerModel.trim(),
                                        apiKey = providerApiKey.trim(),
                                        protocol = providerProtocol,
                                        organization = providerOrg.trim(),
                                        anthropicVersion = AiProviderFormPolicy.normalizeAnthropicVersion(providerAnthropicVersion),
                                        extraHeadersJson = AiProviderFormPolicy.normalizeExtraHeaders(providerExtraHeaders),
                                        temperature = AiProviderFormPolicy.parseTemperature(providerTemperature),
                                        topP = AiProviderFormPolicy.parseTopP(providerTopP),
                                        maxTokens = AiProviderFormPolicy.parseMaxTokens(providerMaxTokens),
                                        contextWindowTokens = AiProviderFormPolicy.parseContextWindow(providerContextWindow),
                                        historyMessageLimit = AiProviderFormPolicy.parseHistoryLimit(providerHistoryLimit),
                                        timeoutSeconds = AiProviderFormPolicy.parseTimeout(providerTimeout),
                                        stream = providerStream,
                                        supportsVision = providerSupportsVision
                                    )
                                )
                                Toast.makeText(context, R.string.agent_provider_saved, Toast.LENGTH_SHORT).show(); com.maodouchat.ai.agent.AiSettingsSync.pushAsync(context)
                            }
                        ) { Text(stringResource(R.string.agent_provider_save)) }
                        if (state.userEnabled && state.aiConsentAccepted) {
                            TextButton(onClick = onOpenAgent) { Text(stringResource(R.string.agent_open)) }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            SecurityGroup {
                SwitchRow(
                    title = stringResource(R.string.ai_privacy_writing_style),
                    subtitle = stringResource(R.string.ai_privacy_writing_style_hint),
                    checked = state.writingStyleEnabled,
                    enabled = !state.isSaving,
                    onCheckedChange = { viewModel.setWritingStyleEnabled(it) }
                )
                if (state.writingStyleEnabled) {
                    HorizontalDividerLite()
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md)) {
                        Text(
                            stringResource(R.string.ai_privacy_writing_style_preset),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
                        ) {
                            listOf(
                                com.maodouchat.core.model.Preset.NONE to R.string.ai_privacy_writing_style_preset_none,
                                com.maodouchat.core.model.Preset.CONCISE to R.string.ai_privacy_writing_style_preset_concise,
                                com.maodouchat.core.model.Preset.FORMAL to R.string.ai_privacy_writing_style_preset_formal,
                                com.maodouchat.core.model.Preset.WARM to R.string.ai_privacy_writing_style_preset_warm,
                                com.maodouchat.core.model.Preset.PROFESSIONAL to R.string.ai_privacy_writing_style_preset_professional,
                                com.maodouchat.core.model.Preset.CASUAL to R.string.ai_privacy_writing_style_preset_casual,
                                com.maodouchat.core.model.Preset.WITTY to R.string.ai_privacy_writing_style_preset_witty,
                                com.maodouchat.core.model.Preset.EMPATHETIC to R.string.ai_privacy_writing_style_preset_empathetic,
                                com.maodouchat.core.model.Preset.DIRECT to R.string.ai_privacy_writing_style_preset_direct,
                                com.maodouchat.core.model.Preset.ENTHUSIASTIC to R.string.ai_privacy_writing_style_preset_enthusiastic,
                                com.maodouchat.core.model.Preset.DIPLOMATIC to R.string.ai_privacy_writing_style_preset_diplomatic
                            ).forEach { (preset, labelRes) ->
                                FilterChip(
                                    selected = state.writingStylePresetId == preset.id,
                                    onClick = { viewModel.setWritingStylePreset(preset.id) },
                                    enabled = !state.isSaving,
                                    label = { Text(stringResource(labelRes)) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                        OutlinedTextField(
                            value = state.writingStyleCustomNote,
                            onValueChange = { viewModel.setWritingStyleCustomNote(it) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.isSaving,
                            singleLine = false,
                            maxLines = 3,
                            label = { Text(stringResource(R.string.ai_privacy_writing_style_custom)) },
                            supportingText = {
                                Text(
                                    stringResource(
                                        R.string.ai_privacy_writing_style_custom_count,
                                        state.writingStyleCustomNote.length,
                                        AiWritingStylePolicy.MAX_CUSTOM_CHARS
                                    )
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                cursorColor = MaterialTheme.colorScheme.primary
                            )
                        )
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                        Text(
                            stringResource(R.string.ai_privacy_writing_style_local_only),
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalChatPalette.current.textSecondary
                        )
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                        TextButton(
                            onClick = { viewModel.clearWritingStyle() },
                            enabled = !state.isSaving
                        ) {
                            Text(stringResource(R.string.ai_privacy_writing_style_clear), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            SecurityGroup {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.rowGutter),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.iconCompact))
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.ai_privacy_recent_calls), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(stringResource(R.string.ai_privacy_audit_hint), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
                    }
                    TextButton(onClick = {}, enabled = false) {
                        Text(stringResource(R.string.ai_privacy_history_unavailable_short))
                    }
                }
                HorizontalDividerLite()
                when {
                    state.isLoading -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.auditContentVertical),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconDense), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                            Text(stringResource(R.string.ai_privacy_loading), color = LocalChatPalette.current.textSecondary, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    state.auditLogs.isEmpty() -> {
                        Text(
                            stringResource(R.string.ai_privacy_empty),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.auditContentVertical),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalChatPalette.current.textSecondary
                        )
                    }
                    else -> {
                        var auditSearch by rememberSaveable { mutableStateOf("") }
                        val filteredAuditLogs = remember(state.auditLogs, auditSearch) {
                            AiAuditLogFilterPolicy.filter(state.auditLogs, auditSearch)
                        }
                        if (state.auditLogs.size >= 5) {
                            OutlinedTextField(
                                value = auditSearch,
                                onValueChange = { auditSearch = it.take(120) },
                                singleLine = true,
                                placeholder = { Text(stringResource(R.string.ai_privacy_audit_search_hint)) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm)
                            )
                        }
                        if (filteredAuditLogs.isEmpty()) {
                            Text(
                                stringResource(R.string.ai_privacy_audit_search_empty),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.auditContentVertical),
                                style = MaterialTheme.typography.bodyMedium,
                                color = LocalChatPalette.current.textSecondary
                            )
                        } else {
                            filteredAuditLogs.forEachIndexed { index, log ->
                                AiAuditLogRow(log = log)
                                if (index != filteredAuditLogs.lastIndex) HorizontalDividerLite()
                            }
                        }
                    }
                }
            }

            if (!state.infoMessage.isNullOrBlank() || !state.errorMessage.isNullOrBlank()) {
                Text(
                    text = state.infoMessage ?: state.errorMessage.orEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.sectionGap, vertical = MaodouDesign.Spacing.md),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.errorMessage == null) MaterialTheme.colorScheme.primary else Error
                )
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            SecurityGroup {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.rowGutter),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(MaodouDesign.Size.iconCompact))
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.ai_privacy_reset_consent), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(stringResource(R.string.ai_privacy_reset_consent_subtitle), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
                    }
                    TextButton(
                        onClick = { showResetConsentDialog = true },
                        enabled = !state.isSaving
                    ) { Text(stringResource(R.string.ai_privacy_reset_consent), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    if (showResetConsentDialog) {
        MaodouDialog(
            onDismissRequest = { showResetConsentDialog = false },
            title = stringResource(R.string.ai_privacy_reset_consent),
            message = stringResource(R.string.ai_privacy_reset_confirm),
            confirmButton = {
                TextButton(onClick = {
                    showResetConsentDialog = false
                    viewModel.revokeLocalConsent()
                }) { Text(stringResource(R.string.ai_privacy_reset_confirm_ok), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showResetConsentDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}
