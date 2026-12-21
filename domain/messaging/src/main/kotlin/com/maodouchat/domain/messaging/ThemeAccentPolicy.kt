package com.maodouchat.domain.messaging

// 强调色 id（none 或 ACCENT_OPTIONS 中的颜色），未知回落 none。
object ThemeAccentPolicy {
    val VALID_ACCENTS: Set<String> = setOf("none", "blue", "green", "purple", "orange", "pink", "red", "teal")

    fun normalizeThemeAccent(raw: String?): String {
        val id = raw?.trim()?.lowercase().orEmpty()
        return if (id in VALID_ACCENTS) id else "none"
    }
}
