package com.maodouchat.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ElevationTokenSemanticsTest {

    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: error("Repository root with settings.gradle.kts not found")

    private val uiRoot = File(repoRoot, "app/src/main/java/com/maodouchat/ui")

    private val tokenDefinitionFiles = setOf(
        "app/src/main/java/com/maodouchat/ui/theme/MaodouDesign.kt",
        "app/src/main/java/com/maodouchat/ui/theme/tokens/MaodouDesignTokens.kt",
    )

    private val elevationTokenPattern = Regex("""\b(?:MaodouDesign|MaodouDesignTokens)\.Elevation\.[A-Za-z_]\w*""")
    private val namedArgPattern = Regex("""([A-Za-z_]\w*)\s*(?::[^=]+)?=\s*(?!=)""")
    private val calleePattern = Regex("""([A-Za-z_]\w*)\s*$""")
    private val elevationDeclPattern = Regex("""\b(?:val|var)\s+\w*[Ee]levation\s+(?:by|=)\s*$""")

    private val allowedNamedArgs = setOf(
        "tonalElevation",
        "shadowElevation",
        "defaultElevation",
        "pressedElevation",
        "focusedElevation",
        "hoveredElevation",
        "draggedElevation",
        "disabledElevation",
        "elevation",
    )

    private val allowedDirectCalls = setOf(
        "shadow",
        "surfaceColorAtElevation",
        "cardElevation",
        "elevation",
    )

    private val allowedAnimationCalls = setOf(
        "animateDpAsState",
        "animateDp",
    )

    private fun findMisuses(source: String): List<String> {
        val sanitized = stripCommentsAndStringBodies(source)
        return elevationTokenPattern.findAll(sanitized).mapNotNull { match ->
            if (isAllowedElevationContext(sanitized, match.range.first)) {
                null
            } else {
                val line = sanitized.substring(0, match.range.first).count { it == '\n' } + 1
                "line $line: ${match.value}"
            }
        }.toList()
    }

    private fun isAllowedElevationContext(source: String, offset: Int): Boolean {
        val openParenIndex = findEnclosingOpenParen(source, offset)
        val argumentStart = if (openParenIndex >= 0) {
            findArgumentStart(source, openParenIndex + 1, offset)
        } else {
            0
        }
        val argumentPrefix = source.substring(argumentStart, offset)
        val namedArg = findTopLevelNamedArg(argumentPrefix)
        val callee = if (openParenIndex >= 0) {
            calleePattern.find(source.substring(0, openParenIndex).trimEnd())?.groupValues?.get(1)
        } else {
            null
        }
        if (namedArg != null) {
            if (namedArg in allowedNamedArgs) return true
            if (namedArg == "targetValue" && callee in allowedAnimationCalls && openParenIndex >= 0) {
                val beforeCall = source.substring(0, openParenIndex).trimEnd()
                val calleeStart = beforeCall.length - (callee?.length ?: 0)
                return elevationDeclPattern.containsMatchIn(beforeCall.substring(0, calleeStart))
            }
            return false
        }
        return callee in allowedDirectCalls
    }

    private fun findEnclosingOpenParen(source: String, offset: Int): Int {
        var depth = 0
        var index = offset - 1
        while (index >= 0) {
            when (source[index]) {
                ')' -> depth++
                '(' -> if (depth == 0) return index else depth--
            }
            index--
        }
        return -1
    }

    private fun findArgumentStart(source: String, searchFrom: Int, offset: Int): Int {
        var depth = 0
        var index = offset - 1
        while (index >= searchFrom) {
            when (source[index]) {
                ')', ']', '}' -> depth++
                '(', '[', '{' -> if (depth > 0) depth--
                ',' -> if (depth == 0) return index + 1
            }
            index--
        }
        return searchFrom
    }

    private fun findTopLevelNamedArg(argumentPrefix: String): String? {
        var parenDepth = 0
        var index = 0
        while (index < argumentPrefix.length) {
            when (argumentPrefix[index]) {
                '(' -> parenDepth++
                ')' -> if (parenDepth > 0) parenDepth--
                '=' -> if (parenDepth == 0) {
                    val before = if (index > 0) argumentPrefix[index - 1] else ' '
                    val after = if (index + 1 < argumentPrefix.length) argumentPrefix[index + 1] else ' '
                    if (before != '!' && before != '<' && before != '>' && before != '=' && after != '=') {
                        val segment = argumentPrefix.substring(0, index + 1)
                        return namedArgPattern.find(segment)?.groupValues?.get(1)
                    }
                }
            }
            index++
        }
        return null
    }

    private fun stripCommentsAndStringBodies(text: String): String {
        val result = StringBuilder(text.length)
        var state = 0
        var index = 0
        while (index < text.length) {
            val current = text[index]
            val next = if (index + 1 < text.length) text[index + 1] else ' '
            val third = if (index + 2 < text.length) text[index + 2] else ' '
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
                    current == '"' && next == '"' && third == '"' -> {
                        state = 5
                        result.append("\"\"")
                        index += 2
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
                2 -> when {
                    current == '\n' -> result.append(current)
                    current == '*' && next == '/' -> {
                        state = 0
                        index++
                    }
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
                5 -> when {
                    current == '\n' -> result.append(current)
                    current == '"' && next == '"' && third == '"' -> {
                        state = 0
                        index += 2
                    }
                }
            }
            index++
        }
        return result.toString()
    }

    @Test
    fun `elevation tokens are only used for elevation and shadow semantics`() {
        val offenders = uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.relativeTo(repoRoot).path.replace('\\', '/') to it }
            .filterNot { (relativePath, _) -> relativePath in tokenDefinitionFiles }
            .flatMap { (relativePath, file) ->
                findMisuses(file.readText()).map { detail -> "$relativePath ($detail)" }
            }
            .sorted()
            .toList()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test
    fun `replacement semantic tokens preserve exact geometry values`() {
        assertEquals(0.dp, MaodouDesign.Spacing.none)
        assertEquals(1.dp, MaodouDesign.Spacing.xxxs)
        assertEquals(6.dp, MaodouDesign.Spacing.tight)
        assertEquals(1.dp, MaodouDesign.Stroke.thin)
        assertEquals(2.dp, MaodouDesign.Stroke.actionIndicator)
        assertEquals(2.dp, MaodouDesign.Stroke.emphasis)
        assertEquals(0.dp, MaodouDesign.Glass.lensNone)
        assertEquals(12.dp, MaodouDesign.Glass.blurMenu)
    }

    @Test
    fun `detector catches non-elevation misuses and accepts valid elevation calls`() {
        val badSamples = listOf(
            "CircularProgressIndicator(strokeWidth = MaodouDesign.Elevation.card)",
            "Card(border = BorderStroke(\n    MaodouDesign.Elevation.subtle,\n    color,\n))",
            "Modifier.padding(horizontal = 4.dp, vertical = MaodouDesign.Elevation.subtle)",
            "Modifier.padding(start = if (mine) MaodouDesign.Elevation.none else 44.dp)",
            "LazyColumn(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Elevation.none))",
            "fun bar(lensHeight: Dp = MaodouDesign.Elevation.none) = Unit",
            "glassSurface(blurRadius = MaodouDesign.Elevation.dialog * glassBlur)",
            "val pad by animateDpAsState(targetValue = MaodouDesign.Elevation.card)",
            "Surface(shape = RoundedCornerShape(MaodouDesignTokens.Elevation.Low))",
        )
        badSamples.forEach { sample ->
            assertTrue("Expected misuse for: $sample", findMisuses(sample).isNotEmpty())
        }

        val goodSamples = listOf(
            "Modifier.shadow(MaodouDesign.Elevation.subtle)",
            "Modifier.shadow(if (canSend) MaodouDesign.Elevation.card else MaodouDesign.Elevation.subtle, CircleShape)",
            "Surface(tonalElevation = MaodouDesign.Elevation.card, shadowElevation = MaodouDesign.Elevation.floating)",
            "Card(elevation = CardDefaults.cardElevation(defaultElevation = MaodouDesign.Elevation.none))",
            "FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp, pressedElevation = MaodouDesign.Elevation.floating)",
            "MaterialTheme.colorScheme.surfaceColorAtElevation(MaodouDesign.Elevation.card)",
            "val elevation by animateDpAsState(\n    targetValue = if (dragging) MaodouDesign.Elevation.dialog else MaodouDesign.Elevation.subtle,\n)",
            "// MaodouDesign.Elevation.card\n/* strokeWidth = MaodouDesign.Elevation.card */\nval msg = \"strokeWidth = MaodouDesign.Elevation.card\"",
            "val doc = \"\"\"\nstrokeWidth = MaodouDesign.Elevation.card\n\"\"\"",
        )
        goodSamples.forEach { sample ->
            assertEquals("Expected no misuse for: $sample", emptyList<String>(), findMisuses(sample))
        }
    }
}
