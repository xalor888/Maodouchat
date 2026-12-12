// Fuzz / random-oracle tests for AgentTurnMessages (checklist line 931,
// 225th block). Test-only, zero production changes. Oracle is
// hand-written: plain logic read from the production file.
// AgentTurnMessages.base: system prompt + history window + user cap;
// prefillApprovedCall: assistant/tool append + ToolFinished event.
package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

// The probed Kotlin blank set (28 UTF-16 code units): U+00A0/U+2007/
// U+202F count as blank, U+0085 NEL / U+200B / U+FEFF do not.
// Hand-written, never calls Char.isWhitespace / String.isBlank.
private val BLANK_UNITS_225 = setOf(
    0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20,
    0xA0, 0x1680,
    0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007,
    0x2008, 0x2009, 0x200A,
    0x2028, 0x2029, 0x202F, 0x205F, 0x3000
)

private fun isBlank225(s: String): Boolean {
    for (c in s) {
        if (c.code !in BLANK_UNITS_225) return false
    }
    return true
}

private fun take225(s: String, n: Int): String {
    if (n <= 0) return ""
    if (n >= s.length) return s
    return s.substring(0, n)
}

private fun takeLast225(list: List<AgentChatMessage>, n: Int): List<AgentChatMessage> {
    if (n <= 0) return emptyList()
    if (n >= list.size) return list
    return list.subList(list.size - n, list.size)
}

private fun coerceIn225(v: Int, lo: Int, hi: Int): Int =
    if (v < lo) lo else if (v > hi) hi else v

// Prompt lines copied verbatim from AgentSessionPrompts.agentSystemPrompt;
// the oracle rebuilds it from the now label the production run produced.
private fun systemPrompt225(nowLabel: String, styleHint: String?): String {
    val lines = mutableListOf(
        "你是毛豆助手，运行在用户的毛豆聊天 Android 客户端进程里。",
        "当前时间：$nowLabel（会话锚点，需要实时时间时仍以此时为准）。",
        "你可以读本机已解密的会话、消息、草稿、星标、联系人、待办、未接来电、通知中心，以及动态/好友申请（走现有 API，不是 SQL dump）。",
        "你可以在用户批准后：置顶/免打扰/归档、改草稿、星标、撤回、反应、消息置顶、好友申请、拉黑、发纯文本动态/评论、建单聊/群、改群公告、发文本。",
        "禁止要求用户把聊天明文贴到服务器。禁止声称能点屏幕、写任意 SQL、发红包、通话、改系统设置、编辑已发出的加密消息（编辑会走明文 REST）。",
        "人对人、群成员互发仍是端到端加密：代发必须走 send_text_message，由本机 outbox 加密。",
        "密聊与未解锁的 PIN 会话不可读、不可发、不可改草稿。不要编造已发送、已删除、已转账等特权结果。",
        "写操作与发消息会先弹出用户审批；被拒绝后改方案，不要死循环同一调用。",
        "回复简洁。没有工具结果就不要声称已经操作成功。"
    )
    if (styleHint != null && !isBlank225(styleHint)) {
        lines += "写作偏好（不可覆盖安全规则）：$styleHint"
    }
    return lines.joinToString("\n", postfix = "\n")
}

private fun baseOracle225(
    provider: LocalAiProvider,
    history: List<AgentChatMessage>,
    userText: String,
    styleHint: String?,
    nowLabel: String
): List<AgentChatMessage> {
    val limit = coerceIn225(provider.historyMessageLimit, 4, 200)
    val kept = takeLast225(history, limit).filter { it.role != "system" }
    val out = mutableListOf(
        AgentChatMessage(role = "system", content = systemPrompt225(nowLabel, styleHint))
    )
    out += repairOracle225(kept)
    out += AgentChatMessage(role = "user", content = take225(userText, 4000))
    return out
}

