package com.maodouchat.ai

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * AI 读范围总闸的源码门禁。
 *
 * 第 9/10 轮连续两轮各补一个「跨会话读数据」的漏洞，说明逐个补门不可持续。
 * 现在事实查询（密聊集合 / PIN 锁集合 / 会话表）只能出现在
 * `AgentReadableScopes.kt`；任何按会话读消息的 AI 文件必须提到
 * `AgentReadableScopes.`，否则本门禁变红。
 *
 * 这道门禁不是「新功能开关」，而是防止下一次新增读功能时绕过总闸。
 */
class AiReadScopeGateTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private val aiMain = File(repoRoot, "app/src/main/java/com/maodouchat/ai")

    private fun ktFiles(): List<File> =
        aiMain.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun relative(file: File): String =
        file.relativeTo(aiMain).invariantSeparatorsPath

    /** 剥掉注释与字符串内容：避免注释里写「不要调 listLockedChatIds」也被判成调用。 */
    private fun stripCommentsAndStringBodies(text: String): String {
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
                    if (c == '\\') { i++ } else if (c == '"') { state = 0; out.append(c) }
                }
                4 -> {
                    if (c == '\\') { i++ } else if (c == '\'') { state = 0; out.append(c) }
                }
            }
            i++
        }
        return out.toString()
    }

    private fun body(file: File): String = stripCommentsAndStringBodies(file.readText())

    @Test
    fun `only the scope entry may query secret and lock facts`() {
        // ImageOcrScan 还在用自己的 fail-open 取数，转入总闸排在下一项；名单只许缩短。
        val allowed = setOf("agent/AgentReadableScopes.kt", "ImageOcrScan.kt")
        val forbidden = listOf("listSecretChatIds(", "listLockedChatIds(", "getAllChatsDirect(")
        val offenders = ktFiles()
            .filter { relative(it) !in allowed }
            .filter { file -> forbidden.any { body(file).contains(it) } }
            .map(::relative)

        assertTrue(
            offenders.isEmpty(),
            "这些 AI 文件绕过 AgentReadableScopes 直接查密聊/PIN 事实：$offenders",
        )
    }

    @Test
    fun `per-chat message reads must pass through the scope entry`() {
        val offenders = ktFiles()
            .filter { file ->
                val text = body(file)
                text.contains("getSearchableMessagesForChat(") &&
                    !text.contains("AgentReadableScopes.")
            }
            .map(::relative)

        assertTrue(
            offenders.isEmpty(),
            "这些 AI 文件按会话读消息但没有过 AgentReadableScopes：$offenders",
        )
    }
}
