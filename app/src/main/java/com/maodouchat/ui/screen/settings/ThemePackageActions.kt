package com.maodouchat.ui.screen.settings

import android.content.Context
import android.content.Intent
import com.maodouchat.domain.messaging.MaodouThemePackage
import com.maodouchat.domain.messaging.MaodouThemePackageCodec
import com.maodouchat.domain.messaging.ThemePackageError
import com.maodouchat.util.ChatAppearancePreferences
import com.maodouchat.util.CustomThemeStore
import com.maodouchat.util.ThemePreferences
import java.io.ByteArrayOutputStream
import java.io.InputStream

internal sealed interface ReadBoundedResult {
    data class Ok(val text: String) : ReadBoundedResult
    data object TooLarge : ReadBoundedResult
    data object Failure : ReadBoundedResult
}

internal sealed interface ThemePackageFeedback {
    data class Imported(val colorCount: Int) : ThemePackageFeedback
    data object ImportedEmpty : ThemePackageFeedback
    data object Exported : ThemePackageFeedback
    data object ExportFailed : ThemePackageFeedback
    data object ReadFailed : ThemePackageFeedback
    data object ShareFailed : ThemePackageFeedback
    data class DecodeFailed(val error: ThemePackageError) : ThemePackageFeedback
}

internal fun readTextBounded(
    maxBytes: Int = MaodouThemePackageCodec.MAX_SIZE_BYTES,
    openInputStream: () -> InputStream?,
): ReadBoundedResult = try {
    val stream = openInputStream() ?: return ReadBoundedResult.Failure
    stream.use { input ->
        val buffer = ByteArray(4096)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                return@use ReadBoundedResult.TooLarge
            }
            out.write(buffer, 0, read)
        }
        ReadBoundedResult.Ok(out.toString(Charsets.UTF_8.name()))
    }
} catch (_: Exception) {
    ReadBoundedResult.Failure
}

internal fun buildCurrentThemePackage(context: Context, name: String): MaodouThemePackage {
    val light = CustomThemeStore.getAllColors(context, "light")
    val dark = CustomThemeStore.getAllColors(context, "dark")
    val accent = ThemePreferences.getAccent(context)
    val bubbleRadius = ChatAppearancePreferences.getBubbleShape(context)
    return MaodouThemePackage(
        name = name,
        lightSlots = light,
        darkSlots = dark,
        accent = accent,
        bubbleRadius = bubbleRadius,
    )
}

internal fun applyThemePackage(context: Context, themePackage: MaodouThemePackage): Int {
    if (themePackage.lightSlots.isNotEmpty()) {
        CustomThemeStore.setColors(context, "light", themePackage.lightSlots)
    }
    if (themePackage.darkSlots.isNotEmpty()) {
        CustomThemeStore.setColors(context, "dark", themePackage.darkSlots)
    }
    themePackage.accent?.let { ThemePreferences.setAccent(context, it) }
    themePackage.bubbleRadius?.let { ChatAppearancePreferences.setBubbleShape(context, it) }
    return themePackage.totalColorCount
}

internal fun shareThemePackageText(
    context: Context,
    jsonText: String,
    subject: String,
    chooserTitle: String,
): Boolean = runCatching {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, jsonText)
    }
    context.startActivity(
        Intent.createChooser(intent, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    true
}.getOrDefault(false)
