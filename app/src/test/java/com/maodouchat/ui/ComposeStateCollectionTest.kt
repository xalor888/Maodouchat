package com.maodouchat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ComposeStateCollectionTest {

    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: error("Repository root with settings.gradle.kts not found")

    private val appMainJava = File(repoRoot, "app/src/main/java")
    private val collectAsStateImport = "androidx.compose.runtime.collectAsState"
    private val collectAsStateCallPattern = Regex("""\bcollectAsState\s*\(""")

    private fun findOffenses(source: String): Boolean {
        val stripped = stripCommentsAndStringBodies(source)
        return stripped.contains(collectAsStateImport) || collectAsStateCallPattern.containsMatchIn(stripped)
    }

    private fun stripCommentsAndStringBodies(text: String): String {
        val result = StringBuilder(text.length)
        var state = 0
        var index = 0
        while (index < text.length) {
            val current = text[index]
            val next = if (index + 1 < text.length) text[index + 1] else ' '
            when (state) {
                0 -> when {
                    current == '/' && next == '/' -> {
                        state = 1
                        index++
                    }
                    current == '/' && next == '*' -> {
                        state = 2
                        index++
                    }
                    current == '"' -> {
                        state = 3
                        result.append(current)
                    }
                    current == '\'' -> {
                        state = 4
                        result.append(current)
                    }
                    else -> result.append(current)
                }
                1 -> if (current == '\n') {
                    state = 0
                    result.append(current)
                }
                2 -> if (current == '*' && next == '/') {
                    state = 0
                    index++
                }
                3 -> if (current == '\\') {
                    index++
                } else if (current == '"') {
                    state = 0
                    result.append(current)
                }
                4 -> if (current == '\\') {
                    index++
                } else if (current == '\'') {
                    state = 0
                    result.append(current)
                }
            }
            index++
        }
        return result.toString()
    }

    @Test
    fun `app main uses collectAsStateWithLifecycle instead of collectAsState`() {
        val offenders = appMainJava.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { file -> findOffenses(file.readText()) }
            .map { it.relativeTo(repoRoot).path.replace('\\', '/') }
            .sorted()
            .toList()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test
    fun `detector flags raw calls and imports while ignoring comments strings and lifecycle variant`() {
        assertTrue(findOffenses("val state by flow.collectAsState()"))
        assertTrue(findOffenses("val state by flow.collectAsState(initial = 0)"))
        assertTrue(findOffenses("import androidx.compose.runtime.collectAsState"))
        assertEquals(
            false,
            findOffenses(
                """
                // Do not call flow.collectAsState()
                /* import androidx.compose.runtime.collectAsState */
                val note = "flow.collectAsState()"
                val state by flow.collectAsStateWithLifecycle()
                """.trimIndent(),
            ),
        )
    }
}
