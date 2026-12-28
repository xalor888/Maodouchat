package com.maodouchat.plugin

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class PluginManifestGuardTest {

    @Test
    fun `exceedsMaxSize enforces exact UTF-8 byte boundary`() {
        val exactAscii = "a".repeat(PluginManifestCodec.MAX_SIZE_BYTES)
        val overAscii = "a".repeat(PluginManifestCodec.MAX_SIZE_BYTES + 1)
        assertFalse(PluginManifestGuard.exceedsMaxSize(exactAscii))
        assertTrue(PluginManifestGuard.exceedsMaxSize(overAscii))

        val multiByteOver = "中".repeat((PluginManifestCodec.MAX_SIZE_BYTES / 3) + 1)
        assertTrue(multiByteOver.length < PluginManifestCodec.MAX_SIZE_BYTES)
        assertTrue(PluginManifestGuard.exceedsMaxSize(multiByteOver))
    }

    @Test
    fun `normalize strips leading BOM and whitespace only`() {
        assertEquals("{\"a\":1}\t", PluginManifestGuard.normalize("\uFEFF  \r\n\t{\"a\":1}\t"))
        assertEquals("", PluginManifestGuard.normalize("\uFEFF \n\r\t"))
    }

    @Test
    fun `exceedsJsonNestingDepth enforces boundary and ignores string contents`() {
        val exactDepth = "{".repeat(PluginManifestCodec.MAX_NESTING_DEPTH) +
            "}".repeat(PluginManifestCodec.MAX_NESTING_DEPTH)
        val overDepth = "[".repeat(PluginManifestCodec.MAX_NESTING_DEPTH + 1) +
            "]".repeat(PluginManifestCodec.MAX_NESTING_DEPTH + 1)
        assertFalse(PluginManifestGuard.exceedsJsonNestingDepth(exactDepth))
        assertTrue(PluginManifestGuard.exceedsJsonNestingDepth(overDepth))

        val bracesInString = """{"note":"${"{".repeat(80)}\"\\\\${"[".repeat(80)}"}"""
        assertFalse(PluginManifestGuard.exceedsJsonNestingDepth(bracesInString))
    }

    @Test
    fun `findForbiddenKey scans iteratively with root locale normalization`() {
        val nestedArray = Json.parseToJsonElement(
            """{"meta":[1,{"ok":"script"},[{" SCRIPT ":"x"}]]}""",
        )
        assertEquals(" SCRIPT ", PluginManifestGuard.findForbiddenKey(nestedArray))

        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val scriptKey = Json.parseToJsonElement("""{"SCRIPT":"x"}""")
            val jsKey = Json.parseToJsonElement("""{"nested":[{"JAVASCRIPT":"y"}]}""")
            val safe = Json.parseToJsonElement("""{"title":"JavaScript and Script guide"}""")
            assertEquals("SCRIPT", PluginManifestGuard.findForbiddenKey(scriptKey))
            assertEquals("JAVASCRIPT", PluginManifestGuard.findForbiddenKey(jsKey))
            assertNull(PluginManifestGuard.findForbiddenKey(safe))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }
}
