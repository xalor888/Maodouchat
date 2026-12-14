package com.maodouchat.matrix

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.ui.matrix.MatrixHostSettings
import com.maodouchat.util.AppLocaleManager
import com.maodouchat.util.ThemePreferences
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MatrixHostSettingsTest {

    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @After
    fun reset() {
        ThemePreferences.setMode(ctx, "system")
        ThemePreferences.setAccent(ctx, "none")
        AppLocaleManager.setMode(ctx, AppLocaleManager.MODE_SYSTEM)
    }

    @Test
    fun themeModeAndAccentUseTheMainAppPreferences() {
        ThemePreferences.setMode(ctx, "dark")
        ThemePreferences.setAccent(ctx, "teal")

        assertEquals("dark", MatrixHostSettings.themeMode(ctx))
        assertEquals("teal", MatrixHostSettings.accent(ctx))
    }

    @Test
    fun languageModeAndWrappedContextUseTheMainAppLocale() {
        AppLocaleManager.setMode(ctx, AppLocaleManager.MODE_ENGLISH)

        assertEquals(AppLocaleManager.MODE_ENGLISH, MatrixHostSettings.languageMode(ctx))
        assertEquals(
            "en",
            MatrixHostSettings.wrap(ctx).resources.configuration.locales[0].language,
        )
    }
}
