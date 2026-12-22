package com.maodouchat.feature.matrix

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Matrix UI follows the app language through Android resources. Keep the
 * Chinese default and English override in lockstep so a new action cannot ship
 * as Chinese-only.
 */
class MatrixLocalizationTest {

    @Test
    fun `matrix string resources have matching zh and en keys`() {
        val zh = stringKeys("src/main/res/values/strings.xml")
        val en = stringKeys("src/main/res/values-en/strings.xml")

        assertEquals(emptySet<String>(), zh - en)
        assertEquals(emptySet<String>(), en - zh)
        assertTrue(zh.isNotEmpty())
    }

    private fun stringKeys(relativePath: String): Set<String> {
        val file = File(repoRoot(), "feature/matrix/$relativePath")
        assertTrue("missing $file", file.isFile)
        val text = file.readText()
        return Regex("<(?:string|plurals)\\s+name=\"([^\"]+)\"")
            .findAll(text)
            .map { it.groupValues[1] }
            .toSet()
    }

    private fun repoRoot(): File {
        var current = File("").absoluteFile
        while (!File(current, "settings.gradle.kts").isFile) {
            current = current.parentFile
                ?: error("Could not locate repository root from ${File("").absolutePath}")
        }
        return current
    }
}
