package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.AiPrivacySettingsUiState
import com.maodouchat.core.model.Preset
import com.maodouchat.domain.messaging.AiAuditLogFilterPolicy
import com.maodouchat.domain.messaging.AiWritingStylePolicy
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

private val WRITING_STYLE_PRESETS = listOf(
    Preset.NONE to R.string.ai_privacy_writing_style_preset_none,
    Preset.CONCISE to R.string.ai_privacy_writing_style_preset_concise,
    Preset.FORMAL to R.string.ai_privacy_writing_style_preset_formal,
    Preset.WARM to R.string.ai_privacy_writing_style_preset_warm,
    Preset.PROFESSIONAL to R.string.ai_privacy_writing_style_preset_professional,
    Preset.CASUAL to R.string.ai_privacy_writing_style_preset_casual,
    Preset.WITTY to R.string.ai_privacy_writing_style_preset_witty,
    Preset.EMPATHETIC to R.string.ai_privacy_writing_style_preset_empathetic,
    Preset.DIRECT to R.string.ai_privacy_writing_style_preset_direct,
    Preset.ENTHUSIASTIC to R.string.ai_privacy_writing_style_preset_enthusiastic,
    Preset.DIPLOMATIC to R.string.ai_privacy_writing_style_preset_diplomatic,
)

