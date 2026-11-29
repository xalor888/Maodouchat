package com.maodouchat.server.repository

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// bot 命令解析的 oracle：与生产侧同构（数组取 primitive 的 content、
// 空白裁剪、空命令/描述丢弃）；语义由钉住用例锁定，探针再做差分。
private fun parseOracle246(raw: String?): List<BotCommandDef> {
    if (raw.isNullOrBlank()) return emptyList()
    val arr = runCatching { BotRepository.json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
        ?: return emptyList()
    return arr.mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        val command = (obj["command"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val description = (obj["description"] as? JsonPrimitive)?.content?.trim().orEmpty()
        if (command.isBlank() || description.isBlank()) null
        else BotCommandDef(command = command, description = description)
    }
}

class BotCommandParsingFuzzTest {

    @Test
    fun `nullBlankMalformedAndNonArrayGiveEmpty`() {
        assertEquals(emptyList(), BotRepository.parseCommands(null))
        assertEquals(emptyList(), BotRepository.parseCommands(""))
        assertEquals(emptyList(), BotRepository.parseCommands("   "))
        assertEquals(emptyList(), BotRepository.parseCommands("not json"))
        assertEquals(emptyList(), BotRepository.parseCommands("{}"))
        assertEquals(emptyList(), BotRepository.parseCommands("[]"))
        assertEquals(emptyList(), BotRepository.parseCommands("[1, 2]"))
        assertEquals(emptyList(), BotRepository.parseCommands("[\"x\"]"))
        assertEquals(emptyList(), BotRepository.parseCommands("[{\"command\": \"x\"}]"))
        assertEquals(emptyList(), BotRepository.parseCommands("[{\"command\": \"x\""))
        assertEquals(emptyList(), BotRepository.parseCommands("{\"command\": \"x\", \"description\": \"y\"}"))
    }

    @Test
    fun `validPairsAreKeptAndTrimmed`() {
        val raw = """[{"command": " start ", "description": " 开始 ", "extra": 1},
            {"command": "help", "description": "帮助"}]"""
        assertEquals(
            listOf(BotCommandDef("start", "开始"), BotCommandDef("help", "帮助")),
            BotRepository.parseCommands(raw),
        )
        assertEquals(
            listOf(BotCommandDef("start", "开始"), BotCommandDef("help", "帮助")),
            parseOracle246(raw),
        )
    }

    @Test
    fun `jsonNullAndScalarsBecomeContentStrings`() {
        // JsonNull 是 JsonPrimitive 的子类、content 为 "null"，会被保留。
        val raw = """[{"command": null, "description": "d"},
            {"command": 42, "description": true},
            {"command": {"x": 1}, "description": "d"},
            {"command": ["a"], "description": "d"}]"""
        assertEquals(
            listOf(BotCommandDef("null", "d"), BotCommandDef("42", "true")),
            BotRepository.parseCommands(raw),
        )
    }

    @Test
    fun `blankCommandOrDescriptionDropsThePair`() {
        val raw = """[{"command": "", "description": "d"},
            {"command": "   ", "description": "d"},
            {"command": "ok", "description": ""},
            {"command": "ok", "description": "  "},
            {"command": "ok", "description": "fine"}]"""
        assertEquals(listOf(BotCommandDef("ok", "fine")), BotRepository.parseCommands(raw))
    }

    @Test
    fun `encodeRoundTripAndExactRendering`() {
        val commands = listOf(BotCommandDef("start", "开始"), BotCommandDef("help", "帮助"))
        assertEquals(
            """[{"command":"start","description":"开始"},{"command":"help","description":"帮助"}]""",
            BotRepository.encodeCommands(commands),
        )
        assertEquals(commands, BotRepository.parseCommands(BotRepository.encodeCommands(commands)))
        assertEquals("[]", BotRepository.encodeCommands(emptyList()))
        // JSON 转义：引号、反斜杠、控制字符按 kotlinx 规则输出。
        val tricky = BotCommandDef("a\"b\\c\nd", "x")
        assertEquals(
            """[{"command":"a\"b\\c\nd","description":"x"}]""",
            BotRepository.encodeCommands(listOf(tricky)),
        )
        assertEquals(listOf(tricky), BotRepository.parseCommands(BotRepository.encodeCommands(listOf(tricky))))
    }

    @Test
    fun `commandPatternsAcceptAndReject`() {
        assertTrue(botUsernamePattern.matches("abc"))
        assertTrue(botUsernamePattern.matches("a1_"))
        assertTrue(botUsernamePattern.matches("a".repeat(32)))
        assertFalse(botUsernamePattern.matches("ab"))
        assertFalse(botUsernamePattern.matches("Abc"))
        assertFalse(botUsernamePattern.matches("a".repeat(33)))
        assertFalse(botUsernamePattern.matches("a_b-c"))
        assertFalse(botUsernamePattern.matches("a b"))
        assertTrue(botCommandPattern.matches("a"))
        assertTrue(botCommandPattern.matches("a".repeat(32)))
        assertFalse(botCommandPattern.matches(""))
        assertFalse(botCommandPattern.matches("a".repeat(33)))
        assertFalse(botCommandPattern.matches("A"))
        assertEquals(
            listOf(BotCommandDef("start", "开始使用"), BotCommandDef("help", "帮助")),
            DEFAULT_COMMANDS,
        )
    }
}
