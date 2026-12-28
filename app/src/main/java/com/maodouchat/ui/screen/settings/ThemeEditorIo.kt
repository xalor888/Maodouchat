package com.maodouchat.ui.screen.settings

import android.content.Context
import android.net.Uri
import androidx.compose.ui.graphics.toArgb
import com.maodouchat.domain.messaging.MaodouThemePackage
import com.maodouchat.domain.messaging.MaodouThemePackageCodec
import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import com.maodouchat.domain.messaging.ThemePackageDecodeResult
import com.maodouchat.domain.messaging.ThemePackageError
import com.maodouchat.util.CustomThemeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal sealed interface AtThemeImportPlan {
    data class Apply(val colors: Map<String, Int>) : AtThemeImportPlan
    data class Feedback(val feedback: ThemeEditorFeedback) : AtThemeImportPlan
}

internal sealed interface ThemePackageImportPlan {
    data class Apply(val themePackage: MaodouThemePackage) : ThemePackageImportPlan
    data class Feedback(val feedback: ThemePackageFeedback) : ThemePackageImportPlan
}

internal fun planAtThemeImport(readResult: ReadBoundedResult): AtThemeImportPlan = when (readResult) {
    ReadBoundedResult.TooLarge ->
        AtThemeImportPlan.Feedback(
            ThemeEditorFeedback.Package(ThemePackageFeedback.DecodeFailed(ThemePackageError.TooLarge)),
        )
    ReadBoundedResult.Failure ->
        AtThemeImportPlan.Feedback(ThemeEditorFeedback.Package(ThemePackageFeedback.ReadFailed))
    is ReadBoundedResult.Ok -> {
        val parsed = ThemeFileColorPolicy.parseThemeFile(readResult.text)
        if (parsed.isEmpty()) {
            AtThemeImportPlan.Feedback(ThemeEditorFeedback.ImportEmpty)
        } else {
            AtThemeImportPlan.Apply(parsed)
        }
    }
}

internal fun resolveAtThemeImport(
    readResult: ReadBoundedResult,
    saveColors: (Map<String, Int>) -> Unit,
): ThemeEditorFeedback = when (val plan = planAtThemeImport(readResult)) {
    is AtThemeImportPlan.Feedback -> plan.feedback
    is AtThemeImportPlan.Apply -> {
        saveColors(plan.colors)
        ThemeEditorFeedback.SlotsApplied(plan.colors.size)
    }
}

internal fun planThemePackageImport(
    readResult: ReadBoundedResult,
    targetVariant: ThemeVariant,
): ThemePackageImportPlan = when (readResult) {
    ReadBoundedResult.TooLarge ->
        ThemePackageImportPlan.Feedback(ThemePackageFeedback.DecodeFailed(ThemePackageError.TooLarge))
    ReadBoundedResult.Failure ->
        ThemePackageImportPlan.Feedback(ThemePackageFeedback.ReadFailed)
    is ReadBoundedResult.Ok -> when (
        val decoded = MaodouThemePackageCodec.decodeAuto(
            text = readResult.text,
            targetVariant = targetVariant.id,
        )
    ) {
        is ThemePackageDecodeResult.Failure ->
            ThemePackageImportPlan.Feedback(ThemePackageFeedback.DecodeFailed(decoded.error))
        is ThemePackageDecodeResult.Success -> if (!decoded.themePackage.hasAnySetting) {
            ThemePackageImportPlan.Feedback(ThemePackageFeedback.ImportedEmpty)
        } else {
            ThemePackageImportPlan.Apply(decoded.themePackage)
        }
    }
}

internal fun resolveThemePackageImport(
    readResult: ReadBoundedResult,
    targetVariant: ThemeVariant,
    applyPackage: (MaodouThemePackage) -> Int,
): ThemePackageFeedback = when (val plan = planThemePackageImport(readResult, targetVariant)) {
    is ThemePackageImportPlan.Feedback -> plan.feedback
    is ThemePackageImportPlan.Apply -> ThemePackageFeedback.Imported(applyPackage(plan.themePackage))
}

internal fun toPackageExportFeedback(outcome: ThemeExportOutcome): ThemePackageFeedback =
    if (outcome == ThemeExportOutcome.SUCCESS) {
        ThemePackageFeedback.Exported
    } else {
        ThemePackageFeedback.ExportFailed
    }

internal suspend fun importAtThemeFromUri(
    context: Context,
    uri: Uri,
    targetVariant: ThemeVariant,
): ThemeEditorFeedback {
    val plan = withContext(Dispatchers.IO) {
        val readResult = readTextBounded { context.contentResolver.openInputStream(uri) }
        planAtThemeImport(readResult)
    }
    return when (plan) {
        is AtThemeImportPlan.Feedback -> plan.feedback
        is AtThemeImportPlan.Apply -> {
            CustomThemeStore.setColors(context, targetVariant.id, plan.colors)
            ThemeEditorFeedback.SlotsApplied(plan.colors.size)
        }
    }
}

internal suspend fun exportAtThemeToUri(
    context: Context,
    uri: Uri,
    variant: ThemeVariant,
): ThemeEditorFeedback {
    val outcome = withContext(Dispatchers.IO) {
        writeAtThemeExport(
            text = CustomThemeStore.exportAtTheme(context, variant.id),
            openOutputStream = { context.contentResolver.openOutputStream(uri) },
        )
    }
    return ThemeEditorFeedback.AtThemeExported(outcome)
}

internal suspend fun importThemePackageFromUri(
    context: Context,
    uri: Uri,
    targetVariant: ThemeVariant,
): ThemePackageFeedback {
    val plan = withContext(Dispatchers.IO) {
        val readResult = readTextBounded { context.contentResolver.openInputStream(uri) }
        planThemePackageImport(readResult, targetVariant)
    }
    return when (plan) {
        is ThemePackageImportPlan.Feedback -> plan.feedback
        is ThemePackageImportPlan.Apply -> ThemePackageFeedback.Imported(applyThemePackage(context, plan.themePackage))
    }
}

internal suspend fun exportThemePackageToUri(
    context: Context,
    uri: Uri,
    packageName: String,
): ThemePackageFeedback {
    val outcome = withContext(Dispatchers.IO) {
        val encoded = MaodouThemePackageCodec.encode(buildCurrentThemePackage(context, packageName))
        writeAtThemeExport(
            text = encoded,
            openOutputStream = { context.contentResolver.openOutputStream(uri) },
        )
    }
    return toPackageExportFeedback(outcome)
}

internal fun shareCurrentThemePackage(
    context: Context,
    packageName: String,
    chooserTitle: String,
): ThemePackageFeedback? {
    val json = MaodouThemePackageCodec.encode(buildCurrentThemePackage(context, packageName))
    val shared = shareThemePackageText(
        context = context,
        jsonText = json,
        subject = packageName,
        chooserTitle = chooserTitle,
    )
    return if (shared) null else ThemePackageFeedback.ShareFailed
}

internal fun saveThemePreset(
    context: Context,
    variant: ThemeVariant,
    preset: ThemeQuickPreset,
): Int {
    val knownSlots = ThemeFileColorPolicy.SLOTS.toSet()
    val argbSlots = LinkedHashMap<String, Int>(preset.slots.size)
    preset.slots.forEach { (slot, color) ->
        if (slot in knownSlots) {
            argbSlots[slot] = color.toArgb()
        }
    }
    CustomThemeStore.setColors(context, variant.id, argbSlots)
    return argbSlots.size
}
