package com.maodouchat.server.repository

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// 服务端偏好归一化族的逐条复述：主题、主题样式、强调色、语言、
// 壁纸、字体、写作预设、自定义写作、应用锁超时。生产侧见 ClientPrefsNormalize.kt。
private val repo238 = ClientPrefsRepository()

private fun normalizeThemeOracle238(value: String): String {
    val cleaned = value.trim().lowercase()
    return when (cleaned) {
        "light", "dark", "scheduled" -> cleaned
        else -> "system"
    }
}

private fun normalizeThemeStyleOracle238(@Suppress("UNUSED_PARAMETER") value: String): String = "maodou"

private fun normalizeAccentColorOracle238(value: String): String {
    val cleaned = value.trim().lowercase().take(16)
    return if (cleaned in setOf("none", "blue", "green", "purple", "orange", "pink", "red", "teal")) cleaned else "none"
}

private fun normalizeLanguageOracle238(value: String): String {
    return when (value.trim().lowercase()) {
        "zh", "zh-cn", "chinese" -> "zh"
        "en", "english" -> "en"
        else -> "system"
    }
}

private fun normalizeWallpaperOracle238(value: String): String {
    val cleaned = value.trim().lowercase().take(32)
    return if (cleaned in setOf("default", "mint", "lavender", "sand", "night", "rose", "sky", "slate", "peach", "olive", "coral", "plum", "indigo", "amber", "teal", "graphite")) cleaned else "default"
}

private fun normalizeFontOracle238(value: String): String {
    val cleaned = value.trim().lowercase().take(16)
    return if (cleaned in setOf("small", "normal", "large", "xlarge", "xxlarge")) cleaned else "normal"
}

private fun normalizeWritingPresetOracle238(value: String): String {
    val cleaned = value.trim().lowercase().take(40)
    return if (cleaned in setOf("none", "concise", "formal", "warm", "professional", "casual", "witty", "empathetic", "direct", "enthusiastic")) cleaned else "none"
}

private val whitespace238 = Regex("\\s+")

private fun normalizeWritingCustomOracle238(value: String): String =
    value.trim().replace(whitespace238, " ").take(320)

private fun normalizeAppLockTimeoutOracle238(value: Long): Long =
    if (value in setOf(1L, 2L, 5L, 10L, 15L, 30L, 60L, 120L, 240L, 360L)) value else 5L

class ClientPrefsNormalizeFuzzTest {

    private fun randomPrefString(random: Random): String {
        val pool = listOf(
            "", " ", "light", "LIGHT", " Light ", "dark", "DARK", "scheduled", "system",
            "maodou", "blue", "Blue", " BLUE ", "green", "purple", "orange", "pink", "red",
            "teal", "none", "yellow", "zh", "ZH", "zh-CN", "zh-cn", "chinese", "en", "EN",
            "english", "ja", "default", "mint", "lavender", "sand", "night", "rose", "sky",
            "slate", "peach", "olive", "coral", "plum", "indigo", "amber", "graphite",
            "small", "normal", "large", "xlarge", "xxlarge", "huge", "concise", "formal",
            "warm", "professional", "casual", "witty", "empathetic", "direct", "enthusiastic",
            "diplomatic", "nonexistent", "a".repeat(50), "blue ".repeat(5), "  multi   space  text  ",
            "tab\there", "line\nbreak", "éclair", "😀blue",
        )
        return pool[random.nextInt(pool.size)]
    }

    @Test
    fun `string prefs agree on seeded random inputs`() {
        val random = Random(238201)
        repeat(300) { i ->
            val value = randomPrefString(random)
            assertEquals(normalizeThemeOracle238(value), repo238.normalizeTheme(value), "theme iteration $i: $value")
            assertEquals(normalizeThemeStyleOracle238(value), repo238.normalizeThemeStyle(value), "themeStyle iteration $i: $value")
            assertEquals(normalizeAccentColorOracle238(value), repo238.normalizeAccentColor(value), "accent iteration $i: $value")
            assertEquals(normalizeLanguageOracle238(value), repo238.normalizeLanguage(value), "language iteration $i: $value")
            assertEquals(normalizeWallpaperOracle238(value), repo238.normalizeWallpaper(value), "wallpaper iteration $i: $value")
            assertEquals(normalizeFontOracle238(value), repo238.normalizeFont(value), "font iteration $i: $value")
            assertEquals(normalizeWritingPresetOracle238(value), repo238.normalizeWritingPreset(value), "preset iteration $i: $value")
            assertEquals(normalizeWritingCustomOracle238(value), repo238.normalizeWritingCustom(value), "custom iteration $i: $value")
        }
    }

    @Test
    fun `app lock timeout agrees on seeded random inputs`() {
        val random = Random(238202)
        val pool = listOf<Long>(0L, 1L, 2L, 3L, 5L, 10L, 15L, 30L, 60L, 120L, 240L, 360L, 361L, -5L, 999L, Long.MAX_VALUE, Long.MIN_VALUE)
        repeat(100) { i ->
            val value = pool[random.nextInt(pool.size)]
            assertEquals(normalizeAppLockTimeoutOracle238(value), repo238.normalizeAppLockTimeout(value), "iteration $i: $value")
        }
    }

    @Test
    fun `pinned normalization shapes`() {
        // 大小写与首尾空白先归一化；take 截断发生在查表之前。
        assertEquals("dark", repo238.normalizeTheme("  Dark "))
        assertEquals("system", repo238.normalizeTheme("auto"))
        assertEquals("system", repo238.normalizeTheme(""))
        assertEquals("maodou", repo238.normalizeThemeStyle("anything"))
        assertEquals("maodou", repo238.normalizeThemeStyle(""))
        assertEquals("blue", repo238.normalizeAccentColor("BLUE"))
        assertEquals("none", repo238.normalizeAccentColor("yellow"))
        assertEquals("none", repo238.normalizeAccentColor("blue".repeat(10)))
        assertEquals("zh", repo238.normalizeLanguage("ZH-CN"))
        assertEquals("zh", repo238.normalizeLanguage("chinese"))
        assertEquals("en", repo238.normalizeLanguage("English"))
        assertEquals("system", repo238.normalizeLanguage("fr"))
        assertEquals("mint", repo238.normalizeWallpaper("Mint"))
        assertEquals("default", repo238.normalizeWallpaper("unknown"))
        assertEquals("xlarge", repo238.normalizeFont("XLARGE"))
        assertEquals("normal", repo238.normalizeFont("huge"))
        // 服务端预设表没有 diplomatic。
        assertEquals("none", repo238.normalizeWritingPreset("diplomatic"))
        assertEquals("concise", repo238.normalizeWritingPreset(" Concise "))
        // 自定义写作：空白折叠成单个空格，再截 320。
        assertEquals("a b c", repo238.normalizeWritingCustom("  a   b\tc  "))
        assertEquals("", repo238.normalizeWritingCustom(""))
        assertEquals("x".repeat(320), repo238.normalizeWritingCustom("x".repeat(400)))
        assertEquals(5L, repo238.normalizeAppLockTimeout(0L))
        assertEquals(5L, repo238.normalizeAppLockTimeout(3L))
        assertEquals(360L, repo238.normalizeAppLockTimeout(360L))
    }
}
