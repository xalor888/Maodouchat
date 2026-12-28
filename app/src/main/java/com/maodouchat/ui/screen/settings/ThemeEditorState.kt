package com.maodouchat.ui.screen.settings

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import com.maodouchat.domain.messaging.ThemePackageError

internal const val RECENT_THEME_COLOR_LIMIT = 8

internal enum class ThemeVariant(
    val id: String,
    @StringRes val labelRes: Int,
) {
    LIGHT("light", R.string.theme_variant_light),
    DARK("dark", R.string.theme_variant_dark);

    val isDark: Boolean get() = this == DARK

    companion object {
        fun fromId(id: String): ThemeVariant = if (id == DARK.id) DARK else LIGHT
    }
}

internal sealed interface ThemeEditorFeedback {
    data class SlotsApplied(val count: Int) : ThemeEditorFeedback
    data object ImportEmpty : ThemeEditorFeedback
    data class AtThemeExported(val outcome: ThemeExportOutcome) : ThemeEditorFeedback
    data class Package(val feedback: ThemePackageFeedback) : ThemeEditorFeedback
}

internal sealed interface ThemeEditorToastSpec {
    data class Text(@StringRes val resId: Int) : ThemeEditorToastSpec
    data class Plural(@PluralsRes val resId: Int, val count: Int) : ThemeEditorToastSpec
}

internal fun resolveThemeEditorToast(feedback: ThemeEditorFeedback?): ThemeEditorToastSpec? =
    when (feedback) {
        null -> null
        ThemeEditorFeedback.ImportEmpty -> ThemeEditorToastSpec.Text(R.string.theme_import_no_keys)
        is ThemeEditorFeedback.SlotsApplied ->
            if (feedback.count > 0) {
                ThemeEditorToastSpec.Plural(R.plurals.theme_import_ok, feedback.count)
            } else {
                ThemeEditorToastSpec.Text(R.string.theme_import_no_keys)
            }
        is ThemeEditorFeedback.AtThemeExported -> when (feedback.outcome) {
            ThemeExportOutcome.SUCCESS -> ThemeEditorToastSpec.Text(R.string.theme_export_ok)
            ThemeExportOutcome.FAILURE -> ThemeEditorToastSpec.Text(R.string.theme_export_failed)
        }
        is ThemeEditorFeedback.Package -> resolvePackageToastSpec(feedback.feedback)
    }

private fun resolvePackageToastSpec(feedback: ThemePackageFeedback): ThemeEditorToastSpec =
    when (feedback) {
        is ThemePackageFeedback.Imported ->
            if (feedback.colorCount > 0) {
                ThemeEditorToastSpec.Plural(R.plurals.theme_import_ok, feedback.colorCount)
            } else {
                ThemeEditorToastSpec.Text(R.string.theme_package_import_ok)
            }
        ThemePackageFeedback.ImportedEmpty ->
            ThemeEditorToastSpec.Text(R.string.theme_import_no_keys)
        ThemePackageFeedback.Exported ->
            ThemeEditorToastSpec.Text(R.string.theme_package_export_ok)
        ThemePackageFeedback.ExportFailed ->
            ThemeEditorToastSpec.Text(R.string.theme_package_export_failed)
        ThemePackageFeedback.ReadFailed ->
            ThemeEditorToastSpec.Text(R.string.theme_package_import_failed_read)
        ThemePackageFeedback.ShareFailed ->
            ThemeEditorToastSpec.Text(R.string.theme_package_share_failed)
        is ThemePackageFeedback.DecodeFailed -> ThemeEditorToastSpec.Text(
            when (feedback.error) {
                ThemePackageError.TooLarge -> R.string.theme_package_import_failed_too_large
                is ThemePackageError.UnsupportedFormat -> R.string.theme_package_import_failed_format
                is ThemePackageError.InvalidColor -> R.string.theme_package_import_failed_color
                ThemePackageError.NoValidColors, ThemePackageError.Empty -> R.string.theme_import_no_keys
                else -> R.string.theme_package_import_failed_invalid
            }
        )
    }

