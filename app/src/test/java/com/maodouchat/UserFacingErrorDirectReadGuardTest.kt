package com.maodouchat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 静态守卫：ui/ 不得把 Throwable.message 直接写进可见文案。
 *
 * 判据故意保守：只扫 ui/，跳过日志与已有策略适配器；`messageId` / `messages`
 * 等消息模型字段不算。新增直出会在这里变红，并指向具体文件:行。
 */
class UserFacingErrorDirectReadGuardTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        requireNotNull(dir) { "找不到仓库根目录（settings.gradle.kts）" }
    }
    private val uiDir = File(repoRoot, "app/src/main/java/com/maodouchat/ui")
    private val allowedAdapters = setOf(
        "com/maodouchat/ui/screen/chatdetail/ChatDetailErrorCopy.kt",
        "com/maodouchat/ui/screen/settings/SettingsServerErrorText.kt",
        "com/maodouchat/ui/screen/call/CallErrorMessages.kt",
    )
    /** 只用于从异常提取服务端 JSON 文本，随后会进入策略做展示消毒。 */
    private val rawReadAdapters = setOf(
        "com/maodouchat/ui/screen/groupplay/GroupPollScreen.kt",
    )
    private val rawRead = Regex(
        """exceptionOrNull\(\)\?\.(?:message|localizedMessage)|(?<![\w.])((?:error|e|err|ex|exception|throwable|failure|outcome\.error)\??\.(?:message|localizedMessage))""",
    )

    @Test
    fun `ui never renders throwable message directly`() {
        val offenders = mutableListOf<String>()
        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sorted()
            .forEach { file ->
                val rel = file.relativeTo(repoRoot).path.replace('\\', '/')
                if (rel.removePrefix("app/src/main/java/") in allowedAdapters) return@forEach
                if (rel.removePrefix("app/src/main/java/") in rawReadAdapters) return@forEach
                val lines = blankComments(file.readText()).lines()
                lines.forEachIndexed { index, line ->
                    if (isLogLine(line)) return@forEachIndexed
                    if (rawRead.containsMatchIn(line)) offenders += "$rel:${index + 1}: ${line.trim()}"
                }
            }
        assertTrue(
            "ui/ 直接展示了 Throwable.message；请走 UserFacingErrorPolicy / 现有适配器，或只写日志。\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `policy adapter files stay present`() {
        allowedAdapters.forEach { rel ->
            assertTrue("策略适配器缺失：$rel", File(repoRoot, "app/src/main/java/$rel").isFile)
        }
    }

    private fun isLogLine(line: String): Boolean =
        line.contains("Log.") ||
            line.contains("logWarning") ||
            line.contains("Log.w(") ||
            line.contains("Log.e(") ||
            line.contains("println(")

    private fun blankComments(text: String): String {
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
                    if (c == '\\') { if (i + 1 < text.length) { out.append(text[i + 1]); i++ } }
                    else if (c == '"') state = 0
                }
                4 -> {
                    out.append(c)
                    if (c == '\\') { if (i + 1 < text.length) { out.append(text[i + 1]); i++ } }
                    else if (c == '\'') state = 0
                }
            }
            i++
        }
        return out.toString()
    }
}
