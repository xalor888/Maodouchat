// Fuzz / random-oracle tests for LocalAiResponsesParse (checklist line 931, 226th block).
// Test-only, zero production changes.
package com.maodouchat.domain.messaging

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// ---------- JSON model ----------

// 与 LocalAiAnthropicParseFuzzTest 同构的私有值模型；接口改名 J226R——
// 同包两文件各声明 private 顶层类型 J226 照样报 Redeclaration（CI 实测）。
// 输入对象只含 0–1 个键：org.json 的 JSONObject.toString 对多键顺序是 HashMap 序，
// 手写 oracle 不猜它；单键情形下逐字可定。
private sealed interface J226R {
    data object Missing : J226R
    data object Null : J226R
    data class Str(val v: String) : J226R
    data class Num(val v: Long) : J226R
    data class Bool(val v: Boolean) : J226R
    data class Obj(val entries: List<Pair<String, J226R>>) : J226R
    data class Arr(val items: List<J226R>) : J226R
}

private fun J226R.toJsonValue(): Any? = when (this) {
    J226R.Missing -> null
    J226R.Null -> JSONObject.NULL
    is J226R.Str -> v
    is J226R.Num -> v
    is J226R.Bool -> v
    is J226R.Obj -> JSONObject().apply { entries.forEach { (k, v) -> put(k, v.toJsonValue()) } }
    is J226R.Arr -> JSONArray().apply { items.forEach { put(it.toJsonValue()) } }
}

private fun field226(obj: J226R.Obj, key: String): J226R =
    obj.entries.firstOrNull { it.first == key }?.second ?: J226R.Missing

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

private fun orgJsonStringify226(v: J226R): String = when (v) {
    J226R.Missing -> ""
    J226R.Null -> "null"
    is J226R.Str -> orgJsonQuote226(v.v)
    is J226R.Num -> v.v.toString()
    is J226R.Bool -> v.v.toString()
    is J226R.Obj -> "{" + v.entries.joinToString(",") { (k, x) -> orgJsonQuote226(k) + ":" + orgJsonStringify226(x) } + "}"
    is J226R.Arr -> "[" + v.items.joinToString(",") { orgJsonStringify226(it) } + "]"
}

// org.json 的 optString：缺键/JSON null 回 ""，对象与数组走 toString，其余走 toString。
private fun optString226(v: J226R): String = when (v) {
    J226R.Missing, J226R.Null -> ""
    is J226R.Str -> v.v
    is J226R.Num -> v.v.toString()
    is J226R.Bool -> v.v.toString()
    is J226R.Obj, is J226R.Arr -> orgJsonStringify226(v)
}

private const val PLACEHOLDER_ID_226 = "call_<UUID>"

// ---------- oracle ----------

