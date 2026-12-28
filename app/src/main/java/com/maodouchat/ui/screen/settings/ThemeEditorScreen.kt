package com.maodouchat.ui.screen.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maodouchat.R
import com.maodouchat.core.model.ThemeFamily
import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.resolveThemePaint
import com.maodouchat.util.CustomThemeStore
import com.maodouchat.util.ThemePreferences
import kotlinx.coroutines.launch

/**
 * 主题编辑器（TG 式高自定义），逐槽位调色 + 单槽重置 + .attheme 导入/导出。
 * 状态/反馈收敛在 `ThemeEditorState.kt`，导入导出与批量保存在 `ThemeEditorIo.kt`，
 * 界面分区组件在 `ThemeEditorComponents.kt`，实时预览在 `ThemeEditorPreview.kt`。
 */
@Composable
fun ThemeEditorScreen(onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val state = rememberThemeEditorState()
    val revision by CustomThemeStore.revision.collectAsStateWithLifecycle()
    val familyRaw by ThemePreferences.family.collectAsStateWithLifecycle()
    val family = remember(familyRaw) { ThemeFamily.normalize(familyRaw) }
    val activeVariant = state.variant
    val basePaint = remember(family, activeVariant) {
        resolveThemePaint(family, activeVariant.isDark)
    }
    val savedColors = remember(revision, activeVariant) {
        CustomThemeStore.getAllColors(context, activeVariant.id)
    }
    val activeDraft = state.activeDraft
    val previewColors = remember(savedColors, activeDraft, activeVariant, family) {
        resolveThemePreviewColors(
            savedColors = savedColors,
            draft = activeDraft,
            variant = activeVariant.id,
            family = family,
        )
    }
    val scope = rememberCoroutineScope()
    val defaultPackageName = stringResource(R.string.theme_package_default_name)
    val shareChooserTitle = stringResource(R.string.theme_package_share_title)

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val targetVariant = state.variant
        scope.launch {
            state.onSlotsFeedback(
                result = importAtThemeFromUri(context, uri, targetVariant),
                targetVariant = targetVariant,
            )
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val targetVariant = state.variant
        scope.launch {
            state.postFeedback(exportAtThemeToUri(context, uri, targetVariant))
        }
    }
    val packageImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val targetVariant = state.variant
        scope.launch {
            state.onPackageFeedback(importThemePackageFromUri(context, uri, targetVariant))
        }
    }
    val packageExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val packName = defaultPackageName
        scope.launch {
            state.onPackageFeedback(exportThemePackageToUri(context, uri, packName))
        }
    }

    val toastMsg = resolveThemeEditorFeedbackMessage(state.feedback)
    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
            state.clearFeedback()
        }
    }

    val scrollState = rememberScrollState()
    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.theme_editor_title),
                onBack = onBack,
                scrollState = scrollState,
                largeTitle = false,
                actions = {
                    ThemeEditorTopBarActions(
                        onImportAtTheme = { runCatching { importLauncher.launch(arrayOf("*/*")) } },
                        onExportAtTheme = { runCatching { exportLauncher.launch("maodouchat-${activeVariant.id}.attheme") } },
                        onResetAll = state::requestReset,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            ThemeVariantSelector(
                selectedVariant = activeVariant,
                onSelectVariant = state::selectVariant,
                modifier = Modifier.padding(
                    horizontal = MaodouDesign.Spacing.lg,
                    vertical = MaodouDesign.Spacing.sm,
                ),
            )
            ThemeEditorChatPreviewCard(
                colors = previewColors,
                variant = activeVariant.id,
                modifier = Modifier.padding(
                    horizontal = MaodouDesign.Spacing.lg,
                    vertical = MaodouDesign.Spacing.xs,
                ),
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = MaodouDesign.Spacing.xs),
                contentPadding = PaddingValues(bottom = rememberSecondaryScreenBottomPadding()),
            ) {
                item(key = "editor_hint") {
                    Text(
                        text = stringResource(R.string.theme_editor_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(
                            horizontal = MaodouDesign.Spacing.lg,
                            vertical = MaodouDesign.Spacing.xs,
                        ),
                    )
                }

                item(key = "package_actions") {
                    ThemePackageActionsBar(
                        onImportPackage = {
                            runCatching {
                                packageImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            }
                        },
                        onExportPackage = {
                            runCatching { packageExportLauncher.launch("maodouchat-theme.json") }
                        },
                        onSharePackage = {
                            shareCurrentThemePackage(
                                context = context,
                                packageName = defaultPackageName,
                                chooserTitle = shareChooserTitle,
                            )?.let(state::onPackageFeedback)
                        },
                        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md),
                    )
                }

                item(key = "quick_presets") {
                    ThemeQuickPresetsRow(
                        variant = activeVariant,
                        onApplyPreset = { preset ->
                            val appliedCount = saveThemePreset(context, activeVariant, preset)
                            state.onSlotsFeedback(
                                result = ThemeEditorFeedback.SlotsApplied(appliedCount),
                                targetVariant = activeVariant,
                            )
                        },
                        modifier = Modifier.padding(
                            horizontal = MaodouDesign.Spacing.lg,
                            vertical = MaodouDesign.Spacing.tight,
                        ),
                    )
                }

                items(ThemeFileColorPolicy.SLOTS, key = { it }) { slot ->
                    val current = savedColors[slot]?.let(::Color)
                    ThemeColorSlotRow(
                        name = stringResource(themeSlotLabelRes(slot)),
                        current = current,
                        previewDefault = slotDefaultColor(basePaint, slot),
                        onClick = { state.openSlot(slot) },
                        onReset = {
                            state.clearDraftColor(slot, activeVariant)
                            CustomThemeStore.clearColor(context, activeVariant.id, slot)
                        },
                    )
                    HorizontalDivider(
                        thickness = MaodouDesign.Stroke.hairline,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = MaodouDesign.Spacing.lg),
                    )
                }

                item(key = "plugins_section") {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                    ThemePluginsSection()
                }
            }
        }
    }

    state.editingSlot?.let { slot ->
        val initial = savedColors[slot]?.let(::Color) ?: slotDefaultColor(basePaint, slot)
        val recent = remember(savedColors) { resolveRecentThemeColors(savedColors) }
        ColorPickerDialog(
            title = stringResource(themeSlotLabelRes(slot)),
            initial = initial,
            recent = recent,
            onColorChange = { color -> state.updateDraftColor(slot, color, activeVariant) },
            onDismiss = state::dismissSlot,
            onPick = { color ->
                CustomThemeStore.setColor(context, activeVariant.id, slot, color)
                state.finishSlotPick(slot, activeVariant)
            },
        )
    }

    if (state.showResetConfirm) {
        ThemeResetConfirmDialog(
            onConfirm = {
                val targetVariant = state.variant
                state.onVariantReset(targetVariant)
                CustomThemeStore.clearAll(context, targetVariant.id)
            },
            onDismiss = state::dismissReset,
        )
    }
}
