// Fuzz / random-oracle tests for AgentTextCompletion (checklist line 931,
// 225th block). Test-only, zero production changes. Oracle is
// hand-written: plain logic read from the production file.
// completeText: message assembly + Result mapping through a fake
// completion; rewriteViaModel: blank short-circuit + mode/instruction
// assembly + failure fallback; styleHintFrom: facade delegation.
package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Preset
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

// The probed Kotlin blank set (28 UTF-16 code units). Hand-written,
// never calls Char.isWhitespace / String.isBlank / String.trim().
private val BLANK_UNITS_225B = setOf(
    0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20,
    0xA0, 0x1680,
    0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007,
    0x2008, 0x2009, 0x200A,
    0x2028, 0x2029, 0x202F, 0x205F, 0x3000
)

private fun isBlank225b(s: String): Boolean {
    for (c in s) {
        if (c.code !in BLANK_UNITS_225B) return false
    }
    return true
}

private fun trim225b(s: String): String {
    var lo = 0
    var hi = s.length
    while (lo < hi && s[lo].code in BLANK_UNITS_225B) lo++
    while (hi > lo && s[hi - 1].code in BLANK_UNITS_225B) hi--
    return s.substring(lo, hi)
}

private fun take225b(s: String, n: Int): String {
    if (n <= 0) return ""
    if (n >= s.length) return s
    return s.substring(0, n)
}

// ASCII-only lowercase: the generator alphabet below has no cased
// non-ASCII letters, so A-Z folding is exactly String.lowercase()
// on every generated input. Never lowercase().
private fun asciiLower225b(s: String): String {
    val chars = s.toCharArray()
    for (i in chars.indices) {
        if (chars[i] in 'A'..'Z') chars[i] = chars[i] + 32
    }
    return String(chars)
}

private val REWRITE_MODES_225B = setOf(
    "polish", "shorten", "formal", "gentle", "casual",
    "professional", "expand", "bullet", "translate", "clarify"
)

private fun normalizeMode225b(mode: String?): String {
    val m = if (mode == null) "" else asciiLower225b(trim225b(mode))
    return if (m in REWRITE_MODES_225B) m else "polish"
}

private fun rewriteBaseInstruction225b(mode: String, targetLanguage: String?): String {
    val safe = when (asciiLower225b(trim225b(mode))) {
        "shorten" -> "缩短，保留原意"
        "formal" -> "更正式礼貌"
        "gentle" -> "更温和"
        "casual" -> "更口语"
        "professional" -> "更专业商务"
        "expand" -> "稍加展开，不编造事实"
        "bullet" -> "改成简洁条目"
        "clarify" -> "更清楚，不改变立场"
        "translate" -> {
            val lang = targetLanguage?.let { trim225b(it) }.orEmpty()
            "翻译成 ${if (isBlank225b(lang)) "中文" else lang}，只输出译文"
        }
        else -> "润色，保持原意和语气"
    }
    return "改写下面的草稿：$safe。只输出改写结果，不要解释。"
}

private fun toResult225b(completion: LocalAiCompletion): Result<String> = when (completion) {
    is LocalAiCompletion.Text -> Result.success(trim225b(completion.content))
    is LocalAiCompletion.Tools -> Result.success(trim225b(completion.content))
    is LocalAiCompletion.Error -> Result.failure(IllegalStateException(completion.message))
}

// Result.failure equality is exception identity, so compare by
// success value / failure message instead of assertEquals on Result.
private fun assertResult225b(expected: Result<String>, actual: Result<String>) {
    assertEquals(expected.isSuccess, actual.isSuccess)
    if (expected.isSuccess) {
        assertEquals(expected.getOrNull(), actual.getOrNull())
    } else {
        assertEquals(
            expected.exceptionOrNull()?.message,
            actual.exceptionOrNull()?.message
        )
        assertTrue(actual.exceptionOrNull() is IllegalStateException)
    }
}

private fun provider225b() = LocalAiProvider(
    id = "p", name = "n", baseUrl = "https://example.invalid",
    apiKey = "k", model = "m"
)