private fun oracleResponses226(output: J226R, outputText: J226R): LocalAiCompletion {
    val items = if (output is J226R.Arr) output.items else emptyList()
    val calls = mutableListOf<AgentToolCall>()
    val text = StringBuilder()
    for (item in items) {
        if (item !is J226R.Obj) continue
        when (optString226(field226(item, "type"))) {
            "function_call", "tool_call" -> {
                val fn = field226(item, "function")
                val fnObj = if (fn is J226R.Obj) fn else null
                val argsRaw = optString226(field226(item, "arguments"))
                val args = if (argsRaw.isBlank()) {
                    optString226(fnObj?.let { field226(it, "arguments") } ?: J226R.Missing)
                } else {
                    argsRaw
                }
                val nameRaw = optString226(field226(item, "name"))
                val name = if (nameRaw.isBlank()) {
                    optString226(fnObj?.let { field226(it, "name") } ?: J226R.Missing)
                } else {
                    nameRaw
                }
                if (name.isNotBlank()) {
                    val idRaw = optString226(field226(item, "call_id"))
                        .ifBlank { optString226(field226(item, "id")) }
                    calls += AgentToolCall(
                        id = if (idRaw.isBlank()) PLACEHOLDER_ID_226 else idRaw,
                        name = name,
                        argumentsJson = args.ifBlank { "{}" },
                    )
                }
            }
            "message" -> {
                val content = field226(item, "content")
                val parts = if (content is J226R.Arr) content.items else emptyList()
                for (part in parts) {
                    if (part !is J226R.Obj) continue
                    if (optString226(field226(part, "type")) in setOf("output_text", "text")) {
                        text.append(optString226(field226(part, "text")))
                    }
                }
            }
        }
    }
    if (text.isBlank()) text.append(optString226(outputText))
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

private fun randomScalar226(r: Random): J226R = when (r.nextInt(6)) {
    0 -> J226R.Str(randomText226(r))
    1 -> J226R.Num(r.nextLong(-1_000_000L, 1_000_000L))
    2 -> J226R.Bool(r.nextBoolean())
    3 -> J226R.Null
    4 -> J226R.Str("")
    else -> J226R.Str(randomText226(r, 4))
}

// arguments：缺键、字符串、单键对象、数字、布尔、JSON null。
private fun randomArgs226(r: Random): J226R = when (r.nextInt(7)) {
    0 -> J226R.Missing
    1 -> J226R.Str(randomText226(r))
    2 -> J226R.Obj(listOf("q" to randomScalar226(r)))
    3 -> J226R.Num(r.nextLong(-1_000L, 1_000L))
    4 -> J226R.Bool(r.nextBoolean())
    5 -> J226R.Null
    else -> J226R.Str("")
}

private fun randomFnObject226(r: Random): J226R {
    if (r.nextInt(3) == 0) return J226R.Missing
    val entries = mutableListOf<Pair<String, J226R>>()
    if (r.nextBoolean()) entries += "name" to randomScalar226(r)
    if (r.nextBoolean()) entries += "arguments" to randomArgs226(r)
    return J226R.Obj(entries)
}

private fun randomId226(r: Random): J226R = when (r.nextInt(8)) {
    0 -> J226R.Missing
    1 -> J226R.Str("call_${r.nextInt(10000)}")
    2 -> J226R.Str("")
    3 -> J226R.Str("   ")
    4 -> J226R.Str("\u00A0")
    5 -> J226R.Null
    6 -> J226R.Num(r.nextLong(0, 1000L))
    else -> J226R.Str("id_${r.nextInt(100)}")
}

private fun randomCallItem226(r: Random): J226R.Obj {
    val entries = mutableListOf<Pair<String, J226R>>()
    entries += "type" to J226R.Str(if (r.nextInt(4) == 0) "tool_call" else "function_call")
    if (r.nextInt(5) != 0) entries += "call_id" to randomId226(r)
    if (r.nextInt(5) != 0) entries += "id" to randomId226(r)
    if (r.nextInt(4) != 0) entries += "name" to randomScalar226(r)
    if (r.nextInt(4) != 0) entries += "arguments" to randomArgs226(r)
    val fn = randomFnObject226(r)
    if (fn != J226R.Missing) entries += "function" to fn
    return J226R.Obj(entries)
}

private fun randomMessageItem226(r: Random): J226R.Obj {
    val parts = List(r.nextInt(0, 4)) {
        when (r.nextInt(10)) {
            in 0..5 -> J226R.Obj(
                listOf(
                    "type" to J226R.Str(if (r.nextBoolean()) "output_text" else "text"),
                    "text" to randomScalar226(r),
                ),
            )
            6 -> J226R.Obj(listOf("type" to J226R.Str("reasoning"), "text" to randomScalar226(r)))
            7 -> J226R.Obj(listOf("type" to J226R.Str("output_text")))
            8 -> J226R.Str(randomText226(r))
            else -> J226R.Null
        }
    }
    return J226R.Obj(listOf("type" to J226R.Str("message"), "content" to J226R.Arr(parts)))
}

private fun randomItem226(r: Random): J226R = when (r.nextInt(10)) {
    in 0..3 -> randomCallItem226(r)
    in 4..7 -> randomMessageItem226(r)
    8 -> J226R.Obj(listOf("type" to J226R.Str(listOf("reasoning", "output_text", "", "MESSAGE")[r.nextInt(4)])))
    else -> when (r.nextInt(4)) {
        0 -> J226R.Str(randomText226(r))
        1 -> J226R.Num(r.nextLong(-100L, 100L))
        2 -> J226R.Null
        else -> J226R.Arr(emptyList())
    }
}

private fun buildPayload226(output: J226R, outputText: J226R, r: Random): String {
    val root = JSONObject()
    root.put("output", output.toJsonValue())
    if (outputText != J226R.Missing) root.put("output_text", outputText.toJsonValue())
    repeat(r.nextInt(0, 3)) {
        root.put("extra_${r.nextInt(10000)}", randomScalar226(r).toJsonValue())
    }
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

class LocalAiResponsesParseFuzzTest {

    @Test
    fun randomPayloads() {
        val r = Random(226303)
        repeat(300) { i ->
            val items = List(r.nextInt(0, 6)) { randomItem226(r) }
            val output = J226R.Arr(items)
            val outputText = when (r.nextInt(5)) {
                0 -> J226R.Missing
                1 -> J226R.Str(randomText226(r))
                2 -> J226R.Str("")
                3 -> J226R.Str("   ")
                else -> randomScalar226(r)
            }
            val payload = buildPayload226(output, outputText, r)
            assertCompletion226(
                oracleResponses226(output, outputText),
                LocalAiResponsesParse.parseResponses(payload),
            )
        }
    }

    @Test
    fun boundaryCases() {
        // output 缺键/错型：optJSONArray 回空数组；output_text 回落。
        assertCompletion226(
            LocalAiCompletion.Text("hello"),
            LocalAiResponsesParse.parseResponses(
                JSONObject().put("output_text", "hello").toString(),
            ),
        )
        assertCompletion226(
            LocalAiCompletion.Text(""),
            LocalAiResponsesParse.parseResponses(
                JSONObject().put("output", "not-array").put("output_text", "").toString(),
            ),
        )
        // 文本空白时才回落：已有文本则 output_text 不追加。
        val withText = JSONObject().put(
            "output",
            JSONArray().put(
                JSONObject().put("type", "message")
                    .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "got"))),
            ),
        ).put("output_text", "fallback")
        assertCompletion226(
            LocalAiCompletion.Text("got"),
            LocalAiResponsesParse.parseResponses(withText.toString()),
        )
        // 文本只有空白字符时回落（Kotlin isBlank）。
        val blankText = JSONObject().put(
            "output",
            JSONArray().put(
                JSONObject().put("type", "message")
                    .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "  "))),
            ),
        ).put("output_text", "fallback")
        assertCompletion226(
            LocalAiCompletion.Text("  fallback"),
            LocalAiResponsesParse.parseResponses(blankText.toString()),
        )
        // name 为空且无嵌套 function：跳过该调用。
        val noName = JSONObject().put(
            "output",
            JSONArray().put(JSONObject().put("type", "function_call").put("call_id", "c1")),
        )
        assertCompletion226(
            LocalAiCompletion.Text(""),
            LocalAiResponsesParse.parseResponses(noName.toString()),
        )
        // 顶层 name 为空时取嵌套 function 的 name 与 arguments。
        val nested = JSONObject().put(
            "output",
            JSONArray().put(
                JSONObject().put("type", "function_call").put("call_id", "c1").put("name", "")
                    .put("function", JSONObject().put("name", "nested_fn").put("arguments", "{\"a\":1}")),
            ),
        )
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("c1", "nested_fn", "{\"a\":1}")), ""),
            LocalAiResponsesParse.parseResponses(nested.toString()),
        )
        // arguments 是对象：走 toString；是 JSON null：回落嵌套，嵌套也没有则 "{}"。
        val objArgs = JSONObject().put(
            "output",
            JSONArray().put(
                JSONObject().put("type", "tool_call").put("call_id", "c2").put("name", "f")
                    .put("arguments", JSONObject().put("q", "v")),
            ),
        )
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("c2", "f", "{\"q\":\"v\"}")), ""),
            LocalAiResponsesParse.parseResponses(objArgs.toString()),
        )
        val nullArgs = JSONObject().put(
            "output",
            JSONArray().put(
                JSONObject().put("type", "function_call").put("call_id", "c3").put("name", "f")
                    .put("arguments", JSONObject.NULL),
            ),
        )
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("c3", "f", "{}")), ""),
            LocalAiResponsesParse.parseResponses(nullArgs.toString()),
        )
        // call_id 优先于 id；两者都空则补 call_ 前缀。
        val bothIds = JSONObject().put(
            "output",
            JSONArray().put(
                JSONObject().put("type", "function_call").put("call_id", "outer").put("id", "inner")
                    .put("name", "f").put("arguments", ""),
            ),
        )
        assertCompletion226(
            LocalAiCompletion.Tools(listOf(AgentToolCall("outer", "f", "{}")), ""),
            LocalAiResponsesParse.parseResponses(bothIds.toString()),
        )
        val noIds = JSONObject().put(
            "output",
            JSONArray().put(
                JSONObject().put("type", "function_call").put("name", "f").put("arguments", ""),
            ),
        )
        val noIdsResult = LocalAiResponsesParse.parseResponses(noIds.toString())
        assertTrue(noIdsResult is LocalAiCompletion.Tools, "无 id 应仍出 Tools，实际 $noIdsResult")
        val noIdCall = (noIdsResult as LocalAiCompletion.Tools).calls.single()
        assertTrue(noIdCall.id.startsWith("call_") && noIdCall.id.length == 41, "无 id 应补前缀，实际 ${noIdCall.id}")
        // message 里 type 大小写敏感；非对象 part 跳过。
        val msgMixed = JSONObject().put(
            "output",
            JSONArray().put(
                JSONObject().put("type", "message").put(
                    "content",
                    JSONArray()
                        .put(JSONObject().put("type", "OUTPUT_TEXT").put("text", "no"))
                        .put("stray")
                        .put(JSONObject().put("type", "output_text").put("text", "yes")),
                ),
            ),
        )
        assertCompletion226(
            LocalAiCompletion.Text("yes"),
            LocalAiResponsesParse.parseResponses(msgMixed.toString()),
        )
    }

    @Test
    fun pinnedInvalidPayloads() {
        val invalid = listOf("", "{oops", "[1,2]", "null", "123", "\"x\"", "{", "{\"output\":}")
        for (payload in invalid) {
            assertCompletion226(
                LocalAiCompletion.Error("模型返回不是 JSON"),
                LocalAiResponsesParse.parseResponses(payload),
            )
        }
    }

    @Test
    fun pinnedCases() {
        // function_call + message 混合：调用与文本各归其位。
        val payload = JSONObject().put(
            "output",
            JSONArray()
                .put(
                    JSONObject().put("type", "function_call").put("call_id", "call_1").put("name", "search")
                        .put("arguments", "{\"q\":\"kotlin\"}"),
                )
                .put(
                    JSONObject().put("type", "message").put(
                        "content",
                        JSONArray()
                            .put(JSONObject().put("type", "output_text").put("text", "answer "))
                            .put(JSONObject().put("type", "text").put("text", "done")),
                    ),
                ),
        ).put("output_text", "unused")
        assertCompletion226(
            LocalAiCompletion.Tools(
                listOf(AgentToolCall("call_1", "search", "{\"q\":\"kotlin\"}")),
                "answer done",
            ),
            LocalAiResponsesParse.parseResponses(payload.toString()),
        )
        // 只有 output_text 回落：无 output 项时回落值即全文。
        val fallbackOnly = JSONObject().put("output", JSONArray()).put("output_text", "only-fallback")
        assertCompletion226(
            LocalAiCompletion.Text("only-fallback"),
            LocalAiResponsesParse.parseResponses(fallbackOnly.toString()),
        )
        // output_text 是数字：optString 走 toString。
        val numFallback = JSONObject().put("output", JSONArray()).put("output_text", 42)
        assertCompletion226(
            LocalAiCompletion.Text("42"),
            LocalAiResponsesParse.parseResponses(numFallback.toString()),
        )
    }
}
