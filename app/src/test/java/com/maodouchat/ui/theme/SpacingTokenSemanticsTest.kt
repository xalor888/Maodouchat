package com.maodouchat.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SpacingTokenSemanticsTest {

    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: error("Repository root with settings.gradle.kts not found")

    private val uiRoot = File(repoRoot, "app/src/main/java/com/maodouchat/ui")

    private val tokenDefinitionFiles = setOf(
        "app/src/main/java/com/maodouchat/ui/theme/MaodouDesign.kt",
        "app/src/main/java/com/maodouchat/ui/theme/tokens/MaodouDesignTokens.kt",
    )

    private val spacingTokenPattern = Regex("""\b(?:MaodouDesign|MaodouDesignTokens)\.Spacing\.[A-Za-z_]\w*""")
    private val strokeTokenPattern = Regex("""\b(?:MaodouDesign|MaodouDesignTokens)\.Stroke\.[A-Za-z_]\w*""")
    private val namedArgPattern = Regex("""([A-Za-z_]\w*)\s*(?::[^=]+)?=\s*(?!=)""")
    private val calleePattern = Regex("""([A-Za-z_]\w*)\s*$""")

    private val forbiddenSpacingNamedArgs = setOf(
        "strokeWidth",
        "thickness",
        "blurRadius",
        "lensHeight",
        "lensAmount",
        "cornerRadius",
        "borderWidth",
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

    private val borderWidthCallees = setOf("border", "BorderStroke", "Stroke")

    private val forbiddenSpacingDirectCallees = setOf(
        "RoundedCornerShape",
        "CornerSize",
        "CornerRadius",
        "BorderStroke",
        "border",
        "Stroke",
        "blur",
        "shadow",
        "surfaceColorAtElevation",
        "cardElevation",
    )

    private val forbiddenStrokeCallees = setOf(
        "padding",
        "absolutePadding",
        "PaddingValues",
        "spacedBy",
    )

    private fun findSpacingMisuses(source: String): List<String> {
        val sanitized = stripCommentsAndStringBodies(source)
        return spacingTokenPattern.findAll(sanitized).mapNotNull { match ->
            if (isForbiddenSpacingContext(sanitized, match.range.first)) {
                val line = sanitized.substring(0, match.range.first).count { it == '\n' } + 1
                "line $line: ${match.value}"
            } else {
                null
            }
        }.toList()
    }

    private fun findStrokeSpacingMisuses(source: String): List<String> {
        val sanitized = stripCommentsAndStringBodies(source)
        return strokeTokenPattern.findAll(sanitized).mapNotNull { match ->
            val openParenIndex = findEnclosingOpenParen(sanitized, match.range.first)
            val callee = extractCallee(sanitized, openParenIndex)
            if (callee in forbiddenStrokeCallees) {
                val line = sanitized.substring(0, match.range.first).count { it == '\n' } + 1
                "line $line: ${match.value}"
            } else {
                null
            }
        }.toList()
    }

    private fun isForbiddenSpacingContext(source: String, offset: Int): Boolean {
        val openParenIndex = findEnclosingOpenParen(source, offset)
        val argumentStart = if (openParenIndex >= 0) {
            findArgumentStart(source, openParenIndex + 1, offset)
        } else {
            maxOf(source.lastIndexOf('\n', offset - 1), source.lastIndexOf(';', offset - 1)) + 1
        }
        val argumentPrefix = source.substring(argumentStart, offset)
        val namedArg = findTopLevelNamedArg(argumentPrefix)
        val callee = extractCallee(source, openParenIndex)
        if (namedArg != null) {
            if (namedArg in forbiddenSpacingNamedArgs) return true
            if (namedArg == "width" && callee in borderWidthCallees) return true
            if (callee in setOf("RoundedCornerShape", "CornerSize")) return true
            return false
        }
        return callee in forbiddenSpacingDirectCallees
    }

    private fun extractCallee(source: String, openParenIndex: Int): String? =
        if (openParenIndex >= 0) {
            calleePattern.find(source.substring(0, openParenIndex).trimEnd())?.groupValues?.get(1)
        } else {
            null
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
    fun `spacing tokens are not used for stroke, border, blur, lens, corner radius, or elevation semantics`() {
        val offenders = uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.relativeTo(repoRoot).path.replace('\\', '/') to it }
            .filterNot { (relativePath, _) -> relativePath in tokenDefinitionFiles }
            .flatMap { (relativePath, file) ->
                findSpacingMisuses(file.readText()).map { detail -> "$relativePath ($detail)" }
            }
            .sorted()
            .toList()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test
    fun `stroke tokens are not used for padding or arrangement spacing`() {
        val offenders = uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.relativeTo(repoRoot).path.replace('\\', '/') to it }
            .filterNot { (relativePath, _) -> relativePath in tokenDefinitionFiles }
            .flatMap { (relativePath, file) ->
                findStrokeSpacingMisuses(file.readText()).map { detail -> "$relativePath ($detail)" }
            }
            .sorted()
            .toList()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test
    fun `replacement semantic tokens preserve exact geometry values`() {
        assertEquals(0.5.dp, MaodouDesign.Stroke.hairline)
        assertEquals(2.dp, MaodouDesign.Stroke.actionIndicator)
        assertEquals(3.dp, MaodouDesign.Stroke.actionProgress)
        assertEquals(4.dp, MaodouDesign.Stroke.progressRing)
        assertEquals(2.dp, MaodouDesign.Radius.xxs)
        assertEquals(10.dp, MaodouDesign.Radius.compact)
        assertEquals(6.dp, MaodouDesign.Glass.blurSubtle)
        assertEquals(8.dp, MaodouDesign.Glass.blurSurface)
        assertEquals(10.dp, MaodouDesign.Glass.blurBar)
        assertEquals(14.dp, MaodouDesign.Glass.blurFloating)
    }

    @Test
    fun `detector catches spacing and stroke misuses and accepts valid usages`() {
        val badSpacingSamples = listOf(
            "CircularProgressIndicator(strokeWidth = MaodouDesign.Spacing.dense)",
            "MaodouProgressRing(strokeWidth = MaodouDesign.Spacing.xs)",
            "HorizontalDivider(thickness = MaodouDesign.Spacing.halfDp)",
            "Modifier.border(width = MaodouDesign.Spacing.halfDp, color = color, shape = shape)",
            "Modifier.border(MaodouDesign.Spacing.halfDp, color, shape)",
            "Card(border = BorderStroke(MaodouDesign.Spacing.halfDp, color))",
            "glassSurface(blurRadius = MaodouDesign.Spacing.compact * glassBlur)",
            "fun bar(blurRadius: Dp = MaodouDesign.Spacing.rowGutter) = Unit",
            "val strokeWidth = MaodouDesign.Spacing.xs",
            "Surface(shape = RoundedCornerShape(MaodouDesign.Spacing.compact))",
            "Surface(shape = RoundedCornerShape(topStart = MaodouDesign.Spacing.xxs))",
            "Modifier.shadow(MaodouDesign.Spacing.xxs)",
        )
        badSpacingSamples.forEach { sample ->
            assertTrue("Expected spacing misuse for: $sample", findSpacingMisuses(sample).isNotEmpty())
        }

        val goodSpacingSamples = listOf(
            "Modifier.padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.halfDp)",
            "Arrangement.spacedBy(MaodouDesign.Spacing.sm)",
            "Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))",
            "CircularProgressIndicator(strokeWidth = MaodouDesign.Stroke.actionProgress)",
            "HorizontalDivider(thickness = MaodouDesign.Stroke.hairline)",
            "glassSurface(blurRadius = MaodouDesign.Glass.blurBar * glassBlur)",
            "Surface(shape = RoundedCornerShape(MaodouDesign.Radius.compact))",
            "// strokeWidth = MaodouDesign.Spacing.xs\nval text = \"blurRadius = MaodouDesign.Spacing.sm\"",
        )
        goodSpacingSamples.forEach { sample ->
            assertEquals("Expected no spacing misuse for: $sample", emptyList<String>(), findSpacingMisuses(sample))
        }

        val badStrokeSamples = listOf(
            "Modifier.padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Stroke.bubbleBorder)",
            "Arrangement.spacedBy(MaodouDesign.Stroke.thin)",
        )
        badStrokeSamples.forEach { sample ->
            assertTrue("Expected stroke spacing misuse for: $sample", findStrokeSpacingMisuses(sample).isNotEmpty())
        }

        val goodStrokeSamples = listOf(
            "Modifier.height(MaodouDesign.Stroke.hairline)",
            "HorizontalDivider(thickness = MaodouDesign.Stroke.hairline)",
            "Modifier.border(width = MaodouDesign.Stroke.thin, color = color, shape = shape)",
        )
        goodStrokeSamples.forEach { sample ->
            assertEquals("Expected no stroke spacing misuse for: $sample", emptyList<String>(), findStrokeSpacingMisuses(sample))
        }
    }
}