// Case-safe alphabet only: ASCII letters/digits, CJK, spaces and
// punctuation. No cased non-ASCII letters, so asciiLower225b agrees
// with String.lowercase() on every generated string.
private val TEXT_CHARS_225B = "abcXYZ019 .,;:!?()[]{}<>/-_=@#中文测试，。；：？！".toCharArray()

private fun randomString225b(r: Random, maxLen: Int): String {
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
            else -> sb.append(TEXT_CHARS_225B[r.nextInt(TEXT_CHARS_225B.size)])
        }
    }
    return sb.toString()
}

private fun randomCompletion225b(r: Random): LocalAiCompletion = when (r.nextInt(3)) {
    0 -> LocalAiCompletion.Text(randomString225b(r, 80))
    1 -> LocalAiCompletion.Tools(
        listOf(
            AgentToolCall(
                id = randomString225b(r, 8),
                name = randomString225b(r, 8),
                argumentsJson = "{}"
            )
        ),
        randomString225b(r, 80)
    )
    else -> LocalAiCompletion.Error(randomString225b(r, 40))
}

private val MODE_POOL_225B = arrayOf(
    null, "", "   ", "polish", "POLISH", " Shorten ", "shorten", "formal",
    "FORMAL", "gentle", "casual", "professional", "expand", "bullet",
    "translate", "TRANSLATE", "clarify", "shout", "summarize", "PolisH"
)

private val LANG_POOL_225B: Array<String?> = arrayOf(
    null, "", "   ", "English", " English ", "日本語", "Français", "中文"
)

class AgentTextCompletionFuzzTest {

    @Test
    fun randomCompleteText() = runBlocking {
        val r = Random(225401)
        repeat(300) {
            val provider = provider225b()
            val instruction = randomString225b(r, 200)
            val userContent = when (r.nextInt(6)) {
                0 -> ""
                1 -> "y".repeat(7999) + "\uD83D\uDE00"
                2 -> "y".repeat(8001)
                3 -> "y".repeat(9000)
                4 -> randomString225b(r, 9000)
                else -> randomString225b(r, 100)
            }
            val canned = randomCompletion225b(r)
            var capturedMessages: List<AgentChatMessage>? = null
            var capturedTools: List<Map<String, Any?>>? = null
            var deltaCalls = 0
            val delta: ((String) -> Unit) = { deltaCalls++ }
            val result = AgentTextCompletion.completeText(
                provider, instruction, userContent, delta
            ) { _, messages, tools, onDelta ->
                capturedMessages = messages
                capturedTools = tools
                onDelta?.invoke("d225")
                canned
            }
            assertEquals(
                listOf(
                    AgentChatMessage(role = "system", content = instruction),
                    AgentChatMessage(role = "user", content = take225b(userContent, 8000))
                ),
                capturedMessages
            )
            assertEquals(null, capturedTools)
            assertEquals(1, deltaCalls)
            assertResult225b(toResult225b(canned), result)
        }
    }

    @Test
    fun randomRewriteViaModel() = runBlocking {
        val r = Random(225402)
        repeat(300) {
            val provider = provider225b()
            val text = when (r.nextInt(6)) {
                0 -> ""
                1 -> "   "
                2 -> "\u00A0"
                3 -> randomString225b(r, 100)
                4 -> "y".repeat(9000)
                else -> randomString225b(r, 9000)
            }
            val mode = MODE_POOL_225B[r.nextInt(MODE_POOL_225B.size)]
            val lang = LANG_POOL_225B[r.nextInt(LANG_POOL_225B.size)]
            val args = mutableMapOf<String, String>()
            args["text"] = text
            if (mode != null) args["mode"] = mode
            if (lang != null) args["targetLanguage"] = lang
            val canned = randomCompletion225b(r)
            var calls = 0
            var capturedInstruction: String? = null
            var capturedUser: String? = null
            val result = AgentTextCompletion.rewriteViaModel(provider, args) { _, messages, _, _ ->
                calls++
                capturedInstruction = messages[0].content
                capturedUser = messages[1].content
                canned
            }
            if (isBlank225b(text)) {
                assertEquals(0, calls)
                assertEquals("Error: text required", result)
            } else {
                assertEquals(1, calls)
                val normMode = normalizeMode225b(mode)
                assertEquals(
                    rewriteBaseInstruction225b(normMode, lang),
                    capturedInstruction
                )
                assertEquals(take225b(text, 8000), capturedUser)
                val expected = when (canned) {
                    is LocalAiCompletion.Text -> trim225b(canned.content)
                    is LocalAiCompletion.Tools -> trim225b(canned.content)
                    is LocalAiCompletion.Error -> canned.message
                }
                assertEquals(expected, result)
            }
        }
    }

