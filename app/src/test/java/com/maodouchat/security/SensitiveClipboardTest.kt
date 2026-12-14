package com.maodouchat.security

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SensitiveClipboardTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `sensitive clipboard marks extra on api 33`() {
        SensitiveClipboard.copySensitive(context, "totp", "JBSWY3DPEHPK3PXP")

        val clip = requireNotNull(
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        )
        assertTrue(
            "敏感复制必须带 EXTRA_IS_SENSITIVE",
            clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true,
        )
    }

    @Test
    fun `non sensitive clipboard does not mark sensitive`() {
        SensitiveClipboard.copyNonSensitive(
            context = context,
            label = "chat",
            text = "hello",
            reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
        )

        val clip = requireNotNull(
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        )
        assertFalse(
            "普通文本复制不应被标记为敏感",
            clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true,
        )
    }

    @Test
    fun `sensitive extra is omitted below api 33`() {
        val clip = SensitiveClipboard.buildClip(
            label = "totp",
            text = "secret",
            sensitive = true,
            sdkInt = 32,
        )

        assertNull(clip.description.extras)
    }
}
