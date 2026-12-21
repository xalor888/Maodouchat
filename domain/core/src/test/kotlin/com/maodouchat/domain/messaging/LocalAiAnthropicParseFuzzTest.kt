// Fuzz / random-oracle tests for LocalAiAnthropicParse (checklist line 931, 226th block).
// Test-only, zero production changes.
package com.maodouchat.domain.messaging

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// ---------- JSON model ----------

// 生成器先建“值模型”，oracle 直接按模型算期望；生产侧走 payload 字符串解析。
// 输入对象只含 0–1 个键：org.json 的 JSONObject.toString 对多键顺序是 HashMap 序，
// 手写 oracle 不猜它；单键情形下逐字可定。
private sealed interface J226 {
    data object Missing : J226
    data object Null : J226
    data class Str(val v: String) : J226
    data class Num(val v: Long) : J226
    data class Bool(val v: Boolean) : J226
    data class Obj(val entries: List<Pair<String, J226>>) : J226
    data class Arr(val items: List<J226>) : J226
}

private fun J226.toJsonValue(): Any? = when (this) {
    J226.Missing -> null
    J226.Null -> JSONObject.NULL
    is J226.Str -> v
    is J226.Num -> v
    is J226.Bool -> v
    is J226.Obj -> JSONObject().apply { entries.forEach { (k, v) -> put(k, v.toJsonValue()) } }
    is J226.Arr -> JSONArray().apply { items.forEach { put(it.toJsonValue()) } }
}

private fun field226(obj: J226.Obj, key: String): J226 =
    obj.entries.firstOrNull { it.first == key }?.second ?: J226.Missing