    @Test
    fun randomStyleHintDelegation() {
        val r = Random(225403)
        repeat(300) {
            val snapshot = Snapshot(
                enabled = r.nextBoolean(),
                preset = Preset.entries[r.nextInt(Preset.entries.size)],
                customNote = randomString225b(r, 60)
            )
            assertEquals(
                AiWritingStylePolicy.rewriteStyleHint(snapshot),
                AgentTextCompletion.styleHintFrom(snapshot)
            )
        }
    }

    @Test
    fun pinnedCompleteTextEdges() = runBlocking {
        val provider = provider225b()
        // User content cap is 8000 UTF-16 units: a surrogate pair straddles the cut.
        val split = "y".repeat(7999) + "\uD83D\uDE00"
        assertEquals(8001, split.length)
        var captured: List<AgentChatMessage>? = null
        AgentTextCompletion.completeText(provider, "i", split, null) { _, messages, _, _ ->
            captured = messages
            LocalAiCompletion.Text("ok")
        }
        assertEquals(8000, captured!![1].content.length)
        assertEquals(0xD83D, captured!![1].content[7999].code)
        // Empty instruction passes through untouched.
        var captured2: List<AgentChatMessage>? = null
        AgentTextCompletion.completeText(provider, "", "hi", null) { _, messages, _, _ ->
            captured2 = messages
            LocalAiCompletion.Text("  hi\u00A0 ")
        }.let { assertEquals("hi", it.getOrThrow()) }
        assertEquals("", captured2!![0].content)
        // Tools completion returns its content, trimmed the same way.
        val toolsResult = AgentTextCompletion.completeText(provider, "i", "u", null) { _, _, _, _ ->
            LocalAiCompletion.Tools(emptyList(), "\u00A0done ")
        }
        assertEquals("done", toolsResult.getOrThrow())
        // Error completion maps to a failure carrying the message verbatim.
        val errResult = AgentTextCompletion.completeText(provider, "i", "u", null) { _, _, _, _ ->
            LocalAiCompletion.Error("boom")
        }
        assertTrue(errResult.isFailure)
        assertEquals("boom", errResult.exceptionOrNull()?.message)
        val emptyErr = AgentTextCompletion.completeText(provider, "i", "u", null) { _, _, _, _ ->
            LocalAiCompletion.Error("")
        }
        assertTrue(emptyErr.isFailure)
        assertEquals("", emptyErr.exceptionOrNull()?.message)
        // Null onDelta reaches the fake as null.
        var seenNull = false
        AgentTextCompletion.completeText(provider, "i", "u", null) { _, _, _, onDelta ->
            seenNull = onDelta == null
            LocalAiCompletion.Text("x")
        }
        assertTrue(seenNull)
    }

