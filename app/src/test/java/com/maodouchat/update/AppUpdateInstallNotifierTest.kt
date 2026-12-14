package com.maodouchat.update

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppUpdateInstallNotifierTest {

    @Test
    fun `install pending intent opens package installer with a readable provider uri`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val apk = File(context.cacheDir, "updates/maodou-update.apk").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0x50, 0x4b, 0x03, 0x04))
        }

        val intent = Shadows.shadowOf(AppUpdateInstallNotifier.installPendingIntent(context, apk)).savedIntent

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(intent.data.toString().startsWith("content://"))
    }
}
