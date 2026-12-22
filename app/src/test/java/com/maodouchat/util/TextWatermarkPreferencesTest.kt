package com.maodouchat.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.session.CurrentSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TextWatermarkPreferencesTest {

    private lateinit var context: Context
    private var previousOverride: (() -> SessionSnapshot)? = null
    private var activeUserId: String? = "user-a"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("chat_display_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        previousOverride = CurrentSession.override
        activeUserId = "user-a"
        CurrentSession.override = { SessionSnapshot(token = "tok", userId = activeUserId) }
    }

    @After
    fun tearDown() {
        CurrentSession.override = previousOverride
    }

    @Test
    fun `defaults to false when signed in or signed out`() {
        assertFalse(TextWatermarkPreferences.isEnabled(context))

        activeUserId = null
        assertFalse(TextWatermarkPreferences.isEnabled(context))
        activeUserId = ""
        assertFalse(TextWatermarkPreferences.isEnabled(context))
    }

    @Test
    fun `setEnabled persists true and increments version`() {
        val before = TextWatermarkPreferences.version
        TextWatermarkPreferences.setEnabled(context, true)
        assertTrue(TextWatermarkPreferences.isEnabled(context))
        assertEquals(before + 1, TextWatermarkPreferences.version)

        TextWatermarkPreferences.setEnabled(context, false)
        assertFalse(TextWatermarkPreferences.isEnabled(context))
        assertEquals(before + 2, TextWatermarkPreferences.version)
    }

    @Test
    fun `preference is isolated per account`() {
        TextWatermarkPreferences.setEnabled(context, true)
        assertTrue(TextWatermarkPreferences.isEnabled(context))

        activeUserId = "user-b"
        assertFalse(TextWatermarkPreferences.isEnabled(context))

        activeUserId = "user-a"
        assertTrue(TextWatermarkPreferences.isEnabled(context))
    }

    @Test
    fun `disabling switch keeps active keyId intact for reuse`() {
        TextWatermarkPreferences.setEnabled(context, true)
        val firstKeyId = TextWatermarkPreferences.getOrCreateActiveKeyId(context)
        assertTrue(firstKeyId.startsWith("w1-"))
        assertTrue(firstKeyId.length > 3)

        TextWatermarkPreferences.setEnabled(context, false)
        assertFalse(TextWatermarkPreferences.isEnabled(context))

        TextWatermarkPreferences.setEnabled(context, true)
        val secondKeyId = TextWatermarkPreferences.getOrCreateActiveKeyId(context)
        assertEquals(firstKeyId, secondKeyId)
    }
}
