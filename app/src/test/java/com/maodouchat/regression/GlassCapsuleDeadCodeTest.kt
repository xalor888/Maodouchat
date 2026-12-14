package com.maodouchat.regression

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 回归：`GlassCapsule` 是零调用点的死代码，且它的点击分支还带着 `indication = null`。
 *
 * 审计结论：全仓 `rg GlassCapsule` 只命中定义处 `GlassPrimitives.kt`，没有任何调用点。
 * 一个「胶囊玻璃按钮」的公共 Composable 留在 theme 包里，下一个人很容易直接用它，
 * 然后带出「按下去没反应」的老问题（第 1 轮刚给底栏补过按压缩放）。
 *
 * 规格要求二选一：删掉，或补上按压反馈。本轮选删除——没有任何调用点，
 * 保留就等于把一个没人验证过的交互面留在公共 API 上。
 *
 * 断言的是「这个公共符号不再存在」，不绑定删法（可以整体删，也可以改名私有）。
 */
class GlassCapsuleDeadCodeTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private fun sourceFiles(): Sequence<File> =
        sequenceOf("app/src/main", "app/src/test", "app/src/androidTest", "core", "domain")
            .map { File(repoRoot, it) }
            .filter { it.exists() }
            .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" } }

    private fun stripComments(text: String): String {
        val out = StringBuilder(text.length)
        var state = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val n = if (i + 1 < text.length) text[i + 1] else ' '
            when (state) {
                0 -> when {
                    c == '/' && n == '/' -> { state = 1; i++ }
                    c == '/' && n == '*' -> { state = 2; i++ }
                    c == '"' -> { state = 3; out.append(c) }
                    c == '\'' -> { state = 4; out.append(c) }
                    else -> out.append(c)
                }
                1 -> if (c == '\n') { state = 0; out.append(c) }
                2 -> if (c == '*' && n == '/') { state = 0; i++ }
                3 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '"') state = 0
                }
                4 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '\'') state = 0
                }
            }
            i++
        }
        return out.toString()
    }

    @Test
    fun glassCapsuleIsNotAPublicComposable() {
        val offenders = sourceFiles()
            .filter { file ->
                val body = stripComments(file.readText())
                Regex("""(?m)^\s*(?:public\s+)?fun\s+GlassCapsule\s*\(""").containsMatchIn(body)
            }
            .map { it.relativeTo(repoRoot).path }
            .toList()

        assertTrue(
            offenders.isEmpty(),
            "GlassCapsule 仍是公开 Composable（零调用点的死代码，应删除或补按压反馈）：$offenders",
        )
    }

    @Test
    fun noSourceCallsGlassCapsule() {
        val callers = sourceFiles()
            .filter { file ->
                val body = stripComments(file.readText())
                Regex("""\bGlassCapsule\s*\(""").containsMatchIn(body) &&
                    !Regex("""(?m)^\s*(?:public\s+)?fun\s+GlassCapsule\s*\(""").containsMatchIn(body)
            }
            .map { it.relativeTo(repoRoot).path }
            .toList()

        assertTrue(callers.isEmpty(), "删掉之后不应再有调用点：$callers")
    }

    @Test
    fun glassPrimitivesNoLongerCarriesTheDeadClickBranch() {
        val text = stripComments(
            File(repoRoot, "app/src/main/java/com/maodouchat/ui/theme/GlassPrimitives.kt").readText()
        )
        assertFalse(
            text.contains("indication = null"),
            "GlassCapsule 的 indication = null 点击分支应该随之删除",
        )
    }
}
