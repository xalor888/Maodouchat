package com.maodouchat.ui.screen.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.core.model.ThemeFamily
import com.maodouchat.ui.theme.resolveThemePaint
import com.maodouchat.util.CustomThemeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ThemeEditorPreviewTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun `default light colors match theme paint`() {
        val paint = resolveThemePaint(ThemeFamily.MAODOU, dark = false)
        val resolved = resolveThemePreviewColors(
            savedColors = emptyMap(),
            draft = emptyMap(),
            variant = "light",
            family = ThemeFamily.MAODOU,
        )

        assertEquals(paint.colorScheme.primary, resolved.accent)
        assertEquals(paint.colorScheme.background, resolved.windowBackground)
        assertEquals(paint.chatPalette.chatBackground, resolved.chatBackground)
        assertEquals(paint.chatPalette.chatBubbleReceived, resolved.incomingBubble)
        assertEquals(paint.chatPalette.chatBubbleReceivedBorder, resolved.incomingBubbleBorder)
        assertEquals(paint.chatPalette.textPrimary, resolved.incomingText)
        assertEquals(paint.chatPalette.textHint, resolved.incomingTime)
        assertEquals(paint.sentBubbleSpec?.color, resolved.outgoingBubble)
        assertEquals(paint.sentBubbleSpec?.content, resolved.outgoingText)
        assertEquals(paint.sentBubbleSpec?.contentSecondary, resolved.outgoingTime)
        assertEquals(paint.chatPalette.textPrimary, resolved.primaryText)
        assertEquals(paint.chatPalette.systemMessageBackground, resolved.systemMessageBackground)
        assertEquals(paint.chatPalette.systemMessageText, resolved.systemMessageText)
        assertEquals(paint.chatPalette.chatInputBackground, resolved.inputBackground)
        assertEquals(paint.chatPalette.unreadRed, resolved.unreadBadge)
    }

    @Test
    fun `switching variant swaps light and dark defaults`() {
        val light = resolveThemePreviewColors(emptyMap(), variant = "light")
        val dark = resolveThemePreviewColors(emptyMap(), variant = "dark")
        val darkPaint = resolveThemePaint(ThemeFamily.MAODOU, dark = true)

        assertNotEquals(light.chatBackground, dark.chatBackground)
        assertNotEquals(light.incomingBubble, dark.incomingBubble)
        assertNotEquals(light.outgoingBubble, dark.outgoingBubble)
        assertNotEquals(light.primaryText, dark.primaryText)
        assertEquals(darkPaint.chatPalette.chatBackground, dark.chatBackground)
        assertEquals(darkPaint.chatPalette.chatBubbleReceived, dark.incomingBubble)
        assertEquals(darkPaint.sentBubbleSpec?.color, dark.outgoingBubble)
    }

    @Test
    fun `saved overrides apply and draft overrides take precedence`() {
        val saved = mapOf(
            "accent" to Color(0xFF112233).toArgb(),
            "chat_background" to Color(0xFF223344).toArgb(),
            "chat_inBubble" to Color(0xFF334455).toArgb(),
            "chat_outBubble" to Color(0xFF445566).toArgb(),
            "chat_outText" to Color(0xFFABCDEF).toArgb(),
            "window_background" to Color(0xFF556677).toArgb(),
            "input_background" to Color(0xFF667788).toArgb(),
            "unread_badge" to Color(0xFF778899).toArgb(),
            "system_message" to Color(0xFF8899AA).toArgb(),
        )
        val draft = mapOf(
            "chat_background" to Color(0xFF00AA88),
            "chat_outBubble" to Color(0xFFDD4422),
            "chat_outText" to Color(0xFF101010),
        )

        val resolved = resolveThemePreviewColors(
            savedColors = saved,
            draft = draft,
            variant = "light",
        )

        // 草稿优先覆盖已保存值
        assertEquals(Color(0xFF00AA88), resolved.chatBackground)
        assertEquals(Color(0xFFDD4422), resolved.outgoingBubble)
        assertEquals(Color(0xFF101010), resolved.outgoingText)
        assertEquals(Color(0xFF101010).copy(alpha = 0.7f), resolved.outgoingTime)
        // 无草稿时回退已保存值
        assertEquals(Color(0xFF112233), resolved.accent)
        assertEquals(Color(0xFF334455), resolved.incomingBubble)
        assertEquals(Color(0xFF556677), resolved.windowBackground)
        assertEquals(Color(0xFF667788), resolved.inputBackground)
        assertEquals(Color(0xFF778899), resolved.unreadBadge)
        assertEquals(Color(0xFF8899AA).copy(alpha = 0.6f), resolved.systemMessageBackground)
    }

    @Test
    fun `chat_inText overrides primaryText and incomingBubbleBorder without touching hint or system text`() {
        val paint = resolveThemePaint(ThemeFamily.MAODOU, dark = false)
        val textPrimary = Color(0xFF202020)
        val inText = Color(0xFF0055FF)

        val onlyPrimary = resolveThemePreviewColors(
            savedColors = mapOf("text_primary" to textPrimary.toArgb()),
            variant = "light",
        )
        assertEquals(textPrimary, onlyPrimary.primaryText)
        assertEquals(textPrimary, onlyPrimary.incomingText)
        assertEquals(paint.chatPalette.chatBubbleReceivedBorder, onlyPrimary.incomingBubbleBorder)
        assertEquals(paint.chatPalette.textHint, onlyPrimary.incomingTime)
        assertEquals(paint.chatPalette.systemMessageText, onlyPrimary.systemMessageText)

        val withInTextDraft = resolveThemePreviewColors(
            savedColors = mapOf("text_primary" to textPrimary.toArgb()),
            draft = mapOf("chat_inText" to inText),
            variant = "light",
        )
        assertEquals(inText, withInTextDraft.primaryText)
        assertEquals(inText, withInTextDraft.incomingText)
        assertEquals(inText.copy(alpha = 0.25f), withInTextDraft.incomingBubbleBorder)
        assertEquals(paint.chatPalette.textHint, withInTextDraft.incomingTime)
        assertEquals(paint.chatPalette.systemMessageText, withInTextDraft.systemMessageText)
    }

    @Test
    fun `preview colors strictly match CustomThemeStore applyOverrides`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fullOverrides = mapOf(
            "accent" to Color(0xFF112233).toArgb(),
            "window_background" to Color(0xFF223344).toArgb(),
            "text_primary" to Color(0xFF334455).toArgb(),
            "chat_background" to Color(0xFF445566).toArgb(),
            "chat_inBubble" to Color(0xFF556677).toArgb(),
            "chat_inText" to Color(0xFF0066CC).toArgb(),
            "chat_outBubble" to Color(0xFF667788).toArgb(),
            "chat_outText" to Color(0xFFEEDDCC).toArgb(),
            "input_background" to Color(0xFF778899).toArgb(),
            "unread_badge" to Color(0xFF8899AA).toArgb(),
            "system_message" to Color(0xFF99AABB).toArgb(),
        )
        val cases = listOf(
            "light" to mapOf("text_primary" to Color(0xFF334455).toArgb()),
            "light" to fullOverrides,
            "dark" to fullOverrides,
        )
        for ((variant, overrides) in cases) {
            CustomThemeStore.clearAll(context, variant)
            try {
                CustomThemeStore.setColors(context, variant, overrides)
                val basePaint = resolveThemePaint(ThemeFamily.MAODOU, dark = variant == "dark")
                val applied = CustomThemeStore.applyOverrides(context, variant, basePaint)
                val preview = resolveThemePreviewColors(
                    savedColors = CustomThemeStore.getAllColors(context, variant),
                    variant = variant,
                    family = ThemeFamily.MAODOU,
                )

                assertEquals(applied.colorScheme.primary, preview.accent)
                assertEquals(applied.colorScheme.background, preview.windowBackground)
                assertEquals(applied.chatPalette.chatBackground, preview.chatBackground)
                assertEquals(applied.chatPalette.chatBubbleReceived, preview.incomingBubble)
                assertEquals(applied.chatPalette.chatBubbleReceivedBorder, preview.incomingBubbleBorder)
                assertEquals(applied.chatPalette.textPrimary, preview.incomingText)
                assertEquals(applied.chatPalette.textPrimary, preview.primaryText)
                assertEquals(applied.colorScheme.onSurface, preview.primaryText)
                assertEquals(applied.chatPalette.textHint, preview.incomingTime)
                assertEquals(applied.sentBubbleSpec?.color, preview.outgoingBubble)
                assertEquals(applied.sentBubbleSpec?.content, preview.outgoingText)
                assertEquals(applied.sentBubbleSpec?.contentSecondary, preview.outgoingTime)
                assertEquals(applied.chatPalette.systemMessageBackground, preview.systemMessageBackground)
                assertEquals(applied.chatPalette.systemMessageText, preview.systemMessageText)
                assertEquals(applied.chatPalette.chatInputBackground, preview.inputBackground)
                assertEquals(applied.chatPalette.unreadRed, preview.unreadBadge)
            } finally {
                CustomThemeStore.clearAll(context, variant)
            }
        }
    }

    @Test
    fun `family affects default preview colors`() {
        val maodou = resolveThemePreviewColors(emptyMap(), variant = "light", family = ThemeFamily.MAODOU)
        val tgClassic = resolveThemePreviewColors(emptyMap(), variant = "light", family = ThemeFamily.TG_CLASSIC)

        assertNotEquals(maodou.outgoingBubble, tgClassic.outgoingBubble)
        assertEquals(
            resolveThemePaint(ThemeFamily.TG_CLASSIC, dark = false).sentBubbleSpec?.color,
            tgClassic.outgoingBubble,
        )
    }

    @Test
    fun `unknown variant normalizes to light defaults`() {
        val light = resolveThemePreviewColors(emptyMap(), variant = "light")
        val unknown = resolveThemePreviewColors(emptyMap(), variant = "sepia")

        assertEquals(light, unknown)
    }

    @Test
    fun `preview card renders sample bubbles and reacts to variant switch`() {
        var variant by mutableStateOf("light")
        var draft by mutableStateOf<Map<String, Color>>(emptyMap())

        compose.setContent {
            MaterialTheme {
                ThemeEditorChatPreviewCard(
                    colors = resolveThemePreviewColors(emptyMap(), draft = draft, variant = variant),
                    variant = variant,
                )
            }
        }

        compose.onNodeWithTag(THEME_EDITOR_PREVIEW_CARD_TAG).assertIsDisplayed()
        compose.onNodeWithTag(THEME_EDITOR_PREVIEW_INCOMING_TAG).assertIsDisplayed()
        compose.onNodeWithTag(THEME_EDITOR_PREVIEW_OUTGOING_TAG).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.theme_editor_preview_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.theme_variant_light)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.chat_today)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.theme_editor_preview_msg_incoming)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.theme_editor_preview_msg_outgoing)).assertIsDisplayed()
        compose.onNodeWithText("09:41").assertIsDisplayed()
        compose.onNodeWithText("09:42").assertIsDisplayed()
        compose.onNodeWithText(str(R.string.chat_message_placeholder)).assertIsDisplayed()

        compose.runOnIdle {
            variant = "dark"
            draft = mapOf("chat_outBubble" to Color(0xFF123456))
        }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.theme_variant_dark)).assertIsDisplayed()
        compose.onNodeWithTag(THEME_EDITOR_PREVIEW_OUTGOING_TAG).assertIsDisplayed()
    }
}
