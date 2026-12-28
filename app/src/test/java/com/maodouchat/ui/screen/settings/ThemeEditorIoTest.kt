package com.maodouchat.ui.screen.settings

import com.maodouchat.domain.messaging.MaodouThemePackage
import com.maodouchat.domain.messaging.MaodouThemePackageCodec
import com.maodouchat.domain.messaging.ThemePackageError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeEditorIoTest {

    @Test
    fun `resolveAtThemeImport maps bounded read failures without saving`() {
        var saveCalls = 0

        val tooLarge = resolveAtThemeImport(ReadBoundedResult.TooLarge) { saveCalls++ }
        val failed = resolveAtThemeImport(ReadBoundedResult.Failure) { saveCalls++ }
        val empty = resolveAtThemeImport(ReadBoundedResult.Ok("// no slots")) { saveCalls++ }

        assertEquals(0, saveCalls)
        assertEquals(
            ThemeEditorFeedback.Package(ThemePackageFeedback.DecodeFailed(ThemePackageError.TooLarge)),
            tooLarge,
        )
        assertEquals(
            ThemeEditorFeedback.Package(ThemePackageFeedback.ReadFailed),
            failed,
        )
        assertEquals(ThemeEditorFeedback.ImportEmpty, empty)
    }

    @Test
    fun `resolveAtThemeImport saves parsed colors in a single batch`() {
        val batches = mutableListOf<Map<String, Int>>()
        val text = "actionBarDefaultAction=#FF112233\nchat_inBubble=#FF445566"

        val feedback = resolveAtThemeImport(ReadBoundedResult.Ok(text)) { batch ->
            batches += batch
        }

        assertEquals(ThemeEditorFeedback.SlotsApplied(2), feedback)
        assertEquals(1, batches.size)
        assertEquals(
            mapOf(
                "accent" to 0xFF112233.toInt(),
                "chat_inBubble" to 0xFF445566.toInt(),
            ),
            batches.single(),
        )
    }

    @Test
    fun `resolveThemePackageImport handles read errors decode errors and empty packages`() {
        var applyCalls = 0

        assertEquals(
            ThemePackageFeedback.DecodeFailed(ThemePackageError.TooLarge),
            resolveThemePackageImport(ReadBoundedResult.TooLarge, ThemeVariant.LIGHT) { applyCalls++ },
        )
        assertEquals(
            ThemePackageFeedback.ReadFailed,
            resolveThemePackageImport(ReadBoundedResult.Failure, ThemeVariant.LIGHT) { applyCalls++ },
        )
        val invalidJson = resolveThemePackageImport(ReadBoundedResult.Ok("{broken"), ThemeVariant.DARK) {
            applyCalls++
        }
        assertTrue(invalidJson is ThemePackageFeedback.DecodeFailed)

        val emptyJson = MaodouThemePackageCodec.encode(MaodouThemePackage(name = "empty"))
        assertEquals(
            ThemePackageFeedback.ImportedEmpty,
            resolveThemePackageImport(ReadBoundedResult.Ok(emptyJson), ThemeVariant.LIGHT) { applyCalls++ },
        )
        assertEquals(0, applyCalls)
    }

    @Test
    fun `resolveThemePackageImport applies decoded package to target variant`() {
        val captured = mutableListOf<MaodouThemePackage>()
        val feedback = resolveThemePackageImport(
            readResult = ReadBoundedResult.Ok("chat_inBubble=#FF010203"),
            targetVariant = ThemeVariant.DARK,
            applyPackage = { pkg ->
                captured += pkg
                pkg.totalColorCount
            },
        )

        assertEquals(ThemePackageFeedback.Imported(1), feedback)
        assertEquals(1, captured.size)
        assertTrue(captured.single().lightSlots.isEmpty())
        assertEquals(mapOf("chat_inBubble" to 0xFF010203.toInt()), captured.single().darkSlots)
    }

    @Test
    fun `toPackageExportFeedback maps export outcome`() {
        assertEquals(ThemePackageFeedback.Exported, toPackageExportFeedback(ThemeExportOutcome.SUCCESS))
        assertEquals(ThemePackageFeedback.ExportFailed, toPackageExportFeedback(ThemeExportOutcome.FAILURE))
    }
}
