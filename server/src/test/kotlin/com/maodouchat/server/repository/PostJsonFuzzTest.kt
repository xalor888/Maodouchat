package com.maodouchat.server.repository

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * fuzz 240：PostJson.decodeImageUrls 的严格字符串数组解析。
 * oracle 是手写严格解析器：非法 JSON、非数组、尾部内容一律判空。
 */
class PostJsonFuzzTest {

    private fun parseStringArrayOracle240(input: String): List<String>? {
        var i = 0
        fun skipWs() {
            while (i < input.length && input[i] in " \t\n\r") i++
        }
        fun parseString(): String? {
            if (i >= input.length || input[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < input.length) {
                val c = input[i]
                when {
                    c == '"' -> {
                        i++
                        return sb.toString()
                    }
                    c == '\\' -> {
                        if (i + 1 >= input.length) return null
                        when (val e = input[i + 1]) {
                            '"', '\\', '/' -> {
                                sb.append(e)
                                i += 2
                            }
                            'b' -> {
                                sb.append('\b')
                                i += 2
                            }
                            'f' -> {
                                sb.append('\u000C')
                                i += 2
                            }
                            'n' -> {
                                sb.append('\n')
                                i += 2
                            }
                            'r' -> {
                                sb.append('\r')
                                i += 2
                            }
                            't' -> {
                                sb.append('\t')
                                i += 2
                            }
                            'u' -> {
                                if (i + 5 >= input.length) return null
                                val hex = input.substring(i + 2, i + 6)
                                val code = hex.toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                i += 6
                            }
                            else -> return null
                        }
                    }
                    // kotlinx 接受字符串内的字面控制字符（实测 \n \t \r \u0001 均通过），只认引号与转义。
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            return null
        }
        skipWs()
        if (i >= input.length || input[i] != '[') return null
        i++
        val out = mutableListOf<String>()
        skipWs()
        if (i < input.length && input[i] == ']') {
            i++
            skipWs()
            return if (i == input.length) out else null
        }
        while (true) {
            skipWs()
            val s = parseString() ?: return null
            out.add(s)
            skipWs()
            if (i >= input.length) return null
            when (input[i]) {
                ',' -> i++
                ']' -> {
                    i++
                    skipWs()
                    return if (i == input.length) out else null
                }
                else -> return null
            }
        }
    }

    private fun encodeJsonString240(s: String): String {
        val sb = StringBuilder()
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun randomString240(r: Random): String {
        val alphabet = "abcXYZ019 _-./:?=+@#%~'\"\\\u00e9\u4e2d\u6587\ud83d\ude00"
        val len = r.nextInt(0, 12)
        return buildString { repeat(len) { append(alphabet[r.nextInt(alphabet.length)]) } }
    }

    @Test
    fun randomJsonStringsMatchOracle() {
        val r = Random(240301)
        repeat(400) {
            val input: String = when (r.nextInt(10)) {
                0, 1, 2 -> {
                    val items = List(r.nextInt(0, 6)) { randomString240(r) }
                    "[" + items.joinToString(",") { encodeJsonString240(it) } + "]"
                }
                3, 4 -> {
                    val items = List(r.nextInt(0, 4)) { randomString240(r) }
                    var json = "[" + items.joinToString(", ") { encodeJsonString240(it) } + "]"
                    repeat(r.nextInt(1, 3)) {
                        val pos = r.nextInt(json.length + 1)
                        val alphabet = "abc\",[]{}:012 \\n\u00e9"
                        when (r.nextInt(3)) {
                            0 -> json = json.removeRange(pos.coerceAtMost(json.length - 1), pos.coerceAtMost(json.length - 1) + 1)
                            1 -> json = json.substring(0, pos) + alphabet[r.nextInt(alphabet.length)] + json.substring(pos)
                            else -> json = json.substring(0, pos) + alphabet[r.nextInt(alphabet.length)] + json.substring((pos + 1).coerceAtMost(json.length))
                        }
                    }
                    json
                }
                5 -> {
                    val alphabet = "abc\"[]{},:012 \n\t"
                    buildString { repeat(r.nextInt(0, 30)) { append(alphabet[r.nextInt(alphabet.length)]) } }
                }
                6 -> listOf("123", "1.5", "\"hello\"", "true", "false", "null", "{}", "{\"a\":1}", "[1,2]", "[null]", "[true]", "[[\"a\"]]", "", "   ", "[]x", "x[]").let { it[r.nextInt(it.size)] }
                7 -> {
                    val items = List(r.nextInt(0, 6)) { randomString240(r) }
                    val sep = listOf(",", " , ", ",\n", ",\t")[r.nextInt(4)]
                    val pad = listOf("", " ", "\n ", "\t")[r.nextInt(4)]
                    pad + "[" + pad + items.joinToString(sep) { encodeJsonString240(it) } + pad + "]" + pad
                }
                8 -> {
                    val items = List(r.nextInt(0, 4)) { randomString240(r) }
                    "[" + items.joinToString(",") { encodeJsonString240(it) } + ",]"
                }
                else -> {
                    "[" + listOf("a", "b").joinToString(",") { "\"\\u${it[0].code.toString(16).padStart(4, '0')}\"" } + "]"
                }
            }
            val expected = parseStringArrayOracle240(input) ?: emptyList()
            val actual = PostJson.decodeImageUrls(input)
            assertEquals(expected, actual, "input=<$input>")
        }
    }

    @Test
    fun pinnedDecodeCases() {
        val cases = listOf(
            "[]" to emptyList(),
            "[ ]" to emptyList(),
            "  [\"a\", \"b\"]  " to listOf("a", "b"),
            "[\"a\",\"b\",\"c\"]" to listOf("a", "b", "c"),
            "[\"\"]" to listOf(""),
            "[\"a,b\",\"c[d]\"]" to listOf("a,b", "c[d]"),
            "[\"a\\\"b\",\"c\\\\d\"]" to listOf("a\"b", "c\\d"),
            "[\"a\\/b\"]" to listOf("a/b"),
            "[\"a\\nb\\tc\"]" to listOf("a\nb\tc"),
            "[\"\\u4e2d\\u6587\"]" to listOf("中文"),
            "[\"\\ud83d\\ude00\"]" to listOf("\uD83D\uDE00"),
            "[\"a\",]" to emptyList(),
            "[\"a\" \"b\"]" to emptyList(),
            "[\"a\"" to emptyList(),
            "[\"a\", \"b\"]x" to emptyList(),
            "x[\"a\"]" to emptyList(),
            "[1, 2]" to emptyList(),
            "[null]" to emptyList(),
            "\"hello\"" to emptyList(),
            "123" to emptyList(),
            "{}" to emptyList(),
            "" to emptyList(),
            "   " to emptyList(),
            "[\"a\", 1]" to emptyList(),
            "[\"\\x\"]" to emptyList(),
            "[\"a\nb\"]" to listOf("a\nb"),
            "[\"a\tb\"]" to listOf("a\tb"),
            "[\"a\rb\"]" to listOf("a\rb"),
            "[\"a\u0001b\"]" to listOf("a\u0001b"),
            "[\"a\",]" to emptyList(),
            "[[\"a\"]]" to emptyList(),
        )
        for ((input, expected) in cases) {
            assertEquals(expected, PostJson.decodeImageUrls(input), "input=<$input>")
            assertEquals(expected.ifEmpty { null } ?: emptyList<String>(), parseStringArrayOracle240(input) ?: emptyList(), "oracle input=<$input>")
        }
    }

    @Test
    fun randomValidArraysRoundTrip() {
        val r = Random(240302)
        repeat(300) {
            val items = List(r.nextInt(0, 9)) { randomString240(r) }
            val json = "[" + items.joinToString(",") { encodeJsonString240(it) } + "]"
            assertEquals(items, PostJson.decodeImageUrls(json), "json=<$json>")
            assertEquals(items, parseStringArrayOracle240(json), "oracle json=<$json>")
        }
    }

    @Test
    fun randomMutationsMatchOracle() {
        val r = Random(240303)
        repeat(300) {
            val items = List(r.nextInt(0, 5)) { randomString240(r) }
            var json = "[" + items.joinToString(",") { encodeJsonString240(it) } + "]"
            repeat(r.nextInt(1, 4)) {
                if (json.isEmpty()) return@repeat
                val pos = r.nextInt(json.length)
                val alphabet = "abc\",[]{}:012 \\n"
                when (r.nextInt(3)) {
                    0 -> json = json.removeRange(pos, pos + 1)
                    1 -> json = json.substring(0, pos) + alphabet[r.nextInt(alphabet.length)] + json.substring(pos)
                    else -> json = json.substring(0, pos) + alphabet[r.nextInt(alphabet.length)] + json.substring(pos + 1)
                }
            }
            val expected = parseStringArrayOracle240(json) ?: emptyList()
            assertEquals(expected, PostJson.decodeImageUrls(json), "json=<$json>")
        }
    }
}