    @Test
    fun pinnedRewriteEdges() = runBlocking {
        val provider = provider225b()
        // Blank text short-circuits: the fake is never called.
        var calls = 0
        val blank = AgentTextCompletion.rewriteViaModel(
            provider, mapOf("text" to "   ")
        ) { _, _, _, _ ->
            calls++
            LocalAiCompletion.Text("x")
        }
        assertEquals("Error: text required", blank)
        assertEquals(0, calls)
        val nbsp = AgentTextCompletion.rewriteViaModel(
            provider, mapOf("text" to "\u00A0")
        ) { _, _, _, _ ->
            calls++
            LocalAiCompletion.Text("x")
        }
        assertEquals("Error: text required", nbsp)
        assertEquals(0, calls)
        // Missing text key counts as blank too.
        val missing = AgentTextCompletion.rewriteViaModel(provider, emptyMap()) { _, _, _, _ ->
            calls++
            LocalAiCompletion.Text("x")
        }
        assertEquals("Error: text required", missing)
        assertEquals(0, calls)
        // Every mode pins its full instruction; unknown and null fall back to polish.
        val modes = mapOf(
            "shorten" to "改写下面的草稿：缩短，保留原意。只输出改写结果，不要解释。",
            "formal" to "改写下面的草稿：更正式礼貌。只输出改写结果，不要解释。",
            "gentle" to "改写下面的草稿：更温和。只输出改写结果，不要解释。",
            "casual" to "改写下面的草稿：更口语。只输出改写结果，不要解释。",
            "professional" to "改写下面的草稿：更专业商务。只输出改写结果，不要解释。",
            "expand" to "改写下面的草稿：稍加展开，不编造事实。只输出改写结果，不要解释。",
            "bullet" to "改写下面的草稿：改成简洁条目。只输出改写结果，不要解释。",
            "clarify" to "改写下面的草稿：更清楚，不改变立场。只输出改写结果，不要解释。",
            "translate" to "改写下面的草稿：翻译成 中文，只输出译文。只输出改写结果，不要解释。",
            "polish" to "改写下面的草稿：润色，保持原意和语气。只输出改写结果，不要解释。"
        )
        for ((mode, expected) in modes) {
            var captured: String? = null
            AgentTextCompletion.rewriteViaModel(
                provider, mapOf("text" to "hello", "mode" to mode)
            ) { _, messages, _, _ ->
                captured = messages[0].content
                LocalAiCompletion.Text("ok")
            }
            assertEquals(expected, captured)
        }
        // Translate with an explicit language, and with a blank one.
        var capturedLang: String? = null
        AgentTextCompletion.rewriteViaModel(
            provider,
            mapOf("text" to "hello", "mode" to "translate", "targetLanguage" to "English")
        ) { _, messages, _, _ ->
            capturedLang = messages[0].content
            LocalAiCompletion.Text("ok")
        }
        assertEquals(
            "改写下面的草稿：翻译成 English，只输出译文。只输出改写结果，不要解释。",
            capturedLang
        )
        var capturedBlankLang: String? = null
        AgentTextCompletion.rewriteViaModel(
            provider,
            mapOf("text" to "hello", "mode" to "translate", "targetLanguage" to "   ")
        ) { _, messages, _, _ ->
            capturedBlankLang = messages[0].content
            LocalAiCompletion.Text("ok")
        }
        assertEquals(
            "改写下面的草稿：翻译成 中文，只输出译文。只输出改写结果，不要解释。",
            capturedBlankLang
        )
        // Unknown mode and missing mode both fall back to polish.
        var capturedUnknown: String? = null
        AgentTextCompletion.rewriteViaModel(
            provider, mapOf("text" to "hello", "mode" to "shout")
        ) { _, messages, _, _ ->
            capturedUnknown = messages[0].content
            LocalAiCompletion.Text("ok")
        }
        assertEquals(modes["polish"], capturedUnknown)
        // A failing completion surfaces its message; an empty one surfaces "".
        val failed = AgentTextCompletion.rewriteViaModel(
            provider, mapOf("text" to "hello")
        ) { _, _, _, _ -> LocalAiCompletion.Error("model down") }
        assertEquals("model down", failed)
        val failedEmpty = AgentTextCompletion.rewriteViaModel(
            provider, mapOf("text" to "hello")
        ) { _, _, _, _ -> LocalAiCompletion.Error("") }
        assertEquals("", failedEmpty)
        // A text completion is trimmed before it is returned.
        val trimmed = AgentTextCompletion.rewriteViaModel(
            provider, mapOf("text" to "hello")
        ) { _, _, _, _ -> LocalAiCompletion.Text("  done\u00A0 ") }
        assertEquals("done", trimmed)
        assertFalse(trimmed.contains(" "))
    }
}
