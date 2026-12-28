package com.maodouchat.ui.screen.settings

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.maodouchat.R
import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import com.maodouchat.domain.messaging.ThemePackageError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeEditorStateTest {

    @Test
    fun `ThemeVariant fromId normalizes dark and falls back to light`() {
        assertEquals(ThemeVariant.DARK, ThemeVariant.fromId("dark"))
        assertEquals(ThemeVariant.LIGHT, ThemeVariant.fromId("light"))
        assertEquals(ThemeVariant.LIGHT, ThemeVariant.fromId("DARK"))
        assertEquals(ThemeVariant.LIGHT, ThemeVariant.fromId("unknown"))
    }

    @Test
    fun `draft updates are scoped per variant and empty maps are pruned`() {
        val state = ThemeEditorState()
        val lightColor = Color(0xFF112233)
        val darkColor = Color(0xFF445566)

        state.updateDraftColor("accent", lightColor, ThemeVariant.LIGHT)
        state.updateDraftColor("chat_background", darkColor, ThemeVariant.DARK)

        assertEquals(mapOf("accent" to lightColor), state.activeDraft)

        state.selectVariant(ThemeVariant.DARK)
        assertEquals(mapOf("chat_background" to darkColor), state.activeDraft)

        state.clearDraftColor("chat_background", ThemeVariant.DARK)
        assertFalse(ThemeVariant.DARK in state.draftColorsByVariant)
        assertEquals(mapOf("accent" to lightColor), state.draftColorsByVariant[ThemeVariant.LIGHT])
    }

    @Test
    fun `selectVariant closes open slot editor to avoid cross variant edits`() {
        val state = ThemeEditorState(ThemeVariant.LIGHT)
        state.openSlot("accent")
        state.updateDraftColor("accent", Color(0xFFAA0000))

        state.selectVariant(ThemeVariant.DARK)

        assertEquals(ThemeVariant.DARK, state.variant)
        assertNull(state.editingSlot)
        assertEquals(Color(0xFFAA0000), state.draftColorsByVariant[ThemeVariant.LIGHT]?.get("accent"))
    }

    @Test
    fun `dismissSlot clears active slot draft and closes dialog`() {
        val state = ThemeEditorState()
        state.openSlot("accent")
        state.updateDraftColor("accent", Color(0xFF123456))
        state.updateDraftColor("chat_inBubble", Color(0xFF654321))

        state.dismissSlot()

        assertNull(state.editingSlot)
        assertNull(state.activeDraft["accent"])
        assertEquals(Color(0xFF654321), state.activeDraft["chat_inBubble"])
    }

    @Test
    fun `finishSlotPick clears draft closes matching slot and emits applied count`() {
        val state = ThemeEditorState()
        state.openSlot("accent")
        state.updateDraftColor("accent", Color(0xFF224466))

        state.finishSlotPick("accent")

        assertNull(state.editingSlot)
        assertTrue(state.activeDraft.isEmpty())
        assertEquals(ThemeEditorFeedback.SlotsApplied(1), state.feedback)
    }

    @Test
    fun `onVariantReset closes confirm and clears only target variant`() {
        val state = ThemeEditorState(ThemeVariant.LIGHT)
        state.requestReset()
        state.openSlot("accent")
        state.updateDraftColor("accent", Color(0xFF111111), ThemeVariant.LIGHT)
        state.updateDraftColor("accent", Color(0xFF222222), ThemeVariant.DARK)

        state.onVariantReset(ThemeVariant.DARK)

        assertFalse(state.showResetConfirm)
        assertEquals("accent", state.editingSlot)
        assertTrue(ThemeVariant.DARK !in state.draftColorsByVariant)
        assertEquals(Color(0xFF111111), state.draftColorsByVariant[ThemeVariant.LIGHT]?.get("accent"))

        state.onVariantReset(ThemeVariant.LIGHT)
        assertNull(state.editingSlot)
        assertTrue(state.draftColorsByVariant.isEmpty())
    }

    @Test
    fun `onSlotsFeedback clears target variant draft only when positive count applied`() {
        val state = ThemeEditorState(ThemeVariant.LIGHT)
        state.openSlot("accent")
        state.updateDraftColor("accent", Color(0xFF111111), ThemeVariant.LIGHT)

        state.onSlotsFeedback(ThemeEditorFeedback.ImportEmpty, ThemeVariant.LIGHT)
        assertEquals("accent", state.editingSlot)
        assertTrue(state.activeDraft.isNotEmpty())

        state.onSlotsFeedback(ThemeEditorFeedback.SlotsApplied(3), ThemeVariant.LIGHT)
        assertNull(state.editingSlot)
        assertTrue(state.activeDraft.isEmpty())
        assertEquals(ThemeEditorFeedback.SlotsApplied(3), state.feedback)
    }

    @Test
    fun `onPackageFeedback clears drafts across both variants only on import`() {
        val state = ThemeEditorState(ThemeVariant.LIGHT)
        state.openSlot("accent")
        state.updateDraftColor("accent", Color(0xFF111111), ThemeVariant.LIGHT)
        state.updateDraftColor("accent", Color(0xFF222222), ThemeVariant.DARK)

        state.onPackageFeedback(ThemePackageFeedback.ExportFailed)
        assertEquals("accent", state.editingSlot)
        assertEquals(2, state.draftColorsByVariant.size)

        state.onPackageFeedback(ThemePackageFeedback.Imported(4))
        assertNull(state.editingSlot)
        assertTrue(state.draftColorsByVariant.isEmpty())
        assertEquals(
            ThemeEditorFeedback.Package(ThemePackageFeedback.Imported(4)),
            state.feedback,
        )
    }

    @Test
    fun `resolveRecentThemeColors preserves slot order deduplicates and enforces limit`() {
        val saved = linkedMapOf(
            "system_message" to Color(0xFF000001).toArgb(),
            "accent" to Color(0xFF000002).toArgb(),
            "chat_background" to Color(0xFF000002).toArgb(),
            "chat_inBubble" to Color(0xFF000003).toArgb(),
            "chat_inText" to Color(0xFF000004).toArgb(),
            "chat_outBubble" to Color(0xFF000005).toArgb(),
            "chat_outText" to Color(0xFF000006).toArgb(),
            "text_primary" to Color(0xFF000007).toArgb(),
            "window_background" to Color(0xFF000008).toArgb(),
            "input_background" to Color(0xFF000009).toArgb(),
        )

        val recent = resolveRecentThemeColors(saved)
        val expected = ThemeFileColorPolicy.SLOTS
            .mapNotNull { saved[it] }
            .distinct()
            .take(RECENT_THEME_COLOR_LIMIT)
            .map(::Color)
        assertEquals(expected, recent)
        assertEquals(Color(0xFF000002), recent.first())
        assertEquals(RECENT_THEME_COLOR_LIMIT, recent.size)
    }

    @Test
    fun `resolveThemeEditorToast maps every feedback branch accurately`() {
        assertNull(resolveThemeEditorToast(null))
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_import_no_keys),
            resolveThemeEditorToast(ThemeEditorFeedback.ImportEmpty),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_import_no_keys),
            resolveThemeEditorToast(ThemeEditorFeedback.SlotsApplied(0)),
        )
        assertEquals(
            ThemeEditorToastSpec.Plural(R.plurals.theme_import_ok, 3),
            resolveThemeEditorToast(ThemeEditorFeedback.SlotsApplied(3)),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_export_ok),
            resolveThemeEditorToast(ThemeEditorFeedback.AtThemeExported(ThemeExportOutcome.SUCCESS)),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_export_failed),
            resolveThemeEditorToast(ThemeEditorFeedback.AtThemeExported(ThemeExportOutcome.FAILURE)),
        )
        assertEquals(
            ThemeEditorToastSpec.Plural(R.plurals.theme_import_ok, 2),
            resolveThemeEditorToast(ThemeEditorFeedback.Package(ThemePackageFeedback.Imported(2))),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_package_import_ok),
            resolveThemeEditorToast(ThemeEditorFeedback.Package(ThemePackageFeedback.Imported(0))),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_import_no_keys),
            resolveThemeEditorToast(ThemeEditorFeedback.Package(ThemePackageFeedback.ImportedEmpty)),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_package_export_ok),
            resolveThemeEditorToast(ThemeEditorFeedback.Package(ThemePackageFeedback.Exported)),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_package_export_failed),
            resolveThemeEditorToast(ThemeEditorFeedback.Package(ThemePackageFeedback.ExportFailed)),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_package_import_failed_read),
            resolveThemeEditorToast(ThemeEditorFeedback.Package(ThemePackageFeedback.ReadFailed)),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_package_share_failed),
            resolveThemeEditorToast(ThemeEditorFeedback.Package(ThemePackageFeedback.ShareFailed)),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_package_import_failed_too_large),
            resolveThemeEditorToast(
                ThemeEditorFeedback.Package(ThemePackageFeedback.DecodeFailed(ThemePackageError.TooLarge)),
            ),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_package_import_failed_format),
            resolveThemeEditorToast(
                ThemeEditorFeedback.Package(
                    ThemePackageFeedback.DecodeFailed(ThemePackageError.UnsupportedFormat("v2")),
                ),
            ),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_package_import_failed_color),
            resolveThemeEditorToast(
                ThemeEditorFeedback.Package(
                    ThemePackageFeedback.DecodeFailed(ThemePackageError.InvalidColor("light", "accent", "bad")),
                ),
            ),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_import_no_keys),
            resolveThemeEditorToast(
                ThemeEditorFeedback.Package(ThemePackageFeedback.DecodeFailed(ThemePackageError.NoValidColors)),
            ),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_import_no_keys),
            resolveThemeEditorToast(
                ThemeEditorFeedback.Package(ThemePackageFeedback.DecodeFailed(ThemePackageError.Empty)),
            ),
        )
        assertEquals(
            ThemeEditorToastSpec.Text(R.string.theme_package_import_failed_invalid),
            resolveThemeEditorToast(
                ThemeEditorFeedback.Package(ThemePackageFeedback.DecodeFailed(ThemePackageError.InvalidJson)),
            ),
        )
    }
}
