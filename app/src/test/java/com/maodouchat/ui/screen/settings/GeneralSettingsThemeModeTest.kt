package com.maodouchat.ui.screen.settings

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.util.ThemePreferences
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 设置页的主题初始值必须走 ThemeModePolicy 归一化，而不是直接展示 SharedPreferences
 * 里的原始字符串；否则大小写/空白等旧值会让「设置页选中的主题」与实际生效主题不一致。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GeneralSettingsThemeModeTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        app.getSharedPreferences("general_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        // ThemePreferences 是进程级单例，其它 Compose 测试可能已经 seeded 并缓存了旧主题；
        // 这里重置 seeded，确保本用例真正从刚写入的 prefs 做归一化（断言不变）。
        runCatching {
            val field = ThemePreferences::class.java.getDeclaredField("seeded")
            field.isAccessible = true
            field.setBoolean(ThemePreferences, false)
        }
    }

    @Test
    fun `stored theme mode is normalized before it reaches the settings UI`() {
        app.getSharedPreferences("general_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("theme_mode", " DARK ")
            .commit()

        val viewModel = GeneralSettingsViewModel(app)

        assertEquals("dark", viewModel.uiState.value.themeMode)
    }
}