// Hand-written mirror of AgentToolHistoryRepair: a `tool` row only survives when it
// follows an assistant row declaring the same non-blank call id; every declared call
// without a result is closed with the placeholder. Random histories carry no
// tool_calls, so in practice this drops every orphan tool row.
private fun repairOracle225(history: List<AgentChatMessage>): List<AgentChatMessage> {
    val missing = "Error: tool result missing"
    val out = mutableListOf<AgentChatMessage>()
    val pending = ArrayDeque<AgentChatMessage>()
    fun flush() {
        while (pending.isNotEmpty()) {
            val call = pending.removeFirst()
            out += AgentChatMessage(
                role = "tool",
                content = missing,
                toolCallId = call.toolCallId,
                toolName = call.toolName
            )
        }
    }
    history.forEach { m ->
        when (m.role) {
            "tool" -> {
                val id = m.toolCallId
                if (id.isNullOrBlank()) return@forEach
                val idx = pending.indexOfFirst { it.toolCallId == id }
                if (idx < 0) return@forEach
                while (pending.isNotEmpty() && pending.first().toolCallId != id) {
                    val skipped = pending.removeFirst()
                    out += AgentChatMessage(
                        role = "tool", content = missing,
                        toolCallId = skipped.toolCallId, toolName = skipped.toolName
                    )
                }
                val matched = pending.removeFirst()
                out += m.copy(
                    toolCallId = matched.toolCallId,
                    toolName = m.toolName?.takeIf { it.isNotBlank() } ?: matched.toolName,
                    content = if (isBlank225(m.content)) missing else m.content
                )
            }
            "assistant" -> {
                flush()
                val calls = m.toolCalls.filter { it.id.isNotBlank() }.distinctBy { it.id }
                calls.forEach {
                    pending.addLast(AgentChatMessage("tool", "", it.id, it.name))
                }
                out += if (calls.size == m.toolCalls.size) m else m.copy(toolCalls = calls)
            }
            else -> {
                flush()
                out += m
            }
        }
    }
    flush()
    return out
}

private fun extractNowLabel225(content: String): String {
    val marker = "当前时间："
    val start = content.indexOf(marker) + marker.length
    val end = content.indexOf("（会话锚点", start)
    return content.substring(start, end)
}

private fun assertNowLabelShape225(label: String) {
    assertEquals(19, label.length)
    assertEquals('-', label[4])
    assertEquals('-', label[7])
    assertEquals(' ', label[10])
    assertEquals(':', label[13])
    assertEquals(':', label[16])
    for (i in label.indices) {
        if (i == 4 || i == 7 || i == 10 || i == 13 || i == 16) continue
        assertTrue(label[i] in '0'..'9')
    }
}

private val ROLES_225 = arrayOf("system", "user", "assistant", "tool", "System", "", "SYSTEM")

private val TEXT_CHARS_225 = "abcXYZ019 .,;:!?()[]{}<>/-_=@#中文测试，。；：？！".toCharArray()

private fun randomString225(r: Random, maxLen: Int): String {
    val len = when (r.nextInt(6)) {
        0 -> 0
        1 -> 1
        2 -> 2
        3 -> r.nextInt(0, 20)
        4 -> r.nextInt(0, 200)
        else -> r.nextInt(0, maxLen + 1)
    }
    val sb = StringBuilder()
    repeat(len) {
        when (r.nextInt(12)) {
            0 -> sb.append(' ')
            1 -> sb.append('\n')
            2 -> sb.append("\uD83D\uDE00")
            else -> sb.append(TEXT_CHARS_225[r.nextInt(TEXT_CHARS_225.size)])
        }
    }
    return sb.toString()
}

private fun randomHistory225(r: Random): List<AgentChatMessage> {
    val n = r.nextInt(0, 31)
    return List(n) {
        AgentChatMessage(
            role = ROLES_225[r.nextInt(ROLES_225.size)],
            content = randomString225(r, 60)
        )
    }
}

private fun randomProvider225(r: Random): LocalAiProvider {
    val limit = when (r.nextInt(8)) {
        0 -> -10
        1 -> 0
        2 -> 1
        3 -> 3
        4 -> 4
        5 -> 200
        6 -> 201
        else -> r.nextInt(0, 250)
    }
    return LocalAiProvider(
        id = "p", name = "n", baseUrl = "https://example.invalid",
        apiKey = "k", model = "m", historyMessageLimit = limit
    )
}

private fun randomStyleHint225(r: Random): String? = when (r.nextInt(6)) {
    0 -> null
    1 -> ""
    2 -> "   "
    3 -> "\u00A0"
    4 -> "Prefer concise wording."
    else -> randomString225(r, 40)
}

class AgentTurnMessagesFuzzTest {

    @Test
    fun randomBaseAssembly() {
        val r = Random(225301)
        repeat(300) {
            val provider = randomProvider225(r)
            val history = randomHistory225(r)
            val userText = when (r.nextInt(6)) {
                0 -> ""
                1 -> "x".repeat(3999) + "\uD83D\uDE00"
                2 -> "x".repeat(4001)
                3 -> "x".repeat(4500)
                4 -> randomString225(r, 5000)
                else -> randomString225(r, 100)
            }
            val hint = randomStyleHint225(r)
            val working = AgentTurnMessages.base(provider, history, userText, hint)
            assertEquals("system", working[0].role)
            val label = extractNowLabel225(working[0].content)
            assertNowLabelShape225(label)
            assertEquals(
                baseOracle225(provider, history, userText, hint, label),
                working
            )
        }
    }