@Composable
internal fun resolveThemeEditorFeedbackMessage(feedback: ThemeEditorFeedback?): String? =
    when (val spec = resolveThemeEditorToast(feedback)) {
        null -> null
        is ThemeEditorToastSpec.Text -> stringResource(spec.resId)
        is ThemeEditorToastSpec.Plural -> pluralStringResource(spec.resId, spec.count, spec.count)
    }

internal fun resolveRecentThemeColors(
    savedColors: Map<String, Int>,
    limit: Int = RECENT_THEME_COLOR_LIMIT,
): List<Color> = ThemeFileColorPolicy.SLOTS
    .mapNotNull { slot -> savedColors[slot] }
    .distinct()
    .take(limit)
    .map(::Color)

@Stable
internal class ThemeEditorState(initialVariant: ThemeVariant = ThemeVariant.LIGHT) {
    var variant by mutableStateOf(initialVariant)
        private set
    var editingSlot by mutableStateOf<String?>(null)
        private set
    var draftColorsByVariant by mutableStateOf<Map<ThemeVariant, Map<String, Color>>>(emptyMap())
        private set
    var showResetConfirm by mutableStateOf(false)
        private set
    var feedback by mutableStateOf<ThemeEditorFeedback?>(null)
        private set

    val activeDraft: Map<String, Color>
        get() = draftColorsByVariant[variant].orEmpty()

    fun selectVariant(target: ThemeVariant) {
        if (target == variant) return
        variant = target
        editingSlot = null
    }

    fun openSlot(slot: String) {
        editingSlot = slot
    }

    fun updateDraftColor(slot: String, color: Color, targetVariant: ThemeVariant = variant) {
        val updated = draftColorsByVariant[targetVariant].orEmpty() + (slot to color)
        draftColorsByVariant = draftColorsByVariant + (targetVariant to updated)
    }

    fun clearDraftColor(slot: String, targetVariant: ThemeVariant = variant) {
        val remaining = draftColorsByVariant[targetVariant].orEmpty() - slot
        draftColorsByVariant = if (remaining.isEmpty()) {
            draftColorsByVariant - targetVariant
        } else {
            draftColorsByVariant + (targetVariant to remaining)
        }
    }

    fun clearVariantDraft(targetVariant: ThemeVariant = variant) {
        if (targetVariant in draftColorsByVariant) {
            draftColorsByVariant = draftColorsByVariant - targetVariant
        }
    }

    fun dismissSlot() {
        editingSlot?.let { slot -> clearDraftColor(slot, variant) }
        editingSlot = null
    }

    fun finishSlotPick(slot: String, targetVariant: ThemeVariant = variant) {
        clearDraftColor(slot, targetVariant)
        if (editingSlot == slot && targetVariant == variant) {
            editingSlot = null
        }
        feedback = ThemeEditorFeedback.SlotsApplied(1)
    }

    fun requestReset() {
        showResetConfirm = true
    }

    fun dismissReset() {
        showResetConfirm = false
    }

    fun onVariantReset(targetVariant: ThemeVariant = variant) {
        showResetConfirm = false
        clearVariantDraft(targetVariant)
        if (targetVariant == variant) {
            editingSlot = null
        }
    }

    fun onSlotsFeedback(result: ThemeEditorFeedback, targetVariant: ThemeVariant = variant) {
        if (result is ThemeEditorFeedback.SlotsApplied && result.count > 0) {
            clearVariantDraft(targetVariant)
            if (targetVariant == variant) {
                editingSlot = null
            }
        }
        feedback = result
    }

    fun onPackageFeedback(result: ThemePackageFeedback) {
        if (result is ThemePackageFeedback.Imported) {
            draftColorsByVariant = emptyMap()
            editingSlot = null
        }
        feedback = ThemeEditorFeedback.Package(result)
    }

    fun postFeedback(event: ThemeEditorFeedback) {
        feedback = event
    }

    fun clearFeedback() {
        feedback = null
    }
}

@Composable
internal fun rememberThemeEditorState(
    initialVariant: ThemeVariant = ThemeVariant.LIGHT,
): ThemeEditorState = remember { ThemeEditorState(initialVariant) }
