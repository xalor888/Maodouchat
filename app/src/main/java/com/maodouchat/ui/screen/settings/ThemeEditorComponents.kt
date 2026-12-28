package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.CustomThemeStore

@Composable
internal fun ThemeEditorTopBarActions(
    onImportAtTheme: () -> Unit,
    onExportAtTheme: () -> Unit,
    onResetAll: () -> Unit,
) {
    TextButton(onClick = onImportAtTheme) {
        Text(
            text = stringResource(R.string.theme_import),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    TextButton(onClick = onExportAtTheme) {
        Text(
            text = stringResource(R.string.theme_export),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    TextButton(onClick = onResetAll) {
        Text(
            text = stringResource(R.string.theme_reset_all),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ThemeVariantSelector(
    selectedVariant: ThemeVariant,
    onSelectVariant: (ThemeVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemeVariant.entries.forEach { option ->
            val selected = selectedVariant == option
            val chipShape = RoundedCornerShape(MaodouDesign.Radius.card)
            Box(
                modifier = Modifier
                    .widthIn(min = MaodouDesign.Size.minTouchTarget)
                    .heightIn(min = MaodouDesign.Size.minTouchTarget)
                    .clip(chipShape)
                    .selectable(
                        selected = selected,
                        onClick = { onSelectVariant(option) },
                        role = Role.RadioButton,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(option.labelRes),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .clip(chipShape)
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        )
                        .padding(
                            horizontal = MaodouDesign.Spacing.lg,
                            vertical = MaodouDesign.Spacing.tight,
                        ),
                )
            }
        }
    }
}

@Composable
internal fun ThemePackageActionsBar(
    onImportPackage: () -> Unit,
    onExportPackage: () -> Unit,
    onSharePackage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onImportPackage) {
            Text(
                text = stringResource(R.string.theme_package_import),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onExportPackage) {
            Text(
                text = stringResource(R.string.theme_package_export),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onSharePackage) {
            Text(
                text = stringResource(R.string.theme_package_share),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun ThemeQuickPresetsRow(
    variant: ThemeVariant,
    onApplyPreset: (ThemeQuickPreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val presets = quickPresetsForVariant(variant)
    val cardShape = RoundedCornerShape(MaodouDesign.Radius.control)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact),
    ) {
        presets.forEach { preset ->
            Column(
                modifier = Modifier
                    .widthIn(min = MaodouDesign.Size.minTouchTarget)
                    .heightIn(min = MaodouDesign.Size.minTouchTarget)
                    .clip(cardShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .border(
                        MaodouDesign.Stroke.hairline,
                        MaterialTheme.colorScheme.outlineVariant,
                        cardShape,
                    )
                    .clickable(role = Role.Button) { onApplyPreset(preset) }
                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.dense)) {
                    preset.swatches.forEach { swatchColor ->
                        Box(
                            modifier = Modifier
                                .size(MaodouDesign.Size.iconSmall)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(
                                    MaodouDesign.Stroke.hairline,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                    CircleShape,
                                ),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.iconGap))
                Text(
                    text = stringResource(preset.nameRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun ThemeColorSlotRow(
    name: String,
    current: Color?,
    previewDefault: Color,
    onClick: () -> Unit,
    onReset: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MaodouDesign.Size.minTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(MaodouDesign.Size.avatarSmall)
                .clip(CircleShape)
                .background(current ?: previewDefault)
                .border(MaodouDesign.Stroke.thin, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.rowGutter))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (current != null) {
                    CustomThemeStore.formatArgb(current)
                } else {
                    stringResource(R.string.theme_slot_default)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (current != null) {
            IconButton(
                onClick = onReset,
                modifier = Modifier.size(MaodouDesign.Size.minTouchTarget),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.theme_slot_reset),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                )
            }
        }
    }
}

@Composable
internal fun ThemeResetConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_theme_reset_confirm_title),
        message = stringResource(R.string.settings_theme_reset_confirm_message),
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.settings_theme_reset_confirm_action),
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