@Composable
internal fun AiPrivacyReadinessCard(
    providerConfigured: Boolean,
    allAiReady: Boolean,
    isSaving: Boolean,
    onEnableAll: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
        shape = RoundedCornerShape(MaodouDesign.Radius.card),
        color = if (allAiReady) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        },
        tonalElevation = MaodouDesign.Elevation.card,
    ) {
        Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact),
            ) {
                Icon(
                    Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconMedium),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ai_privacy_enable_all_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
                    Text(
                        text = stringResource(
                            if (providerConfigured) {
                                R.string.ai_privacy_enable_all_subtitle
                            } else {
                                R.string.ai_privacy_enable_all_subtitle_provider_missing
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            Button(
                onClick = onEnableAll,
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(MaodouDesign.Radius.control),
            ) {
                Text(
                    text = if (allAiReady) {
                        stringResource(R.string.ai_privacy_enable_all_active)
                    } else {
                        stringResource(R.string.ai_privacy_enable_all_btn)
                    },
                )
            }
        }
    }
}

@Composable
internal fun AiPrivacyTogglesSection(
    state: AiPrivacySettingsUiState,
    autoTranslateEnabled: Boolean,
    imageOcrEnabled: Boolean,
    onUserAiEnabledChange: (Boolean) -> Unit,
    onConsentChange: (Boolean) -> Unit,
    onAutoTranslateChange: (Boolean) -> Unit,
    onLocalSafetyChange: (Boolean) -> Unit,
    onImageOcrChange: (Boolean) -> Unit,
) {
    SecurityGroup {
        SwitchRow(
            title = stringResource(R.string.ai_privacy_global),
            subtitle = if (state.userEnabled) {
                stringResource(R.string.ai_privacy_global_enabled_hint)
            } else {
                stringResource(R.string.ai_privacy_global_disabled_hint)
            },
            checked = state.userEnabled,
            enabled = !state.isSaving && !state.isLoading,
            onCheckedChange = onUserAiEnabledChange,
        )
        HorizontalDividerLite()
        SwitchRow(
            title = stringResource(R.string.ai_privacy_local_consent),
            subtitle = stringResource(R.string.ai_privacy_local_consent_hint),
            checked = state.aiConsentAccepted,
            enabled = !state.isSaving,
            onCheckedChange = onConsentChange,
        )
        HorizontalDividerLite()
        SwitchRow(
            title = stringResource(R.string.ai_privacy_auto_translate),
            subtitle = stringResource(R.string.ai_privacy_auto_translate_hint),
            checked = autoTranslateEnabled,
            enabled = !state.isSaving,
            onCheckedChange = onAutoTranslateChange,
        )
        HorizontalDividerLite()
        SwitchRow(
            title = stringResource(R.string.ai_privacy_local_safety),
            subtitle = stringResource(R.string.ai_privacy_local_safety_hint),
            checked = state.localSafetyEnabled,
            enabled = !state.isSaving,
            onCheckedChange = onLocalSafetyChange,
        )
        HorizontalDividerLite()
        SwitchRow(
            title = stringResource(R.string.ai_privacy_image_ocr),
            subtitle = stringResource(R.string.ai_privacy_image_ocr_hint),
            checked = imageOcrEnabled,
            enabled = !state.isSaving,
            onCheckedChange = onImageOcrChange,
        )
    }
}

@Composable
internal fun AiPrivacyWritingStyleSection(
    state: AiPrivacySettingsUiState,
    onEnabledChange: (Boolean) -> Unit,
    onPresetSelect: (String) -> Unit,
    onCustomNoteChange: (String) -> Unit,
    onClear: () -> Unit,
) {
    SecurityGroup {
        SwitchRow(
            title = stringResource(R.string.ai_privacy_writing_style),
            subtitle = stringResource(R.string.ai_privacy_writing_style_hint),
            checked = state.writingStyleEnabled,
            enabled = !state.isSaving,
            onCheckedChange = onEnabledChange,
        )
        if (state.writingStyleEnabled) {
            HorizontalDividerLite()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
            ) {
                Text(
                    text = stringResource(R.string.ai_privacy_writing_style_preset),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                ) {
                    WRITING_STYLE_PRESETS.forEach { (preset, labelRes) ->
                        FilterChip(
                            selected = state.writingStylePresetId == preset.id,
                            onClick = { onPresetSelect(preset.id) },
                            enabled = !state.isSaving,
                            label = { Text(stringResource(labelRes)) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                OutlinedTextField(
                    value = state.writingStyleCustomNote,
                    onValueChange = onCustomNoteChange,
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
                                AiWritingStylePolicy.MAX_CUSTOM_CHARS,
                            ),
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        cursorColor = MaterialTheme.colorScheme.primary,
                    ),
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                Text(
                    text = stringResource(R.string.ai_privacy_writing_style_local_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                TextButton(
                    onClick = onClear,
                    enabled = !state.isSaving,
                ) {
                    Text(
                        text = stringResource(R.string.ai_privacy_writing_style_clear),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AiPrivacyAuditSection(state: AiPrivacySettingsUiState) {
    SecurityGroup {
        AiPrivacyActionRow(
            icon = Icons.Outlined.AutoAwesome,
            iconTint = MaterialTheme.colorScheme.primary,
            title = stringResource(R.string.ai_privacy_recent_calls),
            subtitle = stringResource(R.string.ai_privacy_audit_hint),
        ) {
            TextButton(onClick = {}, enabled = false) {
                Text(stringResource(R.string.ai_privacy_history_unavailable_short))
            }
        }
        HorizontalDividerLite()
        when {
            state.isLoading -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = MaodouDesign.Spacing.lg,
                            vertical = MaodouDesign.Spacing.auditContentVertical,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(MaodouDesign.Size.iconDense),
                        strokeWidth = MaodouDesign.Stroke.emphasis,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                    Text(
                        text = stringResource(R.string.ai_privacy_loading),
                        color = LocalChatPalette.current.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            state.auditLogs.isEmpty() -> {
                AuditStateText(text = stringResource(R.string.ai_privacy_empty))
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
                            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
                    )
                }
                if (filteredAuditLogs.isEmpty()) {
                    AuditStateText(text = stringResource(R.string.ai_privacy_audit_search_empty))
                } else {
                    filteredAuditLogs.forEachIndexed { index, log ->
                        AiAuditLogRow(log = log)
                        if (index != filteredAuditLogs.lastIndex) HorizontalDividerLite()
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditStateText(text: String) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = MaodouDesign.Spacing.lg,
                vertical = MaodouDesign.Spacing.auditContentVertical,
            ),
        style = MaterialTheme.typography.bodyMedium,
        color = LocalChatPalette.current.textSecondary,
    )
}

@Composable
internal fun AiPrivacyResetConsentSection(
    isSaving: Boolean,
    onRequestReset: () -> Unit,
) {
    SecurityGroup {
        AiPrivacyActionRow(
            icon = Icons.Outlined.DeleteOutline,
            iconTint = MaterialTheme.colorScheme.error,
            title = stringResource(R.string.ai_privacy_reset_consent),
            subtitle = stringResource(R.string.ai_privacy_reset_consent_subtitle),
        ) {
            TextButton(
                onClick = onRequestReset,
                enabled = !isSaving,
            ) {
                Text(
                    text = stringResource(R.string.ai_privacy_reset_consent),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun AiPrivacyActionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    action: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.rowGutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(MaodouDesign.Size.iconCompact),
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
        }
        action()
    }
}

@Composable
internal fun AiPrivacyResetConsentDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.ai_privacy_reset_consent),
        message = stringResource(R.string.ai_privacy_reset_confirm),
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.ai_privacy_reset_confirm_ok),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
