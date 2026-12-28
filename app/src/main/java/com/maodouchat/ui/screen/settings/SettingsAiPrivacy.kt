package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.ai.ImageOcrIndexing
import com.maodouchat.ai.ImageOcrPreferences
import com.maodouchat.ai.agent.LocalAiProviderStore
import com.maodouchat.domain.messaging.AiSettingsReadinessPolicy
import com.maodouchat.ui.theme.Error
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 「AI 与隐私」页 — 聊天内 AI 开关 + 本机授权 + 调用审计
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiPrivacySettingsScreen(
    onBack: () -> Unit = {},
    onOpenAgent: () -> Unit = {},
    viewModel: AiPrivacySettingsViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showResetConsentDialog by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var imageOcrEnabled by remember { mutableStateOf(ImageOcrPreferences.isEnabled(context)) }
    var autoTranslateEnabled by remember { mutableStateOf(AiPrivacyPreferences.autoTranslateIncoming(context)) }
    val activeProvider = remember { LocalAiProviderStore.activeProvider(context) }
    var providerDraft by remember { mutableStateOf(AiProviderFormDraft.fromProvider(activeProvider)) }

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
                    bottom = rememberSecondaryScreenBottomPadding(),
                )
                .verticalScroll(scrollState)
                .imePadding(),
        ) {
            val providerConfigured = LocalAiProviderStore.isConfigured(context)
            val allAiReady = AiSettingsReadinessPolicy.isReady(
                state.userEnabled,
                state.aiConsentAccepted,
                providerConfigured,
            ) && autoTranslateEnabled && imageOcrEnabled
            AiPrivacyReadinessCard(
                providerConfigured = providerConfigured,
                allAiReady = allAiReady,
                isSaving = state.isSaving,
                onEnableAll = {
                    viewModel.enableAllDefaults()
                    imageOcrEnabled = true
                    ImageOcrPreferences.setEnabled(context, true)
                    autoTranslateEnabled = true
                    AiPrivacyPreferences.setAutoTranslateIncoming(context, true)
                    ImageOcrIndexing.runOnceAsync()
                },
            )

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            AiPrivacyTogglesSection(
                state = state,
                autoTranslateEnabled = autoTranslateEnabled,
                imageOcrEnabled = imageOcrEnabled,
                onUserAiEnabledChange = viewModel::setUserAiEnabled,
                onConsentChange = viewModel::setAiConsentAccepted,
                onAutoTranslateChange = { enabled ->
                    autoTranslateEnabled = enabled
                    AiPrivacyPreferences.setAutoTranslateIncoming(context, enabled)
                },
                onLocalSafetyChange = viewModel::setLocalSafetyEnabled,
                onImageOcrChange = { enabled ->
                    imageOcrEnabled = enabled
                    ImageOcrPreferences.setEnabled(context, enabled)
                    if (enabled) {
                        ImageOcrIndexing.runOnceAsync()
                    }
                },
            )

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            AiPrivacyProviderSection(
                draft = providerDraft,
                showOpenAgent = state.userEnabled && state.aiConsentAccepted,
                onDraftChange = { providerDraft = it },
                onSave = { saveLocalAiProviderDraft(context, providerDraft) },
                onOpenAgent = onOpenAgent,
            )

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            AiPrivacyWritingStyleSection(
                state = state,
                onEnabledChange = viewModel::setWritingStyleEnabled,
                onPresetSelect = viewModel::setWritingStylePreset,
                onCustomNoteChange = viewModel::setWritingStyleCustomNote,
                onClear = viewModel::clearWritingStyle,
            )

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
            AiPrivacyAuditSection(state = state)

            if (!state.infoMessage.isNullOrBlank() || !state.errorMessage.isNullOrBlank()) {
                Text(
                    text = state.infoMessage ?: state.errorMessage.orEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaodouDesign.Spacing.sectionGap, vertical = MaodouDesign.Spacing.md),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.errorMessage == null) MaterialTheme.colorScheme.primary else Error,
                )
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            AiPrivacyResetConsentSection(
                isSaving = state.isSaving,
                onRequestReset = { showResetConsentDialog = true },
            )
        }
    }

    if (showResetConsentDialog) {
        AiPrivacyResetConsentDialog(
            onConfirm = {
                showResetConsentDialog = false
                viewModel.revokeLocalConsent()
            },
            onDismiss = { showResetConsentDialog = false },
        )
    }
}
