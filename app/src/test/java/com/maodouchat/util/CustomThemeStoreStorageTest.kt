package com.maodouchat.util

import android.content.Context
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.maodouchat.theme.ChatPalette
import com.maodouchat.theme.ThemePaint
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CustomThemeStoreStorageTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        CustomThemeStore.clearAll(context, "light")
        CustomThemeStore.clearAll(context, "dark")
    }

    @Test
    fun `stores and retrieves int min value color 80000000`() {
        val sentinelLikeColor = Color(0x80000000)
        assertEquals(Int.MIN_VALUE, 0x80000000.toInt())

        assertNull(CustomThemeStore.getColor(context, "light", "chat_inBubble"))
        assertFalse(CustomThemeStore.hasOverrides(context, "light"))
        assertTrue(CustomThemeStore.getAllColors(context, "light").isEmpty())

        CustomThemeStore.setColor(context, "light", "chat_inBubble", sentinelLikeColor)

        assertTrue(CustomThemeStore.hasOverrides(context, "light"))
        assertEquals(sentinelLikeColor, CustomThemeStore.getColor(context, "light", "chat_inBubble"))
        assertEquals(
            mapOf("chat_inBubble" to 0x80000000.toInt()),
            CustomThemeStore.getAllColors(context, "light"),
        )
        assertNull(CustomThemeStore.getColor(context, "light", "accent"))

        CustomThemeStore.clearColor(context, "light", "chat_inBubble")
        assertNull(CustomThemeStore.getColor(context, "light", "chat_inBubble"))
        assertTrue(CustomThemeStore.getAllColors(context, "light").isEmpty())
    }

    @Test
    fun `setColors preserves 80000000 in getAllColors and getColor`() {
        CustomThemeStore.setColors(
            context,
            "dark",
            mapOf(
                "accent" to 0x80000000.toInt(),
                "chat_outBubble" to 0xFF112233.toInt(),
            ),
        )

        assertEquals(Color(0x80000000), CustomThemeStore.getColor(context, "dark", "accent"))
        assertEquals(
            mapOf(
                "accent" to 0x80000000.toInt(),
                "chat_outBubble" to 0xFF112233.toInt(),
            ),
            CustomThemeStore.getAllColors(context, "dark"),
        )
    }

    @Test
    fun `applyOverrides map overload handles empty map and null sentBubbleSpec`() {
        val base = ThemePaint(
            colorScheme = lightColorScheme(
                primary = Color(0xFF102030),
                background = Color(0xFFFAFAFA),
            ),
            chatPalette = ChatPalette(
                chatBackground = Color(0xFFE0E0E0),
                chatBubbleReceived = Color(0xFFFFFFFF),
                chatBubbleReceivedBorder = Color(0xFFCCCCCC),
                chatInputBackground = Color(0xFFF5F5F5),
                chatInputBorder = Color(0xFFDDDDDD),
                chatInputPlaceholder = Color(0xFF999999),
                systemMessageBackground = Color(0xFF888888),
                systemMessageText = Color(0xFF111111),
                textHint = Color(0xFF777777),
                textPrimary = Color(0xFF222222),
                textSecondary = Color(0xFF555555),
                divider = Color(0xFFEEEEEE),
                unreadRed = Color(0xFFFF0000),
                onlineGreen = Color(0xFF00FF00),
                chatElevatedSurface = Color(0xFFF8F8F8),
                chatElevatedSurfaceHigh = Color(0xFFF0F0F0),
            ),
            sentBubbleSpec = null,
        )

        assertEquals(base, CustomThemeStore.applyOverrides(base, emptyMap()))

        val applied = CustomThemeStore.applyOverrides(
            base,
            mapOf(
                "accent" to 0x80000000.toInt(),
                "chat_inText" to 0xFF0044AA.toInt(),
                "text_primary" to 0xFF333333.toInt(),
                "system_message" to 0xFF667788.toInt(),
                "chat_outBubble" to 0xFF123456.toInt(),
            ),
        )

        assertEquals(Color(0x80000000), applied.colorScheme.primary)
        assertEquals(Color(0xFF0044AA), applied.chatPalette.textPrimary)
        assertEquals(Color(0xFF0044AA).copy(alpha = 0.25f), applied.chatPalette.chatBubbleReceivedBorder)
        assertEquals(Color(0xFF0044AA), applied.colorScheme.onSurface)
        assertEquals(Color(0xFF667788).copy(alpha = 0.6f), applied.chatPalette.systemMessageBackground)
        assertEquals(Color(0xFF123456), applied.sentBubbleSpec?.color)
        assertEquals(Color.White, applied.sentBubbleSpec?.content)
        assertEquals(Color.White.copy(alpha = 0.7f), applied.sentBubbleSpec?.contentSecondary)
    }
}
