package com.maodouchat.ui.matrix

import android.content.Context
import com.maodouchat.util.AppLocaleManager
import com.maodouchat.util.ThemePreferences

/**
 * The only bridge Matrix needs for appearance and language.
 *
 * The main app stores these values in `general_settings` (SharedPreferences)
 * and applies the language through Android's LocaleManager. Matrix deliberately
 * delegates instead of maintaining a second preference store or a local theme.
 */
object MatrixHostSettings {
    fun wrap(context: Context): Context = AppLocaleManager.wrap(context)

    fun languageMode(context: Context): String = AppLocaleManager.getMode(context)

    fun ensureThemeLoaded(context: Context) {
        ThemePreferences.ensureSeeded(context)
    }

    fun themeMode(context: Context): String {
        ThemePreferences.ensureSeeded(context)
        return ThemePreferences.getMode(context)
    }

    fun accent(context: Context): String {
        ThemePreferences.ensureSeeded(context)
        return ThemePreferences.getAccent(context)
    }
}
