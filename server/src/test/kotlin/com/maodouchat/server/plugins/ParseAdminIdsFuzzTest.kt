package com.maodouchat.server.plugins

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// 管理端批量 id 解析的 oracle：与生产侧逐行同构（数组取 primitive、
// 字符串按分隔符切分、超长截断 64、去重、最多 100）；语义由钉住用例锁定。
private fun idsOracle245(obj: JsonObject, key: String): List<String> {
    val raw = obj[key] ?: return emptyList()
    val values: List<String> = when (raw) {
        is JsonArray -> raw.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
        else -> runCatching { raw.jsonPrimitive.content }
            .getOrNull()
            ?.split(',', ' ', '\n', '\t')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
    }
    return values.map { it.take(64) }.distinct().take(100)
}

private fun objOf245(key: String, value: String): JsonObject =
    buildJsonObject { put(key, value) }

class ParseAdminIdsFuzzTest {

    @Test
    fun `missingKeyNullAndBlankValuesGiveEmpty`() {
        assertEquals(emptyList(), parseAdminIds(buildJsonObject {}))
        // JsonNull 是 JsonPrimitive 的子类、content 为 "null"，会被保留。
        assertEquals(listOf("null"), parseAdminIds(buildJsonObject { put("userIds", JsonNull) }))
        assertEquals(emptyList(), parseAdminIds(objOf245("userIds", "")))
        assertEquals(emptyList(), parseAdminIds(objOf245("userIds", "  , \t\n , ")))
        assertEquals(emptyList(), parseAdminIds(buildJsonObject { putJsonArray("userIds") {} }))
        assertEquals(emptyList(), parseAdminIds(objOf245("other", "a,b")))
    }

    @Test
    fun `arrayKeepsOnlyPrimitivesAsContent`() {
        val obj = buildJsonObject {
            putJsonArray("userIds") {
                add(JsonPrimitive("a"))
                add(JsonPrimitive(42))
                add(JsonPrimitive(true))
                add(JsonNull)
                add(buildJsonObject { put("x", "1") })
                add(buildJsonObject { putJsonArray("y") {} })
                add(JsonPrimitive("b"))
            }
        }
        // 数字/布尔取 content 原文；JsonNull 也是 primitive、content 为 "null"；
        // 只有对象与嵌套数组被丢掉。
        assertEquals(listOf("a", "42", "true", "null", "b"), parseAdminIds(obj))
    }

    @Test
    fun `stringValueSplitsOnAllSeparatorsAndTrims`() {
        assertEquals(
            listOf("a", "b", "c", "d", "e", "f"),
            parseAdminIds(objOf245("userIds", " a, b c\nd\te ,, f ")),
        )
        assertEquals(listOf("x", "y"), parseAdminIds(objOf245("ids", "x,y"), "ids"))
        // 浮点 primitive 取 Double.toString 原文（1.5 不是 1.50）。
        assertEquals(
            listOf("1.5"),
            parseAdminIds(buildJsonObject { put("userIds", JsonPrimitive(1.5)) }),
        )
    }

    @Test
    fun `truncationCollapsesDuplicatesAndCapsAt100`() {
        val longA = "a".repeat(70)
        val longB = "a".repeat(64) + "b".repeat(6)
        val obj = buildJsonObject {
            putJsonArray("userIds") {
                add(JsonPrimitive(longA))
                add(JsonPrimitive(longB))
                add(JsonPrimitive("z"))
            }
        }
        // 先截断到 64 再去重：两条 70 字串截断后相同，只剩一条。
        assertEquals(listOf("a".repeat(64), "z"), parseAdminIds(obj))
        val many = buildJsonObject {
            putJsonArray("userIds") {
                repeat(150) { add(JsonPrimitive("u$it")) }
            }
        }
        val capped = parseAdminIds(many)
        assertEquals(100, capped.size)
        assertEquals("u0", capped.first())
        assertEquals("u99", capped.last())
        // take(64) 按 UTF-16 代码单元计：63 个 a + 1 个 emoji（2 单元）截后长 64。
        val astral = "a".repeat(63) + "\uD83D\uDE00"
        val astralObj = objOf245("userIds", astral)
        assertEquals(64, parseAdminIds(astralObj).single().length)
    }

    @Test
    fun `randomIdInputsMatchOracle`() {
        val random = Random(24501)
        val words = listOf("alice", "bob", "u_1", "x-y", "a b", "a,b", "", " ", "üser", "中", "a".repeat(70))
        repeat(300) {
            val key = if (random.nextBoolean()) "userIds" else "ids"
            val obj = when (random.nextInt(4)) {
                0 -> buildJsonObject {
                    putJsonArray(key) {
                        repeat(random.nextInt(0, 12)) {
                            when (random.nextInt(6)) {
                                0 -> add(JsonPrimitive(words.random(random)))
                                1 -> add(JsonPrimitive(random.nextInt(-100, 1000)))
                                2 -> add(JsonPrimitive(random.nextBoolean()))
                                3 -> add(JsonNull)
                                4 -> add(buildJsonObject { put("k", "v") })
                                else -> add(JsonPrimitive("p".repeat(random.nextInt(0, 80))))
                            }
                        }
                    }
                }
                1 -> objOf245(key, List(random.nextInt(0, 8)) { words.random(random) }.joinToString(", "))
                2 -> objOf245(key, words.random(random))
                else -> buildJsonObject { put(key, JsonNull) }
            }
            assertEquals(idsOracle245(obj, key), parseAdminIds(obj, key))
        }
    }
}