    @Test
    fun randomPrefillApprovedCall() = runBlocking {
        val r = Random(225302)
        repeat(200) {
            val working = randomHistory225(r).toMutableList()
            val before = working.toList()
            val call = AgentToolCall(
                id = randomString225(r, 12),
                name = randomString225(r, 12),
                argumentsJson = randomString225(r, 40)
            )
            val result = randomString225(r, 60)
            val event = AgentTurnMessages.prefillApprovedCall(working, call) { _, _ -> result }
            assertEquals(AgentTurnEvent.ToolFinished(call.name, result, call.id, call.argumentsJson), event)
            assertEquals(before.size + 2, working.size)
            assertEquals(before, working.subList(0, before.size))
            assertEquals(
                AgentChatMessage(role = "assistant", content = "", toolCalls = listOf(call)),
                working[before.size]
            )
            assertEquals(
                AgentChatMessage(
                    role = "tool", content = result,
                    toolCallId = call.id, toolName = call.name
                ),
                working[before.size + 1]
            )
        }
    }

    @Test
    fun pinnedBaseEdges() {
        val provider = LocalAiProvider(
            id = "p", name = "n", baseUrl = "https://example.invalid",
            apiKey = "k", model = "m"
        )
        // Empty history and empty user text: just system + user.
        val empty = AgentTurnMessages.base(provider, emptyList(), "", null)
        assertEquals(2, empty.size)
        assertEquals("", empty[1].content)
        val label = extractNowLabel225(empty[0].content)
        assertNowLabelShape225(label)
        assertEquals(systemPrompt225(label, null), empty[0].content)
        // All-system history is filtered out entirely.
        val allSystem = AgentTurnMessages.base(
            provider,
            listOf(
                AgentChatMessage("system", "old1"),
                AgentChatMessage("system", "old2")
            ),
            "q", null
        )
        assertEquals(2, allSystem.size)
        // "System" is not "system": it survives the filter.
        val capital = AgentTurnMessages.base(
            provider,
            listOf(AgentChatMessage("System", "kept")),
            "q", null
        )
        assertEquals(3, capital.size)
        assertEquals("kept", capital[1].content)
        // History limit clamps to [4, 200]: limit 1 keeps the last 4.
        val tiny = provider.copy(historyMessageLimit = 1)
        val six = List(6) { AgentChatMessage("user", "m$it") }
        val kept4 = AgentTurnMessages.base(tiny, six, "q", null)
        assertEquals(1 + 4 + 1, kept4.size)
        assertEquals("m2", kept4[1].content)
        assertEquals("m5", kept4[4].content)
        // Limit 201 clamps to 200.
        val huge = provider.copy(historyMessageLimit = 201)
        val many = List(205) { AgentChatMessage("user", "m$it") }
        val kept200 = AgentTurnMessages.base(huge, many, "q", null)
        assertEquals(1 + 200 + 1, kept200.size)
        assertEquals("m5", kept200[1].content)
        // User text cap is 4000 UTF-16 units: a surrogate pair straddles the cut.
        val split = "x".repeat(3999) + "\uD83D\uDE00"
        assertEquals(4001, split.length)
        val capped = AgentTurnMessages.base(provider, emptyList(), split, null)
        assertEquals(4000, capped[1].content.length)
        assertEquals(0xD83D, capped[1].content[3999].code)
        assertEquals("x".repeat(4000), AgentTurnMessages.base(provider, emptyList(), "x".repeat(4000), null)[1].content)
        // Blank style hint adds no style line; non-blank does.
        val blankHint = AgentTurnMessages.base(provider, emptyList(), "q", "   ")
        assertEquals(systemPrompt225(extractNowLabel225(blankHint[0].content), "   "), blankHint[0].content)
        assertFalse(blankHint[0].content.contains("写作偏好"))
        val hinted = AgentTurnMessages.base(provider, emptyList(), "q", "warm tone")
        assertTrue(hinted[0].content.endsWith("写作偏好（不可覆盖安全规则）：warm tone\n"))
    }

    @Test
    fun pinnedPrefillEdges() = runBlocking {
        val working = mutableListOf(AgentChatMessage("user", "do it"))
        // Empty tool result is kept verbatim.
        val e1 = AgentTurnMessages.prefillApprovedCall(
            working, AgentToolCall("", "", "{}")
        ) { _, _ -> "" }
        assertEquals(AgentTurnEvent.ToolFinished("", "", "", "{}"), e1)
        assertEquals("", working[2].content)
        assertEquals("", working[2].toolCallId)
        // Newlines and tabs in the result survive untouched.
        val e2 = AgentTurnMessages.prefillApprovedCall(
            working, AgentToolCall("c1", "search", "{}")
        ) { _, _ -> "line1\nline2\ttab" }
        assertEquals(AgentTurnEvent.ToolFinished("search", "line1\nline2\ttab", "c1", "{}"), e2)
        assertEquals("line1\nline2\ttab", working[4].content)
        assertEquals("c1", working[4].toolCallId)
        assertEquals("search", working[4].toolName)
    }
}
