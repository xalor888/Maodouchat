package com.maodouchat.util

import android.content.Context
import androidx.compose.ui.graphics.Color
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
}