// org.json 20240303 的 JSONObject.quote：转义 " \，/ 只在前一字符是 < 时转义，
// 控制符与 0x80..0x9F、0x2000..0x20FF 走小写 \uXXXX，其余原样。
private fun orgJsonQuote226(s: String): String {
    val sb = StringBuilder().append('"')
    var prev = '\u0000'
    for (c in s) {
        when (c) {
            '"', '\\' -> sb.append('\\').append(c)
            '/' -> {
                if (prev == '<') sb.append('\\')
                sb.append(c)
            }
            '\b' -> sb.append("\\b")
            '\t' -> sb.append("\\t")
            '\n' -> sb.append("\\n")
            '\u000C' -> sb.append("\\f")
            '\r' -> sb.append("\\r")
            else -> {
                val code = c.code
                if (code < 0x20 || code in 0x80..0x9F || code in 0x2000..0x20FF) {
                    sb.append("\\u").append(code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(c)
                }
            }
        }
        prev = c
    }
    return sb.append('"').toString()
}

private fun orgJsonStringify226(v: J226): String = when (v) {
    J226.Missing -> ""
    J226.Null -> "null"
    is J226.Str -> orgJsonQuote226(v.v)
    is J226.Num -> v.v.toString()
    is J226.Bool -> v.v.toString()
    is J226.Obj -> "{" + v.entries.joinToString(",") { (k, x) -> orgJsonQuote226(k) + ":" + orgJsonStringify226(x) } + "}"
    is J226.Arr -> "[" + v.items.joinToString(",") { orgJsonStringify226(it) } + "]"
}

// org.json 的 optString：缺键/JSON null 回 ""，对象与数组走 toString，其余走 toString。
private fun optString226(v: J226): String = when (v) {
    J226.Missing, J226.Null -> ""
    is J226.Str -> v.v
    is J226.Num -> v.v.toString()
    is J226.Bool -> v.v.toString()
    is J226.Obj, is J226.Arr -> orgJsonStringify226(v)
}

private const val PLACEHOLDER_ID_226 = "call_<UUID>"

// ---------- oracle ----------

private fun oracleAnthropic226(content: J226): LocalAiCompletion {
    val items = if (content is J226.Arr) content.items else emptyList()
    val calls = mutableListOf<AgentToolCall>()
    val text = StringBuilder()
    for (item in items) {
        if (item !is J226.Obj) continue
        when (optString226(field226(item, "type"))) {
            "text" -> text.append(optString226(field226(item, "text")))
            "tool_use" -> {
                val input = field226(item, "input")
                val idRaw = optString226(field226(item, "id"))
                calls += AgentToolCall(
                    id = if (idRaw.isBlank()) PLACEHOLDER_ID_226 else idRaw,
                    name = optString226(field226(item, "name")),
                    // input 走 opt() + toString()，不是 optString：JSON null 回 "null" 而非 ""。
                    argumentsJson = when (input) {
                        J226.Missing -> "{}"
                        is J226.Obj -> orgJsonStringify226(input)
                        J226.Null -> "null"
                        else -> optString226(input)
                    },
                )
            }
        }
    }
    if (calls.isNotEmpty()) return LocalAiCompletion.Tools(calls, text.toString())
    return LocalAiCompletion.Text(text.toString())
}

// ---------- generators ----------

private const val TEXT_ALPHABET_226 = "abcXYZ019 .,;:!?-_()[]'\"/\\@#%&=+*~é中"

private fun randomText226(r: Random, maxLen: Int = 16): String {
    val len = r.nextInt(0, maxLen + 1)
    return buildString {
        repeat(len) {
            when (r.nextInt(20)) {
                0 -> append('\n')
                1 -> append('\t')
                2 -> append("\uD83C\uDF89")
                else -> append(TEXT_ALPHABET_226[r.nextInt(TEXT_ALPHABET_226.length)])
            }
        }
    }
}

private fun randomScalar226(r: Random): J226 = when (r.nextInt(6)) {
    0 -> J226.Str(randomText226(r))
    1 -> J226.Num(r.nextLong(-1_000_000L, 1_000_000L))
    2 -> J226.Bool(r.nextBoolean())
    3 -> J226.Null
    4 -> J226.Str("")
    else -> J226.Str(randomText226(r, 4))
}

// tool_use 的 input：缺键、单键对象、标量、JSON null、标量数组。
private fun randomInput226(r: Random): J226 = when (r.nextInt(7)) {
    0 -> J226.Missing
    1 -> J226.Obj(listOf("q" to randomScalar226(r)))
    2 -> J226.Str(randomText226(r))
    3 -> J226.Num(r.nextLong(-1_000L, 1_000L))
    4 -> J226.Bool(r.nextBoolean())
    5 -> J226.Null
    else -> J226.Arr(List(r.nextInt(0, 4)) { randomScalar226(r) })
}

private fun randomId226(r: Random): J226 = when (r.nextInt(7)) {
    0 -> J226.Missing
    1 -> J226.Str("call_${r.nextInt(10000)}")
    2 -> J226.Str("")
    3 -> J226.Str("   ")
    4 -> J226.Str("\u00A0")
    5 -> J226.Null
    else -> J226.Num(r.nextLong(0, 1000L))
}

private fun randomBlock226(r: Random): J226 = when (r.nextInt(10)) {
    in 0..4 -> J226.Obj(listOf("type" to J226.Str("text"), "text" to randomScalar226(r)))
    in 5..7 -> J226.Obj(
        listOf(
            "type" to J226.Str("tool_use"),
            "id" to randomId226(r),
            "name" to randomScalar226(r),
            "input" to randomInput226(r),
        ).filter { (_, v) -> v != J226.Missing },
    )
    8 -> J226.Obj(listOf("type" to J226.Str(listOf("image", "thinking", "", "TEXT", "tool")[r.nextInt(5)])))
    else -> when (r.nextInt(4)) {
        0 -> J226.Str(randomText226(r))
        1 -> J226.Num(r.nextLong(-100L, 100L))
        2 -> J226.Null
        else -> J226.Arr(emptyList())
    }
}

private fun randomUnknownField226(r: Random): Pair<String, J226> =
    "extra_${r.nextInt(10000)}" to randomScalar226(r)

private fun buildPayload226(content: J226, r: Random): String {
    val root = JSONObject()
    root.put("content", content.toJsonValue())
    repeat(r.nextInt(0, 3)) { val (k, v) = randomUnknownField226(r); root.put(k, v.toJsonValue()) }
    return root.toString()
}

// ---------- comparison ----------

private fun assertCompletion226(expected: LocalAiCompletion, actual: LocalAiCompletion) {
    when (expected) {
        is LocalAiCompletion.Text -> {
            assertTrue(actual is LocalAiCompletion.Text, "期望 Text，实际 $actual")
            assertEquals(expected.content, (actual as LocalAiCompletion.Text).content)
        }
        is LocalAiCompletion.Tools -> {
            assertTrue(actual is LocalAiCompletion.Tools, "期望 Tools，实际 $actual")
            val a = actual as LocalAiCompletion.Tools
            assertEquals(expected.content, a.content, "Tools 的文本内容不一致")
            assertEquals(expected.calls.size, a.calls.size, "调用数不一致：期望 ${expected.calls}，实际 ${a.calls}")
            expected.calls.zip(a.calls).forEachIndexed { idx, (e, c) ->
                if (e.id == PLACEHOLDER_ID_226) {
                    assertTrue(c.id.startsWith("call_"), "调用 #$idx：空 id 应补 call_ 前缀，实际 ${c.id}")
                    assertEquals(41, c.id.length, "调用 #$idx：补全 id 应为 call_ + 36 位 UUID，实际 ${c.id}")
                } else {
                    assertEquals(e.id, c.id, "调用 #$idx id 不一致")
                }
                assertEquals(e.name, c.name, "调用 #$idx name 不一致")
                assertEquals(e.argumentsJson, c.argumentsJson, "调用 #$idx argumentsJson 不一致")
            }
        }
        is LocalAiCompletion.Error -> {
            assertTrue(actual is LocalAiCompletion.Error, "期望 Error，实际 $actual")
            assertEquals(expected.message, (actual as LocalAiCompletion.Error).message)
        }
    }
}

// ---------- tests ----------

class LocalAiAnthropicParseFuzzTest {

    @Test
    fun randomPayloads() {
        val r = Random(226302)
        repeat(300) { i ->
            val blocks = List(r.nextInt(0, 6)) { randomBlock226(r) }
            val content = J226.Arr(blocks)
            val payload = buildPayload226(content, r)
            assertCompletion226(
                oracleAnthropic226(content),
                LocalAiAnthropicParse.parseAnthropic(payload),
            )
        }
    }

    @Test
    fun boundaryCases() {
        // content 缺键/错型：optJSONArray 回空数组，正文为空。
        assertCompletion226(
            LocalAiCompletion.Text(""),
            LocalAiAnthropicParse.parseAnthropic(JSONObject().put("other", 1).toString()),
        )
        assertCompletion226(
            LocalAiCompletion.Text(""),
            LocalAiAnthropicParse.parseAnthropic(JSONObject().put("content", "not-array").toString()),
        )
        assertCompletion226(
            LocalAiCompletion.Text(""),
            LocalAiAnthropicParse.parseAnthropic(JSONObject().put("content", 42).toString()),
        )
        assertCompletion226(
            LocalAiCompletion.Text(""),
            LocalAiAnthropicParse.parseAnthropic(JSONObject().put("content", JSONArray()).toString()),
        )
        // text 块缺 text 键：optString 回 ""，不追加。
        assertCompletion226(
            LocalAiCompletion.Text(""),
            LocalAiAnthropicParse.parseAnthropic(
                JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text"))).toString(),
            ),
        )
        // text 值是数字：optString 走 toString。
        assertCompletion226(
            LocalAiCompletion.Text("42"),
            LocalAiAnthropicParse.parseAnthropic(
                JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", 42))).toString(),
            ),
        )
        // tool_use 缺 input：argumentsJson 回 "{}"；input 是 JSON null：回 "null"。
        val noInput = JSONObject().put("type", "tool_use").put("id", "c1").put("name", "search")
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("c1", "search", "{}")), ""),
            LocalAiAnthropicParse.parseAnthropic(JSONObject().put("content", JSONArray().put(noInput)).toString()),
        )
        val nullInput = JSONObject().put("type", "tool_use").put("id", "c1").put("name", "search")
            .put("input", JSONObject.NULL)
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("c1", "search", "null")), ""),
            LocalAiAnthropicParse.parseAnthropic(JSONObject().put("content", JSONArray().put(nullInput)).toString()),
        )
        // input 是布尔/数字：走 toString。
        val boolInput = JSONObject().put("type", "tool_use").put("id", "c1").put("name", "search").put("input", true)
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("c1", "search", "true")), ""),
            LocalAiAnthropicParse.parseAnthropic(JSONObject().put("content", JSONArray().put(boolInput)).toString()),
        )
        // id 是 NBSP：Kotlin 空白，补 call_ 前缀；id 是 NEL：非空白，原样保留。
        val nbspId = JSONObject().put("type", "tool_use").put("id", "\u00A0").put("name", "n")
            .put("input", JSONObject().put("q", "x"))
        val nbspResult = LocalAiAnthropicParse.parseAnthropic(
            JSONObject().put("content", JSONArray().put(nbspId)).toString(),
        )
        assertTrue(nbspResult is LocalAiCompletion.Tools, "NBSP id 应仍出 Tools，实际 $nbspResult")
        val nbspCall = (nbspResult as LocalAiCompletion.Tools).calls.single()
        assertTrue(nbspCall.id.startsWith("call_") && nbspCall.id.length == 41, "NBSP id 应补前缀，实际 ${nbspCall.id}")
        assertEquals("{\"q\":\"x\"}", nbspCall.argumentsJson)
        val nelId = JSONObject().put("type", "tool_use").put("id", "\u0085").put("name", "n")
            .put("input", JSONObject().put("q", "x"))
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("\u0085", "n", "{\"q\":\"x\"}")), ""),
            LocalAiAnthropicParse.parseAnthropic(JSONObject().put("content", JSONArray().put(nelId)).toString()),
        )
        // 非对象块直接跳过；type 大小写敏感，"TEXT" 不认。
        val mixed = JSONArray()
            .put("stray")
            .put(JSONObject().put("type", "TEXT").put("text", "no"))
            .put(JSONObject.NULL)
            .put(JSONObject().put("type", "text").put("text", "yes"))
        assertCompletion226(
            LocalAiCompletion.Text("yes"),
            LocalAiAnthropicParse.parseAnthropic(JSONObject().put("content", mixed).toString()),
        )
    }

    @Test
    fun pinnedInvalidPayloads() {
        val invalid = listOf("", "{oops", "[1,2]", "null", "123", "\"x\"", "{", "{\"content\":}")
        for (payload in invalid) {
            assertCompletion226(
                LocalAiCompletion.Error("模型返回不是 JSON"),
                LocalAiAnthropicParse.parseAnthropic(payload),
            )
        }
    }

    @Test
    fun pinnedCases() {
        // 文本与工具调用混合：文本按序拼接，调用单键对象 input 逐字还原。
        val payload = JSONObject().put(
            "content",
            JSONArray()
                .put(JSONObject().put("type", "text").put("text", "hi "))
                .put(
                    JSONObject().put("type", "tool_use").put("id", "call_1").put("name", "search")
                        .put("input", JSONObject().put("q", "kotlin")),
                )
                .put(JSONObject().put("type", "text").put("text", "there")),
        ).toString()
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("call_1", "search", "{\"q\":\"kotlin\"}")), "hi there"),
            LocalAiAnthropicParse.parseAnthropic(payload),
        )
        // 只有工具调用：正文为空串。
        val toolsOnly = JSONObject().put(
            "content",
            JSONArray().put(
                JSONObject().put("type", "tool_use").put("id", "c9").put("name", "calc").put("input", 7),
            ),
        ).toString()
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("c9", "calc", "7")), ""),
            LocalAiAnthropicParse.parseAnthropic(toolsOnly),
        )
        // 转义钉住：input 字符串里的引号、反斜杠、换行与 < 后斜杠按 org.json quote 还原。
        val escaped = JSONObject().put(
            "content",
            JSONArray().put(
                JSONObject().put("type", "tool_use").put("id", "c2").put("name", "n")
                    .put("input", JSONObject().put("q", "a\"b\\c\nd</e")),
            ),
        ).toString()
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("c2", "n", "{\"q\":\"a\\\"b\\\\c\\nd<\\/e\"}")), ""),
            LocalAiAnthropicParse.parseAnthropic(escaped),
        )
        // 控制符钉住：\u0001 走 \u0001 转义。
        val control = JSONObject().put(
            "content",
            JSONArray().put(
                JSONObject().put("type", "tool_use").put("id", "c3").put("name", "n")
                    .put("input", JSONObject().put("q", "a\u0001b")),
            ),
        ).toString()
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("c3", "n", "{\"q\":\"a\\u0001b\"}")), ""),
            LocalAiAnthropicParse.parseAnthropic(control),
        )
    }
}
